// How a photo is drawn with its edits, the same for the editor's view, the export and a photo placed in a video: the
// picture read upright at the size wanted, its colour and light through its look's colour table (effects/Lut.kt), each
// mask's own table blended in where the mask is, then clarity, texture and sharpening on the brightness, then the crop
// and turn, and last the vignette and grain on the result (so they follow the crop). On the CPU, split across the
// cores row by row: the same pixels whatever the phone's GPU.
// ponytail: CPU, up to 4096 px on the long side for an export (about 50 MB of pixels at 12 MP); tiles would lift that.
package com.jlees.miedits.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.BlurMaskFilter
import android.net.Uri
import android.util.LruCache
import com.jlees.miedits.data.writeAtomically
import com.jlees.miedits.effects.BorderFill
import com.jlees.miedits.effects.DETAIL_REACH
import com.jlees.miedits.effects.Crop
import com.jlees.miedits.effects.framedSize
import com.jlees.miedits.effects.Look
import com.jlees.miedits.effects.Looks
import com.jlees.miedits.effects.Lut
import com.jlees.miedits.effects.withPresetDetail
import com.jlees.miedits.effects.Mask
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.effects.maskStrength
import com.jlees.miedits.projects.Clip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Blur at its most: this share of the picture's shorter side. */
const val BLUR_MAX = 0.08f

/** The largest a photo is exported at, on its longer side. */
const val PHOTO_MAX_EDGE = 4096

object PhotoRender {
    private val sources = object : LruCache<String, Bitmap>(64 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    /** The app out of sight: decoded photos let go (read again when wanted). */
    fun trimMemory() { sources.evictAll(); masks.evictAll() }
    /**
     * Select Subject's found masks, by file: each is written once under a name of its own and never changed, so one
     * read is enough (read at every draw, a slider's every draft too, the speed audit 2026-12-21).
     */
    private val masks = object : LruCache<String, Bitmap>(16 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    /** [path]'s found mask, from memory once read. */
    internal fun foundMask(path: String): Bitmap? = masks.get(path) ?: BitmapFactory.decodeFile(path)?.also { masks.put(path, it) }
    private val luts = object : LruCache<Triple<Look, Int, Int>, Lut>(24) {}

    /**
     * [uri]'s picture upright, at most [maxEdge] on its longer side. Null when it isn't a picture we can read. [cache]:
     * kept for the editor to draw again; off for a one-off (an export's full size, a converted file whose path is used
     * again for the next file, which would otherwise come back as this one's picture).
     */
    fun decode(ctx: Context, uri: String, maxEdge: Int, cache: Boolean = true): Bitmap? {
        val key = "$uri/$maxEdge"
        if (!cache) return decodeNow(ctx, uri, maxEdge)
        sources.get(key)?.let { return it }
        // one decode per photo and size at a time: the editor's view and its Looks tiles ask at once, and each decoded it
        // (the lock goes once done: a thread already waiting on it finds the picture in sources)
        return synchronized(decoding.getOrPut(key) { Any() }) { sources.get(key) ?: decodeNow(ctx, uri, maxEdge)?.also { sources.put(key, it) } }
            .also { decoding.remove(key) }
    }
    private val decoding = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** [uris]' pictures held in memory (Traces: a project deleted for good, a photo deleted from the phone). */
    fun forget(uris: Set<String>) {
        sources.snapshot().keys.filter { k -> uris.any { k.startsWith("$it/") } }.forEach { sources.remove(it) }
        uris.mapNotNull { Uri.parse(it).path }.forEach { masks.remove(it) }
    }

    private fun decodeNow(ctx: Context, uri: String, maxEdge: Int): Bitmap? {
        val u = Uri.parse(uri)
        val b = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                val src = android.graphics.ImageDecoder.createSource(ctx.contentResolver, u)
                android.graphics.ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                    val s = maxEdge.toFloat() / max(info.size.width, info.size.height)
                    if (s < 1f) dec.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
                    dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE // pixels we can read back
                    dec.isMutableRequired = false
                }
            } else decodeOld(ctx, u, maxEdge)
        }.getOrNull()?.let { if (it.config != Bitmap.Config.ARGB_8888) it.copy(Bitmap.Config.ARGB_8888, false) else it }
        return b
    }

    /** Before Android 9: BitmapFactory, sampled down, then turned upright from the file's EXIF orientation. */
    private fun decodeOld(ctx: Context, u: Uri, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val raw = ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val orientation = runCatching { ctx.contentResolver.openInputStream(u)?.use { androidx.exifinterface.media.ExifInterface(it).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1) } }.getOrNull() ?: 1
        val m = Matrix()
        when (orientation) {
            3 -> m.postRotate(180f); 6 -> m.postRotate(90f); 8 -> m.postRotate(270f)
            2 -> m.postScale(-1f, 1f); 4 -> m.postScale(1f, -1f)
            5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }; 7 -> { m.postRotate(270f); m.postScale(-1f, 1f) } // turned and mirrored
        }
        val s = maxEdge.toFloat() / max(raw.width, raw.height)
        if (s < 1f) m.postScale(s, s)
        return if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
    }

    /** A photo's size as it's shown (upright), without reading its pixels; null when it isn't a picture. */
    fun size(ctx: Context, uri: String): Pair<Int, Int>? = runCatching {
        val u = Uri.parse(uri)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) return null
        val orientation = runCatching { ctx.contentResolver.openInputStream(u)?.use { androidx.exifinterface.media.ExifInterface(it).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1) } }.getOrNull() ?: 1
        if (orientation in 5..8) o.outHeight to o.outWidth else o.outWidth to o.outHeight
    }.getOrNull()

    /** [look]'s colour table, [size] steps a side (cached): a draft's is small, quick to build while a slider moves. */
    private fun lutOf(look: Look, size: Int = Lut.SIZE): Lut = Triple(look, size, Looks.version).let { k -> synchronized(luts) { luts.get(k) } ?: Lut.of(look, Looks, size).also { synchronized(luts) { luts.put(k, it) } } }

    /**
     * [clip]'s photo drawn with its edits from [src] (its picture upright). [skipLook]: only the crop (the view's
     * "before"). [draft]: a quick look while something changes (smaller colour tables, a few hundredths off at most).
     */
    suspend fun render(src: Bitmap, clip: Clip, skipLook: Boolean = false, draft: Boolean = false): Bitmap = withContext(Dispatchers.Default) {
        val look = clip.look.withPresetDetail(Looks)
        var out = looked(src, clip, look, skipLook, draft, Area.WHOLE)
        if (!clip.crop.unframed().isNone) out = cropped(out, clip.crop)
        // moved in its own frame (zoomed, moved, turned: two fingers in Crop's Border, before that gesture went on 2026-12-20; kept for those), the border's fill round it
        if (!clip.place.isNone) out = placed(out, clip.place, clip.crop)
        if (!skipLook && (look.vignette != 0f || look.grain != 0f)) {
            val ow = out.width; val oh = out.height
            val op = IntArray(ow * oh).also { out.getPixels(it, 0, ow, 0, 0, ow, oh) }
            rows(oh) { y0, y1 -> finishRows(op, ow, oh, y0, y1, look) }
            out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888).apply { setPixels(op, 0, ow, 0, 0, ow, oh) }
        }
        // the border last, so the vignette and grain stay on the photo
        if (clip.crop.framed) out = framed(out, clip.crop)
        out
    }

    /**
     * Where a picture handed to the look's steps sits in the whole photo (fractions of it, upright and uncropped): masks,
     * brushed areas, and radii that are a share of the photo's size (clarity, blur) are worked out against the whole.
     */
    internal data class Area(val l: Float, val t: Float, val w: Float, val h: Float) {
        companion object { val WHOLE = Area(0f, 0f, 1f, 1f) }
    }

    /**
     * [src] (the part [area] of the photo) with [look] and [clip]'s spot edits: colour, masks, detail and blur, before
     * any crop. (Its preset's clarity, vignette and grain are in [look]: the colour table carries only its colour.)
     */
    private suspend fun looked(src: Bitmap, clip: Clip, look: Look, skipLook: Boolean, draft: Boolean, area: Area): Bitmap {
        if (skipLook) return src
        val lutSize = if (draft) 17 else Lut.SIZE
        val w = src.width; val h = src.height
        // the whole photo's shorter side, in this picture's pixels
        val short = min(w / area.w, h / area.h)
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        // the colour table only when the look changes colour at all (its spatial parts are done below)
        val lut = if (look.changesColour) lutOf(look.colourPart(), lutSize) else null
        val masks = clip.masks.filter { it.on && !it.look.isNone }
        val maskLuts = masks.map { lutOf(it.look.colourOnly(), lutSize) }
        val brushes = masks.map { m -> if (m.kind.painted) brushAlpha(m, w, h, area) else null }
        if (lut != null || masks.isNotEmpty()) rows(h) { y0, y1 -> colourRows(px, w, h, y0, y1, lut, masks, maskLuts, brushes, area) }
        if (look.clarity != 0f || look.texture != 0f || look.sharpen != 0f) detail(px, w, h, look, short)
        // each spot edit's own clarity, texture, sharpening and blur: done to a copy, blended in by the mask
        masks.forEachIndexed { k, m -> if (m.look.spotDetail) spotDetail(px, w, h, m, brushes[k], area, short) }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
        // the blur, on the photo before it's cut (so the crop's edge stays sharp against the border)
        return if (look.blur > 0f) blurred(out, look.blur * BLUR_MAX * short) else out
    }

    /**
     * Only the part [view] (fractions of the finished picture) of [clip]'s photo, drawn from [src] (its picture upright),
     * [px] px on its longer side at most (never past what [src] has): what a zoomed-in view shows, sharp, in a fraction of
     * the time the whole photo takes. As [render] draws it, cut to [view]; null with a border (that's drawn whole).
     */
    suspend fun renderPart(src: Bitmap, clip: Clip, view: android.graphics.RectF, px: Int, skipLook: Boolean = false, draft: Boolean = false): Bitmap? = withContext(Dispatchers.Default) {
        val crop = clip.crop
        if (crop.framed || !clip.place.isNone) return@withContext null // (drawn whole)
        val sw = src.width; val sh = src.height
        val (cw, ch) = cropSize(sw, sh, crop)
        val m = cropMatrix(sw, sh, crop)
        // the part in the finished picture, in [src]'s pixels, and how much smaller it's drawn
        val v = android.graphics.RectF(view.left * cw, view.top * ch, view.right * cw, view.bottom * ch)
        if (v.width() < 1f || v.height() < 1f) return@withContext null
        val s = min(1f, px / max(v.width(), v.height()))
        // the photo under it (and round it, as far as clarity and blur reach)
        val inv = Matrix().also { if (!m.invert(it)) return@withContext null }
        val under = android.graphics.RectF(v).also { inv.mapRect(it) }
        val look = clip.look.withPresetDetail(Looks)
        val reach = if (skipLook) 2f else 2f + min(sw, sh) * (0.025f + look.blur * BLUR_MAX * 2f + clip.masks.maxOfOrNull { it.look.blur * BLUR_MAX * 2f }.let { it ?: 0f })
        val bx0 = (under.left - reach).toInt().coerceIn(0, sw - 1); val by0 = (under.top - reach).toInt().coerceIn(0, sh - 1)
        val bx1 = kotlin.math.ceil(under.right + reach).toInt().coerceIn(bx0 + 1, sw); val by1 = kotlin.math.ceil(under.bottom + reach).toInt().coerceIn(by0 + 1, sh)
        var part = Bitmap.createBitmap(src, bx0, by0, bx1 - bx0, by1 - by0)
        if (s < 1f) part = Bitmap.createScaledBitmap(part, max(1, ((bx1 - bx0) * s).toInt()), max(1, ((by1 - by0) * s).toInt()), true)
        val area = Area(bx0.toFloat() / sw, by0.toFloat() / sh, (bx1 - bx0).toFloat() / sw, (by1 - by0).toFloat() / sh)
        val done = looked(part, clip, look, skipLook, draft, area)
        // cut and turned as the crop does, just the part shown
        val ow = max(1, kotlin.math.ceil(v.width() * s).toInt()); val oh = max(1, kotlin.math.ceil(v.height() * s).toInt())
        var out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        val place = Matrix().apply {
            setScale((bx1 - bx0).toFloat() / done.width, (by1 - by0).toFloat() / done.height)
            postTranslate(bx0.toFloat(), by0.toFloat()); postConcat(m)
            postTranslate(-v.left, -v.top); postScale(s, s)
        }
        Canvas(out).drawBitmap(done, place, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        if (!skipLook && (look.vignette != 0f || look.grain != 0f)) {
            val op = IntArray(ow * oh).also { out.getPixels(it, 0, ow, 0, 0, ow, oh) }
            rows(oh) { y0, y1 -> finishRows(op, ow, oh, y0, y1, look, v.left * s, v.top * s, cw * s, ch * s) }
            out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888).apply { setPixels(op, 0, ow, 0, 0, ow, oh) }
        }
        out
    }

    /**
     * [src] where [pl] puts it within a picture its own size (zoomed, moved, turned), the room it leaves filled as [c]'s
     * border is: its colour, or the photo itself blurred (Mirror too: a turned photo has no straight edge to mirror).
     */
    fun placed(src: Bitmap, pl: com.jlees.miedits.projects.Placement, c: Crop, fill: Boolean = true): Bitmap {
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        // ([fill] false: see-through round it, Fill Border's room)
        if (fill && c.fill == BorderFill.COLOR) canvas.drawColor(c.fillColor.toInt())
        else if (fill) { canvas.drawBitmap(blurred(src, 0.06f * min(w, h)), 0f, 0f, paint); canvas.drawColor(0x26000000) }
        canvas.translate(w / 2f + pl.x * w, h / 2f + pl.y * h); canvas.rotate(pl.rotation); canvas.scale(pl.scale, pl.scale)
        canvas.drawBitmap(src, -w / 2f, -h / 2f, paint)
        return out
    }

    /** [src] in [c]'s border and canvas, the room round it filled (a colour, itself blurred, or itself mirrored outward; [fill] false: see-through, Fill Border's room). */
    fun framed(src: Bitmap, c: Crop, fill: Boolean = true): Bitmap {
        val (fw, fh, x, y) = framedSize(src.width, src.height, c).let { listOf(it[0], it[1], it[2], it[3]) }
        val out = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        if (fill) when (c.fill) {
            BorderFill.COLOR -> canvas.drawColor(c.fillColor.toInt())
            BorderFill.BLUR -> {
                // the photo filling it all, properly blurred (a smooth gaussian-like blur, not a stretched thumbnail),
                // a little darker so the photo stands out from it
                val s = max(fw.toFloat() / src.width, fh.toFloat() / src.height)
                val dw = src.width * s; val dh = src.height * s
                val soft = blurred(src, 0.06f * min(src.width, src.height))
                canvas.drawBitmap(soft, null, android.graphics.RectF((fw - dw) / 2, (fh - dh) / 2, (fw + dw) / 2, (fh + dh) / 2), paint)
                canvas.drawColor(0x26000000)
            }
            BorderFill.MIRROR -> {
                // the photo reflected at each edge (and corner), as far as the room goes
                for (i in -1..1) for (j in -1..1) {
                    if (i == 0 && j == 0) continue
                    val m = Matrix().apply {
                        postScale(if (i != 0) -1f else 1f, if (j != 0) -1f else 1f, src.width / 2f, src.height / 2f)
                        postTranslate(x + i * src.width.toFloat(), y + j * src.height.toFloat())
                    }
                    canvas.drawBitmap(src, m, paint)
                }
            }
        }
        canvas.drawBitmap(src, x.toFloat(), y.toFloat(), paint)
        return out
    }

    /** Runs [block] over [h] rows in as many pieces as there are cores. */
    private suspend fun rows(h: Int, block: (Int, Int) -> Unit) = coroutineScope {
        val n = com.jlees.miedits.logic.Performance.cores.coerceIn(1, 8) // (High Performance off: two)
        val step = (h + n - 1) / n
        (0 until n).map { i -> async(Dispatchers.Default) { val a = i * step; val b = min(h, a + step); if (a < b) block(a, b) } }.awaitAll()
    }

    private fun colourRows(px: IntArray, w: Int, h: Int, y0: Int, y1: Int, lut: Lut?, masks: List<Mask>, maskLuts: List<Lut>, brushes: List<ByteArray?>, area: Area) {
        val c = FloatArray(3); val m = FloatArray(3)
        for (y in y0 until y1) for (x in 0 until w) {
            val i = y * w + x; val p = px[i]
            c[0] = ((p shr 16) and 255) / 255f; c[1] = ((p shr 8) and 255) / 255f; c[2] = (p and 255) / 255f
            lut?.apply(c)
            for (k in masks.indices) {
                val mk = masks[k]
                val wt = maskStrength(mk, brushes[k], i, area.l + (x + 0.5f) / w * area.w, area.t + (y + 0.5f) / h * area.h)
                if (wt <= 0f) continue
                m[0] = c[0]; m[1] = c[1]; m[2] = c[2]
                maskLuts[k].apply(m)
                for (j in 0..2) c[j] += (m[j] - c[j]) * wt
            }
            px[i] = (p and -0x1000000) or (q(c[0]) shl 16) or (q(c[1]) shl 8) or q(c[2])
        }
    }

    /**
     * [m]'s clarity, texture, sharpening and blur on [px], only where [m] is (by its strength there): each worked out on
     * a copy of the whole picture, then blended in. [brush]: a painted mask's strength (brushAlpha), else its shape's.
     */
    private suspend fun spotDetail(px: IntArray, w: Int, h: Int, m: Mask, brush: ByteArray?, area: Area, short: Float) {
        // how much of the spot edit each pixel gets
        val wts = FloatArray(w * h)
        rows(h) { y0, y1 ->
            for (y in y0 until y1) for (x in 0 until w) {
                val i = y * w + x
                wts[i] = maskStrength(m, brush, i, area.l + (x + 0.5f) / w * area.w, area.t + (y + 0.5f) / h * area.h)
            }
        }
        var done = px.copyOf()
        if (m.look.clarity != 0f || m.look.texture != 0f || m.look.sharpen != 0f) detail(done, w, h, m.look, short)
        if (m.look.blur > 0f) done = maskedBlur(done, wts, w, h, m.look.blur * BLUR_MAX * short)
        rows(h) { y0, y1 ->
            for (y in y0 until y1) for (x in 0 until w) {
                val i = y * w + x
                val wt = wts[i]
                if (wt <= 0f) continue
                val a = px[i]; val c = done[i]
                fun ch(s: Int) = (((a shr s) and 255) + (((c shr s) and 255) - ((a shr s) and 255)) * wt).toInt().coerceIn(0, 255)
                px[i] = (a and -0x1000000) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
        }
    }

    /**
     * [px] blurred by about [radius] px from only the pixels the spot edit covers ([wts]): a background blurred behind a
     * found subject takes none of the subject's colour, so no glow round its edge. Done on a smaller copy (as [blurred]):
     * the picture weighted by the mask, shrunk (Android's scaling averages by alpha), blurred, divided back out, enlarged.
     */
    private fun maskedBlur(px: IntArray, wts: FloatArray, w: Int, h: Int, radius: Float): IntArray {
        if (radius < 0.5f) return px
        val weighted = IntArray(w * h) { i -> ((wts[i].coerceIn(0f, 1f) * 255f).toInt() shl 24) or (px[i] and 0xFFFFFF) }
        val k = max(1f, radius / 6f)
        val sw = max(1, (w / k).toInt()); val sh = max(1, (h / k).toInt())
        val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(weighted, w, h, Bitmap.Config.ARGB_8888), sw, sh, true)
        val sp = IntArray(sw * sh).also { small.getPixels(it, 0, sw, 0, 0, sw, sh) }
        // premultiplied floats: colour × weight, and the weight, each blurred the same way
        val ch = Array(4) { c -> FloatArray(sw * sh) { i -> val a = ((sp[i] ushr 24) and 255) / 255f; if (c == 3) a else ((sp[i] shr (16 - c * 8)) and 255) / 255f * a } }
        val r = max(1, (radius / k / 1.7f).toInt())
        val tmp = FloatArray(sw * sh)
        for (c in 0..3) repeat(3) { boxPass(ch[c], tmp, sw, sh, r, true); boxPass(tmp, ch[c], sw, sh, r, false) }
        val out = IntArray(sw * sh) { i ->
            val a = ch[3][i]
            if (a < 1e-3f) sp[i] or -0x1000000 else {
                fun q(v: Float) = (v / a * 255f).toInt().coerceIn(0, 255)
                -0x1000000 or (q(ch[0][i]) shl 16) or (q(ch[1][i]) shl 8) or q(ch[2][i])
            }
        }
        val big = Bitmap.createScaledBitmap(Bitmap.createBitmap(out, sw, sh, Bitmap.Config.ARGB_8888), w, h, true)
        return IntArray(w * h).also { big.getPixels(it, 0, w, 0, 0, w, h) }
    }

    /** One running-sum box blur of [r] px along rows ([across]) or columns, [src] into [dst]. */
    private fun boxPass(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int, across: Boolean) {
        val (n, lines) = if (across) w to h else h to w
        for (l in 0 until lines) {
            fun at(j: Int) = if (across) src[l * w + j.coerceIn(0, n - 1)] else src[j.coerceIn(0, n - 1) * w + l]
            var sum = 0f
            for (j in -r..r) sum += at(j)
            for (j in 0 until n) {
                if (across) dst[l * w + j] = sum / (2 * r + 1) else dst[j * w + l] = sum / (2 * r + 1)
                sum += at(j + r + 1) - at(j - r)
            }
        }
    }

    /** A brush mask's strokes painted at [w]×[h] (soft edges as a blur), as one byte of strength per pixel. */
    internal fun brushAlpha(m: Mask, w: Int, h: Int, area: Area = Area.WHOLE): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bmp)
        // (the whole photo's size in this picture's pixels, moved so only [area] of it lands on the picture)
        val fw = w / area.w; val fh = h / area.h
        canvas.translate(-area.l * fw, -area.t * fh)
        // a found subject first (its picture stretched over the photo, smoothly), the brush's touch-ups over it
        m.image?.let { u -> Uri.parse(u).path }?.let { foundMask(it) }?.let { found ->
            canvas.drawBitmap(found, null, android.graphics.RectF(0f, 0f, fw, fh), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val short = min(fw, fh)
        for (s in m.strokes) {
            if (s.x.isEmpty()) continue
            val width = (s.size * short).coerceAtLeast(1f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = width
                color = android.graphics.Color.BLACK
                if (s.soft > 0f) maskFilter = BlurMaskFilter((width * 0.5f * s.soft).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
                if (s.erase) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            }
            canvas.drawPath(s.path(fw, fh), paint)
        }
        return ByteArray(w * h).also { bmp.copyPixelsToBuffer(java.nio.ByteBuffer.wrap(it)); bmp.recycle() }
    }

    /**
     * Clarity (big-radius local contrast, mostly in the midtones), texture (small radius) and sharpening (the finest), on
     * the brightness: each pixel's difference from a blurred copy of the picture, scaled and added back.
     */
    private suspend fun detail(px: IntArray, w: Int, h: Int, look: Look, short: Float = min(w, h).toFloat()) {
        val lum = FloatArray(w * h) { i -> val p = px[i]; (0.2126f * ((p shr 16) and 255) + 0.7152f * ((p shr 8) and 255) + 0.0722f * (p and 255)) / 255f }
        // one blurred copy at a time, added in before the next is made, in two shared arrays: a full-size photo holds
        // four arrays at most, not six (three blurs at once ran a 4096 px save out of memory)
        val blur = FloatArray(w * h); val scratch = FloatArray(w * h)
        suspend fun addDetail(r: Int, amount: (l: Float, b: Float) -> Float) {
            boxBlur(lum, w, h, r, blur, scratch)
            rows(h) { y0, y1 ->
                for (i in y0 * w until y1 * w) {
                    val d = amount(lum[i], blur[i])
                    if (d == 0f) continue
                    val p = px[i]; val dv = (d * 255f).toInt()
                    px[i] = (p and -0x1000000) or (clamp(((p shr 16) and 255) + dv) shl 16) or (clamp(((p shr 8) and 255) + dv) shl 8) or clamp((p and 255) + dv)
                }
            }
        }
        fun radius(frac: Float) = (frac * short).toInt().coerceAtLeast(1)
        if (look.clarity != 0f) addDetail(radius(0.02f)) { l, b -> look.clarity * DETAIL_REACH * 0.7f * (l - b) * (1f - abs(l - 0.5f) * 1.6f).coerceAtLeast(0f) }
        if (look.texture != 0f) addDetail(radius(0.005f)) { l, b -> look.texture * DETAIL_REACH * 0.9f * (l - b) }
        if (look.sharpen != 0f) addDetail(1) { l, b -> look.sharpen * DETAIL_REACH * 1.6f * (l - b) }
    }

    /**
     * [src] blurred by about [radius] px (three box blurs: close to a gaussian). A big blur is done on a smaller copy
     * and drawn back up smoothly (it looks the same, and takes a fraction of the time).
     */
    fun blurred(src: Bitmap, radius: Float): Bitmap {
        if (radius < 0.5f) return src
        val k = max(1f, radius / 6f)
        val sw = max(1, (src.width / k).toInt()); val sh = max(1, (src.height / k).toInt())
        val small = if (k > 1f) Bitmap.createScaledBitmap(src, sw, sh, true) else src
        val r = max(1, (radius / k / 1.7f).toInt()) // three passes of a box this size ≈ a gaussian of [radius]
        val px = IntArray(sw * sh).also { small.getPixels(it, 0, sw, 0, 0, sw, sh) }
        val tmp = IntArray(px.size)
        repeat(3) { boxPassRgb(px, tmp, sw, sh, r, horizontal = true); boxPassRgb(tmp, px, sw, sh, r, horizontal = false) }
        val soft = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888)
        return if (k > 1f) Bitmap.createScaledBitmap(soft, src.width, src.height, true) else soft
    }

    /** One box blur pass of radius [r] along rows ([horizontal]) or columns, each channel, edges held. */
    private fun boxPassRgb(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val n = if (horizontal) w else h; val lines = if (horizontal) h else w
        val div = 2 * r + 1
        for (line in 0 until lines) {
            fun at(i: Int): Int { val c = i.coerceIn(0, n - 1); return if (horizontal) line * w + c else c * w + line }
            var a = 0; var rr = 0; var g = 0; var b = 0
            for (i in -r..r) { val p = src[at(i)]; a += p ushr 24; rr += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255 }
            for (i in 0 until n) {
                dst[at(i)] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val add = src[at(i + r + 1)]; val sub = src[at(i - r)]
                a += (add ushr 24) - (sub ushr 24); rr += ((add shr 16) and 255) - ((sub shr 16) and 255)
                g += ((add shr 8) and 255) - ((sub shr 8) and 255); b += (add and 255) - (sub and 255)
            }
        }
    }

    /** [src] box-blurred twice each way into [a], using [b] as scratch (both [src]'s size; nothing is allocated). */
    private fun boxBlur(src: FloatArray, w: Int, h: Int, r: Int, a: FloatArray, b: FloatArray) {
        src.copyInto(a)
        repeat(2) {
            for (y in 0 until h) { var sum = 0f; val row = y * w
                for (x in -r..r) sum += a[row + x.coerceIn(0, w - 1)]
                for (x in 0 until w) { b[row + x] = sum / (2 * r + 1); sum += a[row + min(x + r + 1, w - 1)] - a[row + max(x - r, 0)] } }
            for (x in 0 until w) { var sum = 0f
                for (y in -r..r) sum += b[y.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) { a[y * w + x] = sum / (2 * r + 1); sum += b[min(y + r + 1, h - 1) * w + x] - b[max(y - r, 0) * w + x] } }
        }
    }

    /** The vignette (dark or light at the edges, round to the picture's shape) and film grain, on the cropped result. */
    /** ([ox], [oy]: where this picture starts in the whole finished one, [fw]×[fh]: a part's, zoomed in.) */
    private fun finishRows(px: IntArray, w: Int, h: Int, y0: Int, y1: Int, look: Look, ox: Float = 0f, oy: Float = 0f, fw: Float = w.toFloat(), fh: Float = h.toFloat()) {
        val grainCell = max(1f, max(fw, fh) / 1600f) // grain the same size on the picture at any resolution
        for (y in y0 until y1) for (x in 0 until w) {
            val i = y * w + x; val p = px[i]
            var r = ((p shr 16) and 255) / 255f; var g = ((p shr 8) and 255) / 255f; var b = (p and 255) / 255f
            if (look.vignette != 0f) {
                val dx = (ox + x + 0.5f) / fw * 2f - 1f; val dy = (oy + y + 0.5f) / fh * 2f - 1f
                val d = sqrt(dx * dx + dy * dy) / 1.4142f
                val t = ((d - 0.35f) / 0.65f).coerceIn(0f, 1f); val k = t * t * (3f - 2f * t) * look.vignette.coerceIn(-1f, 1f) * 0.95f
                if (k < 0f) { r *= 1f + k; g *= 1f + k; b *= 1f + k } else { r += (1f - r) * k; g += (1f - g) * k; b += (1f - b) * k }
            }
            if (look.grain > 0f) {
                val n = noise(((ox + x) / grainCell).toInt(), ((oy + y) / grainCell).toInt()) * look.grain * DETAIL_REACH * 0.16f
                val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val wgt = 1f - abs(l - 0.5f) * 1.2f
                r += n * wgt; g += n * wgt; b += n * wgt
            }
            px[i] = (p and -0x1000000) or (q(r) shl 16) or (q(g) shl 8) or q(b)
        }
    }

    /** A steady random value -1..1 for a grain cell (the same each time the photo is drawn). */
    private fun noise(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xffff) / 32767.5f - 1f
    }

    /** [src] turned, straightened, flipped and cropped as [c] says. */
    fun cropped(src: Bitmap, c: Crop): Bitmap {
        val m = cropMatrix(src.width, src.height, c)
        val (ow, oh) = cropSize(src.width, src.height, c.unframed())
        val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /** The cropped picture's size from a [w]×[h] one, with its border and canvas. */
    fun cropSize(w: Int, h: Int, c: Crop): Pair<Int, Int> {
        val (tw, th) = if (c.quarter % 2 == 1) h to w else w to h
        val f = framedSize(((c.right - c.left) * tw).toInt().coerceAtLeast(1), ((c.bottom - c.top) * th).toInt().coerceAtLeast(1), c)
        return f[0] to f[1]
    }

    /**
     * The matrix taking the picture ([w]×[h], upright) to the crop's: flipped and turned about its middle, its
     * perspective, straightened about its middle (enlarged so no corner shows), all as Crop shows the whole photo, then
     * the kept part ([c]'s edges, shares of that) cut from it. The frame is drawn over that whole photo: straightened about
     * the kept part's own middle and enlarged for its size instead, an export missed the frame by up to a tenth (the audit
     * 2026-12-20; the same as ever when not straightened).
     */
    fun cropMatrix(w: Int, h: Int, c: Crop): Matrix {
        val (tw, th) = if (c.quarter % 2 == 1) h to w else w to h
        val a = Math.toRadians(c.straighten.toDouble())
        val ca = abs(cos(a)).toFloat(); val sa = abs(sin(a)).toFloat()
        val s = max((tw * ca + th * sa) / tw, (tw * sa + th * ca) / th)
        return Matrix().apply {
            postTranslate(-w / 2f, -h / 2f)
            postScale(if (c.flipH) -1f else 1f, if (c.flipV) -1f else 1f)
            postRotate(c.quarter * 90f)
            // its perspective: the four-sided part its corners pick drawn out to the whole turned picture
            if (c.keystone.size == 8) {
                postTranslate(tw / 2f, th / 2f)
                val k = c.keystone
                postConcat(Matrix().apply {
                    setPolyToPoly(floatArrayOf(k[0] * tw, k[1] * th, k[2] * tw, k[3] * th, k[4] * tw, k[5] * th, k[6] * tw, k[7] * th), 0,
                        floatArrayOf(0f, 0f, tw.toFloat(), 0f, tw.toFloat(), th.toFloat(), 0f, th.toFloat()), 0, 4)
                })
                postTranslate(-tw / 2f, -th / 2f)
            }
            postRotate(c.straighten); postScale(s, s)
            postTranslate(tw / 2f - c.left * tw, th / 2f - c.top * th)
        }
    }


    /**
     * A photo on a video's timeline, drawn with its edits into a file the preview and export read (cache/stills/,
     * named for the photo and its edits, so it's drawn once). Its path, or null when the photo can't be read.
     */
    suspend fun baked(ctx: Context, clip: Clip, maxEdge: Int = 2160): File? = withContext(Dispatchers.IO) {
        val key = (clip.picture + clip.look + clip.crop + clip.masks + Looks.saved.filter { s -> clip.look.preset == s.id || clip.masks.any { it.look.preset == s.id } }).hashCode()
        val f = File(File(ctx.cacheDir, "stills").apply { mkdirs() }, "${key.toUInt().toString(16)}-$maxEdge.jpg")
        if (f.exists()) return@withContext f.also { it.setLastModified(System.currentTimeMillis()) } // used: kept by trimStills
        val src = decode(ctx, clip.picture, maxEdge, cache = false) ?: return@withContext null
        // (its framing is the video's to draw, in the frame: Preview's BackdropEffect, the export's placed)
        val out = render(src, clip.copy(place = com.jlees.miedits.projects.Placement()))
        runCatching { f.writeAtomically { out.compress(Bitmap.CompressFormat.JPEG, 95, it) } }.getOrNull() ?: return@withContext null
        f
    }

    /**
     * Keeps `cache/stills` (photos drawn with their edits, for videos) from growing for good: each is made again when
     * it's wanted, so ones unused for a week go, then the oldest until it's under 200 MB.
     */
    fun trimStills(ctx: Context, now: Long = System.currentTimeMillis()) {
        val files = File(ctx.cacheDir, "stills").listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (now - f.lastModified() < 7L * 24 * 3600 * 1000 && total <= (200L shl 20)) break
            total -= f.length(); f.delete()
        }
    }

    private fun q(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    private fun clamp(v: Int) = v.coerceIn(0, 255)
}

/**
 * This picture on white: a JPEG has no see-through parts, and they'd come out black. Saving an AI result, a photo
 * export and the Converter's JPEG alike (each drew its own, the ponytail audit 2026-12-21).
 */
fun Bitmap.onWhite(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { b ->
    Canvas(b).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(this@onWhite, 0f, 0f, null) }
}

/** A brush stroke as a path on a picture [sx]×[sy] (its points are shares of it); a tap, one point, a dot. The brush's and Find Objects' drawing alike. */
internal fun com.jlees.miedits.effects.Stroke.path(sx: Float, sy: Float) = android.graphics.Path().apply {
    moveTo(x[0] * sx, y[0] * sy)
    if (x.size == 1) lineTo(x[0] * sx + 0.1f, y[0] * sy) else for (k in 1 until x.size) lineTo(x[k] * sx, y[k] * sy)
}
