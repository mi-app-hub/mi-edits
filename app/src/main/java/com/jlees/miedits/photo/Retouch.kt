// Erase and Enhance: a new picture made from the photo on the phone and kept in mi. Edits' own folder, which the clip
// then draws in its original's place (Clip.base: the photo itself is never changed, and Undo goes back to it).
// Erase: paint over something and MI-GAN fills it in from what's round it. The model sees 512×512, so it's given the
// painted part with as much again round it, and only what was painted is put back, at the photo's own resolution.
// Enhance: Real-ESRGAN makes each 128 px piece 512 px with clean, crisp edges and less noise; pieces overlap by a few
// pixels so no seams show. It only sharpens what looks crisp to it, so the photo is first read as small as its blur says
// (blurOf: how wide its sharpest edges are; a sharp photo at half its size, a soft one at down to a quarter) and the model
// builds it back up to full size, cleaned; a small photo comes out bigger. A little of the photo itself is mixed back in
// so it never looks painted (at least 15%: alone the model paints a noisy photo into streaks), a little less the softer it was (tested 2026-12-14 on a 3000 px photo blurred 2 px,
// noisy and compressed: read at a third its edges came back crisp, read at half they stayed soft).
// Both run on the graphics chip where this phone's runs them right, and Enhance's pieces are shared by it and every
// core, each taking the next as it's free (Models.kt, Settings › Performance).
package com.jlees.miedits.photo

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.effects.Mask
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.projects.asOriginal
import com.jlees.miedits.editor.deleteWithUndo
import com.jlees.miedits.ui.common.Notices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope

object Retouch {
    /** Erase's model's square, px. */
    const val ERASE_SIZE = 512
    /** Enhance's model takes 128 px pieces and makes them 512. */
    const val TILE = 128
    const val SCALE = 4
    /** How much of each piece's edge is only there for what's round it (each side, px of the input). */
    const val PAD = 8
    /** Enhance's plan: how big the model reads the photo, and how big the result is (their longer sides). */
    data class EnhancePlan(val read: Int, val out: Int)

    /**
     * Enhance's plan for a photo [long] px on its longer side (at most [PHOTO_MAX_EDGE]), as soft as [blur] says (1 sharp,
     * up to 4: how many times smaller it can be read and lose nothing). It's read that many times smaller (never more
     * than 2048: at most ~330 pieces) and comes out up to four times what's read: a small photo bigger (4× up to 1024,
     * 2× up to 2048), a big one its own size; never smaller than it was.
     */
    fun enhancePlan(long: Int, blur: Float = 1f): EnhancePlan {
        val most = when { long <= 1024 -> long * 4; long <= 2048 -> long * 2; else -> long }.coerceAtMost(PHOTO_MAX_EDGE)
        val read = kotlin.math.ceil(long / blur.coerceIn(1f, 4f)).toInt().coerceIn(1, min(long, PHOTO_MAX_EDGE / 2)) // (up: 4× it always reaches the photo's size)
        return EnhancePlan(read, min(most, read * SCALE).coerceAtLeast(min(long, PHOTO_MAX_EDGE)))
    }

    /**
     * How much of the photo itself goes back in: a little when it's made bigger, more when it stays its size; somewhat
     * less the softer it was ([blur], as [enhancePlan]'s: its blur is what Enhance is taking away). Never under 15%: the
     * model alone paints a noisy photo's fine texture into streaks (seen 2026-12-14 at 6%: fur turned to brushstrokes);
     * a little of the real one keeps it a photo, and still leaves most of the grain out.
     */
    fun enhanceKeep(bigger: Boolean, blur: Float = 1f): Float {
        val base = if (bigger) 0.2f else 0.3f
        return (base * (1f - 0.4f * ((blur - 1f) / 2f).coerceIn(0f, 1f))).coerceAtLeast(0.15f)
    }

    /**
     * How wide the strongest edges are in [luma] (an [n]×[n] square, 0..255), px: the median of contrast ÷ steepest
     * slope across each (smoothed a pixel first, so noise and JPEG blocks don't count); null with too few edges to tell.
     * A sharp photo's are about 1.1 px; blurred 2 px, about 3.4. Pure, for its test.
     */
    fun edgeWidth(luma: FloatArray, n: Int): Float? {
        val k = FloatArray(9) { val x = it - 4; kotlin.math.exp(-x * x / 2f) }.let { w -> val t = w.sum(); FloatArray(9) { w[it] / t } }
        val tmp = FloatArray(n * n); val sm = FloatArray(n * n)
        for (y in 0 until n) for (x in 0 until n) { var a = 0f; for (j in -4..4) a += k[j + 4] * luma[y * n + (x + j).coerceIn(0, n - 1)]; tmp[y * n + x] = a }
        for (y in 0 until n) for (x in 0 until n) { var a = 0f; for (j in -4..4) a += k[j + 4] * tmp[(y + j).coerceIn(0, n - 1) * n + x]; sm[y * n + x] = a }
        val gx = FloatArray(n * n); val gy = FloatArray(n * n); val m = FloatArray(n * n)
        for (y in 8 until n - 8) for (x in 8 until n - 8) {
            val i = y * n + x
            gx[i] = (sm[i + 1] - sm[i - 1]) / 2f; gy[i] = (sm[i + n] - sm[i - n]) / 2f; m[i] = kotlin.math.hypot(gx[i], gy[i])
        }
        val thr = max(m.copyOf().apply { sort() }[(n * n * 0.99f).toInt().coerceAtMost(n * n - 1)], 4f)
        fun at(a: FloatArray, y: Float, x: Float): Float {
            val yy = y.coerceIn(0f, n - 1.001f); val xx = x.coerceIn(0f, n - 1.001f); val y0 = yy.toInt(); val x0 = xx.toInt(); val fy = yy - y0; val fx = xx - x0
            return a[y0 * n + x0] * (1 - fy) * (1 - fx) + a[y0 * n + x0 + 1] * (1 - fy) * fx + a[(y0 + 1) * n + x0] * fy * (1 - fx) + a[(y0 + 1) * n + x0 + 1] * fy * fx
        }
        val widths = ArrayList<Float>()
        for (y in 8 until n - 8) for (x in 8 until n - 8) {
            val i = y * n + x; val g = m[i]
            if (g <= thr) continue
            val ny = gy[i] / g; val nx = gx[i] / g
            // the steepest point across the edge, not its side
            if (g < at(m, y + ny, x + nx) || g < at(m, y - ny, x - nx)) continue
            var a = 0f; var b = 0f
            for (d in 5..7) { a += at(sm, y + d * ny, x + d * nx); b += at(sm, y - d * ny, x - d * nx) }
            val contrast = kotlin.math.abs(a - b) / 3f
            if (contrast >= 20f) widths += contrast / g
        }
        return if (widths.size < 20) null else widths.sorted()[widths.size / 2]
    }

    /**
     * How soft [b] is, as [enhancePlan]'s blur (1 sharp, up to 4): its edges' width ([edgeWidth]) in a grid of squares,
     * from the sharpest two (what's in focus: a background left soft on purpose doesn't count).
     */
    fun blurOf(b: Bitmap): Float {
        // (a photo under 32 px across: its own size, or the squares ran off it and Enhance always failed, the audit)
        if (min(b.width, b.height) < 4) return 1f
        val n = min(256, min(b.width, b.height) / 2).coerceAtLeast(32).coerceAtMost(min(b.width, b.height))
        val px = IntArray(n * n); val luma = FloatArray(n * n)
        val per = ArrayList<Float>()
        for (gy in 0 until 4) for (gx in 0 until 4) {
            val x0 = ((b.width - n) * gx / 3).coerceIn(0, b.width - n); val y0 = ((b.height - n) * gy / 3).coerceIn(0, b.height - n)
            b.getPixels(px, 0, n, x0, y0, n, n)
            for (i in px.indices) { val p = px[i]; luma[i] = 0.299f * ((p shr 16) and 255) + 0.587f * ((p shr 8) and 255) + 0.114f * (p and 255) }
            edgeWidth(luma, n)?.let { per += it }
        }
        if (per.isEmpty()) return 1f
        return (per.sorted().take(2).average().toFloat() / 1.1f).coerceIn(1f, 4f)
    }

    /**
     * The part of a [w]×[h] picture Erase gives the model for a painted box ([l], [t])–([r], [b]): the box with as much
     * again round it, at least [ERASE_SIZE] a side where the picture is that big, kept inside the picture. As l, t, r, b.
     */
    fun eraseRegion(l: Int, t: Int, r: Int, b: Int, w: Int, h: Int): IntArray {
        fun span(a: Int, z: Int, n: Int): Pair<Int, Int> {
            val size = min(n, max(min(ERASE_SIZE, n), (z - a) * 2))
            val start = ((a + z) / 2 - size / 2).coerceIn(0, n - size)
            return start to start + size
        }
        val (x0, x1) = span(l, r, w); val (y0, y1) = span(t, b, h)
        return intArrayOf(x0, y0, x1, y1)
    }

    /**
     * Erase's model's input from a [ERASE_SIZE]² picture ([px], ARGB) and how much of each pixel is kept ([keep]: 1 kept,
     * 0 painted over): channels first, the mask less a half, then the colours (-1..1) where they're kept.
     */
    fun eraseInput(px: IntArray, keep: FloatArray): FloatArray {
        val n = ERASE_SIZE * ERASE_SIZE
        val out = FloatArray(4 * n)
        for (i in 0 until n) {
            val k = keep[i]; val p = px[i]
            out[i] = k - 0.5f
            out[n + i] = (((p shr 16) and 255) / 127.5f - 1f) * k
            out[2 * n + i] = (((p shr 8) and 255) / 127.5f - 1f) * k
            out[3 * n + i] = ((p and 255) / 127.5f - 1f) * k
        }
        return out
    }

    /** Erase's answer (channels first, -1..1) as ARGB pixels. */
    fun erasePixels(out: FloatArray): IntArray {
        val n = ERASE_SIZE * ERASE_SIZE
        fun q(v: Float) = ((v + 1f) * 127.5f + 0.5f).toInt().coerceIn(0, 255)
        return IntArray(n) { i -> -0x1000000 or (q(out[i]) shl 16) or (q(out[n + i]) shl 8) or q(out[2 * n + i]) }
    }

    /**
     * Where Enhance's pieces go over a [w]×[h] picture: each piece's top-left in the picture (its input starts [PAD]
     * before it, and only the middle [TILE] - 2×[PAD] is kept), every pixel in exactly one piece's middle.
     */
    fun tiles(w: Int, h: Int): List<Pair<Int, Int>> {
        val step = TILE - 2 * PAD
        return (0 until h step step).flatMap { y -> (0 until w step step).map { x -> x to y } }
    }

    /**
     * What [painted] covers (its strokes, fractions of [clip]'s picture, upright and uncropped, and the thing Find Objects
     * found, its image) erased: the picture with it filled in, saved in mi. Edits' own folder; its uri, or null when
     * nothing was painted or it couldn't run.
     */
    suspend fun erase(ctx: Context, clip: Clip, painted: Mask): String? = withContext(Dispatchers.Default) {
        val model = Models.ERASE
        Models.running.withLock {
            try {
                val src = PhotoRender.decode(ctx, clip.picture, PHOTO_MAX_EDGE, cache = false) ?: return@withLock null
                val w = src.width; val h = src.height
                // what was painted, at the picture's size (a soft brush's edge blends the fill in)
                val alpha = PhotoRender.brushAlpha(painted, w, h)
                val (l, t, r, b) = alphaBox(alpha, w, h)?.toList() ?: return@withLock null
                val (x0, y0, x1, y1) = eraseRegion(l, t, r, b, w, h).toList()
                val rw = x1 - x0; val rh = y1 - y0
                val n = ERASE_SIZE
                val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(src, x0, y0, rw, rh), n, n, true)
                val px = IntArray(n * n).also { small.getPixels(it, 0, n, 0, 0, n, n) }
                // the painted part at the model's size (smoothly, so a thin stroke still shows), anything painted erased
                val regionAlpha = ByteArray(rw * rh).also { a -> for (y in 0 until rh) System.arraycopy(alpha, (y0 + y) * w + x0, a, y * rw, rw) }
                val am = Bitmap.createBitmap(rw, rh, Bitmap.Config.ALPHA_8).apply { copyPixelsFromBuffer(ByteBuffer.wrap(regionAlpha)) }
                val sm = Bitmap.createScaledBitmap(am, n, n, true)
                val smallAlpha = ByteArray(n * n).also { sm.copyPixelsToBuffer(ByteBuffer.wrap(it)) }
                val keep = FloatArray(n * n) { i -> if ((smallAlpha[i].toInt() and 255) > 4) 0f else 1f }
                val inBuf = ByteBuffer.allocateDirect(4 * n * n * 4).order(ByteOrder.nativeOrder()).apply { asFloatBuffer().put(eraseInput(px, keep)) }
                val outBuf = ByteBuffer.allocateDirect(3 * n * n * 4).order(ByteOrder.nativeOrder())
                model.runOnce(ctx, inBuf, outBuf)
                outBuf.rewind()
                val out = FloatArray(3 * n * n).also { outBuf.asFloatBuffer().get(it) }
                ensureActive()
                // the fill at the region's own size, put in only where it was painted (a little more than painted, so a
                // soft edge doesn't leave a ghost of what was there)
                val fill = Bitmap.createScaledBitmap(Bitmap.createBitmap(erasePixels(out), n, n, Bitmap.Config.ARGB_8888), rw, rh, true)
                val fp = IntArray(rw * rh).also { fill.getPixels(it, 0, rw, 0, 0, rw, rh) }
                val rp = IntArray(rw * rh).also { src.getPixels(it, 0, rw, x0, y0, rw, rh) }
                for (i in 0 until rw * rh) {
                    val a = ((regionAlpha[i].toInt() and 255) / 255f * 2f).coerceAtMost(1f)
                    if (a <= 0f) continue
                    val o = rp[i]; val f = fp[i]
                    fun ch(s: Int) = (((o shr s) and 255) + (((f shr s) and 255) - ((o shr s) and 255)) * a).toInt().coerceIn(0, 255)
                    // (its own see-through kept: an isolated subject's background stays clear)
                    rp[i] = (o and -0x1000000) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
                }
                val result = src.copy(Bitmap.Config.ARGB_8888, true).apply { setPixels(rp, 0, rw, x0, y0, rw, rh) }
                save(ctx, result, carried("Erased", clip.picture), keepAlpha = src.hasAlpha())
            } catch (e: OutOfMemoryError) { null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        }
    }

    /**
     * Isolate (AI, the user, 2026-12-20): what [marked] covers (fractions of [clip]'s picture, upright and uncropped: what
     * Find Objects found, or what's painted) kept and everything else made see-through, an edit like Erase's (a PNG in
     * mi. Edits' own folder that `Clip.base` points at, so Undo and Revert to Original bring the photo back); its uri and a
     * crop round what's kept ([keptCrop]), or null when nothing's marked or it couldn't run.
     */
    suspend fun isolate(ctx: Context, clip: Clip, marked: Mask): Pair<String, com.jlees.miedits.effects.Crop>? = withContext(Dispatchers.Default) {
        try {
            val src = PhotoRender.decode(ctx, clip.picture, PHOTO_MAX_EDGE, cache = false) ?: return@withContext null
            val w = src.width; val h = src.height
            val alpha = PhotoRender.brushAlpha(marked, w, h)
            val box = keptCrop(alpha, w, h) ?: return@withContext null
            val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
            // (what was see-through already stays so: isolated twice, the second within the first)
            for (i in px.indices) px[i] = (((px[i] ushr 24) * (alpha[i].toInt() and 255) / 255) shl 24) or (px[i] and 0xFFFFFF)
            ensureActive()
            save(ctx, Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888), carried("Isolated", clip.picture), keepAlpha = true)?.let { it to box }
        } catch (e: OutOfMemoryError) { null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
    }

    /**
     * The part of a [w]×[h] picture [alpha] keeps (over 8 of 255), with 2% of room round it, as a crop: the photo is then
     * the subject (a crop, so the spot edits stay where they were and Crop can widen it); null when nothing is. Pure.
     */
    fun keptCrop(alpha: ByteArray, w: Int, h: Int): com.jlees.miedits.effects.Crop? {
        val (l, t, r, b) = alphaBox(alpha, w, h) ?: return null
        return com.jlees.miedits.effects.Crop(left = (l.toFloat() / w - 0.02f).coerceAtLeast(0f), top = (t.toFloat() / h - 0.02f).coerceAtLeast(0f),
            right = (r.toFloat() / w + 0.02f).coerceAtMost(1f), bottom = (b.toFloat() / h + 0.02f).coerceAtMost(1f))
    }

    /** The box round what's marked in [alpha] ([w]×[h], more than faintly): left, top, right, bottom (the last two past its edge), or null when nothing is. Pure. */
    internal fun alphaBox(alpha: ByteArray, w: Int, h: Int): IntArray? {
        var l = w; var t = h; var r = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) if ((alpha[y * w + x].toInt() and 255) > 8) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
        return if (r < 0) null else intArrayOf(l, t, r + 1, b + 1)
    }

    /**
     * [clip]'s picture enhanced ([enhancePlan]), saved in mi. Edits' own folder; its uri and size, or null when it couldn't
     * run. [onProgress] 0..1 as the pieces are done.
     */
    suspend fun enhance(ctx: Context, clip: Clip, onProgress: (Float) -> Unit): Triple<String, Int, Int>? = withContext(Dispatchers.Default) {
        Models.running.withLock {
            try {
                // the photo at its own size (at most the largest a photo is saved at): how soft it is, and what's mixed back in
                val full = PhotoRender.decode(ctx, clip.picture, PHOTO_MAX_EDGE, cache = false) ?: return@withLock null
                val blur = blurOf(full)
                val plan = enhancePlan(max(full.width, full.height), blur)
                val src = shrink(full, plan.read)
                val w = src.width; val h = src.height
                val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
                if (src.hasAlpha()) flatten(px)
                val q = plan.out.toFloat() / max(w, h) // the result's pixels per pixel read (1..4)
                val ow = (w * q).roundToInt().coerceAtLeast(1); val oh = (h * q).roundToInt().coerceAtLeast(1)
                val keep = enhanceKeep(ow > full.width, blur)
                val own = (if (ow > full.width) Bitmap.createScaledBitmap(full, ow, oh, true) else shrink(full, max(ow, oh)))
                    .let { if (it.width != ow || it.height != oh) Bitmap.createScaledBitmap(it, ow, oh, true) else it }
                val out = IntArray(ow * oh)
                val plan2 = tiles(w, h); val step = TILE - 2 * PAD; val big = TILE * SCALE
                // each of the model's pixels is 4/q of the result's a side: averaged over that many (a box), or read
                // between them (bilinear) when the result is near the model's own size
                val box = max(1, (SCALE / q).roundToInt())
                fun edgeX(t: Int, end: Int, size: Int) = if (t >= end) size else kotlin.math.ceil(t * q - 0.5f).toInt().coerceIn(0, size)
                fun tileInput(n: Int, inF: java.nio.FloatBuffer, tile: FloatArray) {
                    val (tx, ty) = plan2[n]
                    // the piece and what's round it (past the picture's edge, its edge pixels again)
                    for (y in 0 until TILE) for (x in 0 until TILE) {
                        val p = px[(ty - PAD + y).coerceIn(0, h - 1) * w + (tx - PAD + x).coerceIn(0, w - 1)]
                        val o = (y * TILE + x) * 3
                        tile[o] = ((p shr 16) and 255) / 255f; tile[o + 1] = ((p shr 8) and 255) / 255f; tile[o + 2] = (p and 255) / 255f
                    }
                    inF.rewind(); inF.put(tile)
                }
                // the first time on this phone: is its graphics chip right, and quicker than a core? (Models.checkGpu)
                run {
                    val inBuf = ByteBuffer.allocateDirect(TILE * TILE * 3 * 4).order(ByteOrder.nativeOrder())
                    tileInput(0, inBuf.asFloatBuffer(), FloatArray(TILE * TILE * 3))
                    Models.UPSCALE.checkGpu(ctx, inBuf, big * big * 3 * 4, cpuThreads = 1)
                }
                val next = java.util.concurrent.atomic.AtomicInteger()
                val done = java.util.concurrent.atomic.AtomicInteger()
                /** Pieces, the next one free each time, through [open]'s model, until there are none. */
                fun CoroutineScope.worker(open: () -> Loaded?) {
                    val inBuf = ByteBuffer.allocateDirect(TILE * TILE * 3 * 4).order(ByteOrder.nativeOrder())
                    val outBuf = ByteBuffer.allocateDirect(big * big * 3 * 4).order(ByteOrder.nativeOrder())
                    val inF = inBuf.asFloatBuffer(); val outF = outBuf.asFloatBuffer()
                    val tile = FloatArray(TILE * TILE * 3); val got = FloatArray(big * big * 3)
                    var model = open() ?: return
                    try {
                        while (true) {
                            ensureActive()
                            val n = next.getAndIncrement()
                            if (n >= plan2.size) break
                            tileInput(n, inF, tile)
                            try { model.run(inBuf, outBuf) } catch (e: Exception) {
                                // the graphics chip failed partway: this piece and the rest it takes on the processor
                                if (!model.onGpu) throw e
                                Models.UPSCALE.gpuFailed(ctx); model.close(); model = Models.UPSCALE.cpu(ctx, 1); model.run(inBuf, outBuf)
                            }
                            outF.rewind(); outF.get(got)
                            // only its middle kept, each of the result's pixels from the model's under it, the photo mixed back in
                            val (tx, ty) = plan2[n]
                            val x0 = edgeX(tx, Int.MAX_VALUE, ow); val x1 = edgeX(tx + step, w, ow)
                            val y0 = edgeX(ty, Int.MAX_VALUE, oh); val y1 = edgeX(ty + step, h, oh)
                            if (x1 <= x0 || y1 <= y0) { onProgress(done.incrementAndGet().toFloat() / plan2.size); continue }
                            val ownRow = IntArray(x1 - x0)
                            for (oy in y0 until y1) {
                                own.getPixels(ownRow, 0, x1 - x0, x0, oy, x1 - x0, 1)
                                val v = ((oy + 0.5f) / q - (ty - PAD)) * SCALE - 0.5f
                                for (ox in x0 until x1) {
                                    val u = ((ox + 0.5f) / q - (tx - PAD)) * SCALE - 0.5f
                                    var r = 0f; var g = 0f; var b = 0f
                                    if (box == 1) {
                                        val uu = u.coerceIn(0f, big - 1.001f); val vv = v.coerceIn(0f, big - 1.001f)
                                        val ix = uu.toInt(); val iy = vv.toInt(); val fx = uu - ix; val fy = vv - iy
                                        val o00 = (iy * big + ix) * 3; val o01 = o00 + 3; val o10 = o00 + big * 3; val o11 = o10 + 3
                                        val w00 = (1 - fy) * (1 - fx); val w01 = (1 - fy) * fx; val w10 = fy * (1 - fx); val w11 = fy * fx
                                        r = got[o00] * w00 + got[o01] * w01 + got[o10] * w10 + got[o11] * w11
                                        g = got[o00 + 1] * w00 + got[o01 + 1] * w01 + got[o10 + 1] * w10 + got[o11 + 1] * w11
                                        b = got[o00 + 2] * w00 + got[o01 + 2] * w01 + got[o10 + 2] * w10 + got[o11 + 2] * w11
                                    } else {
                                        val sx = (u - (box - 1) / 2f).roundToInt(); val sy = (v - (box - 1) / 2f).roundToInt()
                                        for (dy in 0 until box) for (dx in 0 until box) {
                                            val o = ((sy + dy).coerceIn(0, big - 1) * big + (sx + dx).coerceIn(0, big - 1)) * 3
                                            r += got[o]; g += got[o + 1]; b += got[o + 2]
                                        }
                                        val kk = (box * box).toFloat(); r /= kk; g /= kk; b /= kk
                                    }
                                    val p = ownRow[ox - x0]
                                    fun mix(m: Float, c: Int) = ((m * 255f) * (1f - keep) + c * keep + 0.5f).toInt().coerceIn(0, 255)
                                    out[oy * ow + ox] = -0x1000000 or (mix(r, (p shr 16) and 255) shl 16) or (mix(g, (p shr 8) and 255) shl 8) or mix(b, p and 255)
                                }
                            }
                            onProgress(done.incrementAndGet().toFloat() / plan2.size)
                        }
                    } finally { model.close() }
                }
                kotlinx.coroutines.coroutineScope {
                    // a copy of the model per core (as many as memory takes), and the graphics chip alongside where it's
                    // this phone's better choice: each takes the next piece as it's free, so a slow core holds no one up
                    repeat(workers(ctx)) { launch(Dispatchers.Default) { worker { Models.UPSCALE.cpu(ctx, 1) } } }
                    if (Models.UPSCALE.useGpu(ctx)) launch(Models.gpuThread) { worker { Models.UPSCALE.openGpu(ctx, many = true) } }
                }
                // an isolated photo stays see-through where it was (its own alpha, at the result's size), not a flat
                // grey background (the audit 2026-12-20); a row at a time, no second whole-picture array
                // (only when something really is see-through: a PNG's alpha channel alone saved a screenshot as a PNG four
                // times the size, the audit 2026-12-20)
                val seeThrough = full.hasAlpha() && seeThroughPixels(full)
                if (seeThrough) {
                    val row = IntArray(ow)
                    for (y in 0 until oh) { own.getPixels(row, 0, ow, 0, y, ow, 1); for (x in 0 until ow) out[y * ow + x] = (row[x] and -0x1000000) or (out[y * ow + x] and 0xFFFFFF) }
                }
                val result = Bitmap.createBitmap(out, ow, oh, Bitmap.Config.ARGB_8888)
                save(ctx, result, "Enhanced", keepAlpha = seeThrough, opaque = !seeThrough)?.let { Triple(it, ow, oh) }
            } catch (e: OutOfMemoryError) { null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        }
    }

    /** Whether [uri]'s picture has see-through parts (an isolated photo), read small. Off the main thread. */
    fun seeThrough(ctx: Context, uri: String): Boolean =
        PhotoRender.decode(ctx, uri, 256, cache = false)?.takeIf { it.hasAlpha() }?.let { b -> IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) } }?.let(::anySeeThrough) == true

    /** Whether [b] has any pixel see-through enough to show, read a row at a time. */
    fun seeThroughPixels(b: Bitmap): Boolean {
        val row = IntArray(b.width)
        for (y in 0 until b.height) { b.getPixels(row, 0, b.width, 0, y, b.width, 1); if (anySeeThrough(row)) return true }
        return false
    }

    /** Whether any of [px] (ARGB) is see-through enough to show (alpha under 250 of 255). Pure. */
    fun anySeeThrough(px: IntArray): Boolean = px.any { (it ushr 24) < 250 }

    /** [b] made [long] px on its longer side, halved step by step first (one big step skips pixels and shimmers). */
    private fun shrink(b: Bitmap, long: Int): Bitmap {
        var cur = b
        while (max(cur.width, cur.height) / 2 >= long) cur = Bitmap.createScaledBitmap(cur, max(1, cur.width / 2), max(1, cur.height / 2), true)
        val k = long.toFloat() / max(cur.width, cur.height)
        return if (k >= 1f) cur else Bitmap.createScaledBitmap(cur, max(1, (cur.width * k).roundToInt()), max(1, (cur.height * k).roundToInt()), true)
    }

    /**
     * [clip]'s photo as Crop leaves it (cut, moved in its frame by Clip.place, in its border) with the room round it
     * filled by the model from what's round it: a new picture, its geometry drawn in (so its crop and framing start
     * again), saved in mi. Edits' own folder; its uri and size, or null when there's nothing to fill or it couldn't run.
     * The model sees the whole picture at [ERASE_SIZE] (a border is mostly far from fine detail); what was there already
     * is kept at its own resolution.
     */
    suspend fun fillBorder(ctx: Context, clip: Clip): Triple<String, Int, Int>? = withContext(Dispatchers.Default) {
        val model = Models.ERASE
        Models.running.withLock {
            try {
                // the photo at its own resolution (as every other edit reads it): zoomed in afterwards, it's the original
                val src = PhotoRender.decode(ctx, clip.picture, PHOTO_MAX_EDGE, cache = false) ?: return@withLock null
                // the geometry with nothing round the photo: see-through where the fill goes
                var pic = if (clip.crop.unframed().isNone) src else PhotoRender.cropped(src, clip.crop)
                // a border that would make the whole picture bigger than any photo here is: all of it brought down to that
                if (clip.crop.framed) com.jlees.miedits.effects.framedSize(pic.width, pic.height, clip.crop).let { f ->
                    val k = PHOTO_MAX_EDGE.toFloat() / maxOf(f[0], f[1])
                    if (k < 1f) pic = Bitmap.createScaledBitmap(pic, (pic.width * k).toInt().coerceAtLeast(1), (pic.height * k).toInt().coerceAtLeast(1), true)
                }
                // (drawn as every photo's are, `PhotoRender.placed` and `framed`, with nothing round it)
                if (!clip.place.isNone) pic = PhotoRender.placed(pic, clip.place, clip.crop, fill = false)
                if (clip.crop.framed) pic = PhotoRender.framed(pic, clip.crop, fill = false)
                val w = pic.width; val h = pic.height
                // the room to fill, worked out on a copy FILL_EDGE across (fine enough to see the photo's texture, small
                // enough for a handful of the model's windows), never smaller than one window
                val n = ERASE_SIZE
                var k = minOf(1f, FILL_EDGE.toFloat() / maxOf(w, h))
                if (minOf(w, h) * k < n) k = n.toFloat() / minOf(w, h)
                val cw = Math.round(w * k).coerceAtLeast(n); val ch = Math.round(h * k).coerceAtLeast(n)
                val px = IntArray(cw * ch).also { Bitmap.createScaledBitmap(pic, cw, ch, true).getPixels(it, 0, cw, 0, 0, cw, ch) }
                val known = BooleanArray(cw * ch) { (px[it] ushr 24) >= 250 }
                if (known.all { it }) return@withLock null
                // filled outward a window at a time, the window that knows most first: each one fills what it doesn't
                // know from the photo and from what the windows before it filled, so the room grows out of the photo
                // instead of one squashed guess at the whole picture blown up to its size
                val windows = fillWindows(cw, n).flatMap { x -> fillWindows(ch, n).map { y -> x to y } }
                val wpx = IntArray(n * n); val keep = FloatArray(n * n)
                val outBuf = ByteBuffer.allocateDirect(3 * n * n * 4).order(ByteOrder.nativeOrder())
                val inBuf = ByteBuffer.allocateDirect(4 * n * n * 4).order(ByteOrder.nativeOrder())
                val outF = FloatArray(3 * n * n)
                // on the graphics chip where this phone's found it right and faster for Erase's model (Erase's first run
                // checked), else the processor; a failure there carries on on the processor (it ran on the processor
                // alone, the slowest AI tool, the audit 2026-12-20)
                fun close(l: Loaded?) { if (l == null) return; if (l.onGpu) kotlinx.coroutines.runBlocking(Models.gpuThread) { l.close() } else l.close() }
                // (opened inside the guard: a Cancel while the graphics chip's copy loads left it open for good, the audit)
                var opened: Loaded? = null
                try {
                    if (model.useGpu(ctx)) withContext(Models.gpuThread) { opened = model.openGpu(ctx, many = false) }
                    var loaded: Loaded = opened ?: model.cpu(ctx).also { opened = it }
                    while (true) {
                        ensureActive()
                        val (x0, y0) = nextFillWindow(known, cw, windows, n) ?: break
                        for (y in 0 until n) for (x in 0 until n) { val i = (y0 + y) * cw + x0 + x; wpx[y * n + x] = px[i]; keep[y * n + x] = if (known[i]) 1f else 0f }
                        inBuf.rewind(); inBuf.asFloatBuffer().put(eraseInput(wpx, keep))
                        val l = loaded
                        if (l.onGpu) {
                            // (a Cancel isn't the graphics chip failing: it goes on out)
                            val ran = try { withContext(Models.gpuThread) { l.run(inBuf, outBuf) }; true }
                                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
                            if (!ran) { model.gpuFailed(ctx); close(l); loaded = model.cpu(ctx); opened = loaded; loaded.run(inBuf, outBuf) }
                        } else l.run(inBuf, outBuf)
                        outBuf.rewind(); outBuf.asFloatBuffer().get(outF)
                        val filled = erasePixels(outF)
                        // kept only near what's known (a band at a time: the model fills a narrow gap beside the photo
                        // well, and a wide one far from anything with rocks and smears); all of it when that's nothing
                        val near = nearKnown(keep, n, FILL_BAND)
                        val any = (0 until n * n).any { near[it] && keep[it] == 0f }
                        for (y in 0 until n) for (x in 0 until n) {
                            val j = y * n + x; val i = (y0 + y) * cw + x0 + x
                            if (!known[i] && (!any || near[j])) { px[i] = filled[j]; known[i] = true }
                        }
                    }
                } finally { close(opened) }
                ensureActive()
                // the fill brought up to the picture's size under the photo, which goes over it untouched, at its own resolution
                val fill = Bitmap.createScaledBitmap(Bitmap.createBitmap(px, cw, ch, Bitmap.Config.ARGB_8888), w, h, true)
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                android.graphics.Canvas(out).apply { drawBitmap(fill, 0f, 0f, null); drawBitmap(pic, 0f, 0f, null) }
                save(ctx, out, carried("Filled", clip.picture), opaque = true)?.let { Triple(it, w, h) }
            } catch (e: OutOfMemoryError) { null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        }
    }

    /** How big the copy the AI fill works on is (its longer side): the model's windows see the photo this finely. */
    private const val FILL_EDGE = 1536
    /** How far out from what's known one pass of the fill keeps (pixels of that copy). */
    private const val FILL_BAND = 96

    /**
     * Which of an [n]×[n] window's pixels are within [band] (steps, eight ways) of one that's kept ([keep] 1): kept ones
     * included. Pure, for its test.
     */
    internal fun nearKnown(keep: FloatArray, n: Int, band: Int): BooleanArray {
        val dist = IntArray(n * n) { if (keep[it] > 0f) 0 else Int.MAX_VALUE }
        val queue = ArrayDeque<Int>(); for (i in dist.indices) if (dist[i] == 0) queue.add(i)
        while (queue.isNotEmpty()) {
            val i = queue.removeFirst(); val d = dist[i]; if (d >= band) continue
            val x = i % n; val y = i / n
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx; val ny = y + dy
                if (nx < 0 || ny < 0 || nx >= n || ny >= n) continue
                val j = ny * n + nx; if (dist[j] > d + 1) { dist[j] = d + 1; queue.add(j) }
            }
        }
        return BooleanArray(n * n) { dist[it] <= band }
    }

    /** Where the fill's windows ([n] across) start along a side [len] long: overlapping by a quarter, the last flush with the end. Pure. */
    internal fun fillWindows(len: Int, n: Int): List<Int> {
        if (len <= n) return listOf(0)
        val step = n * 3 / 4
        return ((0 until len - n step step).toList() + (len - n)).distinct()
    }

    /**
     * The next window to fill: of those with anything left to fill, the one that knows most of itself (null when nothing's
     * left). [known] is [w] wide; each window [n] across, at its top-left. Pure.
     */
    internal fun nextFillWindow(known: BooleanArray, w: Int, windows: List<Pair<Int, Int>>, n: Int): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null; var bestKnown = -1
        for ((x0, y0) in windows) {
            var k = 0
            for (y in 0 until n) { val row = (y0 + y) * w + x0; for (x in 0 until n) if (known[row + x]) k++ }
            if (k == n * n) continue
            if (k > bestKnown) { bestKnown = k; best = x0 to y0 }
        }
        return best
    }

    /** About how much memory one copy of a model takes while it works (Enhance's, measured on the emulator: ~170 MB). */
    private const val COPY_BYTES = 180L shl 20

    /**
     * How many copies of a model to run side by side: one per core High Performance lets it use (up to 8), as many as
     * the phone's free memory takes with room to spare (each needs [COPY_BYTES]); at least one.
     */
    fun workers(ctx: Context): Int {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val byMemory = ((mi.availMem - mi.threshold) / 2 / COPY_BYTES).toInt()
        return minOf(com.jlees.miedits.logic.Performance.cores, 8, byMemory).coerceAtLeast(1)
    }

    /** See-through pixels onto white (a JPEG comes out: as the Converter does, never black). */
    private fun flatten(px: IntArray) {
        for (i in px.indices) {
            val p = px[i]; val a = (p ushr 24) and 255
            if (a == 255) continue
            fun ch(s: Int) = (((p shr s) and 255) * a + 255 * (255 - a)) / 255
            px[i] = -0x1000000 or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }

    /**
     * Whether [picture] is Enhance's output (its name says so). Enhance won't run on it again: the model works its own
     * output over and paints it (fur to brushstrokes, seen 2026-12-14). Pure.
     */
    fun isEnhanced(picture: String): Boolean = picture.substringAfterLast('/').startsWith("Enhanced ")

    /**
     * The name for [what]'s picture made from [from]: an enhanced photo's Erase or Fill stays marked enhanced, or Enhance
     * would run over its own output again after it (the user, 2026-12-20: make sure Enhance isn't stupid). Pure.
     */
    fun carried(what: String, from: String): String = if (isEnhanced(from)) "Enhanced $what" else what

    /**
     * [b] kept in mi. Edits' own folder as a JPEG at 95, or with [keepAlpha] a PNG with its see-through parts (an
     * isolated subject's; a project points at it: backed up, let go with the project).
     */
    private fun save(ctx: Context, b: Bitmap, what: String, keepAlpha: Boolean = false,
                     /** Known to have nothing see-through (Enhance's, Fill's): no white copy made under it (a full-size
                      *  bitmap more at the very end of a long job, where a tight phone ran out of memory, the audit). */
                     opaque: Boolean = false): String? {
        val f = File(MediaFiles.ownDir(ctx), "$what ${UUID.randomUUID().toString().take(8)}.${if (keepAlpha) "png" else "jpg"}")
        // (a JPEG has no see-through parts: they go white, as the Converter's, not black)
        val solid = if (!b.hasAlpha() || keepAlpha || opaque) b else b.onWhite()
        // written whole or not at all: an empty "Erased" file (the app stopped mid-write, or the encoder said no) was
        // kept as the photo's picture, and the editor waited on it for good (seen 2026-12-20). Hidden till it's done
        // (the cleaner takes a left-over .part, but never while a model's at work: every save runs inside AiWork.run)
        val part = File(f.parentFile, ".${f.name}.part")
        return runCatching {
            part.outputStream().use { out -> check(solid.compress(if (keepAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, out)); out.flush(); out.fd.sync() }
            check(part.length() > 0 && part.renameTo(f))
            Uri.fromFile(f).toString()
        }.getOrElse { part.delete(); f.delete(); null }
    }
}

/**
 * Runs [then] once [models] (what [tool] needs) are on the phone: at once when they're there, else after asking to
 * download them (from mi. Edits' GitHub) and doing so, with the progress shown. A newer model listed for one that's
 * here is offered the same way ("Not Now" keeps the one you have, and that model isn't offered again); the list is read
 * again, in the background, when it's a day old.
 */
fun EditsViewModel.withModels(ctx: Context, tool: String, models: List<AiModel>, then: () -> Unit) {
    val app = ctx.applicationContext
    viewModelScope.launch {
        // (what's here and what's listed read off the main thread: several files and the list parsed at every tap, the audit)
        class Check(val missing: List<AiModel>, val stale: List<AiModel>, val unlisted: Boolean, val total: Long)
        val k = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val missing = models.filterNot { it.ready(app) }
            // (the list read first when it hasn't been: the ask says how big the download is)
            if (missing.any { it.listed(app) == null }) Models.fetch(app)
            val stale = models.filter { it.updateOffered(app) }
            Check(missing, stale, missing.any { it.listed(app) == null }, (missing + stale).sumOf { it.bytes(app) }.coerceAtLeast(1))
        }
        val missing = k.missing; val stale = k.stale
        if (missing.isEmpty() && stale.isEmpty()) { then(); Models.refreshIfOld(app); return@launch }
        val get = missing + stale
        if (k.unlisted) return@launch Notices.show("Couldn't download $tool. Check your connection and try again", long = true)
        val total = k.total
        val size = android.text.format.Formatter.formatShortFileSize(app, total)
        val fetch = { downloadModels(app, tool, get, update = missing.isEmpty(), then) }
        ask = if (missing.isNotEmpty()) Ask.Alert(
            "Download $tool?",
            "$tool needs ${if (get.size == 1) "a model" else "${get.size} models"} ($size), downloaded once from mi. Edits' GitHub. It runs on your phone: your photos are never sent anywhere.",
            "Download", cancel = "Not Now", onConfirm = fetch,
        ) else Ask.Alert(
            "Update $tool?",
            "A newer model for $tool is ready ($size), from mi. Edits' GitHub. The one you have keeps working if you'd rather not.",
            "Update", cancel = "Not Now", onCancel = { stale.forEach { it.decline(app) }; then() }, onConfirm = fetch,
        )
    }
}

/**
 * Downloads [models] for [tool] (from the list as it is now), the progress shown as one, then [then] once all are there;
 * [update]: they're newer ones for models already here (one that doesn't come leaves the old one working).
 */
fun EditsViewModel.downloadModels(ctx: Context, tool: String, models: List<AiModel>, update: Boolean, then: () -> Unit = {}) {
    val app = ctx.applicationContext
    // already coming (a second tap, or the same model from the editor and Settings): two runs wrote one file at once
    if (models.any { it.id in Models.downloading }) return Notices.show("Already downloading $tool")
    Models.downloading += models.map { it.id }
    viewModelScope.launch { try {
        if (models.any { it.listed(app) == null }) Models.fetch(app)
        val total = models.sumOf { it.bytes(app) }.coerceAtLeast(1)
        var shown = -1; var done = 0L
        val ok = models.all { m ->
            val size = m.bytes(app)
            m.download(app) { f ->
                val pct = ((done + f * size) / total * 100).toInt().coerceIn(0, 100) / 10 * 10
                if (pct != shown) { shown = pct; Notices.show("Downloading $tool… $pct%") }
            }.also { done += size }
        }
        when {
            ok -> { Notices.show(if (update) "$tool is up to date" else "$tool is ready", done = true); then() }
            // an update that didn't come: the model you have still works
            update && models.all { it.ready(app) } -> { Notices.show("Couldn't update $tool: using the one you have"); then() }
            else -> Notices.show("Couldn't download $tool. Check your connection and try again", long = true)
        }
    } finally { Models.downloading -= models.map { it.id }.toSet() } }
}

/**
 * Fill with AI (Crop's Border): the room round the photo (its border, or what moving it in its frame left) filled by the
 * model from the photo, as one undo; the photo's crop and framing are drawn into the new picture. Not with spot edits:
 * their places are the photo's own, and would move.
 */
fun EditsViewModel.fillBorder(ctx: Context, projectId: String, clipId: String) {
    val p = projectNow(projectId) ?: return
    val c = p.clips.firstOrNull { it.id == clipId } ?: return
    if (AiWork.clip != null) return Notices.show("One moment: still working on a photo")
    if (!fillRoom(c)) return Notices.show("Nothing to fill yet: add a border, or pick a shape", long = true)
    // (spot edits that change something would be left where they were as the photo moves: named, to delete first; ones
    // that change nothing, an untouched Background selection, don't count and go: "spot edits" no one had made blocked it,
    // the user, 2026-12-20)
    val blockers = fillBlockers(c.masks)
    if (blockers.isNotEmpty()) return Notices.show("Fill Border would leave your spot edits behind as the photo moves (${blockers.joinToString { it.name }}). Delete them in Spot Edits first", long = true)
    withModels(ctx, "Erase", listOf(Models.ERASE)) {
        // (asked again: a download first can take a while, and something else may have started meanwhile)
        if (AiWork.clip != null) return@withModels Notices.show("One moment: ${AiWork.label.lowercase()} first")
        viewModelScope.launch {
            // a see-through photo (an isolated one): Fill would paint over where it was cut away (the audit 2026-12-20);
            // asked inside the run, so the photo's marked busy first and a second tap waits (two fills ran before)
            var seeThrough = false
            val made = AiWork.run(c.id, "Filling", determinate = false) {
                if (kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Retouch.seeThrough(ctx.applicationContext, c.picture) }) { seeThrough = true; null }
                else Retouch.fillBorder(ctx.applicationContext, c)
            }
            if (seeThrough) return@launch Notices.show("Fill Border needs a photo with nothing see-through. If you isolated it, undo that first", long = true)
            if (made == null) return@launch Notices.show("Couldn't fill that", long = true)
            val (uri, w, h) = made
            val now = projectNow(projectId)?.clips?.firstOrNull { it.id == c.id }
            if (!aiResultApplies(c, now) || now?.crop != c.crop || now.place != c.place) return@launch Notices.show("The photo changed while filling: try again")
            // its geometry's in the picture now: crop and framing start again
            changeProject(projectId) { copy(clips = clips.map { if (it.id == c.id) it.copy(base = uri, width = w, height = h, crop = com.jlees.miedits.effects.Crop(), place = com.jlees.miedits.projects.Placement(), masks = emptyList()) else it }) }
            Notices.show("Filled", done = true)
        }
    }
}

/**
 * Revert to Original (the photo editor's Settings): every edit and AI result gone, the photo at its own file's size, as
 * one undo with Undo in its notice. The photo's own file is never changed or let go while the project uses it
 * (`Clip.uri`, `mediaUris`), so this always works, the editor's history gone or not.
 */
fun EditsViewModel.revertPhoto(ctx: Context, projectId: String) {
    val ed = editor?.takeIf { it.project.id == projectId } ?: return
    val c = ed.project.clips.firstOrNull() ?: return
    if (AiWork.clip != null) return Notices.show("One moment: still working on a photo")
    viewModelScope.launch {
        val size = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PhotoRender.size(ctx.applicationContext, c.uri) }
            ?: (c.width to c.height).takeIf { c.base == null } // (its size is still the file's: nothing replaced it)
            ?: return@launch Notices.show("Couldn't read the original photo", long = true)
        if (ed.closed) return@launch
        ed.deleteWithUndo("Back to the original") { copy(clips = clips.map { if (it.id == c.id) it.asOriginal(size.first, size.second) else it }) }
    }
}

/**
 * Whether there's room round [c]'s photo for Fill Border to fill: a border, or the photo made smaller, turned or moved
 * (zoomed in only, it fills its frame). One rule for the panel and the action (they disagreed, and a photo zoomed in
 * showed the button ready, then "Nothing to fill yet": the structure audit 2026-12-21). Pure.
 */
fun fillRoom(c: com.jlees.miedits.projects.Clip): Boolean =
    c.crop.framed || c.place.scale < 1f || c.place.rotation != 0f || c.place.x != 0f || c.place.y != 0f

/** The spot edits that keep Fill Border from running: any that changes something (hidden or not). Pure. */
fun fillBlockers(masks: List<com.jlees.miedits.effects.Mask>) = masks.filter { !it.look.isNone }

/** [id]'s project as it is now (the open editor's, else saved), or null once it's gone or in Recently Deleted. */
private fun EditsViewModel.projectNow(id: String) = (editor?.project?.takeIf { it.id == id } ?: projects[id])?.takeIf { it.deletedAt == null }

/**
 * Whether an AI result made from [before] still belongs on the photo as it is now ([now]: null once it's gone): only
 * onto the picture it was made from (an Undo or another tool meanwhile wins, and says so). One rule for Erase,
 * Isolate, Enhance and Fill Border (each checked its own way, the structure audit 2026-12-21). Pure.
 */
fun aiResultApplies(before: com.jlees.miedits.projects.Clip, now: com.jlees.miedits.projects.Clip?): Boolean = now?.picture == before.picture

/** Isolate's result on a photo: its see-through picture, cropped round what's kept unless it has a crop of its own (its framing). Pure. */
fun com.jlees.miedits.projects.Clip.withIsolated(uri: String, box: com.jlees.miedits.effects.Crop) = copy(base = uri, crop = if (crop.isNone) box else crop)

/**
 * Erase ([isolate] false) or Isolate on photo [c] of project [projectId] (a photo project, or a photo on a video's
 * timeline), with [mask] what's marked: on the app's scope, as Enhance is, so leaving the editor never drops it (it was
 * the screen's, and went with it). [busy] while it runs; [applied] once its result is on, one undo.
 */
fun EditsViewModel.retouch(ctx: Context, projectId: String, c: com.jlees.miedits.projects.Clip, mask: com.jlees.miedits.effects.Mask, isolate: Boolean,
                           busy: (Boolean) -> Unit, applied: () -> Unit) {
    val app = ctx.applicationContext
    viewModelScope.launch {
        val result: (com.jlees.miedits.projects.Clip.() -> com.jlees.miedits.projects.Clip)? = AiWork.whileBusy(busy) {
            AiWork.run(c.id, if (isolate) "Isolating" else "Erasing", determinate = false) {
                if (isolate) Retouch.isolate(app, c, mask)?.let { (uri, box) -> { withIsolated(uri, box) } }
                else Retouch.erase(app, c, mask)?.let { uri -> { copy(base = uri) } }
            }
        }
        if (result == null) return@launch Notices.show(if (isolate) "Couldn't isolate that" else "Couldn't erase that")
        if (!aiResultApplies(c, projectNow(projectId)?.clips?.firstOrNull { it.id == c.id }))
            return@launch Notices.show("The photo changed while ${if (isolate) "isolating" else "erasing"}: try again")
        changeProject(projectId) { copy(clips = clips.map { if (it.id == c.id && aiResultApplies(c, it)) it.result() else it }) }
        applied()
    }
}

/**
 * Enhance, from a photo project's menu: its photo cleaned up (less noise and blur), and made bigger when it's small; one
 * undo, its progress shown as it goes.
 */
fun EditsViewModel.enhance(ctx: Context, projectId: String) {
    val c = projectNow(projectId)?.clips?.firstOrNull() ?: return
    // one at a time (a second would only wait behind the first)
    if (AiWork.clip != null) return Notices.show("One moment: still working on a photo")
    // enhanced already: again, the model works its own output over and paints it (fur to brushstrokes, seen 2026-12-14)
    if (Retouch.isEnhanced(c.picture)) return Notices.show("This photo is enhanced already. Undo to enhance it again", long = true)
    withModels(ctx, "Enhance", listOf(Models.UPSCALE)) {
        if (AiWork.clip != null) return@withModels Notices.show("One moment: ${AiWork.label.lowercase()} first")
        viewModelScope.launch {
            // (shown over the photo while it works: AiWorkingOverlay)
            val made = AiWork.run(c.id, "Enhancing", determinate = true) { progress -> Retouch.enhance(ctx.applicationContext, c, progress) }
            if (made == null) return@launch Notices.show("Couldn't enhance the photo", long = true)
            val (uri, w, h) = made
            // (only onto the picture it was made from: an Erase or Undo meanwhile wins, and says so)
            if (!aiResultApplies(c, projectNow(projectId)?.clips?.firstOrNull { it.id == c.id })) return@launch Notices.show("The photo changed while enhancing: try again")
            changeProject(projectId) { copy(clips = clips.map { if (it.id == c.id && aiResultApplies(c, it)) it.copy(base = uri, width = w, height = h) else it }) }
            Notices.show(if (max(w, h) > max(c.width, c.height)) "Enhanced, now $w × $h" else "Enhanced", done = true)
        }
    }
}
