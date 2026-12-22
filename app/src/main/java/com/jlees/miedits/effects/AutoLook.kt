// Auto: a look worked out from the photo itself. It reads where the photo's tones sit (its darkest and brightest
// parts, its middle, how much is clipped or crushed, how colourful it is, the colour of its near-grey midtones) and sets
// only what that calls for: the black and white points stretched to the full range when they fall short (a hazy or
// dull photo), the middle brought part of the way towards normal, contrast for a flat photo, highlights brought back
// only where they're clipping, shadows lifted only where they're crushed, a little vibrance for a dull one, and a
// colour cast taken out part of the way (a sunset keeps its warmth). A photo that's already right is left about as it
// is. Every value is one of Adjust's sliders, to tune after; tapping Auto again puts back what was there before it
// (Look.autoBase). (A fixed recipe, LightCraft's fit of Lightroom's Auto for raw files, flattened JPEGs that were fine:
// 2026-12-14.)
package com.jlees.miedits.effects

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

object AutoLook {
    /** How much of the white balance it finds it applies: a scene's own colour (golden hour) isn't all a cast. */
    private const val WB_SHARE = 0.5f

    private fun linear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    private fun log2(v: Float) = ln(v) / ln(2f)

    /** What kind of photo it is: each gets its own balance. */
    enum class Kind { NORMAL, UNDEREXPOSED, OVEREXPOSED, NIGHT, BACKLIT, HAZY }

    /**
     * The look Auto sets for a photo's pixels ([px], ARGB, any size: a small copy is plenty). [raw]: it's a camera's raw
     * file (decoded flat and dark, with room in its highlights: it gets a fuller lift, more contrast and colour, as a raw
     * developer's Auto does); a finished photo (a JPEG, HEIC or PNG, graded already) gets only what it's missing.
     */
    fun of(px: IntArray, raw: Boolean = false): Look = analyse(px, raw).second

    /** [of], with what kind of photo it took it for. Pure, for its test. */
    fun analyse(px: IntArray, raw: Boolean = false): Pair<Kind, Look> {
        if (px.isEmpty()) return Kind.NORMAL to Look()
        val n = px.size
        val hist = IntArray(256)
        var chromaSum = 0f
        var wr = 0.0; var wg = 0.0; var wb = 0.0; var wsum = 0.0
        for (p in px) {
            val r8 = (p shr 16) and 255; val g8 = (p shr 8) and 255; val b8 = p and 255
            val y8 = (0.2126f * r8 + 0.7152f * g8 + 0.0722f * b8).toInt().coerceIn(0, 255)
            hist[y8]++
            val mx = max(r8, max(g8, b8)); val mn = min(r8, min(g8, b8))
            chromaSum += (mx - mn) / 255f
            // white balance from near-neutral midtones: grey things tell what colour the light was
            if (y8 in 40..215 && mx > 0) {
                val chroma = (mx - mn).toFloat() / mx
                if (chroma < 0.35f) {
                    val w = (1f - chroma / 0.35f).toDouble()
                    wr += linear(r8 / 255f) * w; wg += linear(g8 / 255f) * w; wb += linear(b8 / 255f) * w; wsum += w
                }
            }
        }
        fun pct(q: Float): Float { var acc = 0; val target = q * n; for (i in 0..255) { acc += hist[i]; if (acc >= target) return i / 255f }; return 1f }
        fun share(from: Int, to: Int): Float { var c = 0; for (i in from..to) c += hist[i]; return c.toFloat() / n }
        val lo = pct(0.005f); val hi = pct(0.995f); val mid = pct(0.5f)
        val clipped = share(250, 255); val crushed = share(0, 5)
        val dark = share(0, 38); val bright = share(217, 255)
        val colourful = chromaSum / n
        // one flat tone (a black fade-in, a white flash, a title card): nothing to read, so nothing is set (it lifted black ~2 stops)
        if (hi - lo < 0.04f) return Kind.NORMAL to Look()

        // ---- what kind of photo it is
        val kind = when {
            mid < 0.16f && hi > 0.85f -> Kind.NIGHT                       // mostly dark, with lights in it
            dark > 0.25f && bright > 0.15f -> Kind.BACKLIT                 // deep shadows and a bright sky together
            hi < 0.75f -> Kind.UNDEREXPOSED                                // nothing anywhere near white
            clipped > 0.06f && mid > 0.6f -> Kind.OVEREXPOSED              // much of it burnt to white
            hi - lo < 0.6f && lo > 0.12f -> Kind.HAZY                      // no real black, tones bunched together
            else -> Kind.NORMAL
        }

        // ---- the middle, part of the way towards normal (never pushing the brightest parts into clipping)
        val headroom = max(0f, log2(0.96f / max(linear(hi), 1e-4f)))
        val towardMid = log2(linear(0.46f) / max(linear(mid), 1e-4f))
        var exposure = when (kind) {
            // nothing near white: brought up until its brightest parts are near it
            Kind.UNDEREXPOSED -> min(max(0.6f * towardMid, 0.8f * log2(linear(0.92f) / max(linear(hi), 1e-4f))), headroom)
            // a night scene stays a night scene: a little lift, its lights kept
            Kind.NIGHT -> min(min(0.25f * towardMid, 0.4f), headroom)
            // burnt-out white can't be got back from a finished photo: only a touch down, so it doesn't turn grey
            Kind.OVEREXPOSED -> if (raw) max(0.5f * towardMid, -0.8f) else 0f
            else -> if (towardMid > 0f) min(0.5f * towardMid, headroom) else 0f // a bright photo is left bright
        }.coerceIn(-0.8f, 1.8f)
        if (raw && kind != Kind.NIGHT) exposure = min(exposure + 0.25f, max(headroom, exposure)) // raws decode darker
        val gain = 2f.pow(exposure)
        fun moved(v: Float) = (linear(v) * gain).coerceAtMost(1f).let { if (it <= 0.0031308f) it * 12.92f else 1.055f * it.pow(1f / 2.4f) - 0.055f }
        val lo2 = moved(lo); val hi2 = moved(hi)

        // ---- black and white points, contrast, highlights and shadows, by what it needs
        var blacks = -((lo2 - 0.03f) * 4f).coerceIn(0f, 0.6f)
        var whites = if (kind == Kind.NIGHT) 0f else ((0.93f - hi2) * 3f).coerceIn(0f, 0.5f)
        var contrast = ((0.8f - (hi2 - lo2)) * 0.6f).coerceIn(0f, 0.3f)
        var highlights = when (kind) {
            Kind.BACKLIT -> -0.35f
            Kind.OVEREXPOSED -> if (raw) -0.5f else -0.1f
            else -> -(clipped * 4f).coerceIn(0f, 0.3f)
        }
        var shadows = when (kind) {
            Kind.BACKLIT -> 0.35f
            Kind.NIGHT -> 0.12f
            else -> (crushed * 4f).coerceIn(0f, 0.3f)
        }
        var vibrance = ((0.22f - colourful) * 1.2f).coerceIn(0f, 0.25f)
        if (raw) {
            // a raw developer's base: the contrast and colour a camera would have added
            contrast += 0.15f; highlights -= 0.15f; shadows += 0.1f; vibrance += 0.12f
        }
        if (kind == Kind.HAZY) { blacks = min(blacks, -0.25f); contrast = max(contrast, 0.15f) }

        // the temp and tint that make the midtones' average neutral (Lut.kt: red ×2^(1.2 temp), blue ×2^(-1.2 temp),
        // green ×2^(-0.8 tint)), part of the way, and only for a cast that shows (a night scene's lights are left their colour)
        var temp = 0f; var tint = 0f
        if (kind != Kind.NIGHT && wsum > n * 0.02 && wr > 0 && wg > 0 && wb > 0) {
            val r = wr / wsum; val g = wg / wsum; val b = wb / wsum
            val t = ((ln(b / r) / ln(2.0)) / 2.4).toFloat(); val i = ((ln(g / sqrt(r * b)) / ln(2.0)) / 0.8).toFloat()
            if (abs(t) > 0.04f) temp = (t * WB_SHARE).coerceIn(-0.35f, 0.35f)
            if (abs(i) > 0.04f) tint = (i * WB_SHARE).coerceIn(-0.3f, 0.3f)
        }
        return kind to Look(
            exposure = round2(exposure), contrast = round2(contrast.coerceAtMost(0.4f)), highlights = round2(highlights.coerceAtLeast(-0.6f)),
            shadows = round2(shadows.coerceAtMost(0.45f)), whites = round2(whites), blacks = round2(blacks), temp = round2(temp),
            tint = round2(tint), vibrance = round2(vibrance.coerceAtMost(0.35f)),
        )
    }

    /** [of] for a picture (drawn small first: a few hundred px say all it needs to). Off the main thread. */
    fun of(b: android.graphics.Bitmap, raw: Boolean = false): Look {
        val k = minOf(1f, 256f / maxOf(b.width, b.height))
        val s = if (k < 1f) android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
        return of(IntArray(s.width * s.height).also { s.getPixels(it, 0, s.width, 0, 0, s.width, s.height) }, raw)
    }

    /**
     * Auto turned on: [current] with Auto's light and colour ([auto]) in place of its own, what it had kept to put back
     * (its curves, grading, mix, effects and look stay as they are).
     */
    fun applied(current: Look, auto: Look) = current.copy(
        exposure = auto.exposure, contrast = auto.contrast, highlights = auto.highlights, shadows = auto.shadows,
        whites = auto.whites, blacks = auto.blacks, temp = auto.temp, tint = auto.tint, vibrance = auto.vibrance,
        autoBase = current.autoBase ?: AutoBase.of(current),
    )

    /** Auto turned off: [current] with the light and colour it had before Auto put back. */
    fun removed(current: Look): Look = current.autoBase?.let { b ->
        current.copy(exposure = b.exposure, contrast = b.contrast, highlights = b.highlights, shadows = b.shadows,
            whites = b.whites, blacks = b.blacks, temp = b.temp, tint = b.tint, vibrance = b.vibrance, autoBase = null)
    } ?: current

    private fun round2(v: Float) = Math.round(v * 100f) / 100f
}
