// The media files projects point at: reading what a picked file is (its length, size, whether it has picture and
// sound), keeping permission to read it, telling when it's gone, and the copies and recordings mi. Edits keeps itself
// (files/media/). Thumbnails for cards and the timeline are cached in memory.
package com.jlees.miedits.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import com.jlees.miedits.projects.Project
import java.io.File
import java.util.UUID

/** What a media file is. [width]/[height] as it's shown (its rotation applied); 0 with no picture. */
data class MediaInfo(val name: String, val durationMs: Long, val hasVideo: Boolean, val hasAudio: Boolean, val width: Int, val height: Int, val fps: Float)

object MediaFiles {
    /** What [uri] is, or null when it can't be read as audio or video. Off the main thread. */
    fun probe(ctx: Context, uri: Uri): MediaInfo? = runCatching {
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

    /** Keeps permission to read a picked file after the app restarts (the project points at it). */
    fun keep(ctx: Context, uri: Uri) {
        if (uri.scheme == "content") runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Whether [uri] can still be read (it wasn't deleted or moved, and permission wasn't taken back). */
    fun reachable(ctx: Context, uri: String): Boolean = runCatching {
        val u = Uri.parse(uri)
        if (u.scheme == "file") File(u.path!!).exists() else ctx.contentResolver.openFileDescriptor(u, "r")?.use { true } ?: false
    }.getOrDefault(false)

    /** Where mi. Edits keeps its own media: copies (Settings › Projects › Copy Media) and recordings. */
    fun ownDir(ctx: Context) = File(ctx.filesDir, "media").apply { mkdirs() }

    /** A copy of [uri] in mi. Edits' own folder, as a file:// uri; null when it can't be copied (storage full). */
    fun copyIn(ctx: Context, uri: Uri, ext: String): Uri? = runCatching {
        val f = File(ownDir(ctx), "${UUID.randomUUID()}.$ext")
        ctx.contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        Uri.fromFile(f)
    }.getOrNull()

    /** A new file for a recording, in mi. Edits' own folder. */
    fun newRecording(ctx: Context) = File(ownDir(ctx), "Recording ${UUID.randomUUID().toString().take(8)}.m4a")

    /**
     * Deletes mi. Edits' own media files that no project (live or in Recently Deleted) uses any more: copies and recordings of
     * projects deleted for good.
     */
    fun clean(ctx: Context, projects: List<Project>) {
        val used = projects.flatMap { p -> p.clips.map { it.uri } + p.audio.map { it.uri } }.filter { it.startsWith("file:") }.map { Uri.parse(it).path }.toSet()
        ownDir(ctx).listFiles()?.forEach { if (it.path !in used) it.delete() }
    }

    // ---- thumbnails

    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }

    /** A frame of [uri] at [atMs] of the file, at most [maxPx] on its longer side; cached. Off the main thread. */
    fun frame(ctx: Context, uri: String, atMs: Long, maxPx: Int = 320): Bitmap? {
        val key = "$uri@$atMs/$maxPx"
        thumbs.get(key)?.let { return it }
        return runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, Uri.parse(uri))
                val us = atMs * 1000
                val b = if (android.os.Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxPx, maxPx)
                    else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { scaled(it, maxPx) }
                b
            } finally { r.release() }
        }.getOrNull()?.also { thumbs.put(key, it) }
    }

    /** The picture a project's card shows: its first clip's first frame (none for audio, or no clips yet). */
    fun cover(ctx: Context, p: Project): Bitmap? = p.clips.firstOrNull { it.hasVideo }?.let { frame(ctx, it.uri, it.inMs) }

    private fun scaled(b: Bitmap, maxPx: Int): Bitmap {
        val s = maxPx.toFloat() / maxOf(b.width, b.height)
        return if (s >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true)
    }
}
