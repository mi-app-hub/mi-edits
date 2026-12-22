// What a photo's crop and masks are, saved on its clip (a photo project's one clip, or a photo on a video's timeline).
// Positions are fractions of the picture (0..1 across, 0..1 down), so they hold at any size it's drawn or exported at.
// Part of the saved project format: change it only by adding fields with defaults.
package com.jlees.miedits.effects

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How the picture is turned and cut: [quarter] turns clockwise (0..3), [straighten] degrees (-45..45, the picture
 * enlarged so no corner shows), flipped, then the part kept: [left]..[right] × [top]..[bottom] of the turned picture.
 */
@Serializable data class Crop(
    val quarter: Int = 0,
    val straighten: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    /** A border round the kept part, each side this share (0..0.5) of its shorter side. */
    val border: Float = 0f,
    /** The whole picture's shape (width / height; 0: the kept part's own plus the border): the photo fitted inside it. */
    val canvas: Float = 0f,
    /** What fills the border and the canvas round the photo. */
    val fill: BorderFill = BorderFill.COLOR,
    /** ARGB, for [BorderFill.COLOR]: black unless picked (the user, 2026-12-15; saved projects keep theirs, defaults are written). */
    val fillColor: Long = 0xFF000000,
    /**
     * Perspective (Crop's, as Google Photos', the user, 2026-12-20): where the turned picture's corners are taken from
     * (top-left, top-right, bottom-right, bottom-left; x then y, fractions of it), that four-sided part drawn out to the
     * whole picture before it's straightened and cut; empty: none.
     */
    val keystone: List<Float> = emptyList(),
) {
    val isNone get() = this == Crop()
    /** Room round the photo (a border, or a canvas of another shape). */
    val framed get() = border > 0f || canvas > 0f
    /** The same crop without its border and canvas. */
    fun unframed() = copy(border = 0f, canvas = 0f)
    val keepsAll get() = left == 0f && top == 0f && right == 1f && bottom == 1f
}

/**
 * Mirrored left to right as the photo is seen. The flip is drawn before the turn, so a turned photo flips its other way;
 * the straightening mirrors too (or a level horizon would tilt twice as far); the kept part mirrors with it.
 */
fun Crop.flippedAsSeen(): Crop {
    val turned = quarter % 2 == 1
    // (its perspective mirrors as seen too: each corner across, left and right changing places)
    val k = keystone.takeIf { it.size == 8 }?.let { k -> listOf(1f - k[2], k[3], 1f - k[0], k[1], 1f - k[6], k[7], 1f - k[4], k[5]) } ?: keystone
    return copy(flipH = if (turned) flipH else !flipH, flipV = if (turned) !flipV else flipV, straighten = -straighten, left = 1f - right, right = 1f - left, keystone = k)
}

/**
 * Mirrored top to bottom as the photo is seen (Crop's Flip, the user, 2026-12-20): the flag that flips it vertically as
 * it's turned (the other one on a photo turned a quarter), the straightening the other way, the kept part and the
 * perspective's corners mirrored top to bottom with it. Twice is none. Pure.
 */
fun Crop.flippedVerticallyAsSeen(): Crop {
    val turned = quarter % 2 == 1
    // (each corner straight across, top and bottom changing places)
    val k = keystone.takeIf { it.size == 8 }?.let { k -> listOf(k[6], 1f - k[7], k[4], 1f - k[5], k[2], 1f - k[3], k[0], 1f - k[1]) } ?: keystone
    return copy(flipH = if (turned) !flipH else flipH, flipV = if (turned) flipV else !flipV, straighten = -straighten, top = 1f - bottom, bottom = 1f - top, keystone = k)
}

/** Mirrored left to right as seen ([flippedAsSeen]'s): Mirror's tile ringed. */
val Crop.mirroredAsSeen get() = if (quarter % 2 == 1) flipV else flipH
/** Mirrored top to bottom as seen ([flippedVerticallyAsSeen]'s): Flip's tile ringed. */
val Crop.upsideDownAsSeen get() = if (quarter % 2 == 1) flipH else flipV

/**
 * Turned a quarter clockwise: the kept part and the perspective's corners turn with the picture (a point x, y of it is
 * 1 - y, x after; the bottom-left corner becomes the top-left). Pure.
 */
fun Crop.rotatedClockwise(): Crop {
    val k = keystone.takeIf { it.size == 8 }?.let { k -> listOf(1f - k[7], k[6], 1f - k[1], k[0], 1f - k[3], k[2], 1f - k[5], k[4]) } ?: keystone
    return copy(quarter = (quarter + 1) % 4, left = 1f - bottom, top = left, right = 1f - top, bottom = right, keystone = k)
}

/** The perspective's corners with none pulled in: the whole picture. */
val KEYSTONE_NONE = listOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)

/**
 * [k] (the perspective's corners, or none) with corner [i] (0 top-left, 1 top-right, 2 bottom-right, 3 bottom-left)
 * moved by [dx], [dy]: kept on the picture, a tenth of it from the corners beside it, and the shape convex, every corner
 * under [MAX_CORNER_DEG] (the user, 2026-12-20: past 180° a corner folds the picture in on itself): a drag that would
 * bend one further stops where it last didn't. Empty again when every corner's back at its own. Pure.
 */
fun movedCorner(k: List<Float>, i: Int, dx: Float, dy: Float): List<Float> {
    val c = (k.takeIf { it.size == 8 } ?: KEYSTONE_NONE).toMutableList()
    val gap = 0.1f
    val left = i == 0 || i == 3; val top = i == 0 || i == 1
    // its neighbours across (left / right) and up or down (top / bottom)
    val across = when (i) { 0 -> 1; 1 -> 0; 2 -> 3; else -> 2 }
    val upDown = when (i) { 0 -> 3; 3 -> 0; 1 -> 2; else -> 1 }
    var x = (c[2 * i] + dx).coerceIn(0f, 1f); var y = (c[2 * i + 1] + dy).coerceIn(0f, 1f)
    x = if (left) minOf(x, c[2 * across] - gap) else maxOf(x, c[2 * across] + gap)
    y = if (top) minOf(y, c[2 * upDown + 1] - gap) else maxOf(y, c[2 * upDown + 1] + gap)
    x = x.coerceIn(0f, 1f); y = y.coerceIn(0f, 1f)
    val x0 = c[2 * i]; val y0 = c[2 * i + 1]
    fun at(t: Float) = c.toMutableList().also { it[2 * i] = x0 + (x - x0) * t; it[2 * i + 1] = y0 + (y - y0) * t }
    var out = at(1f)
    if (!convexCorners(out)) {
        // as far along the drag as it stays convex (where it was is, or it'd never have got there)
        var lo = 0f; var hi = 1f
        repeat(16) { val mid = (lo + hi) / 2; if (convexCorners(at(mid))) lo = mid else hi = mid }
        out = if (convexCorners(at(lo))) at(lo) else c
    }
    return if (out.zip(KEYSTONE_NONE).all { (a, b) -> kotlin.math.abs(a - b) < 1e-4f }) emptyList() else out
}

/** The most a perspective corner may open (degrees): short of 180, so the shape never folds or goes flat. */
const val MAX_CORNER_DEG = 170f

/** Whether the four corners ([k], in order round) make a convex shape, every corner under [MAX_CORNER_DEG]. Pure. */
fun convexCorners(k: List<Float>): Boolean {
    // each corner's turn from the side coming in to the side going out: all the same way round (clockwise on screen,
    // as the whole picture's are), and by enough that the corner's inside angle stays under the most
    val least = kotlin.math.sin(Math.toRadians((180f - MAX_CORNER_DEG).toDouble())).toFloat()
    for (j in 0..3) {
        val p = (j + 3) % 4; val n = (j + 1) % 4
        val ax = k[2 * j] - k[2 * p]; val ay = k[2 * j + 1] - k[2 * p + 1]
        val bx = k[2 * n] - k[2 * j]; val by = k[2 * n + 1] - k[2 * j + 1]
        val la = kotlin.math.hypot(ax, ay); val lb = kotlin.math.hypot(bx, by)
        if (la < 1e-4f || lb < 1e-4f) return false
        if ((ax * by - ay * bx) / (la * lb) < least) return false
    }
    return true
}

/** What fills the room round a photo: a colour, the photo itself blurred, or the photo mirrored out past its edges. */
@Serializable enum class BorderFill(val label: String) {
    @SerialName("color") COLOR("Color"), @SerialName("blur") BLUR("Blur"), @SerialName("mirror") MIRROR("Mirror"),
}

/** The size of a picture [w]×[h] (its kept part) with [c]'s border and canvas round it, and where the picture sits in it. */
fun framedSize(w: Int, h: Int, c: Crop): IntArray {
    if (!c.framed) return intArrayOf(w, h, 0, 0)
    val pad = (c.border.coerceIn(0f, 0.5f) * minOf(w, h)).toInt()
    var fw = w + 2 * pad; var fh = h + 2 * pad
    if (c.canvas > 0f) { if (fw.toFloat() / fh < c.canvas) fw = Math.round(fh * c.canvas) else fh = Math.round(fw / c.canvas) }
    return intArrayOf(fw, fh, (fw - w) / 2, (fh - h) / 2)
}

@Serializable enum class MaskKind(val label: String, val icon: String) {
    /** A gradient: full strength at (x1, y1), fading out by (x2, y2): a sky, a foreground. */
    @SerialName("linear") LINEAR("Gradient", "gradient"),
    /** An oval round (x1, y1), [Mask.rx]×[Mask.ry] across, feathered at its edge: a face, the sun. */
    @SerialName("radial") RADIAL("Oval", "radio_button_checked"),
    /** Painted on with a brush. */
    @SerialName("brush") BRUSH("Brush", "brush"),
    /** Something in the photo tapped and found ([Mask.image], photo/Segmenter.kt), touched up with the brush. */
    @SerialName("subject") SUBJECT("Subject", "auto_awesome");

    /** Its strength is a picture (painted, or found) rather than a shape: PhotoRender.brushAlpha draws it. */
    val painted get() = this == BRUSH || this == SUBJECT
}

/** One brush stroke: its path ([x], [y]), the brush's [size] (a fraction of the picture's shorter side), softness. */
@Serializable data class Stroke(val x: List<Float>, val y: List<Float>, val size: Float = 0.06f, val soft: Float = 0.5f, val erase: Boolean = false)

/** A part of the photo with its own adjustments ([look]: light and colour only). */
@Serializable data class Mask(
    val id: String,
    val name: String,
    val kind: MaskKind,
    val x1: Float = 0.5f,
    val y1: Float = 0.25f,
    val x2: Float = 0.5f,
    val y2: Float = 0.6f,
    val rx: Float = 0.25f,
    val ry: Float = 0.25f,
    /** 0..1: how soft a radial mask's edge is. */
    val feather: Float = 0.5f,
    val invert: Boolean = false,
    val strokes: List<Stroke> = emptyList(),
    val look: Look = Look(),
    /** Hidden for a moment, to compare (still saved). */
    val on: Boolean = true,
    /** A found subject's mask (a PNG in mi. Edits' own folder: its alpha is the strength), the brush's strokes on top. */
    val image: String? = null,
)

/**
 * How much of spot edit [m] the pixel at ([x], [y]) (shares of the picture; [i] its index in [brush]) gets: a painted
 * one's [brush] value there, a shape's [maskWeight], inverted when asked (once: a shape's weight is inverted by
 * [maskWeight], a painted one here). One rule for the render, its detail and the on-screen tint (each worked it out
 * itself, the structure audit 2026-12-21).
 */
fun maskStrength(m: Mask, brush: ByteArray?, i: Int, x: Float, y: Float): Float {
    val w = brush?.let { (it[i].toInt() and 255) / 255f } ?: maskWeight(m, x, y)
    return if (m.kind.painted && m.invert) 1f - w else w
}

/**
 * How much of [m] applies at ([x], [y]) (fractions of the picture), 0..1. A brush's strokes are painted separately
 * (photo/PhotoRender.kt), so here they count as nothing.
 */
fun maskWeight(m: Mask, x: Float, y: Float): Float {
    val w = when (m.kind) {
        MaskKind.LINEAR -> {
            val dx = m.x2 - m.x1; val dy = m.y2 - m.y1
            val len2 = (dx * dx + dy * dy).coerceAtLeast(1e-6f)
            val t = (((x - m.x1) * dx + (y - m.y1) * dy) / len2).coerceIn(0f, 1f)
            1f - t * t * (3f - 2f * t)
        }
        MaskKind.RADIAL -> {
            // 1 at the oval's edge (its radii are fractions of the picture's own width and height)
            val ex = (x - m.x1) / m.rx.coerceAtLeast(1e-4f)
            val ey = (y - m.y1) / m.ry.coerceAtLeast(1e-4f)
            val d = kotlin.math.sqrt(ex * ex + ey * ey)
            val inner = (1f - m.feather.coerceIn(0.01f, 1f))
            val t = ((d - inner) / (1f - inner)).coerceIn(0f, 1f)
            1f - t * t * (3f - 2f * t)
        }
        MaskKind.BRUSH, MaskKind.SUBJECT -> 0f
    }
    return if (m.invert) 1f - w else w
}
