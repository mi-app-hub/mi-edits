// A look's colour and light as one colour table (a 3D LUT): every input colour on a 33×33×33 grid run through the
// look's steps once, then looked up (with trilinear blending) for each pixel. The photo renderer applies it on the CPU,
// the video preview hands it to Media3 (SingleColorLut) and the export to ffmpeg (lut3d, from a .cube file), so a look
// is the same colour wherever it's used. Pure: no Android, all of it tested (LutTest).
// The steps follow LightCraft's develop order (white balance and exposure in linear light, then tone, colour, mix,
// grading and curves in display light), with simpler maths.
package com.jlees.miedits.effects

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A colour table: [size]³ entries of r, g, b (0..1), red changing fastest (the .cube order). */
class Lut(val size: Int, val data: FloatArray) {
    init { require(data.size == size * size * size * 3) { "A $size³ table needs ${size * size * size * 3} values" } }

    /** [rgb] (0..1 each) looked up, written back into it. */
    fun apply(rgb: FloatArray) {
        val s1 = size - 1
        val fr = rgb[0].coerceIn(0f, 1f) * s1; val fg = rgb[1].coerceIn(0f, 1f) * s1; val fb = rgb[2].coerceIn(0f, 1f) * s1
        val r0 = min(fr.toInt(), s1 - 1).coerceAtLeast(0); val g0 = min(fg.toInt(), s1 - 1).coerceAtLeast(0); val b0 = min(fb.toInt(), s1 - 1).coerceAtLeast(0)
        val dr = fr - r0; val dg = fg - g0; val db = fb - b0
        for (c in 0..2) {
            fun v(r: Int, g: Int, b: Int) = data[((b * size + g) * size + r) * 3 + c]
            val c00 = v(r0, g0, b0) * (1 - dr) + v(r0 + 1, g0, b0) * dr
            val c10 = v(r0, g0 + 1, b0) * (1 - dr) + v(r0 + 1, g0 + 1, b0) * dr
            val c01 = v(r0, g0, b0 + 1) * (1 - dr) + v(r0 + 1, g0, b0 + 1) * dr
            val c11 = v(r0, g0 + 1, b0 + 1) * (1 - dr) + v(r0 + 1, g0 + 1, b0 + 1) * dr
            rgb[c] = (c00 * (1 - dg) + c10 * dg) * (1 - db) + (c01 * (1 - dg) + c11 * dg) * db
        }
    }

    /** As a .cube file (the format ffmpeg's lut3d and other editors read). */
    fun toCube(title: String = "mi. Edits"): String = buildString {
        append("TITLE \"").append(title.replace("\"", "")).append("\"\nLUT_3D_SIZE ").append(size).append('\n')
        for (i in 0 until size * size * size) {
            append(fmt(data[i * 3])).append(' ').append(fmt(data[i * 3 + 1])).append(' ').append(fmt(data[i * 3 + 2])).append('\n')
        }
    }

    companion object {
        const val SIZE = 33

        /**
         * A phone's HDR video made normal (SDR): its BT.2020 colours, HLG ([pq] false: a Pixel's camera) or PQ (HDR10),
         * as Media3's preview conversion and Android's own thumbnails make it (decoded to light, HLG's small system gamma,
         * into BT.709's colours, clipped, gamma 2.2; PQ's highlights rolled off from 1000 nits into 500). Measured against
         * a Pixel's thumbnail of the same frame (2026-12-16): left as HLG's signal it looked faded; BT.2408's mapping
         * (everyday white made white) came out far brighter than the phone shows it. In: the video's RGB (BT.2020's matrix).
         */
        fun hdrToSdr(pq: Boolean, size: Int = SIZE): Lut {
            val d = FloatArray(size * size * size * 3)
            val toXyz = doubleArrayOf(0.63695805, 0.14461690, 0.16888098, 0.26270021, 0.67799807, 0.05930172, 0.0, 0.02807269, 1.06098506)
            val to709 = doubleArrayOf(3.24096994, -1.53738318, -0.49861076, -0.96924364, 1.87596750, 0.04155506, 0.05563008, -0.20397696, 1.05697151)
            fun mul(m: DoubleArray, v: DoubleArray) = DoubleArray(3) { r -> m[r * 3] * v[0] + m[r * 3 + 1] * v[1] + m[r * 3 + 2] * v[2] }
            fun hlg(e: Double) = if (e <= 0.5) e * e / 3 else (0.28466892 + kotlin.math.exp((e - 0.55991073) / 0.17883277)) / 12
            fun pqNits(e: Double): Double {
                val m1 = 2610.0 / 16384; val m2 = 2523.0 / 4096 * 128; val c1 = 3424.0 / 4096; val c2 = 2413.0 / 4096 * 32; val c3 = 2392.0 / 4096 * 32
                val t = e.coerceIn(0.0, 1.0).pow(1 / m2)
                return (max(t - c1, 0.0) / (c2 - c3 * t)).pow(1 / m1) * 10000
            }
            // PQ's light rolled off from 1000 nits into SDR's 500 (Media3's curve), on its luminance
            fun rolled(y: Double): Double {
                val inMax = 1000.0; val outMax = 500.0
                val n = y.coerceIn(0.0, inMax); val x1 = outMax * 0.75; val y1 = x1; val x2 = x1 + (inMax - x1) / 2; val y2 = y1 + (outMax - y1) * 0.75
                val h12 = x2 - x1; val h23 = inMax - x2; val k1 = (y2 - y1) / h12; val k3 = (outMax - y2) / h23; val k2 = (k1 + k3) / 2
                return when {
                    n < x1 -> n * y1 / x1
                    n < x2 -> { val t = (n - x1) / h12; (y1 * (1 + 2 * t) + h12 * k1 * t) * (1 - t) * (1 - t) + (y2 * (3 - 2 * t) + h12 * k2 * (t - 1)) * t * t }
                    else -> { val t = (n - x2) / h23; (y2 * (1 + 2 * t) + h23 * k2 * t) * (1 - t) * (1 - t) + (outMax * (3 - 2 * t) + h23 * k3 * (t - 1)) * t * t }
                }
            }
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                val e = doubleArrayOf(r / (size - 1.0), g / (size - 1.0), b / (size - 1.0))
                val xyz = if (pq) {
                    val lin = mul(toXyz, DoubleArray(3) { pqNits(e[it]) })
                    val k = if (lin[1] > 0) rolled(lin[1]) / lin[1] / 500 else 0.0
                    DoubleArray(3) { lin[it] * k }
                } else {
                    val lin = mul(toXyz, DoubleArray(3) { hlg(e[it]) })
                    val k = if (lin[1] > 0) lin[1].pow(1.0735674018211279 - 1) else 0.0
                    DoubleArray(3) { lin[it] * k }
                }
                val out = mul(to709, xyz)
                val i = ((b * size + g) * size + r) * 3
                for (c in 0..2) d[i + c] = out[c].coerceIn(0.0, 1.0).pow(1 / 2.2).toFloat()
            }
            return Lut(size, d)
        }

        /** [look]'s colour and light as a table ([presets] gives its ready-made look, if it has one). */
        fun of(look: Look, presets: Presets = Presets.NONE, size: Int = SIZE): Lut {
            val ops = ColourOps(look, presets)
            val d = FloatArray(size * size * size * 3); val px = FloatArray(3)
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                px[0] = r / (size - 1f); px[1] = g / (size - 1f); px[2] = b / (size - 1f)
                ops.apply(px)
                val i = ((b * size + g) * size + r) * 3
                d[i] = px[0]; d[i + 1] = px[1]; d[i + 2] = px[2]
            }
            return Lut(size, d)
        }

        /**
         * A .cube file's table, or null when it isn't one we can use (1D, the wrong count, numbers that aren't). It
         * comes from anywhere: never more values than the largest table holds are kept. DOMAIN_MIN/MAX name the
         * input's range (left as 0..1 here, which nearly every file uses); the outputs are colours, read as they are.
         */
        fun parseCube(text: String): Lut? {
            var size = 0
            val values = ArrayList<Float>()
            for (raw in text.lineSequence()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val parts = line.split(WS)
                when (parts[0].uppercase()) {
                    "LUT_3D_SIZE" -> size = parts.getOrNull(1)?.toIntOrNull() ?: return null
                    "LUT_1D_SIZE" -> return null
                    "TITLE", "DOMAIN_MIN", "DOMAIN_MAX", "LUT_3D_INPUT_RANGE", "LUT_1D_INPUT_RANGE" -> {}
                    else -> {
                        if (parts.size != 3) continue
                        // (a value that isn't a real number, NaN or infinity, would reach the preview and ffmpeg)
                        val (r, g, b) = parts.map { it.toFloatOrNull()?.takeIf { v -> v.isFinite() } ?: return null }
                        values += r; values += g; values += b
                        if (values.size > 65 * 65 * 65 * 3) return null
                    }
                }
            }
            if (size !in 2..65 || values.size != size * size * size * 3) return null
            return Lut(size, FloatArray(values.size) { values[it].coerceIn(0f, 1f) })
        }

        private val WS = Regex("\\s+")

        private fun fmt(f: Float) = String.format(java.util.Locale.US, "%.6f", f)
    }
}

/** A ready-made look by id: another look's settings, or a colour table (an imported .cube). */
sealed interface Preset {
    data class OfLook(val look: Look) : Preset
    data class OfLut(val lut: Lut) : Preset
}

/** Where looks find their ready-made looks (the built-in ones, yours and imported ones: effects/Looks.kt). */
fun interface Presets {
    fun find(id: String): Preset?
    companion object { val NONE = Presets { null } }
}

/**
 * A look's colour and light steps, set up once (curves turned into tables, the preset found) and then run on each
 * colour. [depth] stops a ready-made look that names another from going round in circles.
 */
class ColourOps(private val look: Look, presets: Presets, depth: Int = 0) {
    private val preset: Preset? = look.preset?.takeIf { depth < 2 }?.let { presets.find(it) }
    private val presetOps = (preset as? Preset.OfLook)?.let { ColourOps(it.look, presets, depth + 1) }
    private val presetLut = (preset as? Preset.OfLut)?.lut
    private val rgbCurve = curveTable(look.curves.rgb)
    private val rCurve = curveTable(look.curves.r)
    private val gCurve = curveTable(look.curves.g)
    private val bCurve = curveTable(look.curves.b)
    private val wbR: Float; private val wbG: Float; private val wbB: Float
    private val gain = 2f.pow(look.exposure)
    private val mixOn = look.mix.any { !it.isNone }
    private val tmp = FloatArray(3)

    init {
        // warmer: more red, less blue; tint: towards magenta (+) or green (-); then kept at the same brightness
        val r = 2f.pow(look.temp * 1.2f); val b = 2f.pow(-look.temp * 1.2f); val g = 2f.pow(-look.tint * 0.8f)
        val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
        wbR = r / y; wbG = g / y; wbB = b / y
    }

    fun apply(px: FloatArray) {
        // ---- the ready-made look first, the adjustments on top of it
        if (preset != null && look.presetAmount > 0f) {
            tmp[0] = px[0]; tmp[1] = px[1]; tmp[2] = px[2]
            presetOps?.apply(tmp); presetLut?.apply(tmp)
            val a = look.presetAmount.coerceIn(0f, 1f)
            for (c in 0..2) px[c] += (tmp[c] - px[c]) * a
        }
        // ---- white balance and exposure, in linear light
        var r = lin(px[0]) * wbR * gain; var g = lin(px[1]) * wbG * gain; var b = lin(px[2]) * wbB * gain
        r = enc(r); g = enc(g); b = enc(b)
        // ---- tone, on the brightness (colours keep their ratios)
        val y0 = luma(r, g, b)
        var y = y0
        val c = look.contrast + look.dehaze * 0.35f
        // (at +50% the S-curve, at +100% the S-curve twice over: each step a blend of rising curves, so it always rises (2·S − y
        // past +50% turned the brightest tones darker once Highlights moved); at -100% nearly flat grey)
        if (c > 0f) { val s1 = smooth(y); y = if (c <= 0.5f) y + (s1 - y) * c * 2f else s1 + (smooth(s1) - s1) * (c * 2f - 1f) } else if (c < 0f) y += (0.5f + (y - 0.5f) * 0.15f - y) * -c
        // each over a wide enough range that even at ±100% a brighter tone never ends up darker than a darker one (it
        // did: Highlights past about -67% turned snow grey and banded; amount × the range's steepest slope stays under 1)
        y += look.highlights * 0.5f * smoothstep(0.3f, 1.1f, y)
        y += look.shadows * 0.45f * (1f - smoothstep(0f, 0.7f, y))
        y += look.whites * 0.3f * smoothstep(0.5f, 1.1f, y)
        y += (look.blacks - look.dehaze * 0.25f) * 0.25f * (1f - smoothstep(0f, 0.45f, y))
        if (look.fade > 0f) y = y * (1f - look.fade * 0.35f) + look.fade * 0.25f
        y = y.coerceAtLeast(0f)
        // the new brightness, colours keeping their ratios; a near-black pixel lifted a long way takes at most 3× its own
        // colour and the rest as grey (its colour is mostly noise: scaled ×10 it came out in blue and purple blotches)
        if (y0 > 1e-4f) {
            val k = y / y0
            if (k <= 3f) { r *= k; g *= k; b *= k } else { val add = y - 3f * y0; r = r * 3f + add; g = g * 3f + add; b = b * 3f + add }
        } else { r = y; g = y; b = y }
        // a colour pushed past white turns towards white instead of clipping into a flat patch (nothing under white changes)
        val top = max(r, max(g, b))
        if (top > 1f) { val t = ((top - 1f) * 0.5f).coerceAtMost(1f); r = r / top + (1f - r / top) * t; g = g / top + (1f - g / top) * t; b = b / top + (1f - b / top) * t }
        // ---- saturation and vibrance (vibrance lifts the duller colours most)
        val yy = luma(r, g, b)
        val chroma = (max(r, max(g, b)) - min(r, min(g, b))).coerceIn(0f, 1f)
        // (up to 2.5× the colour at +100%; grey at -100%)
        val s0 = look.saturation.let { if (it > 0f) it * 1.5f else it }
        val sat = (1f + s0 + look.dehaze * 0.2f).coerceAtLeast(0f) * ( // (never below grey: below it the colours flipped)
            1f + look.vibrance * (1f - chroma) * if (look.vibrance > 0f) 1.6f else 1f)
        if (sat != 1f) { r = yy + (r - yy) * sat; g = yy + (g - yy) * sat; b = yy + (b - yy) * sat }
        // ---- the colour mix, band by band
        if (mixOn) { px[0] = r; px[1] = g; px[2] = b; mix(px); r = px[0]; g = px[1]; b = px[2] }
        // ---- grading: colour pushed into the shadows, midtones and highlights (brightness kept)
        val gr = look.grading
        if (!gr.isNone) {
            val ly = luma(r, g, b).coerceIn(0f, 1f)
            val split = 0.5f + gr.balance * 0.25f
            val ws = 1f - smoothstep(0f, split, ly); val wh = smoothstep(split, 1f, ly); val wm = (1f - ws - wh).coerceAtLeast(0f)
            for ((tone, w) in listOf(gr.shadows to ws, gr.midtones to wm, gr.highlights to wh)) if (tone.amount > 0f && w > 0f) {
                hueRgb(tone.hue, tmp)
                val k = tone.amount * w * 0.6f
                r += (tmp[0] - 0.5f) * k; g += (tmp[1] - 0.5f) * k; b += (tmp[2] - 0.5f) * k
            }
            val d = ly - luma(r, g, b); r += d; g += d; b += d
        }
        // ---- curves: all channels, then each
        r = rgbCurve.at(r); g = rgbCurve.at(g); b = rgbCurve.at(b)
        px[0] = rCurve.at(r).coerceIn(0f, 1f); px[1] = gCurve.at(g).coerceIn(0f, 1f); px[2] = bCurve.at(b).coerceIn(0f, 1f)
    }

    /** The mix: each pixel's hue, saturation and lightness moved by the bands near its hue (in HSL). */
    private fun mix(px: FloatArray) {
        val r = px[0].coerceIn(0f, 1f); val g = px[1].coerceIn(0f, 1f); val b = px[2].coerceIn(0f, 1f)
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val l = (mx + mn) / 2f; val d = mx - mn
        if (d < 1e-5f) return
        var s = if (l < 0.5f) d / (mx + mn) else d / (2f - mx - mn)
        var h = when (mx) { r -> ((g - b) / d).mod(6f); g -> (b - r) / d + 2f; else -> (r - g) / d + 4f } * 60f
        var dh = 0f; var ds = 0f; var dl = 0f
        Band.entries.forEachIndexed { i, band ->
            val m = look.mix.getOrNull(i) ?: return@forEachIndexed
            if (m.isNone) return@forEachIndexed
            val dist = abs(((h - band.hue + 540f) % 360f) - 180f)
            val w = if (dist >= 45f) 0f else 0.5f + 0.5f * kotlin.math.cos(Math.PI * dist / 45f).toFloat()
            dh += w * m.hue * 60f; ds += w * m.sat * 1.5f; dl += w * m.lum
        }
        h = (h + dh + 360f) % 360f
        s = (s * (1f + ds)).coerceIn(0f, 1f)
        val l2 = (l + dl * 0.4f * s).coerceIn(0f, 1f)
        hsl(h, s, l2, px)
    }
}

/** A curve as a lookup over 0..1 (1024 steps), drawn as a smooth line through its points that never turns back. */
internal class CurveTable(private val t: FloatArray?) {
    fun at(v: Float): Float {
        val tab = t ?: return v
        val f = v.coerceIn(0f, 1f) * (tab.size - 1); val i = min(f.toInt(), tab.size - 2)
        return tab[i] + (tab[i + 1] - tab[i]) * (f - i)
    }
}

internal fun curveTable(p: CurvePoints): CurveTable {
    if (p.isStraight || p.x.size != p.y.size) return CurveTable(null)
    // the end points (0,0) and (1,1) unless the curve sets its own
    val pts = (p.x.zip(p.y) + listOf(0f to 0f, 1f to 1f).filter { e -> p.x.none { abs(it - e.first) < 1e-3f } })
        .sortedBy { it.first }.distinctBy { it.first }
    val n = pts.size
    val xs = FloatArray(n) { pts[it].first }; val ys = FloatArray(n) { pts[it].second }
    // monotone cubic (Fritsch–Carlson) tangents
    val dk = FloatArray(n - 1) { (ys[it + 1] - ys[it]) / max(xs[it + 1] - xs[it], 1e-6f) }
    val m = FloatArray(n) { i -> when (i) { 0 -> dk[0]; n - 1 -> dk[n - 2]; else -> if (dk[i - 1] * dk[i] <= 0f) 0f else (dk[i - 1] + dk[i]) / 2f } }
    for (i in 0 until n - 1) {
        if (dk[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
        val a = m[i] / dk[i]; val b = m[i + 1] / dk[i]; val s = a * a + b * b
        if (s > 9f) { val tau = 3f / kotlin.math.sqrt(s); m[i] = tau * a * dk[i]; m[i + 1] = tau * b * dk[i] }
    }
    val tab = FloatArray(1024) { k ->
        val x = k / 1023f
        val i = (0 until n - 1).firstOrNull { x <= xs[it + 1] } ?: (n - 2)
        val h = max(xs[i + 1] - xs[i], 1e-6f); val t = ((x - xs[i]) / h).coerceIn(0f, 1f)
        val t2 = t * t; val t3 = t2 * t
        ((2 * t3 - 3 * t2 + 1) * ys[i] + (t3 - 2 * t2 + t) * h * m[i] + (-2 * t3 + 3 * t2) * ys[i + 1] + (t3 - t2) * h * m[i + 1]).coerceIn(0f, 1f)
    }
    return CurveTable(tab)
}

internal fun luma(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b
private fun smoothstep(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
private fun smooth(y: Float): Float { val t = y.coerceIn(0f, 1f); return t * t * (3f - 2f * t) + (y - t) }
/** sRGB to linear light, and back. */
internal fun lin(c: Float): Float { val x = c.coerceAtLeast(0f); return if (x <= 0.04045f) x / 12.92f else ((x + 0.055f) / 1.055f).pow(2.4f) }
internal fun enc(c: Float): Float { val x = c.coerceAtLeast(0f); return if (x <= 0.0031308f) x * 12.92f else 1.055f * x.pow(1f / 2.4f) - 0.055f }

/** A fully saturated colour of [hue] degrees, at middle lightness, into [out]. */
internal fun hueRgb(hue: Float, out: FloatArray) = hsl(hue, 1f, 0.5f, out)

internal fun hsl(h: Float, s: Float, l: Float, out: FloatArray) {
    val c = (1f - abs(2f * l - 1f)) * s; val hp = ((h % 360f) + 360f) % 360f / 60f
    val x = c * (1f - abs(hp % 2f - 1f)); val m = l - c / 2f
    val (r, g, b) = when (hp.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
    out[0] = r + m; out[1] = g + m; out[2] = b + m
}
