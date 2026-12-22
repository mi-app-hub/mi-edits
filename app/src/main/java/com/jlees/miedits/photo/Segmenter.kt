// Select Subject: tap something in a photo and it's selected, as a spot edit's mask. A small model (MediaPipe's
// MagicTouch, Apache 2.0) run on the phone with LiteRT: the photo at 512×512 with the tap marked as a fourth channel
// in, how much each pixel belongs to what was tapped out. No photo ever leaves the phone. The model doesn't ship in the
// app: it's downloaded once, when Select Subject is first used and you say yes (Models.SELECT).
// It finds things (a person, a pet, a car, a cup), not regions: a tap on the sky or a lawn picks a patch of it.
package com.jlees.miedits.photo

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.effects.Stroke
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

object Segmenter {
    /** The model's square input and output, px. */
    const val SIZE = 512
    /** The tap, marked as a disc this many px across (at 512): what the model learnt from. */
    private const val TAP_RADIUS = 8

    /**
     * The model's input for a photo (its [px], ARGB, already [SIZE]×[SIZE]) tapped at ([x], [y]) (fractions of it): red,
     * green and blue 0..1, then 1 inside the tap's disc and 0 outside, pixel by pixel.
     */
    fun input(px: IntArray, x: Float, y: Float): FloatArray {
        val cx = x * SIZE; val cy = y * SIZE; val r2 = (TAP_RADIUS * TAP_RADIUS).toFloat()
        return input(px, FloatArray(SIZE * SIZE) { i -> val dx = (i % SIZE) - cx; val dy = (i / SIZE) - cy; if (dx * dx + dy * dy <= r2) 1f else 0f })
    }

    /** …or marked with [marks] (0..1 a pixel: a tap's disc, a brushed line), as the fourth channel. */
    fun input(px: IntArray, marks: FloatArray): FloatArray {
        val out = FloatArray(SIZE * SIZE * 4)
        for (i in 0 until SIZE * SIZE) {
            val p = px[i]; val o = i * 4
            out[o] = ((p shr 16) and 255) / 255f; out[o + 1] = ((p shr 8) and 255) / 255f; out[o + 2] = (p and 255) / 255f
            out[o + 3] = marks[i]
        }
        return out
    }

    /** The model's answer (0..1 a pixel) as a mask: black, its alpha how much each pixel belongs to what was tapped. */
    fun maskPixels(out: FloatArray): IntArray = IntArray(out.size) { i -> ((out[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24) }

    /** The model run on [photo] marked with [marks]: how much each of its [SIZE]² pixels belongs to what's marked. */
    /** ([alongside]: one of several run side by side, Find Objects' tries: each on one core of the processor.) */
    private suspend fun run(ctx: Context, photo: Bitmap, alongside: Boolean = false, marks: (IntArray) -> FloatArray): FloatArray {
        val small = Bitmap.createScaledBitmap(photo, SIZE, SIZE, true)
        val px = IntArray(SIZE * SIZE).also { small.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
        val inBuf = ByteBuffer.allocateDirect(SIZE * SIZE * 4 * 4).order(ByteOrder.nativeOrder())
        inBuf.asFloatBuffer().put(marks(px))
        val outBuf = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.nativeOrder())
        if (alongside) Models.SELECT.cpu(ctx, 1).use { it.run(inBuf, outBuf) } else Models.SELECT.runOnce(ctx, inBuf, outBuf)
        outBuf.rewind()
        return FloatArray(SIZE * SIZE).also { outBuf.asFloatBuffer().get(it) }
    }

    /**
     * What's at ([x], [y]) (fractions of [photo], upright and uncropped) as a mask picture, kept in mi. Edits' own folder
     * (a project points at it, so it goes in backups and is cleaned up with the project); its uri, or null when the
     * model couldn't run. One at a time; off the main thread.
     */
    suspend fun select(ctx: Context, photo: Bitmap, x: Float, y: Float): String? = withContext(Dispatchers.Default) {
        Models.running.withLock {
            runCatching {
                val out = run(ctx, photo) { px -> input(px, x, y) }
                // back to the photo's own shape (at most 1024 px), smoothly, and kept as a PNG
                val mask = Bitmap.createBitmap(maskPixels(out), SIZE, SIZE, Bitmap.Config.ARGB_8888)
                val k = 1024f / maxOf(photo.width, photo.height)
                val shaped = Bitmap.createScaledBitmap(mask, (photo.width * k).toInt().coerceAtLeast(1), (photo.height * k).toInt().coerceAtLeast(1), true)
                val f = File(MediaFiles.ownDir(ctx), "Subject ${UUID.randomUUID().toString().take(8)}.png")
                f.outputStream().use { shaped.compress(Bitmap.CompressFormat.PNG, 100, it) }
                Uri.fromFile(f).toString()
            }.getOrNull()
        }
    }

    /** How far past what's brushed (or circled) a found thing may reach, px at [SIZE]: its edge, a stroke a little short. */
    private const val REACH = 16

    /**
     * Where [strokes] (fractions of a picture) reach, at [SIZE]²: each stroke as painted and, closed up, all it goes round
     * (a circle drawn round something takes in what's inside), and [REACH] past that. 255 inside, 0 outside.
     */
    fun reach(strokes: List<Stroke>): ByteArray = drawn(strokes, { it.size * SIZE + 2 * REACH }, fill = true)

    /**
     * The thing [found] (the model's answer) only as far as [reach] goes (null: all of it, as Select Subject gives it), a
     * pixel wider all round (so its edge goes too) when it's to be erased ([grow]; a sticker keeps the model's own soft
     * edge, as a spot edit's selection); null when there's hardly anything of it there (nothing was found: what's
     * painted is all there is).
     */
    fun within(found: FloatArray, reach: ByteArray?, grow: Boolean = true): FloatArray? {
        val n = SIZE
        var inside = 0; var kept = 0
        // only where it's fairly sure (its doubt fades out over 0.3..0.7: no haze over what's round the thing)
        fun sure(v: Float) = ((v - 0.3f) / 0.4f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        fun reaches(i: Int) = reach == null || (reach[i].toInt() and 255) > 0
        val m = FloatArray(n * n) { i -> val r = reaches(i); if (r) inside++; if (r) (if (grow) sure(found[i]) else found[i].coerceIn(0f, 1f)).also { if (it > 0.5f) kept++ } else 0f }
        if (inside == 0 || kept < (if (reach == null) MIN_FOUND.toFloat() else inside * 0.02f)) return null
        if (!grow) return m
        // one pixel wider (the largest of each pixel and its neighbours), twice
        var a = m
        repeat(2) {
            val b = FloatArray(n * n)
            for (y in 0 until n) for (x in 0 until n) {
                var v = 0f
                for (dy in -1..1) for (dx in -1..1) { val yy = y + dy; val xx = x + dx; if (yy in 0 until n && xx in 0 until n) v = maxOf(v, a[yy * n + xx]) }
                b[y * n + x] = if (reaches(y * n + x)) v else 0f
            }
            a = b
        }
        return a
    }

    /** The least of the photo (px at [SIZE]²) a tap or circle has to find to count: under it, nothing was found. */
    private const val MIN_FOUND = 200

    /** A tap rather than a stroke: it hardly moved (under 2% of the photo). */
    fun isTap(s: Stroke): Boolean = s.x.isNotEmpty() && maxOf(s.x.max() - s.x.min(), s.y.max() - s.y.min()) < 0.02f

    /** A stroke that comes back round to where it began (its ends closer than a third of its size): drawn round something. */
    fun isLoop(s: Stroke): Boolean {
        if (s.x.size < 8) return false
        val w = s.x.max() - s.x.min(); val h = s.y.max() - s.y.min(); val size = maxOf(w, h)
        if (size < 0.03f) return false
        val gap = kotlin.math.hypot(s.x.first() - s.x.last(), s.y.first() - s.y.last())
        return gap < size / 3f
    }

    /** [strokes] drawn at [SIZE]² as one byte a pixel: their lines [width] px wide, or (with [fill]) all they go round too. */
    private fun drawn(strokes: List<Stroke>, width: (Stroke) -> Float, fill: Boolean): ByteArray {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ALPHA_8)
        val canvas = android.graphics.Canvas(bmp)
        for (s in strokes) {
            if (s.x.isEmpty()) continue
            val paint = android.graphics.Paint().apply {
                style = if (fill) android.graphics.Paint.Style.FILL_AND_STROKE else android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
                strokeWidth = width(s); color = android.graphics.Color.BLACK
            }
            canvas.drawPath(s.path(SIZE.toFloat(), SIZE.toFloat()), paint)
        }
        return ByteArray(SIZE * SIZE).also { bmp.copyPixelsToBuffer(ByteBuffer.wrap(it)); bmp.recycle() }
    }

    /**
     * Where to tap inside loops ([inside]: the pixels they go round, not under their lines): up to [n] points spread over
     * it, as pixel indices at [SIZE]².
     */
    fun tapsInside(inside: BooleanArray, n: Int = 5): List<Int> {
        val all = (0 until 8).flatMap { gy -> (0 until 8).map { gx -> gx to gy } }
        var l = SIZE; var t = SIZE; var r = -1; var b = -1
        for (i in inside.indices) if (inside[i]) { val x = i % SIZE; val y = i / SIZE; l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y) }
        if (r < 0) return emptyList()
        val points = all.map { (gx, gy) -> (t + (b - t) * (gy + 0.5f) / 8).toInt() * SIZE + (l + (r - l) * (gx + 0.5f) / 8).toInt() }.filter { inside[it] }
        if (points.size <= n) return points
        // the middle one first (most often on the thing), then others spread out
        val mid = points.minBy { val x = it % SIZE - (l + r) / 2; val y = it / SIZE - (t + b) / 2; x * x + y * y }
        return listOf(mid) + (0 until n - 1).map { points[(it * points.size) / (n - 1)] }.filter { it != mid }
    }

    /** How well [found] is what a loop was drawn round: much of what's [inside] it, little under its [line]. */
    fun loopScore(found: FloatArray, inside: BooleanArray, line: ByteArray): Float {
        var a = 0f; var na = 0; var c = 0f; var nc = 0
        for (i in found.indices) {
            if (inside[i]) { a += found[i].coerceIn(0f, 1f); na++ }
            if ((line[i].toInt() and 255) > 0) { c += found[i].coerceIn(0f, 1f); nc++ }
        }
        return (if (na > 0) a / na else 0f) - (if (nc > 0) c / nc else 0f)
    }

    /**
     * Erase's (and Sticker's) Find Objects: what [strokes] tap, loop round or brush over on [photo], as a mask picture in
     * the cache (a draft till it's used: never kept with the project); its uri, or null when nothing's found there. A tap
     * or a loop is Select Subject's (the user, 2026-12-20: Spot Edits' was far better): the tap, or the best of a few
     * taps inside the loop, and the whole thing found, wherever it reaches; brushed over, only what the brush reaches.
     * [grow]: a pixel wider all round, for Erase (its edge goes too); a sticker keeps the model's soft edge. Several
     * strokes: everything each found. One at a time; off the main thread.
     */
    suspend fun find(ctx: Context, photo: Bitmap, strokes: List<Stroke>, grow: Boolean = true,
                     /** What was found before (its mask picture): what's found now is added to it, never in its place. */
                     previous: String? = null): String? = withContext(Dispatchers.Default) {
        Models.running.withLock {
            runCatching {
                val painted = strokes.filter { !it.erase }
                val taps = painted.filter(::isTap)
                val loops = painted.filter { !isTap(it) && isLoop(it) }
                val lines = painted.filter { !isTap(it) && !isLoop(it) }
                val parts = mutableListOf<FloatArray>()
                // tapped: exactly Select Subject (its tap's disc), the whole of it
                for (t in taps) { ensureActive(); within(run(ctx, photo) { px -> input(px, t.x.average().toFloat(), t.y.average().toFloat()) }, null, grow)?.let(parts::add) }
                if (loops.isNotEmpty()) {
                    // drawn round it: tapped at a few places inside (its lines lie on what's round it), and the answer
                    // that fills the inside and stays off the lines kept, the whole of it
                    val band = drawn(loops, { it.size * SIZE }, fill = false)
                    val fillAll = drawn(loops, { 1f }, fill = true)
                    val line = drawn(loops, { 6f }, fill = false)
                    var inside = BooleanArray(SIZE * SIZE) { (fillAll[it].toInt() and 255) > 0 && (band[it].toInt() and 255) == 0 }
                    if (inside.none { it }) inside = BooleanArray(SIZE * SIZE) { (fillAll[it].toInt() and 255) > 0 && (line[it].toInt() and 255) == 0 }
                    // (the taps side by side, as many at once as the phone has cores and memory for: Retouch.workers)
                    val gate = kotlinx.coroutines.sync.Semaphore(Retouch.workers(ctx))
                    kotlinx.coroutines.coroutineScope {
                        tapsInside(inside).map { p -> async(Dispatchers.Default) { gate.withPermit { run(ctx, photo, alongside = true) { px -> input(px, (p % SIZE + 0.5f) / SIZE, (p / SIZE + 0.5f) / SIZE) } } } }.awaitAll()
                    }.maxByOrNull { loopScore(it, inside, line) }?.takeIf { loopScore(it, inside, line) > 0.1f }
                        ?.let { within(it, null, grow) }?.let(parts::add)
                }
                if (lines.isNotEmpty()) {
                    // brushed over it: the lines themselves, marked thin as taps are (a wide brush's band confuses it), and
                    // only what the brush reaches (a stroke along a wire shouldn't take the tower)
                    val marks = drawn(lines, { 6f }, fill = false)
                    val found = run(ctx, photo) { px -> input(px, FloatArray(SIZE * SIZE) { (marks[it].toInt() and 255) / 255f }) }
                    within(found, reach(lines), grow)?.let(parts::add)
                }
                val found = parts.reduceOrNull { a, b -> FloatArray(a.size) { maxOf(a[it], b[it]) } } ?: return@runCatching null
                val before = previous?.let { Uri.parse(it).path }?.let { android.graphics.BitmapFactory.decodeFile(it) }
                    ?.let { b -> IntArray(SIZE * SIZE).also { b.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) } }
                val kept = if (before == null) found else FloatArray(found.size) { maxOf(found[it], (before[it] ushr 24) / 255f) }
                ensureActive()
                // (every step's kept: Undo goes back to the one before; all of them go when Erase closes, forgetFound)
                val dir = File(ctx.cacheDir, "erase").apply { mkdirs() }
                val f = File(dir, "found-${UUID.randomUUID().toString().take(8)}.png")
                f.outputStream().use { Bitmap.createBitmap(maskPixels(kept), SIZE, SIZE, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
                Uri.fromFile(f).toString()
            }.getOrNull()
        }
    }

    /** Erase's drafts gone (Erase closed): nothing of what was looked for stays. */
    fun forgetFound(ctx: Context) { File(ctx.cacheDir, "erase").deleteRecursively() }
}
