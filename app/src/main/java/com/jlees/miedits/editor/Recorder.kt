// Recording from the microphone: a voiceover under a video (at the playhead), or a new clip in an audio project. The
// recording is mi. Edits' own file (files/media/), deleted when no project uses it any more.
package com.jlees.miedits.editor

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.clock
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.delay
import java.io.File

/** One recording in progress. */
private class Recording(ctx: Context) {
    val file: File = MediaFiles.newRecording(ctx)
    private val rec = (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()).apply {
        // a microphone that won't start (busy in a call, permission taken back): let go of it and the empty file
        try {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(48000)
            setAudioEncodingBitRate(128_000)
            setOutputFile(file.path)
            prepare()
            start()
        } catch (e: Exception) { release(); file.delete(); throw e }
    }
    val startedAt = System.currentTimeMillis()
    /** How loud it's been since last asked (0..1). */
    fun level(): Float = runCatching { rec.maxAmplitude / 32767f }.getOrDefault(0f).coerceIn(0f, 1f)
    fun stop(): File? = runCatching { rec.stop(); rec.release(); file }.getOrElse { rec.release(); file.delete(); null }
}

/**
 * The recorder, inside the editor Pill: ready to record (it doesn't start by itself), then the
 * time so far. Record starts it, Stop keeps it ([onDone] gets the file), Discard sets it aside behind an Undo. A microphone that can't
 * start says so.
 */
@Composable
fun RecorderContent(title: String, info: String, onStart: () -> Unit = {}, onDone: (File?) -> Unit) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    var rec by remember { mutableStateOf<Recording?>(null) }
    var elapsed by remember { mutableLongStateOf(0L) }
    // the time so far, and how loud the microphone's hearing it (a bar every 80ms, the newest at the right)
    val levels = remember { androidx.compose.runtime.mutableStateListOf<Float>() }
    LaunchedEffect(rec) {
        val r = rec ?: return@LaunchedEffect
        levels.clear()
        while (rec === r) {
            elapsed = System.currentTimeMillis() - r.startedAt
            levels.add(kotlin.math.sqrt(r.level())); if (levels.size > LEVEL_BARS) levels.removeAt(0)
            delay(80)
        }
    }
    fun start() {
        rec = runCatching { Recording(ctx) }.getOrNull()
        if (rec == null) Notices.show("Couldn't start recording") else onStart()
    }
    fun stop() { val f = rec?.stop(); rec = null; onDone(f) }
    // Discard mid-take keeps the take aside behind an Undo (it sat where Close was: one tap lost a voiceover, the
    // usability audit 2026-12-21); Close before a take just puts the recorder away
    fun cancel() { val f = rec?.stop(); rec = null; onDone(null); discardedTake(f, onDone)?.let { Notices.current = it } }
    // putting it away (Back, the handle) during a take stops and keeps it: only Cancel throws a recording away
    fun leave() { if (rec != null) stop() else cancel() }
    // leaving the app stops it, keeping what was recorded: Android silences the microphone for apps out of sight
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { rec?.let { r -> rec = null; onDone(r.stop()) } }
    // and so does the editor closing round it (its back arrow, the Pill's swipe up)
    DisposableEffect(Unit) { onDispose { rec?.let { r -> rec = null; onDone(r.stop()) } } }
    val recording = rec != null
    androidx.activity.compose.BackHandler { leave() }
    // inside the editor Pill, which grows round it: what it records (an ⓘ for more), how loud it's hearing it, then
    // Cancel, the big Record (a red dot) or Stop (a square), and the time
    PillPanel(onClose = ::leave) {
        PanelHeader(title, info = info)
        val bar = if (recording) ui.cs.error else ui.cs.outlineVariant
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 4.dp)
            .semantics { contentDescription = if (recording) "Microphone level" else "Not recording" }) {
            val step = size.width / LEVEL_BARS; val mid = size.height / 2
            for (i in 0 until LEVEL_BARS) {
                val v = levels.getOrNull(i - (LEVEL_BARS - levels.size)) ?: 0f
                val hh = maxOf(1.5.dp.toPx(), v * size.height / 2)
                drawLine(bar, androidx.compose.ui.geometry.Offset(i * step + step / 2, mid - hh), androidx.compose.ui.geometry.Offset(i * step + step / 2, mid + hh), step * 0.5f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                com.jlees.miedits.ui.common.SoftButton(::cancel, danger = recording) { Txt(if (recording) "Discard" else "Close", 15f, if (recording) ui.cs.onErrorContainer else ui.cs.primary, ui.bold) }
            }
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(ui.cs.error).touchable { if (recording) stop() else start() },
                contentAlignment = Alignment.Center,
            ) {
                if (recording) Sym("stop", 34f, ui.cs.onError, label = "Stop recording")
                else Box(Modifier.size(28.dp).clip(CircleShape).background(ui.cs.onError).semantics { contentDescription = "Start recording" })
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Txt(clock(elapsed), 24f, if (recording) ui.cs.error else ui.cs.onSurfaceVariant, ui.extrabold, Modifier.padding(end = 8.dp), scaled = false)
            }
        }
    }
}

/**
 * A take thrown away mid-recording: "Recording discarded · Undo", which puts [file] in as Stop would ([keep]). Left, it
 * belongs to no project, so the media cleaner takes it.
 */
internal fun discardedTake(file: File?, keep: (File) -> Unit): com.jlees.miedits.ui.common.Undo? =
    file?.let { f -> com.jlees.miedits.ui.common.Undo("Recording discarded") { if (f.exists()) keep(f) } }

/** How many level bars the recorder shows (about 3 seconds of them). */
private const val LEVEL_BARS = 40
