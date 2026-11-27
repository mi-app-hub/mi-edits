// How the timeline draws: the ruler, clips (thumbnail tiles, or a waveform in an audio project), sounds on their lanes,
// the selection with its trim handles outside it, and the gaps between clips. Everything here runs in the Canvas's draw
// pass (TimelineView), so scrubbing and zooming redraw without recomposing.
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
/** The gap drawn between neighbouring clips on a video's main track, room for the transition button in it. */
internal val JOIN_GAP = 22.dp
/** Between an audio project's clips: just enough to show where it was split. */
internal val SPLIT_GAP = 6.dp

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

/** Seconds between ruler marks: the first step that leaves at least 64dp between them. */
private val STEPS = longArrayOf(500, 1000, 2000, 5000, 10_000, 15_000, 30_000, 60_000, 120_000, 300_000, 600_000)

internal fun DrawScope.drawRuler(ph: Long, zz: Float, h: Float, style: TextStyle, measurer: androidx.compose.ui.text.TextMeasurer, c: TimelineColors) {
    val step = STEPS.firstOrNull { it * zz >= 64.dp.toPx() } ?: STEPS.last()
    val w = size.width
    val first = ((ph - (w / 2) / zz) / step).toLong().coerceAtLeast(0) * step
    var t = first
    while (true) {
        val x = w / 2 + (t - ph) * zz
        if (x > w) break
        if (x >= -40) {
            drawLine(c.text.copy(alpha = 0.5f), Offset(x, h - 5.dp.toPx()), Offset(x, h), 1.dp.toPx())
            val txt = measurer.measure(clock(t), style)
            drawText(txt, topLeft = Offset(x - txt.size.width / 2f, 0f))
        }
        t += step
    }
}

internal fun DrawScope.drawClip(
    c: Clip, rect: Rect, r: Float, frames: List<Pair<Long, ImageBitmap>>?, wave: FloatArray?, audio: Boolean, missing: Boolean, zz: Float,
    col: TimelineColors, measurer: androidx.compose.ui.text.TextMeasurer, style: TextStyle,
) {
    val shape = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(rect, CornerRadius(r))) }
    clipPath(shape) {
        drawRect(if (missing) col.error else col.track, rect.topLeft, rect.size)
        if (!audio && !frames.isNullOrEmpty() && !missing) {
            // square tiles along the clip, each the frame nearest its own moment in the file
            val tile = rect.height
            var x = rect.left
            while (x < rect.right) {
                if (x + tile >= 0 && x <= size.width) {
                    val at = c.inMs + ((x - rect.left) / zz * c.speed).toLong()
                    val img = frames.minByOrNull { abs(it.first - at) }!!.second
                    val sw = minOf(img.width, img.height)
                    drawImage(img, IntOffset((img.width - sw) / 2, (img.height - sw) / 2), IntSize(sw, sw), IntOffset(x.toInt(), rect.top.toInt()), IntSize(tile.toInt() + 1, tile.toInt()))
                }
                x += tile
            }
        }
        if (audio && wave != null) drawWave(wave, c.inMs, c.speed, rect, zz, col.wave.copy(alpha = 0.8f))
        // what's different about it: its speed, and when its sound was detached or it's missing
        val tags = listOfNotNull(
            if (missing) "Missing" else null,
            if (c.speed != 1f) "${n(c.speed.toDouble())}×" else null,
            if (c.audioDetached) "Muted" else null,
            if (audio) c.name else null,
        )
        if (tags.isNotEmpty()) {
            val txt = measurer.measure(tags.joinToString(" · "), style.copy(color = Color.White))
            drawRoundRect(Color.Black.copy(alpha = 0.55f), Offset(rect.left + 4.dp.toPx(), rect.top + 4.dp.toPx()), Size(txt.size.width + 10.dp.toPx(), txt.size.height + 2.dp.toPx()), CornerRadius(6.dp.toPx()))
            drawText(txt, topLeft = Offset(rect.left + 9.dp.toPx(), rect.top + 5.dp.toPx()))
        }
    }
}

internal fun DrawScope.drawSound(s: AudioClip, rect: Rect, r: Float, wave: FloatArray?, zz: Float, col: TimelineColors, measurer: androidx.compose.ui.text.TextMeasurer, style: TextStyle) {
    val (bg, fg) = when (s.kind) { AudioKind.MUSIC -> col.music to col.onMusic; AudioKind.VOICE -> col.voice to col.onVoice; AudioKind.DETACHED -> col.detached to col.onDetached }
    val shape = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(rect, CornerRadius(r))) }
    clipPath(shape) {
        drawRect(bg, rect.topLeft, rect.size)
        if (wave != null) drawWave(wave, s.inMs, s.speed, rect, zz, fg.copy(alpha = 0.45f))
        val txt = measurer.measure(s.name, style.copy(color = fg))
        drawText(txt, topLeft = Offset(maxOf(rect.left, 0f) + 8.dp.toPx(), rect.top + 3.dp.toPx()))
    }
}

private val maxes = java.util.WeakHashMap<FloatArray, Float>()
/** A waveform's loudest peak, worked out once per waveform. */
private fun waveMax(w: FloatArray): Float = maxes.getOrPut(w) { w.maxOrNull() ?: 1f }

/** A waveform across [rect]: one bar every 3dp, each the loudest moment it covers. */
private fun DrawScope.drawWave(wave: FloatArray, inMs: Long, speed: Float, rect: Rect, zz: Float, color: Color) {
    val stepPx = 3.dp.toPx()
    // drawn against the file's own loudest moment, so a quiet recording still reads (but noise isn't blown up)
    val loudest = waveMax(wave).coerceAtLeast(0.25f)
    val mid = rect.center.y; val half = rect.height * 0.42f / loudest
    var x = maxOf(rect.left, 0f)
    val end = minOf(rect.right, size.width)
    while (x < end) {
        val a = inMs + ((x - rect.left) / zz * speed).toLong()
        val b = inMs + ((x + stepPx - rect.left) / zz * speed).toLong()
        var peak = 0f
        var k = (a * PEAKS_PER_SECOND / 1000).toInt()
        val kEnd = maxOf(k + 1, (b * PEAKS_PER_SECOND / 1000).toInt())
        while (k < kEnd && k < wave.size) { if (k >= 0 && wave[k] > peak) peak = wave[k]; k++ }
        val hgt = maxOf(1.dp.toPx(), peak * half)
        drawLine(color, Offset(x, mid - hgt), Offset(x, mid + hgt), stepPx * 0.6f)
        x += stepPx
    }
}

internal fun DrawScope.drawSelection(rect: Rect, r: Float, col: TimelineColors) {
    drawRoundRect(col.primary, rect.topLeft, rect.size, CornerRadius(r), style = Stroke(2.5.dp.toPx()))
    // the trim handles sit just outside the clip, so its first and last moments stay in view
    val hw = HANDLE.toPx(); val cr = CornerRadius(r.coerceAtLeast(6.dp.toPx()))
    for (left in listOf(true, false)) {
        val x = if (left) rect.left - hw else rect.right
        drawRoundRect(col.primary, Offset(x, rect.top), Size(hw, rect.height), cr)
        drawLine(col.onPrimary, Offset(x + hw / 2, rect.center.y - 8.dp.toPx()), Offset(x + hw / 2, rect.center.y + 8.dp.toPx()), 2.dp.toPx())
    }
}

/**
 * Where clip [i] is drawn (x0..x1 its time on the timeline, px): pulled in at each side it shares with a neighbour, so
 * a gap shows between them (a video's with room for its transition button).
 */
internal fun clipEdges(i: Int, x0: Float, x1: Float, last: Int, audio: Boolean, density: Float): Pair<Float, Float> {
    val half = (if (audio) SPLIT_GAP else JOIN_GAP).value * density / 2
    val a = x0 + if (i > 0) half else density
    val b = x1 - if (i < last) half else density
    return a to maxOf(b, a + 2 * density)
}
