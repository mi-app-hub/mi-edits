// The audio editor's overview, where the video editor has its preview: the whole recording's waveform across the
// width, what's been played so far in the accent, the part the timeline below is showing as a window, and the playhead.
// Tap or drag anywhere on it to move through the recording. Drawn in the Canvas's draw pass, so playing and scrubbing
// redraw without recomposing.
package com.jlees.miedits.editor

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jlees.miedits.media.Waveforms
import com.jlees.miedits.projects.clipStarts
import com.jlees.miedits.projects.duration
import com.jlees.miedits.projects.length
import com.jlees.miedits.ui.common.LocalUi

@Composable
fun WaveOverview(ed: EditorState, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val p = ed.project
    // each file's peaks, shared with the timeline (Waveforms keeps them in memory and on disk)
    // (the layers' too: the whole mix shows, the user, 2026-12-20)
    val waves = rememberWaves((p.clips.map { it.uri } + p.audio.map { it.uri }).distinct())
    val dim = ui.cs.onSurfaceVariant.copy(alpha = 0.35f)
    val played = ui.cs.primary
    val window = ui.cs.primary

    /** Moves the playhead to where [x] (px across [w]) falls in the recording. */
    fun seek(x: Float, w: Float) {
        val dur = ed.project.duration()
        if (w > 0f && dur > 0) { ed.playing = false; ed.playhead = (x / w * dur).toLong().coerceIn(0, dur) }
    }

    // (the waveforms drawn once for each project and size, into two recorded layers, dim and played: walked again at
    // every frame, every peak of every file twice, an hour's recording cost about 700k steps a frame while it played,
    // the audit 2026-12-20; each frame now draws the layers, the playhead and the window)
    androidx.compose.foundation.layout.Spacer(
        modifier
            .semantics { contentDescription = "The whole recording: tap or drag to move through it" }
            .pointerInput(ed) { detectTapGestures { seek(it.x, size.width.toFloat()) } }
            .pointerInput(ed) {
                detectHorizontalDragGestures(onDragStart = { seek(it.x, size.width.toFloat()) }) { change, _ ->
                    change.consume(); seek(change.position.x, size.width.toFloat())
                }
            }
            .drawWithCache {
                val w = size.width; val h = size.height
                val proj = ed.project
                val peaks = waves.toMap()
                val dur = proj.duration().coerceAtLeast(1)
                val k = w / dur // px per ms
                val starts = proj.clipStarts()
                fun DrawScope.all(color: androidx.compose.ui.graphics.Color) {
                    proj.clips.forEachIndexed { i, c ->
                        val wave = peaks[c.uri] ?: return@forEachIndexed
                        val x0 = starts[i] * k
                        drawWave(wave, c.inMs, c.speed, Rect(x0, 0f, x0 + c.length() * k, h), { x -> (x - x0) / k }, color)
                    }
                    proj.audio.forEach { s ->
                        val wave = peaks[s.uri] ?: return@forEach
                        val x0 = s.startMs * k
                        drawWave(wave, s.inMs, s.speed, Rect(x0, 0f, x0 + s.length() * k, h), { x -> (x - x0) / k }, color)
                    }
                }
                val dimLayer = obtainGraphicsLayer().apply { record {
                    // a faint line through the middle, so a silent stretch (or a waveform still loading) reads as sound
                    drawLine(dim, Offset(0f, h / 2), Offset(w, h / 2), 1.dp.toPx())
                    all(dim)
                } }
                val playedLayer = obtainGraphicsLayer().apply { record { all(played) } }
                onDrawBehind {
                    val phX = ed.playhead * k
                    // all of it dim, then the part already played in the accent
                    drawLayer(dimLayer)
                    clipRect(right = phX) { drawLayer(playedLayer) }
                    // the part of the recording the timeline below is showing, around the playhead
                    if (ed.timelineWidthPx > 0) {
                        val span = ed.timelineWidthPx / (ed.zoom * density) // ms across the timeline
                        val a = ((ed.playhead - span / 2) * k).coerceAtLeast(0f); val b = ((ed.playhead + span / 2) * k).coerceAtMost(w)
                        if (b - a < w - 1f) {
                            val r = CornerRadius(6.dp.toPx())
                            drawRoundRect(window.copy(alpha = 0.08f), Offset(a, 0f), Size(b - a, h), r)
                            drawRoundRect(window.copy(alpha = 0.3f), Offset(a, 0f), Size(b - a, h), r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                        }
                    }
                    // the playhead
                    drawLine(played, Offset(phX, 0f), Offset(phX, h), 2.dp.toPx())
                }
            },
    )
}

/** Each of [uris]' peaks, loaded off the main thread as they come (`Waveforms` keeps them in memory and on disk): the timeline's, the overview's and the meter's one loader. */
@Composable
internal fun rememberWaves(uris: List<String>): Map<String, FloatArray> {
    val ctx = LocalContext.current
    val waves = remember { mutableStateMapOf<String, FloatArray>() }
    LaunchedEffect(uris) { uris.forEach { u -> if (u !in waves) Waveforms.load(ctx, u)?.let { waves[u] = it } } }
    return waves
}
