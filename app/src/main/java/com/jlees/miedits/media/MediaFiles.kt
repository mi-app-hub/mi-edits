// The media files projects point at: reading what a picked file is (its length, size, whether it has picture and
// sound), keeping permission to read it, telling when it's gone, and the copies and recordings mi. Edits keeps itself
// (files/media/). Thumbnails for cards and the timeline are cached in memory.
package com.jlees.miedits.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import com.jlees.miedits.projects.Project
import com.jlees.miedits.data.writeAtomically
import com.jlees.miedits.projects.mediaUris
import java.io.File
import java.util.UUID

/** What a media file is. [width]/[height] as it's shown (its rotation applied); 0 with no picture. [still]: a photo. */
data class MediaInfo(val name: String, val durationMs: Long, val hasVideo: Boolean, val hasAudio: Boolean, val width: Int, val height: Int, val fps: Float, val still: Boolean = false)

object MediaFiles {
    /** A permission answered within half a second was never asked: turned down twice, Android answers at once. */
    fun answeredUnasked(askedAt: Long, now: Long = System.currentTimeMillis()) = now - askedAt < 500

    /** This app's page in Android's settings, where a permission Android stopped asking for is turned on. */
    fun openAppSettings(ctx: Context) = runCatching {
        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private val hdrSeen = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** [uri]'s video's HDR curve (MediaFormat's COLOR_TRANSFER_HLG, a Pixel's camera, or _ST2084, PQ), 0 when it isn't
     *  HDR; read once from its file and remembered. */
    fun hdrTransfer(ctx: Context, uri: String): Int = hdrSeen.getOrPut(uri) {
        runCatching {
            val ex = android.media.MediaExtractor()
            try {
                ex.setDataSource(ctx, Uri.parse(uri), null)
                (0 until ex.trackCount).map { ex.getTrackFormat(it) }.firstOrNull { f -> f.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                    ?.takeIf { it.containsKey(android.media.MediaFormat.KEY_COLOR_TRANSFER) }?.getInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER)
                    ?.takeIf { it == android.media.MediaFormat.COLOR_TRANSFER_ST2084 || it == android.media.MediaFormat.COLOR_TRANSFER_HLG } ?: 0
            } finally { ex.release() }
        }.getOrDefault(0)
    }

    /** Whether [uri]'s video is HDR (PQ or HLG: a Pixel's camera records HLG). */
    fun isHdr(ctx: Context, uri: String): Boolean = hdrTransfer(ctx, uri) != 0

    /** For an HDR video, the .cube that makes it normal (Lut.hdrToSdr, ffmpeg's lut3d: preview copies and the export);
     *  null for any other. Written once into the cache. Off the main thread. */
    fun sdrCube(ctx: Context, uri: String): String? {
        val t = hdrTransfer(ctx, uri).takeIf { it != 0 } ?: return null
        val pq = t == android.media.MediaFormat.COLOR_TRANSFER_ST2084
        val f = File(ctx.cacheDir, if (pq) "hdr-pq-v1.cube" else "hdr-hlg-v1.cube")
        synchronized(this) {
            if (f.length() == 0L) File(f.path + ".part").apply { writeText(com.jlees.miedits.effects.Lut.hdrToSdr(pq).toCube("HDR to SDR")) }.renameTo(f)
        }
        return f.path
    }

    /** What [uri] is, or null when it can't be read as audio, video or a photo. Off the main thread. */
    fun probe(ctx: Context, uri: Uri): MediaInfo? = probePhoto(ctx, uri) ?: probeMedia(ctx, uri)

    /** A photo: its size upright; it can be held on a timeline for up to an hour. */
    private fun probePhoto(ctx: Context, uri: Uri): MediaInfo? {
        val type = ctx.contentResolver.getType(uri) ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(uri.toString().substringAfterLast('.', "").lowercase())
        if (type?.startsWith("image/") != true) return null
        val (w, h) = com.jlees.miedits.photo.PhotoRender.size(ctx, uri.toString()) ?: return null
        return MediaInfo(nameOf(ctx, uri), com.jlees.miedits.projects.STILL_MAX_MS, hasVideo = true, hasAudio = false, width = w, height = h, fps = 30f, still = true)
    }

    private fun probeMedia(ctx: Context, uri: Uri): MediaInfo? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            val video = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            val audio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            if ((!video && !audio) || dur <= 0) return null
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            MediaInfo(nameOf(ctx, uri), dur, video, audio, w, h, if (video) frameRate(ctx, uri) else 0f)
        } finally { r.release() }
    }.getOrNull()

    /** The picture's frame rate, as the file says (30 when it doesn't). */
    private fun frameRate(ctx: Context, uri: Uri): Float = runCatching {
        val x = MediaExtractor()
        try {
            x.setDataSource(ctx, uri, null)
            (0 until x.trackCount).map { x.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true && it.containsKey(MediaFormat.KEY_FRAME_RATE) }
                ?.let { runCatching { it.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrElse { _ -> it.getFloat(MediaFormat.KEY_FRAME_RATE) } }
        } finally { x.release() }
    }.getOrNull() ?: 30f

    /** The file's own name, without its extension ("Beach day"). */
    fun nameOf(ctx: Context, uri: Uri): String {
        val n = if (uri.scheme == "file") uri.lastPathSegment else runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        return n?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Clip"
    }

    /** The file's size in bytes, or null when it can't be read. */
    fun sizeOf(ctx: Context, uri: String): Long? = runCatching {
        val u = Uri.parse(uri)
        if (u.scheme == "file") File(u.path!!).takeIf { it.exists() }?.length()
        else ctx.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }.getOrNull()

    /** How much space mi. Edits' own media take (copies and recordings), bytes. */
    fun ownSize(ctx: Context): Long = ownDir(ctx).listFiles()?.sumOf { it.length() } ?: 0L

    /**
     * A picked file that may be only in the cloud, which its app downloads whole whenever it's read: the photo picker's
     * from a cloud app (Google Photos: `content://media/picker/0/<its app>/…`, the phone's own are `…photopicker`), or
     * Google Photos' own link to an item that isn't on the phone (a `mediakey` in place of a MediaStore uri). Pure.
     */
    fun inCloud(uri: String): Boolean {
        val s = uri.removePrefix("content://").split('/')
        if (s.firstOrNull() == "media" && s.getOrNull(1)?.startsWith("picker") == true)
            return s.getOrNull(3).let { it != null && it != "com.android.providers.media.photopicker" }
        return s.first().startsWith("com.google.android.apps.photos") && "mediakey" in uri.lowercase()
    }

    /** The file extensions of cameras' raw files (DNG and each maker's own). */
    private val RAW = setOf("dng", "cr2", "cr3", "nef", "nrw", "arw", "srf", "sr2", "raf", "orf", "rw2", "srw", "pef", "x3f", "3fr", "iiq")

    /** A camera's raw file (decoded flat and dark: Auto lifts it more), by its type or its name. Pure but for reading those. */
    fun isRaw(ctx: Context, uri: String): Boolean = runCatching {
        val u = Uri.parse(uri)
        val type = ctx.contentResolver.getType(u).orEmpty().lowercase()
        if ("dng" in type || "raw" in type) return true
        val name = if (u.scheme == "file") u.lastPathSegment.orEmpty()
            else ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }.orEmpty()
        name.substringAfterLast('.', "").lowercase() in RAW
    }.getOrDefault(false)

    /** Whether [uri] can still be read (it wasn't deleted or moved, and permission wasn't taken back). */
    fun reachable(ctx: Context, uri: String): Boolean = runCatching {
        val u = Uri.parse(uri)
        if (u.scheme == "file") File(u.path!!).exists() else ctx.contentResolver.openFileDescriptor(u, "r")?.use { true } ?: false
    }.getOrDefault(false)

    /** Where mi. Edits keeps its own media: copies (Settings › Projects › Copy Media) and recordings. */
    fun ownDir(ctx: Context) = File(ctx.filesDir, "media").apply { mkdirs() }

    /** A copy of [uri] in mi. Edits' own folder, as a file:// uri; null when it can't be copied (storage full). */
    fun copyIn(ctx: Context, uri: Uri, ext: String, onProgress: (Float) -> Unit = {}): Uri? {
        val f = File(ownDir(ctx), "${UUID.randomUUID()}.$ext")
        val total = runCatching { ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L } }.getOrNull() ?: -1L
        // a copy that fails partway (storage full) or is cancelled (the import's Cancel: the thread interrupted) goes,
        // rather than a half file sitting in the folder
        return runCatching {
            ctx.contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { out ->
                val buf = ByteArray(1 shl 16); var done = 0L
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                }
            } }
            Uri.fromFile(f)
        }.onFailure { f.delete() }.getOrNull()
    }

    /** A new file for a recording, in mi. Edits' own folder. */
    fun newRecording(ctx: Context) = File(ownDir(ctx), "Recording ${UUID.randomUUID().toString().take(8)}.m4a")

    /**
     * Deletes mi. Edits' own media files that no project (live or in Recently Deleted) uses any more: copies and recordings of
     * projects deleted for good. [storeDamaged]: the saved projects couldn't be read (kept aside to recover): then
     * nothing is deleted, since the list here is missing the projects that use them. [keep]: files the open editor's
     * undo history still points at (EditorState.historyUris).
     */
    fun clean(ctx: Context, projects: List<Project>, storeDamaged: Boolean = false, keep: Set<String> = emptySet()) {
        // (nor while a backup is unpacking, or a model is making a photo (Enhance, Erase): their files are there before
        // any project points at them)
        if (storeDamaged || com.jlees.miedits.photo.AiWork.clip != null) return
        val used = (projects.flatMap { it.mediaUris() } + keep).filter { it.startsWith("file:") }.map { Uri.parse(it).path }.toSet()
        // (the check and the deleting together, against a copy starting between them: its file, half-written, went, the
        // audit 2026-12-20)
        synchronized(cleaning) {
            if (unpacking.get() > 0) return
            ownDir(ctx).listFiles()?.forEach { if (cleanable(it.name, it.path in used)) it.delete() }
        }
        // and their preview copies (a clip taken out of a project: its file went here, its copy has to go too)
        Proxies.keepOnly(ctx, used.mapNotNull { it?.let(::File)?.nameWithoutExtension }.toSet())
        Proxies.trim(ctx)
        QuickCuts.tidy(ctx)
    }

    /**
     * Whether the cleaner deletes a file of the own folder called [name]: unused, and not hidden, but a half-written
     * picture (`.….part`, Retouch's: the app stopped mid-write) goes, nothing being written while it runs. Pure.
     */
    internal fun cleanable(name: String, used: Boolean) = !used && (!name.startsWith(".") || name.endsWith(".part"))

    /** Backups being unpacked into the own folder right now ([clean] waits for them). */
    val unpacking = java.util.concurrent.atomic.AtomicInteger()
    private val cleaning = Any()

    /** A copy into the own folder starting: [clean] holds off till [unpacking] is back down (and a copy never starts mid-delete). */
    fun startUnpacking() { synchronized(cleaning) { unpacking.incrementAndGet() } }

    // ---- thumbnails

    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    /** The app out of sight: its thumbnails let go (MainActivity.onTrimMemory). */
    fun trimMemory() = thumbs.evictAll()

    /** A frame of [uri] at [atMs] of the file, at most [maxPx] on its longer side; cached. Off the main thread. */
    fun frame(ctx: Context, uri: String, atMs: Long, maxPx: Int = 320, exact: Boolean = false): Bitmap? {
        val key = "$uri@$atMs/$maxPx/$exact"
        thumbs.get(key)?.let { return it }
        return runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, Uri.parse(uri))
                val us = atMs * 1000
                // the nearest keyframe is quick (thumbnails); [exact] decodes on to the very frame (a freeze frame, a snapshot)
                val opt = if (exact) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                val b = if (android.os.Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(us, opt, maxPx, maxPx)
                    else r.getFrameAtTime(us, opt)?.let { scaled(it, maxPx) }
                b
            } finally { r.release() }
        }.getOrNull()?.also { if (cacheable(exact, maxPx)) thumbs.put(key, it) }
    }

    /**
     * Frames of [uri] at each of [times] (the timeline's thumbnails), from one reader opened once: opening the file again
     * for every frame is most of the wait on a long video. Cached as [frame]'s are.
     */
    fun frames(ctx: Context, uri: String, times: List<Long>, maxPx: Int): List<Pair<Long, Bitmap>> {
        val have = times.associateWith { thumbs.get("$uri@$it/$maxPx/false") }
        if (have.values.all { it != null }) return times.map { it to have[it]!! }
        return runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, Uri.parse(uri))
                times.mapNotNull { at ->
                    (have[at] ?: (if (android.os.Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxPx, maxPx)
                        else r.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { scaled(it, maxPx) })
                        ?.also { if (cacheable(false, maxPx)) thumbs.put("$uri@$at/$maxPx/false", it) })?.let { at to it }
                }
            } finally { r.release() }
        }.getOrDefault(emptyList())
    }

    // thumbnails only: a freeze frame's or snapshot's full-size frame is used once, and one would push every thumbnail out
    internal fun cacheable(exact: Boolean, maxPx: Int) = !exact && maxPx <= 480

    /** What a project's cover is drawn from: its first picture's file and moment, or a photo and its edits. */
    fun coverKey(p: Project): String? = p.clips.firstOrNull { it.hasVideo }?.let { c ->
        if (c.still) "still:${c.picture}#${(c.look.toString() + c.crop + c.masks + c.place).hashCode()}" else "frame:${c.uri}@${c.inMs}"
    }

    /** Deleted projects' covers, from memory and from the disk (Traces). */
    fun forgetCovers(ctx: Context, gone: List<Project>) {
        gone.mapNotNull(::coverKey).forEach { thumbs.remove(it) }
        // every cover ever drawn from their files (each edit of a photo drew its own), and any named before covers were
        // named for their file (2026-12-09)
        val files = gone.mapNotNull { p -> p.clips.firstOrNull { it.hasVideo }?.uri?.let(::fileTag) }.toSet()
        File(ctx.cacheDir, "covers").listFiles()?.filter { f -> '-' !in f.name || f.name.substringBefore('-') in files }?.forEach { it.delete() }
    }

    /** A file's part of its covers' names, so all of them can be found when it goes. */
    private fun fileTag(uri: String) = uri.hashCode().toUInt().toString(16)

    /** Where the cover of [uri] for [key] is kept (cache/covers/). */
    private fun coverFile(ctx: Context, uri: String, key: String) =
        File(File(ctx.cacheDir, "covers").apply { mkdirs() }, "${fileTag(uri)}-${key.hashCode().toUInt().toString(16)}.jpg")

    /** [p]'s cover file, made or not (null: it has none). */
    internal fun coverFile(ctx: Context, p: Project) = coverKey(p)?.let { key -> coverFile(ctx, p.clips.first { it.hasVideo }.uri, key) }

    /** [uris]' frames and thumbnails held in memory (Traces). */
    fun forgetThumbs(uris: Set<String>) = thumbs.snapshot().keys.filter { k -> uris.any { k.startsWith("$it@") || k.contains(":$it") } }.forEach { thumbs.remove(it) }

    /** A project's cover if it's in memory already (so a card shows it in its first frame), else null. */
    fun coverNow(p: Project): Bitmap? = coverKey(p)?.let { thumbs.get(it) }

    /**
     * The picture a project's card shows: its first clip's first frame, a photo drawn with its edits (none for audio, or no
     * clips yet). Kept in memory and on disk (cache/covers/), so the home page shows covers at once, even after a restart;
     * a cover is drawn again only when what it shows changes. Off the main thread.
     */
    suspend fun cover(ctx: Context, p: Project): Bitmap? {
        val key = coverKey(p) ?: return null
        thumbs.get(key)?.let { return it }
        val file = coverFile(ctx, p)!!; val dir = file.parentFile!!
        if (file.exists()) android.graphics.BitmapFactory.decodeFile(file.path)?.let { thumbs.put(key, it); return it }
        val c = p.clips.first { it.hasVideo }
        val b = (if (c.still) runCatching { com.jlees.miedits.photo.PhotoRender.decode(ctx, c.picture, 480)?.let { com.jlees.miedits.photo.PhotoRender.render(it, c) } }.getOrNull()
            else frame(ctx, c.uri, c.inMs) ?: Proxies.copyOf(ctx, c.uri)?.let { frame(ctx, it, c.inMs) }) ?: return null // (its copy: the original undecodable here)
        thumbs.put(key, b)
        runCatching {
            file.writeAtomically { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            // ponytail: a simple cap (the oldest go past 300 covers); covers of deleted projects age out the same way
            dir.listFiles()?.takeIf { it.size > 300 }?.sortedBy { it.lastModified() }?.take(50)?.forEach { it.delete() }
        }
        return b
    }

    /** [b] brought down to [maxPx], the full-size one let go at once (Android 8.0's only way: a 4K frame, about 33 MB, per thumbnail, kept till the next collection; the speed audit 2026-12-21). */
    internal fun scaled(b: Bitmap, maxPx: Int): Bitmap {
        val s = maxPx.toFloat() / maxOf(b.width, b.height)
        if (s >= 1f) return b
        return Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true).also { if (it !== b) b.recycle() }
    }
}
