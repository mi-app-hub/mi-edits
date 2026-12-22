// The audio editor's tool rows, between its overview and its big waveform: a ruler under the overview, a level meter
// (how loud the sound is at the playhead, from its waveform), and a transport row (to the start, back and forward five
// seconds, play, and loop: the selection, or all of it).
package com.jlees.miedits.editor

import androidx.compose.foundation.Canvas
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jlees.miedits.media.PEAKS_PER_SECOND
import com.jlees.miedits.media.Waveforms
import com.jlees.miedits.projects.*
import com.jlees.miedits.projects.clipStarts
import com.jlees.miedits.projects.clock
import com.jlees.miedits.projects.duration
import com.jlees.miedits.ui.common.*

/** Times along the overview: the start, quarters and the end. */
@Composable
fun OverviewRuler(ed: EditorState, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = ui.cs.onSurfaceVariant, fontSize = 11.sp, fontFamily = ui.font, fontWeight = FontWeight.W600)
    val dur = ed.project.duration()
    Canvas(modifier.fillMaxWidth().height(18.dp)) {
        for (k in 0..4) {
            val t = dur * k / 4
            val txt = measurer.measure(clock(t), style)
            val x = (size.width * k / 4 - txt.size.width / 2f).coerceIn(0f, size.width - txt.size.width)
            drawText(txt, topLeft = Offset(x, 0f))
        }
    }
}

/** How much of the sound a meter's reading takes in: 100 ms centred on the playhead (the file's there to read ahead), so
 *  a spike shows as it's heard. The last 300 ms, as a VU meter's, lagged behind every rise (the user, 2026-12-20). */
internal const val METER_MS = 100L
/** Where the meter turns yellow, then red (dB of [levelAt]): a voice at a good level sits in the green, a loud song's
 *  chorus in the yellow, only sound near its limit in the red, as most audio apps' meters. */
internal const val METER_YELLOW_DB = -18f
internal const val METER_RED_DB = -6f
/** How low the meter goes: silence below it. */
internal const val METER_FLOOR_DB = -50f
/**
 * The meter's scale (dB to how far along, 0..1), as audio meters' are (IEC 60268-18's kind): the quiet end squeezed and
 * the levels that matter spread out. Straight in decibels from -60, a phone recording's quiet (its hiss, -40 to -30 dB,
 * the phone's own gain raising it) sat half to two thirds up the green (the user, 2026-12-20).
 */
private val METER_SCALE = listOf(METER_FLOOR_DB to 0f, -30f to 0.15f, METER_YELLOW_DB to 0.55f, METER_RED_DB to 0.88f, 0f to 1f)

/**
 * How loud the edit is at [t] (0..1, of full scale), as a meter reads it: every sound playing then, clips and layers, at
 * its volume (keyframed) and fades, its waveform ([waves]: the loudest sample of each 10 ms) averaged as power over
 * [METER_MS] round [t], made the level of a steady tone with those peaks (-3 dB), the sounds added as power. The loudest
 * sample of 50 ms alone (as the meter was) read near the top for any phone recording, normal speech too, and a clip's
 * keyframes, fades and the layers went unheard (the user, 2026-12-20).
 */
internal fun levelAt(p: Project, t: Long, waves: Map<String, FloatArray>, plan: MeterPlan = meterPlan(p)): Float {
    fun power(w: FloatArray, srcMs: Long, speed: Float): Float {
        val k = (srcMs * PEAKS_PER_SECOND / 1000).toInt()
        val half = (METER_MS / 2 * speed * PEAKS_PER_SECOND / 1000).toInt()
        val from = maxOf(0, k - half); val to = minOf(w.lastIndex, k + half)
        if (to < from) return 0f
        var sum = 0f; for (j in from..to) sum += w[j] * w[j]
        return sum / (to - from + 1) / 2 // (a tone's power is half its peak's square)
    }
    fun fade(into: Long, len: Long, inMs: Long, outMs: Long) =
        (if (inMs > 0) (into.toFloat() / inMs).coerceIn(0f, 1f) else 1f) * (if (outMs > 0) ((len - into).toFloat() / outMs).coerceIn(0f, 1f) else 1f)
    var total = 0f
    val starts = plan.starts
    p.clips.forEachIndexed { i, c ->
        val into = t - starts[i]; val len = c.length()
        if (into < 0 || into >= len) return@forEachIndexed
        val w = waves[c.uri] ?: return@forEachIndexed
        val g = c.volumeAt(c.keyTime(into)) * fade(into, len, c.fadeInMs, c.fadeOutMs) * plan.clipGain[i]
        total += power(w, c.keyTime(into), c.speed) * g * g
    }
    p.audio.forEachIndexed { j, s ->
        val into = t - s.startMs; val len = s.length()
        if (into < 0 || into >= len) return@forEachIndexed
        val w = waves[s.uri] ?: return@forEachIndexed
        val g = s.volume * fade(into, len, s.fadeInMs, s.fadeOutMs) * plan.soundGain[j]
        total += power(w, s.inMs + (into * s.speed).toLong(), s.speed) * g * g
    }
    return kotlin.math.sqrt(total) * plan.master
}

/** Where [level] (0..1 of full scale) sits along the meter, 0..1 ([METER_SCALE]). */
internal fun meterFraction(level: Float): Float = alongScale(db(level))

/** Decibels of a 0..1 level, for the meter. */
fun db(level: Float): Float = if (level <= 1e-5f) -60f else (20 * kotlin.math.log10(level)).coerceAtLeast(-60f)
/** Where [dB] sits along the meter, 0..1 ([METER_SCALE]). */
internal fun alongScale(dB: Float): Float {
    if (dB <= METER_FLOOR_DB) return 0f
    METER_SCALE.zipWithNext { (d0, f0), (d1, f1) -> if (dB <= d1) return f0 + (f1 - f0) * (dB - d0) / (d1 - d0) }
    return 1f
}
/** How far along the meter reads at [t]: nothing unless the sound is [live] (playing or scrubbed): paused, nothing's heard. */
internal fun meterReading(live: Boolean, p: Project, t: Long, waves: Map<String, FloatArray>, plan: MeterPlan = meterPlan(p)): Float =
    if (live) meterFraction(levelAt(p, t, waves, plan)) else 0f

/**
 * What [levelAt] needs of a project, worked out once per edit rather than at every frame: its clips' starts, and the gain
 * of each sound's own effects (Louder, Quieter: heard, so counted; the meter left them out, the audit 2026-12-20) and the
 * whole sound's.
 */
internal class MeterPlan(val starts: List<Long>, val clipGain: FloatArray, val soundGain: FloatArray, val master: Float)
internal fun meterPlan(p: Project): MeterPlan {
    fun g(fx: com.jlees.miedits.effects.SoundFx) = if (fx.isNone) 1f else Math.pow(10.0, fx.resolved().gain * com.jlees.miedits.effects.DB_REACH / 20).toFloat()
    return MeterPlan(p.clipStarts(), FloatArray(p.clips.size) { g(p.clips[it].fx) }, FloatArray(p.audio.size) { g(p.audio[it].fx) }, g(p.fx))
}
/** The decibels at [f] along the meter ([alongScale] back again), for a screen reader. */
private fun scaleDb(f: Float): Float {
    METER_SCALE.zipWithNext { (d0, f0), (d1, f1) -> if (f <= f1) return d0 + (d1 - d0) * (f - f0) / (f1 - f0) }
    return 0f
}

/**
 * How loud the sound is at the playhead ([levelAt]): a bar alone, no words (the user, 2026-12-20), green, then yellow,
 * then red along its length, as most audio apps' meters, the zones faint where it doesn't reach. It rises at once and
 * falls back quickly.
 */
@Composable
fun LevelMeter(ed: EditorState, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val p = ed.project
    val waves = rememberWaves((p.clips.map { it.uri } + p.audio.map { it.uri }).distinct())
    var shown by remember { mutableFloatStateOf(0f) }
    // frame by frame while it plays or scrubs, or while the bar is still falling back; otherwise it waits, so a paused
    // editor isn't woken on every frame. Paused, it reads nothing: nothing's heard (it read the sound under the
    // playhead, and sat up the green, the user, 2026-12-20)
    LaunchedEffect(Unit) {
        var planFor: Project? = null; var plan: MeterPlan? = null
        snapshotFlow { ed.playing || ed.scrubbing }.collectLatest { live -> while (true) {
            withFrameMillis { }
            val proj = ed.project
            if (planFor !== proj) { planFor = proj; plan = meterPlan(proj) }
            val level = meterReading(live, proj, ed.playhead, waves, plan!!)
            // rises at once, falls back quickly (accurate over smooth, the user, 2026-12-20)
            // (close enough, it lands on the level: easing alone stops just short, a bar's width above silence)
            val eased = shown * 0.75f + level * 0.25f
            val next = if (level > shown || kotlin.math.abs(eased - level) < 0.001f) level else eased
            val settled = next == shown
            shown = next
            if (!live && settled) break
        } }
    }
    val green = androidx.compose.ui.graphics.Color(0xFF34C759); val yellow = androidx.compose.ui.graphics.Color(0xFFFFCC00); val red = androidx.compose.ui.graphics.Color(0xFFFF3B30)
    val rail = ui.cs.surfaceContainerHighest
    // (the level read only as it's drawn, and for a screen reader to the nearest 6 dB: read here, the meter was composed
    // again at every frame, the audit 2026-12-20)
    val spoken by remember { derivedStateOf { if (shown <= 0f) "Level: silent" else "Level ${(scaleDb(shown) / 6).roundToInt() * 6} decibels" } }
    val said = spoken // (read here: it changes a step at a time)
    Canvas(modifier.fillMaxWidth().height(10.dp).semantics { contentDescription = said }) {
        val h = size.height; val r = CornerRadius(h / 2)
        val y = size.width * alongScale(METER_YELLOW_DB); val rd = size.width * alongScale(METER_RED_DB)
        val w = size.width * shown
        val bar = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, h, r)) }
        drawRoundRect(rail, Offset.Zero, size, r)
        clipPath(bar) {
            fun zones(alpha: Float, upTo: Float) {
                drawRect(green.copy(alpha = alpha), Offset.Zero, Size(minOf(upTo, y), h))
                if (upTo > y) drawRect(yellow.copy(alpha = alpha), Offset(y, 0f), Size(minOf(upTo, rd) - y, h))
                if (upTo > rd) drawRect(red.copy(alpha = alpha), Offset(rd, 0f), Size(upTo - rd, h))
            }
            zones(0.18f, size.width) // where it doesn't reach: faint
            if (w > 0f) zones(1f, w)
        }
    }
}

/** To the start, back five seconds, play or pause (large), forward five seconds, and loop. */
@Composable
fun TransportRow(ed: EditorState, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val dur = ed.project.duration()
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { ed.playhead = 0 }) { Sym("skip_previous", 26f, ui.cs.onSurface, label = "To the start") }
        IconButton(onClick = { ed.playhead = (ed.playhead - 5000).coerceAtLeast(0) }) { Sym("replay_5", 26f, ui.cs.onSurface, label = "Back five seconds") }
        // (Play waits, greyed, till the preview has caught up with a move of the playhead: EditorState.previewReady)
        val can = dur > 0 && (ed.playing || ed.previewReady)
        val dim by androidx.compose.animation.core.animateFloatAsState(if (can) 1f else 0.38f, com.jlees.miedits.ui.common.Motion.enter(150), label = "play")
        Box(
            Modifier.size(60.dp).alpha(dim).clip(CircleShape).background(ui.cs.primaryContainer).touchable(enabled = can) { ed.playing = !ed.playing },
            contentAlignment = Alignment.Center,
        ) { Sym(if (ed.playing) "pause" else "play_arrow", 32f, ui.cs.onPrimaryContainer, label = if (ed.playing) "Pause" else if (can) "Play" else "Play, getting ready") }
        IconButton(onClick = { ed.playhead = (ed.playhead + 5000).coerceAtMost(dur) }) { Sym("forward_5", 26f, ui.cs.onSurface, label = "Forward five seconds") }
        IconButton(onClick = { ed.loop = !ed.loop }) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (ed.loop) ui.cs.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent), contentAlignment = Alignment.Center) {
                Sym(if (ed.loop) "repeat_on" else "repeat", 24f, if (ed.loop) ui.cs.onSecondaryContainer else ui.cs.onSurface, label = if (ed.loop) "Stop looping" else "Loop")
            }
        }
    }
}
