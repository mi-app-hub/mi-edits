// The phone's photos and videos, for the home page's Gallery: read from Android's media store (newest first), shown as
// thumbnails Android keeps itself. Tapping one opens it full screen (GalleryViewer), where it can become a project
// (edits are always a project: nothing goes back to the gallery unless you export it) or be deleted from the phone
// (Android asks first). Reading them needs permission: asked the first time Gallery is opened, never at launch. Android
// 14 can give access to only some photos; then Gallery shows those, with a way to choose more.
package com.jlees.miedits.gallery

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One photo or video in the phone's gallery. [durationMs] 0 for a photo. */
data class GalleryItem(val uri: Uri, val name: String, val video: Boolean, val durationMs: Long, val takenAt: Long)

/** How much of the gallery mi. Edits may see. */
enum class Access { NONE, SOME, ALL }

object Gallery {
    /** The permissions that let Gallery see photos and videos, for this Android. */
    val permissions: Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        // (Android 9 and older also need write access to delete one)
        Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    fun access(ctx: Context): Access {
        fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 33 && has(Manifest.permission.READ_MEDIA_IMAGES) && has(Manifest.permission.READ_MEDIA_VIDEO) -> Access.ALL
            Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.SOME
            Build.VERSION.SDK_INT < 33 && has(Manifest.permission.READ_EXTERNAL_STORAGE) -> Access.ALL
            else -> Access.NONE
        }
    }

    /** Every photo and video mi. Edits may see, newest first. Off the main thread. */
    suspend fun load(ctx: Context): List<GalleryItem> = withContext(Dispatchers.IO) {
        (query(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false) + query(ctx, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true))
            .sortedByDescending { it.takenAt }.also { last = it }
    }

    /** What the last [load] found: shown at once when the Gallery is opened again, while it looks again quietly. */
    @Volatile var last: List<GalleryItem>? = null; private set

    /**
     * Out of sight: the last list and the thumbnails let go (a large library's list, a few MB, was kept for as long as
     * the app ran; the speed audit 2026-12-21). Read again when the Gallery's opened.
     */
    fun trimMemory() { last = null; thumbs.evictAll() }

    private fun query(ctx: Context, collection: Uri, video: Boolean): List<GalleryItem> = runCatching {
        val cols = buildList {
            add(MediaStore.MediaColumns._ID); add(MediaStore.MediaColumns.DISPLAY_NAME); add(MediaStore.MediaColumns.DATE_ADDED)
            if (Build.VERSION.SDK_INT >= 29) add(MediaStore.MediaColumns.DATE_TAKEN)
            if (video) add(MediaStore.Video.VideoColumns.DURATION)
        }.toTypedArray()
        // (an empty file has nothing to show or play: left out, not a blank tile)
        ctx.contentResolver.query(collection, cols, "${MediaStore.MediaColumns.SIZE} > 0", null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val name = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val added = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val taken = if (Build.VERSION.SDK_INT >= 29) c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN) else -1
            val dur = if (video) c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) else -1
            buildList {
                while (c.moveToNext()) {
                    val t = if (taken >= 0 && !c.isNull(taken)) c.getLong(taken) else c.getLong(added) * 1000
                    add(GalleryItem(ContentUris.withAppendedId(collection, c.getLong(id)), c.getString(name).orEmpty(), video, if (dur >= 0) c.getLong(dur) else 0L, t))
                }
            }
        }.orEmpty()
    }.getOrDefault(emptyList())

    /**
     * What there is to know about [item], as rows for its Info panel: its name, when it was taken, its size in pixels,
     * its length (a video), how big the file is, what kind of file, and the folder it's in. Off the main thread.
     */
    fun details(ctx: Context, item: GalleryItem): List<Pair<String, String>> = runCatching {
        val cols = buildList {
            add(MediaStore.MediaColumns.SIZE); add(MediaStore.MediaColumns.WIDTH); add(MediaStore.MediaColumns.HEIGHT); add(MediaStore.MediaColumns.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= 29) add(MediaStore.MediaColumns.RELATIVE_PATH)
        }.toTypedArray()
        ctx.contentResolver.query(item.uri, cols, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use emptyList()
            fun str(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) }
            fun num(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }
            buildList {
                add("Name" to item.name)
                add("Taken" to java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(item.takenAt)))
                val w = num(MediaStore.MediaColumns.WIDTH); val h = num(MediaStore.MediaColumns.HEIGHT)
                if (w != null && h != null && w > 0) add("Size" to "$w × $h (${"%.1f".format(w * h / 1_000_000.0)} MP)")
                if (item.video && item.durationMs > 0) add("Length" to com.jlees.miedits.projects.clock(item.durationMs))
                num(MediaStore.MediaColumns.SIZE)?.let { add("File" to android.text.format.Formatter.formatShortFileSize(ctx, it)) }
                str(MediaStore.MediaColumns.MIME_TYPE)?.let { add("Type" to it.substringAfter('/').uppercase()) }
                str("relative_path")?.let { add("Folder" to it.trimEnd('/')) }
            }
        }.orEmpty()
    }.getOrDefault(listOf("Name" to item.name))

    /**
     * How to delete [items] from the phone: on Android 11 and newer, Android's own request to move them to the phone's
     * trash (it asks you itself; they can be brought back from it for 30 days, in Google Photos or Files: deleted for
     * good, one slip lost a photo, the usability audit 2026-12-21); before that, null (then [deleteNow]).
     */
    fun deleteRequest(ctx: Context, items: List<GalleryItem>): android.app.PendingIntent? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createTrashRequest(ctx.contentResolver, items.map { it.uri }, true) else null

    /** What a delete says once done: the phone's trash on Android 11 and newer, gone for good before. Pure. */
    fun deletedNotice(n: Int, sdk: Int = Build.VERSION.SDK_INT): String =
        if (sdk >= 30) (if (n == 1) "Moved to your phone's trash" else "$n moved to your phone's trash")
        else (if (n == 1) "Deleted from your phone" else "$n deleted from your phone")

    /**
     * Deletes [items] from the phone straight away (Android 10 and older, where mi. Edits asks first itself). Android
     * 10 may still refuse a photo another app made: then its own request to allow it comes back, to launch.
     */
    fun deleteNow(ctx: Context, items: List<GalleryItem>): android.content.IntentSender? {
        for (it in items) {
            try { ctx.contentResolver.delete(it.uri, null, null) }
            catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT >= 29 && e is android.app.RecoverableSecurityException) return e.userAction.actionIntent.intentSender
                throw e
            }
        }
        return null
    }

    /** [uris]' thumbnails (Traces: deleted from the phone, or a project of theirs deleted for good). */
    fun forget(uris: Set<String>) = uris.forEach { thumbs.remove(Uri.parse(it)) }

    /** Thumbnails kept: an eighth of what the app may use (a few screens of tiles either way). */
    private val thumbs = object : LruCache<Uri, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt().coerceIn(16 shl 20, 96 shl 20)) {
        override fun sizeOf(key: Uri, value: Bitmap) = value.byteCount
    }

    /**
     * Where thumbnails are made: four at a time, so a fast scroll queues tiles instead of decoding dozens at once (a
     * tile scrolled away before its turn is cancelled and never decoded).
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val loader = Dispatchers.IO.limitedParallelism(4)

    /** [item]'s thumbnail if it's in memory already (so a tile shows it in its first frame). */
    fun cached(item: GalleryItem): Bitmap? = thumbs.get(item.uri)

    /** A small picture of [item] ([px] on its longer side; Android's own thumbnail where it has one), cached. Off the main thread. */
    fun thumbnail(ctx: Context, item: GalleryItem, px: Int = 256): Bitmap? {
        thumbs.get(item.uri)?.let { return it }
        // (Android's own first; one it can't make, a frame or the photo read here, rather than a blank tile)
        val b = (if (Build.VERSION.SDK_INT >= 29) runCatching { ctx.contentResolver.loadThumbnail(item.uri, Size(px, px), null) }.getOrNull() else null)
            ?: runCatching {
                if (item.video) com.jlees.miedits.media.MediaFiles.frame(ctx, item.uri.toString(), 0, px)
                else com.jlees.miedits.photo.PhotoRender.decode(ctx, item.uri.toString(), px, cache = false) // (kept in thumbs)
            }.getOrNull()
        b?.let { thumbs.put(item.uri, it) }
        return b
    }
}

/** The Gallery with nothing to show: a search, its Photos or Videos chip, or nothing on the phone at all. */
fun galleryEmpty(query: String, videos: Boolean?): com.jlees.miedits.projects.Empty = when {
    query.isNotBlank() -> com.jlees.miedits.projects.Empty("search", "No Matches")
    videos == true -> com.jlees.miedits.projects.Empty("movie", "No Videos")
    videos == false -> com.jlees.miedits.projects.Empty("image", "No Photos")
    else -> com.jlees.miedits.projects.Empty("image", "No Photos or Videos")
}

/**
 * The viewer after [gone] were deleted from what it shows ([list], at [index]): on the next one (the last, when it was
 * the end), so a run of photos can be gone through deleting as you go; null when nothing's left (it closes). Pure.
 */
fun viewedAfterDelete(list: List<GalleryItem>, index: Int, gone: Collection<String>): Pair<List<GalleryItem>, Int>? {
    val left = list.filter { it.uri.toString() !in gone }
    if (left.isEmpty()) return null
    val after = list.drop(index).firstOrNull { it.uri.toString() !in gone }
    return left to (after?.let { left.indexOf(it) } ?: left.lastIndex)
}
