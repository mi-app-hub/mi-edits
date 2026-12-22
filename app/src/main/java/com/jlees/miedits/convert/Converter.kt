// Running a conversion on the phone: the picked file copied in, then each step of its route (Formats.route) through a
// file of its own in cache/convert/: ffmpeg for video, sound and the pictures it knows, Android's image decoder for
// photos (HEIC, AVIF and WebP included), Android's PDF writer and renderer, plain text handling, or a ZIP. Nothing is
// sent anywhere. The finished file is saved where exports go (export/SaveExport.kt).
package com.jlees.miedits.convert

import com.jlees.miedits.photo.onWhite
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.jlees.miedits.media.Ffmpeg
import com.jlees.miedits.photo.PhotoRender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

object Converter {
    /** Where conversions work (a folder per run, inside): cleared at launch, as nothing is converting then. */
    fun dir(ctx: Context) = File(ctx.cacheDir, "convert")

    /** Text and data are read whole to convert: past this, a file is turned down rather than run out of memory. */
    const val MAX_TEXT_BYTES = 20L shl 20

    /** What [uri] is (its first bytes, name and type), and its name and size. */
    fun inspect(ctx: Context, uri: Uri): Triple<Format?, String, Long> {
        val name = com.jlees.miedits.media.MediaFiles.nameOf(ctx, uri).let { base ->
            // nameOf drops the extension: find the full name for detecting by it
            runCatching { ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull() ?: base
        }
        val head = runCatching { ctx.contentResolver.openInputStream(uri)?.use { s -> ByteArray(512).let { b -> val n = s.read(b); if (n > 0) b.copyOf(n) else ByteArray(0) } } }.getOrNull() ?: ByteArray(0)
        val size = com.jlees.miedits.media.MediaFiles.sizeOf(ctx, uri.toString()) ?: 0L
        return Triple(detect(name, ctx.contentResolver.getType(uri), head), name, size)
    }

    /**
     * [uri] (a [from]) as a [to] file named [base]; [onStep] says which step of how many is running. The file, or null
     * when a step failed; the caller deletes its folder once it's saved. Cancelling stops the copy, every step and
     * ffmpeg mid-step. Each run works in a folder of its own, removed unless it gives a file: a new run never shares a
     * name (or a cached picture) with the last one.
     */
    suspend fun run(ctx: Context, uri: Uri, from: Format, to: Format, base: String, onStep: (Int, Int, Float) -> Unit): File? = withContext(Dispatchers.IO) {
        val steps = route(from, to) ?: return@withContext null
        val work = File(dir(ctx), java.util.UUID.randomUUID().toString()).apply { mkdirs() }
        var result: File? = null
        try {
            var current = File(work, "in.${from.ext}")
            val copied = runCatching { kotlinx.coroutines.runInterruptible { ctx.contentResolver.openInputStream(uri)!!.use { i -> current.outputStream().use { i.copyTo(it) } } } }
            copied.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it; return@withContext null }
            steps.forEachIndexed { i, s ->
                coroutineContext.ensureActive()
                onStep(i, steps.size, 0f)
                val out = File(work, if (i == steps.lastIndex) "${com.jlees.miedits.export.safeName(base)}.${s.to.ext}" else "step$i.${s.to.ext}")
                val ok = try { step(ctx, s, current, out, base) { f -> onStep(i, steps.size, f) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { false }
                if (!ok || !out.exists() || out.length() == 0L) return@withContext null
                current = out
            }
            result = current
            current
        } finally {
            if (result == null) work.deleteRecursively()
        }
    }

    // (the steps Android does run as blocking work: interruptible, so Cancel stops them too)
    private suspend fun step(ctx: Context, s: Step, input: File, out: File, base: String, progress: (Float) -> Unit): Boolean = when (s.tool) {
        Tool.FFMPEG -> ffmpeg(ctx, s, input, out, progress)
        Tool.IMAGE -> kotlinx.coroutines.runInterruptible { image(ctx, input, out, s.to) }
        Tool.PDF -> kotlinx.coroutines.runInterruptible { pdf(ctx, s, input, out) }
        Tool.TEXT -> kotlinx.coroutines.runInterruptible { if (input.length() > MAX_TEXT_BYTES) false else { out.writeText(TextConvert.run(s.from, s.to, input.readText())); true } }
        Tool.ZIP -> kotlinx.coroutines.runInterruptible { ZipOutputStream(out.outputStream()).use { z -> z.putNextEntry(ZipEntry("${com.jlees.miedits.export.safeName(base)}.${s.from.ext}")); input.inputStream().use { it.copyTo(z) }; z.closeEntry() }; true }
    }

    /** Whether converting [from] to [to] reads the file whole as text (a TXT, CSV, JSON… step), so its size is capped. */
    fun readsText(from: Format, to: Format): Boolean = route(from, to).orEmpty().any { it.tool == Tool.TEXT || (it.tool == Tool.PDF && it.from == Format.TXT) }

    // ---- ffmpeg

    private val CONTAINERS = setOf(Format.MP4, Format.MOV, Format.MKV, Format.THREE_GP, Format.TS)

    private suspend fun ffmpeg(ctx: Context, s: Step, input: File, out: File, progress: (Float) -> Unit): Boolean {
        val total = durationMs(ctx, input)
        // (none of the file's own tags, a phone video's place among them: as exports, a converted file carries none)
        suspend fun go(vararg args: String) = Ffmpeg.run(ctx, listOf("-i", input.path, "-map_metadata", "-1") + args.toList() + out.path, total, onProgress = progress).ok
        val video = s.from.category == Category.VIDEO || s.from == Format.GIF
        return when {
            // a change of box only: the streams copied as they are (no quality lost), re-encoded only if that fails
            s.from in CONTAINERS && s.to in CONTAINERS && go("-map", "0", "-c", "copy") -> true
            s.to.category == Category.VIDEO -> {
                val v = when (s.to) { Format.WEBM -> com.jlees.miedits.export.webmVideo(6_000_000) + listOf("-c:a", "opus", "-strict", "-2", "-b:a", "128k")
                    Format.AVI -> listOf("-c:v", "mpeg4", "-q:v", "3", "-c:a", "libmp3lame", "-q:a", "2")
                    // ffmpeg's own encoder, as Export (a Pixel's hardware one never gave a frame back)
                    else -> listOf("-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-b:v", "12M", "-c:a", "aac", "-b:a", "192k") }
                // MKV's video headers come only with the encoder's first frame: encoded as MP4, then copied into MKV
                if (s.to == Format.MKV) {
                    val mid = File(out.parentFile, "mid.mp4")
                    Ffmpeg.run(ctx, listOf("-i", input.path, "-map_metadata", "-1", "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p") + v + mid.path, total, onProgress = progress).ok &&
                        Ffmpeg.run(ctx, listOf("-i", mid.path, "-map", "0", "-c", "copy", out.path), 0).ok
                } else go(*(listOf("-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p") + v + (if (s.to == Format.MP4 || s.to == Format.MOV) listOf("-movflags", "+faststart") else emptyList()) +
                    (if (s.to == Format.TS) listOf("-f", "mpegts") else emptyList())).toTypedArray())
            }
            s.to == Format.GIF -> go("-filter_complex", "fps=12,scale='min(480,iw)':-2:flags=lanczos,split[a][b];[a]palettegen=stats_mode=single[p];[b][p]paletteuse=new=1", "-loop", "0", "-an")
            s.to.category == Category.AUDIO -> go(*(listOf("-vn") + audioCodec(s.to)).toTypedArray())
            // a frame of a video, a tenth of the way in (past any fade from black)
            video && (s.to == Format.PNG || s.to == Format.JPG) -> Ffmpeg.run(ctx, listOf("-ss", com.jlees.miedits.export.n(total / 10000.0), "-i", input.path, "-frames:v", "1") + (if (s.to == Format.JPG) listOf("-q:v", "2") else emptyList()) + out.path, 0).ok
            // a picture of a sound's waveform
            s.from.category == Category.AUDIO && s.to == Format.PNG -> go("-filter_complex", "showwavespic=s=1600x400:colors=0xE83E8C", "-frames:v", "1")
            else -> go(*(if (s.to == Format.JPG) arrayOf("-q:v", "2") else emptyArray()), "-frames:v", "1")
        }
    }

    // (the formats Export makes too share its table, `audioCodecArgs`; these three are the Converter's own)
    private fun audioCodec(f: Format): List<String> = when (f) {
        Format.AAC -> listOf("-c:a", "aac", "-b:a", "192k", "-f", "adts")
        Format.AIFF -> listOf("-c:a", "pcm_s16be", "-f", "aiff")
        Format.AC3 -> listOf("-c:a", "ac3", "-b:a", "192k")
        else -> com.jlees.miedits.export.audioCodecArgs(f.ext)
    }

    private fun durationMs(ctx: Context, f: File): Long = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try { r.setDataSource(f.path); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L } finally { r.release() }
    }.getOrDefault(0L)

    // ---- Android's pictures

    private fun image(ctx: Context, input: File, out: File, to: Format): Boolean {
        val b = PhotoRender.decode(ctx, Uri.fromFile(input).toString(), 8192, cache = false) ?: return false
        val (format, quality) = when (to) {
            Format.PNG -> Bitmap.CompressFormat.PNG to 100
            Format.WEBP -> (if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP) to 92
            else -> Bitmap.CompressFormat.JPEG to 95
        }
        // a picture with see-through parts goes onto white for JPEG (which has none)
        val flat = if (to == Format.JPG && b.hasAlpha()) b.onWhite() else b
        return out.outputStream().use { flat.compress(format, quality, it) }
    }

    // ---- PDF

    private fun pdf(ctx: Context, s: Step, input: File, out: File): Boolean = when {
        s.to == Format.PDF && s.from == Format.TXT -> input.length() <= MAX_TEXT_BYTES && textPdf(input.readText(), out)
        s.to == Format.PDF -> {
            // the picture fitted onto an A4 page (595 × 842 points, turned to match it), as it would print
            val b = PhotoRender.decode(ctx, Uri.fromFile(input).toString(), 3000, cache = false) ?: return false
            val (pw, ph) = if (b.width > b.height) 842 to 595 else 595 to 842
            val k = minOf(pw.toFloat() / b.width, ph.toFloat() / b.height)
            val dw = b.width * k; val dh = b.height * k
            val doc = PdfDocument()
            try {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, 1).create())
                page.canvas.drawBitmap(b, null, android.graphics.RectF((pw - dw) / 2, (ph - dh) / 2, (pw + dw) / 2, (ph + dh) / 2), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                doc.finishPage(page)
                out.outputStream().use { doc.writeTo(it) }
            } finally { doc.close() }
            true
        }
        else -> ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                fun render(i: Int): Bitmap = r.openPage(i).use { p ->
                    val scale = 2f
                    Bitmap.createBitmap((p.width * scale).toInt(), (p.height * scale).toInt(), Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
                if (s.to == Format.ZIP) {
                    ZipOutputStream(out.outputStream()).use { z ->
                        for (i in 0 until r.pageCount) {
                            if (Thread.interrupted()) throw InterruptedException() // Cancel, between pages
                            z.putNextEntry(ZipEntry("page-${i + 1}.png")); render(i).compress(Bitmap.CompressFormat.PNG, 100, z); z.closeEntry()
                        }
                    }
                    true
                } else r.pageCount > 0 && out.outputStream().use { render(0).compress(if (s.to == Format.JPG) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 95, it) }
            }
        }
    }

    /** Text laid out on A4 pages (595 × 842 points), 48 points of margin, as many pages as it takes. */
    private fun textPdf(text: String, out: File): Boolean {
        val doc = PdfDocument()
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 11f; color = Color.BLACK; typeface = android.graphics.Typeface.MONOSPACE }
        val w = 595; val h = 842; val m = 48
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, w - 2 * m).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        var line = 0; var n = 1
        while (line < layout.lineCount) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n++).create())
            val top = layout.getLineTop(line)
            var last = line
            while (last < layout.lineCount && layout.getLineBottom(last) - top <= h - 2 * m) last++
            page.canvas.save(); page.canvas.translate(m.toFloat(), (m - top).toFloat())
            page.canvas.clipRect(0, top, w - 2 * m, layout.getLineBottom((last - 1).coerceAtLeast(line)))
            layout.draw(page.canvas); page.canvas.restore()
            doc.finishPage(page)
            line = maxOf(last, line + 1)
        }
        if (layout.lineCount == 0) doc.finishPage(doc.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create()))
        out.outputStream().use { doc.writeTo(it) }; doc.close()
        return true
    }
}

