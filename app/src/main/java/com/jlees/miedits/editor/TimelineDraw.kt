// How the timeline draws: the ruler, clips (thumbnail tiles over a strip of their own sound's waveform, or a waveform in an
// audio project), sounds on their lanes, the selection with its trim handles outside it, and the gaps between clips. Everything here runs in the Canvas's draw
// pass (TimelineView), so scrubbing and zooming redraw without recomposing. TimeMap: where each moment sits on it.
package com.jlees.miedits.editor

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.jlees.miedits.export.n
import com.jlees.miedits.media.PEAKS_PER_SECOND
import com.jlees.miedits.projects.*
import kotlin.math.abs

/** The trim handles' width, outside the selection's edges. */
internal val HANDLE = 16.dp
/** The gap drawn between neighbouring clips on the main track (both editors'), room for the transition button in it. */
internal val JOIN_GAP = 22.dp

/**
 * The moments of a file ([sourceMs] long) its timeline thumbnails are taken at: spread over the whole file, so trims,
 * splits and duplicates reuse them (each tile shows the nearest).
 */
internal fun thumbTimes(sourceMs: Long): List<Long> {
    val n = (sourceMs / 1500).toInt().coerceIn(2, 24)
    return (0 until n).map { sourceMs * (2L * it + 1) / (2L * n) }
}

/** The timeline's colours, read once per frame from the theme. */
internal class TimelineColors(
    val track: Color, val line: Color, val primary: Color, val onPrimary: Color, val text: Color,
    val music: Color, val onMusic: Color, val voice: Color, val onVoice: Color, val detached: Color, val onDetached: Color,
    val error: Color, val wave: Color, val surface: Color, val button: Color,
)

/** Ms between the ruler's labelled marks: the first step that leaves at least 64dp between them. */
private val STEPS = longArrayOf(1000, 2000, 5000, 10_000, 15_000, 30_000, 60_000, 120_000, 300_000, 600_000)

/**
 * The ruler along the timeline's top: a labelled mark every [STEPS] step and small marks between (fifths, quarters of
 * a 2s or 2 min step, thirds of 15s and 30s), on a line from the project's start. Drawn from the playhead and zoom, so it
 * follows every pan and pinch.
 */
internal fun DrawScope.drawRuler(xOf: (Long) -> Float, timeAt: (Float) -> Long, zz: Float, h: Float, style: TextStyle, measurer: androidx.compose.ui.text.TextMeasurer, c: TimelineColors) {
    val step = STEPS.firstOrNull { it * zz >= 64.dp.toPx() } ?: STEPS.last()
    val minor = step / when (step) { 2000L, 120_000L -> 4; 15_000L, 30_000L -> 3; else -> 5 }
    val w = size.width
    val sw = 1.dp.toPx(); val tall = 8.dp.toPx(); val short = 4.dp.toPx()
    val start = xOf(0) // where the project starts
    if (start < w) drawLine(c.text.copy(alpha = 0.18f), Offset(maxOf(start, 0f), h - sw / 2), Offset(w, h - sw / 2), sw)
    var t = (timeAt(-40f) / minor).coerceAtLeast(0) * minor
    var lastMark = -1e9f; var lastLabel = -1e9f
    while (true) {
        val x = xOf(t)
        if (x > w + 40) break
        val labelled = t % step == 0L
        // (marks crowded into a transition's gap are left out: it stands for more time than it has room for)
        if (x >= -40 && x - lastMark >= 3.dp.toPx()) {
            drawLine(c.text.copy(alpha = if (labelled) 0.6f else 0.3f), Offset(x, h - if (labelled) tall else short), Offset(x, h), sw)
            lastMark = x
            if (labelled) {
                val txt = measurer.measure(clockLabel(t), style)
                if (x - txt.size.width / 2f > lastLabel + 6.dp.toPx()) { drawText(txt, topLeft = Offset(x - txt.size.width / 2f, 0f)); lastLabel = x + txt.size.width / 2f }
            }
        }
        t += minor
    }
}

internal fun DrawScope.drawClip(
    c: Clip, rect: Rect, r: Float, frames: List<Pair<Long, ImageBitmap>>?, wave: FloatArray?, audio: Boolean, missing: Boolean, zz: Float,
    col: TimelineColors, measurer: androidx.compose.ui.text.TextMeasurer, style: TextStyle,
) {
    val shape = roundRectPath(rect, r)
    clipPath(shape) {
        drawRect(if (missing) col.error else col.track, rect.topLeft, rect.size)
        if (!audio && !frames.isNullOrEmpty() && !missing) {
            // square tiles along the clip, each the frame nearest its own moment in the file
            // from the first tile on screen to the last: a long clip zoomed in is tens of thousands of tiles, mostly off it
            val tile = rect.height
            var x = rect.left + kotlin.math.floor(maxOf(0f, -tile - rect.left) / tile) * tile
            val end = minOf(rect.right, size.width + tile)
            while (x < end) {
                if (x + tile >= 0 && x <= size.width) {
                    val at = c.inMs + ((x - rect.left) / zz * c.speed).toLong()
                    val img = frames.minByOrNull { abs(it.first - at) }!!.second
                    val sw = minOf(img.width, img.height)
                    drawImage(img, IntOffset((img.width - sw) / 2, (img.height - sw) / 2), IntSize(sw, sw), IntOffset(x.toInt(), rect.top.toInt()), IntSize(tile.toInt() + 1, tile.toInt()))
                }
                x += tile
            }
        }
        if (audio && wave != null) drawWave(wave, c.inMs, c.speed, rect, { x -> (x - rect.left) / zz }, col.wave.copy(alpha = 0.8f))
        // a video clip's own sound, still part of it: its waveform in a dark strip along the clip's bottom, inside the
        // clip's shape, until the sound is detached onto a lane of its own
        if (!audio && wave != null && c.hasAudio && !c.audioDetached && !missing) {
            val band = Rect(rect.left, rect.bottom - rect.height * 0.34f, rect.right, rect.bottom)
            drawRect(Color.Black.copy(alpha = 0.5f), band.topLeft, band.size)
            drawWave(wave, c.inMs, c.speed, band, { x -> (x - rect.left) / zz }, Color.White.copy(alpha = if (c.volume > 0f) 0.85f else 0.35f))
        }
        // what's different about it: its speed, and when its sound was detached or it's missing
        val tags = listOfNotNull(
            if (missing) "Missing" else null,
            if (c.speed != 1f) speedLabel(c.speed) else null,
            if (c.audioDetached) "Sound Detached" else null,
        )
        if (tags.isNotEmpty()) {
            val txt = measurer.measure(tags.joinToString(" · "), style.colored(Color.White))
            drawRoundRect(Color.Black.copy(alpha = 0.55f), Offset(rect.left + 4.dp.toPx(), rect.top + 4.dp.toPx()), Size(txt.size.width + 10.dp.toPx(), txt.size.height + 2.dp.toPx()), CornerRadius(6.dp.toPx()))
            drawText(txt, topLeft = Offset(rect.left + 9.dp.toPx(), rect.top + 5.dp.toPx()))
        }
    }
}

internal fun DrawScope.drawSound(s: AudioClip, rect: Rect, r: Float, wave: FloatArray?, msAt: (Float) -> Float, col: TimelineColors, measurer: androidx.compose.ui.text.TextMeasurer, style: TextStyle) {
    val (bg, fg) = when (s.kind) { AudioKind.MUSIC -> col.music to col.onMusic; AudioKind.VOICE -> col.voice to col.onVoice; AudioKind.DETACHED -> col.detached to col.onDetached }
    val shape = roundRectPath(rect, r)
    clipPath(shape) {
        drawRect(bg, rect.topLeft, rect.size)
        // (its waveform only: a file's name says nothing the sound doesn't, the user, 2026-12-15)
        if (wave != null) drawWave(wave, s.inMs, s.speed, rect, msAt, fg.copy(alpha = 0.7f))
    }
}

/**
 * An overlay on the Overlays lane: a picture of it at its start (photos, videos) or its words; a video with sound, its
 * waveform along its bottom as a clip's ([wave], [msAt]: ms into it at a point on screen).
 */
internal fun DrawScope.drawOverlayItem(o: com.jlees.miedits.projects.Overlay, rect: Rect, r: Float, thumb: ImageBitmap?, col: TimelineColors, measurer: androidx.compose.ui.text.TextMeasurer, style: TextStyle,
                                       wave: FloatArray? = null, msAt: (Float) -> Float = { 0f }, missing: Boolean = false) {
    val shape = roundRectPath(rect, r)
    clipPath(shape) {
        drawRect(if (missing) col.error else col.detached, rect.topLeft, rect.size)
        var x = maxOf(rect.left, 0f)
        // a photo or video: its picture repeated along it (no file name); text and stickers: their words
        if (o.media && thumb != null) {
            val h = rect.height.toInt(); val w = (h * thumb.width / maxOf(1, thumb.height)).coerceAtLeast(1)
            while (x < minOf(rect.right, size.width)) { drawImage(thumb, dstOffset = androidx.compose.ui.unit.IntOffset(x.toInt(), rect.top.toInt()), dstSize = androidx.compose.ui.unit.IntSize(w, h)); x += w }
        } else if (rect.width >= 24.dp.toPx()) {
            // (only where there's room for some of it, measured no wider than it: hundreds of captions measured whole,
            // every frame, outran the measurer's cache, the speed audit 2026-12-20)
            val words = (if (o.media) "" else o.text.lineSequence().firstOrNull().orEmpty()).ifEmpty { o.kind.label }
            val room = (minOf(rect.right, size.width) - x - 6.dp.toPx()).toInt().coerceAtLeast(1)
            val txt = measurer.measure(words, style.colored(col.onDetached), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
                constraints = androidx.compose.ui.unit.Constraints(maxWidth = room))
            drawText(txt, topLeft = Offset(x + 6.dp.toPx(), rect.center.y - txt.size.height / 2f))
        }
        // its speed, as a clip's tag says it; or that its file's gone
        if (rect.width >= 24.dp.toPx() && (missing || (o.kind == com.jlees.miedits.projects.OverlayKind.VIDEO && o.speed != 1f))) {
            val txt = measurer.measure(if (missing) "Missing" else speedLabel(o.speed), style.colored(Color.White), maxLines = 1)
            drawRoundRect(Color.Black.copy(alpha = 0.55f), Offset(maxOf(rect.left, 0f) + 4.dp.toPx(), rect.top + 3.dp.toPx()), Size(txt.size.width + 10.dp.toPx(), txt.size.height + 2.dp.toPx()), CornerRadius(6.dp.toPx()))
            drawText(txt, topLeft = Offset(maxOf(rect.left, 0f) + 9.dp.toPx(), rect.top + 4.dp.toPx()))
        }
        if (wave != null && o.kind == com.jlees.miedits.projects.OverlayKind.VIDEO && o.hasAudio) {
            val band = Rect(rect.left, rect.bottom - rect.height * 0.45f, rect.right, rect.bottom)
            drawRect(Color.Black.copy(alpha = 0.5f), band.topLeft, band.size)
            drawWave(wave, o.inMs, o.speed, band, msAt, Color.White.copy(alpha = if (o.volume > 0f) 0.85f else 0.35f))
        }
    }
}

private val maxes = java.util.WeakHashMap<FloatArray, Float>()
/** A waveform's loudest peak, worked out once per waveform. */
private fun waveMax(w: FloatArray): Float = maxes.getOrPut(w) { w.maxOrNull() ?: 1f }

/** A waveform across [rect]: one bar every 3dp, each the loudest moment it covers. */
/** ([msAt]: how far into the item, ms of the timeline, a point on screen is: across a transition's gap, faster.) */
internal fun DrawScope.drawWave(wave: FloatArray, inMs: Long, speed: Float, rect: Rect, msAt: (Float) -> Float, color: Color) {
    val stepPx = 3.dp.toPx()
    // drawn against the file's own loudest moment, so a quiet recording still reads (but noise isn't blown up)
    val loudest = waveMax(wave).coerceAtLeast(0.25f)
    val mid = rect.center.y; val half = rect.height * 0.42f / loudest
    var x = maxOf(rect.left, 0f)
    val end = minOf(rect.right, size.width)
    while (x < end) {
        val a = inMs + (msAt(x) * speed).toLong()
        val b = inMs + (msAt(x + stepPx) * speed).toLong()
        var peak = 0f
        var k = (a * PEAKS_PER_SECOND / 1000).toInt()
        val kEnd = maxOf(k + 1, (b * PEAKS_PER_SECOND / 1000).toInt())
        while (k < kEnd && k < wave.size) { if (k >= 0 && wave[k] > peak) peak = wave[k]; k++ }
        val hgt = maxOf(1.dp.toPx(), peak * half)
        drawLine(color, Offset(x, mid - hgt), Offset(x, mid + hgt), stepPx * 0.6f)
        x += stepPx
    }
}

/** A clip's or overlay's keyframes: a small diamond at each, in the strip under it; the [selected] one's in the accent. */
internal fun DrawScope.drawKeys(xs: List<Float>, y: Float, col: TimelineColors, selected: Boolean = true) {
    val r = 6.dp.toPx()
    // (one diamond, moved to each; those off screen skipped: a new path for every one, on screen or not, at every frame
    // of playback, the speed audit 2026-12-21)
    if (r != diamondR) { diamond.reset(); diamond.moveTo(0f, -r); diamond.lineTo(r, 0f); diamond.lineTo(0f, r); diamond.lineTo(-r, 0f); diamond.close(); diamondR = r }
    val edge = Stroke((if (selected) 2.0 else 1.5).dp.toPx())
    for (x in xs) {
        if (x < -r || x > size.width + r) continue
        translate(x, y) {
            if (selected) { drawPath(diamond, Color.White); drawPath(diamond, col.primary, style = edge) }
            else { drawPath(diamond, col.primary.copy(alpha = 0.45f)); drawPath(diamond, Color.White.copy(alpha = 0.7f), style = edge) }
        }
    }
}

internal fun DrawScope.drawSelection(rect: Rect, r: Float, col: TimelineColors) {
    // (what's selected is drawn square-cornered: the outline's corners meet the handles' flat sides exactly)
    // inside the edges, so the outline is exactly as tall as the handles beside it
    val sw = 2.5.dp.toPx(); val inner = rect.deflate(sw / 2)
    drawRoundRect(col.primary, inner.topLeft, inner.size, CornerRadius(r), style = Stroke(sw))
    // the trim handles sit just outside the clip, so its first and last moments stay in view: each flat where it meets
    // the clip and fully round on its outer side (a half-round cap), so the two read as brackets round the selection
    val hw = HANDLE.toPx(); val round = CornerRadius(hw); val flat = CornerRadius.Zero
    for (left in listOf(true, false)) {
        val x = if (left) rect.left - hw else rect.right
        drawPath(scratch.apply {
            reset(); addRoundRect(androidx.compose.ui.geometry.RoundRect(
                x, rect.top, x + hw, rect.bottom,
                topLeftCornerRadius = if (left) round else flat, bottomLeftCornerRadius = if (left) round else flat,
                topRightCornerRadius = if (left) flat else round, bottomRightCornerRadius = if (left) flat else round,
            ))
        }, col.primary)
        drawLine(col.onPrimary, Offset(x + hw / 2, rect.center.y - 8.dp.toPx()), Offset(x + hw / 2, rect.center.y + 8.dp.toPx()), 2.dp.toPx())
    }
}

/**
 * Where each moment sits along the timeline, px from the project's start. On a video's main track every clip's own
 * stretch ([ownSpan]: where only it shows) is drawn at [pxPerMs], and between each two clips is a gap of [gapPx] that
 * stands for their transition: the playhead crosses it in the transition's time (a long one slowly, then on at the usual
 * pace), or at once at a plain cut. Clips look the same whatever their transitions; the gap is where they blend. Before
 * the start and past the main track (a sound running on), [pxPerMs] again. With [gapPx] 0 (a fling's glide, the gaps
 * left out) it's a straight line. Pure, for its test.
 */
internal class TimeMap(p: Project, val pxPerMs: Float, val gapPx: Float) {
    // the corners of the line: (time, x) where its slope changes; a cut is two at one time (the gap crossed at once)
    private val ts: FloatArray
    private val xs: FloatArray
    init {
        val kt = arrayListOf(0f); val kx = arrayListOf(0f)
        if (gapPx > 0f && p.clips.size > 1) {
            val starts = p.clipStarts(); var x = 0f
            for (i in p.clips.indices) {
                val (a, b) = p.ownSpan(i, starts)
                if (i > 0) { x += gapPx; kt += a.toFloat(); kx += x }
                x += (b - a).coerceAtLeast(0) * pxPerMs; kt += b.toFloat(); kx += x
            }
        }
        ts = kt.toFloatArray(); xs = kx.toFloatArray()
    }

    /**
     * Where [t] is. At a cut (two corners at one time) the clip after it: [left] for where something ending there ends,
     * the clip before.
     */
    fun x(t: Float, left: Boolean = false): Float {
        if (t <= 0f) return t * pxPerMs
        val j = lastUpTo(ts, t, strict = left)
        if (j == ts.lastIndex) return xs[j] + (t - ts[j]) * pxPerMs
        val dt = ts[j + 1] - ts[j]
        return if (dt <= 0f) xs[j + 1] else xs[j] + (t - ts[j]) / dt * (xs[j + 1] - xs[j])
    }

    /** The moment at [x] (a cut's gap is all one moment). */
    fun t(x: Float): Float {
        if (x <= 0f) return x / pxPerMs
        val j = lastUpTo(xs, x, strict = false)
        if (j == xs.lastIndex) return ts[j] + (x - xs[j]) / pxPerMs
        val dx = xs[j + 1] - xs[j]
        return if (dx <= 0f) ts[j + 1] else ts[j] + (x - xs[j]) / dx * (ts[j + 1] - ts[j])
    }

    /** The middle of the gap before clip [i] (its transition's button), given its own stretch's start [ownStart]. */
    fun joinX(ownStart: Long) = x(ownStart.toFloat()) - gapPx / 2

    /**
     * Scrubbing with something selected (running [from] to [to], ms): the playhead held on its first moment, or its last
     * frame, while the finger ([pos], px along the timeline) goes on [holdPx] past that edge; null anywhere else. It ran
     * straight on into the next clip, hard to stop on its end to set a keyframe there (the user, 2026-12-16).
     */
    fun heldAt(pos: Float, from: Long, to: Long, holdPx: Float): Long? {
        if (to <= from) return null
        val xs = x(from.toFloat()); val xe = x(to.toFloat(), left = true)
        return when {
            pos >= xe && pos <= xe + holdPx -> to - 1
            pos >= xs - holdPx && pos <= xs -> from
            else -> null
        }
    }
}

/**
 * Clip [i]'s own stretch of the timeline (ms): its length less half of each transition beside it, the part where only it
 * shows. A transition is centred on the cut (where the join's button sits), so it's what the gap between two clips'
 * own stretches stands for ([TimeMap]).
 */
internal fun com.jlees.miedits.projects.Project.ownSpan(i: Int, starts: List<Long>): Pair<Long, Long> =
    (starts[i] + transitionAfter(i - 1).ms / 2) to (starts[i] + clips[i].length() - transitionAfter(i).ms / 2)

/**
 * Where clip [i] is drawn (x0..x1 its own stretch of the timeline, px: [ownSpan]), a pixel in from each side (the gap
 * between clips is in [TimeMap] itself).
 */
internal fun clipEdges(x0: Float, x1: Float, density: Float): Pair<Float, Float> =
    (x0 + density).let { a -> a to maxOf(x1 - density, a + 2 * density) }

/**
 * The last index of [a] (never decreasing) at or before [v] (before it, [strict]); 0 when none is. Halving: the
 * timeline asks this for every clip, join, mark and keyframe in every frame, and a scan of every corner made a long
 * project's frame grow with the square of its clips (the speed audit, 2026-12-20). Pure.
 */
internal fun lastUpTo(a: FloatArray, v: Float, strict: Boolean): Int {
    var lo = 0; var hi = a.size - 1; var found = 0
    while (lo <= hi) {
        val m = (lo + hi) ushr 1
        if (if (strict) a[m] < v else a[m] <= v) { found = m; lo = m + 1 } else hi = m - 1
    }
    return found
}

// ---- what's drawn at every frame, made once (the speed audit, 2026-12-21: a new path per item and String.format per
// label at every frame of playback). Drawn on the main thread only; the canvas records a copy of a path, so one is
// reused at once.
internal val scratch = Path()
private val diamond = Path()
private var diamondR = -1f
internal fun roundRectPath(rect: Rect, r: Float) = scratch.apply { reset(); addRoundRect(androidx.compose.ui.geometry.RoundRect(rect, CornerRadius(r))) }
private val labels = HashMap<Any, String>()
private fun label(key: Any, make: () -> String): String = labels[key] ?: make().also { if (labels.size > 512) labels.clear(); labels[key] = it }
/** The ruler's time at [t], as [clock] says it. */
internal fun clockLabel(t: Long) = label(t) { clock(t) }
/** A speed's tag ("1.5×"). */
internal fun speedLabel(s: Float) = label(s) { "${n(s.toDouble())}×" }
private val coloredStyles = HashMap<Pair<Int, Color>, TextStyle>()
private fun TextStyle.colored(c: Color): TextStyle = Pair(System.identityHashCode(this), c).let { k ->
    coloredStyles[k] ?: copy(color = c).also { if (coloredStyles.size > 16) coloredStyles.clear(); coloredStyles[k] = it }
}
