// Saving a photo with its edits: drawn at the size chosen (PhotoRender, up to 4096 px on the long side), written as
// JPEG, PNG or WebP, and saved where exports go (the gallery's Pictures, a folder, or a file: export/SaveExport.kt).
package com.jlees.miedits.photo

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.jlees.miedits.export.Destination
import com.jlees.miedits.export.safeName
import com.jlees.miedits.export.discardUnsaved
import com.jlees.miedits.export.saveExport
import com.jlees.miedits.projects.Clip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class PhotoFormat(val label: String, val ext: String, val mime: String) {
    JPEG("JPEG", "jpg", "image/jpeg"), PNG("PNG", "png", "image/png"), WEBP("WebP", "webp", "image/webp");
    /** Whether a quality setting means anything (PNG is always lossless). */
    val lossy get() = this != PNG
}

enum class PhotoSize(val label: String, val edge: Int) { FULL("Full Size", PHOTO_MAX_EDGE), LARGE("Large", 2048), SMALL("Small", 1080) }

/** [datedAt]: the photo's own date (ms: EXIF and the gallery's), or null for now. */
data class PhotoOptions(val format: PhotoFormat = PhotoFormat.JPEG, val size: PhotoSize = PhotoSize.FULL, val quality: Int = 92, val datedAt: Long? = null)

/**
 * Export's choices kept while Android's Save dialog is up: the editor made again under it (a theme or text size changed
 * meanwhile) forgot them, and the file named came back to nothing, left empty (the audit 2026-12-21).
 */
internal val PhotoOptionsSaver = androidx.compose.runtime.saveable.Saver<PhotoOptions?, ArrayList<Any>>(
    save = { o -> o?.let { arrayListOf(it.format.name, it.size.name, it.quality, it.datedAt ?: -1L) } },
    restore = { l -> runCatching { PhotoOptions(PhotoFormat.valueOf(l[0] as String), PhotoSize.valueOf(l[1] as String), l[2] as Int, (l[3] as Long).takeIf { it >= 0 }) }.getOrNull() },
)

/** [clip]'s photo with its edits, saved as [o] says to [to] under [name]; where it went, or null when it failed. */
suspend fun exportPhoto(ctx: Context, clip: Clip, name: String, o: PhotoOptions, to: Destination): Uri? = withContext(Dispatchers.IO) {
    // a full-size photo with clarity and texture is big work: a phone that runs short of memory gets "Couldn't save",
    // not a crash (and the full-size decode isn't kept: it's used once)
    // read large enough that the part kept comes out at the size asked for (read at that size, a crop then kept only part
    // of it: a half-cropped photo saved at half the size its chip said, the audit 2026-12-20), then brought down to it
    var seeThrough = false
    val out = try {
        val src = PhotoRender.decode(ctx, clip.picture, exportReadEdge(o.size.edge, clip.width, clip.height, clip.crop), cache = false) ?: return@withContext null
        seeThrough = src.hasAlpha()
        PhotoRender.render(src, clip).let { r ->
            val k = o.size.edge.toFloat() / maxOf(r.width, r.height)
            if (k < 1f) Bitmap.createScaledBitmap(r, (r.width * k).toInt().coerceAtLeast(1), (r.height * k).toInt().coerceAtLeast(1), true) else r
        }
    } catch (_: OutOfMemoryError) { return@withContext null }
    // a folder of its own: two saves at once, or a video export starting (which clears cache/exports), never share a file
    val dir = File(ctx.cacheDir, "photo-exports/${java.util.UUID.randomUUID()}").apply { mkdirs() }
    val file = File(dir, "${safeName(name)}.${o.format.ext}")
    val format = when (o.format) {
        PhotoFormat.JPEG -> Bitmap.CompressFormat.JPEG
        PhotoFormat.PNG -> Bitmap.CompressFormat.PNG
        PhotoFormat.WEBP -> if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
    }
    // (a JPEG has no see-through parts: an isolated subject's background goes white, as Retouch's, not black; only for a
    // photo that has them, and inside the guard: the copy is a whole picture more, which ran a tight phone out, the audit)
    runCatching {
        val solid = if (o.format != PhotoFormat.JPEG || !seeThrough) out else out.onWhite()
        file.outputStream().use { solid.compress(format, o.quality, it) }
    }.getOrElse { dir.deleteRecursively(); return@withContext null }
    o.datedAt?.let { runCatching { dateExif(file, it) } }
    ctx.saveExport(file, o.format.mime, to, o.datedAt).also { dir.deleteRecursively() }
}.also { if (it == null) withContext(Dispatchers.IO) { ctx.discardUnsaved(to) } }

/**
 * Writes [ms] into [file]'s EXIF as when it was taken (local time, with its offset), the date galleries sort by. Only
 * the date: nothing else of the original's (its place, its camera) is copied. JPEG everywhere; PNG and WebP on Android 11+.
 */
private fun dateExif(file: File, ms: Long) {
    if (file.extension != "jpg" && file.extension != "jpeg" && android.os.Build.VERSION.SDK_INT < 30) return
    val at = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss").format(at)
    val offset = java.time.format.DateTimeFormatter.ofPattern("xxx").format(at)
    androidx.exifinterface.media.ExifInterface(file.path).apply {
        for (t in listOf(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL, androidx.exifinterface.media.ExifInterface.TAG_DATETIME_DIGITIZED, androidx.exifinterface.media.ExifInterface.TAG_DATETIME)) setAttribute(t, stamp)
        for (t in listOf("OffsetTimeOriginal", "OffsetTimeDigitized", "OffsetTime")) setAttribute(t, offset)
        saveAttributes()
    }
}

/**
 * How large to read a [w]×[h] photo for an export [edge] px on its longer side: enough that the part [crop] keeps
 * reaches it, never more than a photo is ever read at. Pure.
 */
fun exportReadEdge(edge: Int, w: Int, h: Int, crop: com.jlees.miedits.effects.Crop): Int {
    if (w <= 0 || h <= 0) return edge
    val (cw, ch) = PhotoRender.cropSize(w, h, crop.unframed())
    val wider = maxOf(w, h).toFloat() / maxOf(cw, ch).coerceAtLeast(1)
    return minOf(PHOTO_MAX_EDGE, kotlin.math.ceil(edge * wider).toInt()).coerceAtLeast(1)
}

/** The size a [w]×[h] photo cropped by [crop] is saved at for an export [edge] px: what its chip says. Pure. */
fun photoExportSize(edge: Int, w: Int, h: Int, crop: com.jlees.miedits.effects.Crop): Pair<Int, Int> {
    if (w <= 0 || h <= 0) return 0 to 0
    val k = minOf(1f, exportReadEdge(edge, w, h, crop).toFloat() / maxOf(w, h))
    val (cw, ch) = PhotoRender.cropSize((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), crop)
    val s = minOf(1f, edge.toFloat() / maxOf(cw, ch))
    return (cw * s).toInt().coerceAtLeast(1) to (ch * s).toInt().coerceAtLeast(1)
}

/** An estimate of the saved file's size (bytes) for a [w]×[h] photo, to show beside the choices. */
fun photoEstimate(w: Int, h: Int, o: PhotoOptions): Long {
    val s = minOf(1f, o.size.edge.toFloat() / maxOf(w, h, 1))
    val px = (w * s).toLong() * (h * s).toLong()
    val bpp = when (o.format) { PhotoFormat.PNG -> 1.6; else -> 0.15 + (o.quality / 100.0).let { it * it * it } * 1.2 }
    return (px * bpp).toLong()
}
