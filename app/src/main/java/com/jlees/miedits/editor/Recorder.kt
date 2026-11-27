// Recording from the microphone: a voiceover under a video (at the playhead), or a new clip in an audio project. The
// recording is mi. Edits' own file (files/media/), deleted when no project uses it any more.
package com.jlees.miedits.editor

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedButton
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
        setAudioSource(MediaRecorder.AudioSource.MIC)
        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        setAudioSamplingRate(48000)
        setAudioEncodingBitRate(128_000)
        setOutputFile(file.path)
        prepare()
        start()
    }
    val startedAt = System.currentTimeMillis()
    fun stop(): File? = runCatching { rec.stop(); rec.release(); file }.getOrElse { rec.release(); file.delete(); null }
    fun cancel() { runCatching { rec.stop() }; rec.release(); file.delete() }
}

/**
 * The recorder, a panel up from the bottom while [open]: the time so far, Stop (keeps it: [onDone] gets the file) and Cancel.
 * It starts recording as it opens; a microphone that can't start says so and closes.
 */
@Composable
fun BoxScope.RecorderPanel(open: Boolean, onSize: (Int) -> Unit, title: String, onDone: (File?) -> Unit) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    var rec by remember { mutableStateOf<Recording?>(null) }
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        rec = runCatching { Recording(ctx) }.getOrNull()
        if (rec == null) { Notices.show("Couldn't start recording"); onDone(null); return@LaunchedEffect }
        while (rec != null) { elapsed = System.currentTimeMillis() - rec!!.startedAt; delay(250) } // whole seconds show
    }
    // leaving the app stops it, keeping what was recorded: Android silences the microphone for apps out of sight
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { rec?.let { r -> rec = null; onDone(r.stop()) } }
    DisposableEffect(Unit) { onDispose { rec?.cancel(); rec = null } }
    EditorPanel(open, onClose = { rec?.cancel(); rec = null; onDone(null) }, onSize = onSize, maxHeight = 400.dp) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(title, 16f, ui.cs.onSurface, ui.bold)
            Txt(clock(elapsed), 40f, ui.cs.onSurface, ui.extrabold, Modifier.padding(vertical = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedButton({ rec?.cancel(); rec = null; onDone(null) }, Modifier.height(48.dp)) { Txt("Cancel", 15f, ui.cs.primary, ui.bold) }
                // Stop: a big round button in the error colour, the record mark's
                Box(
                    Modifier.size(64.dp).clip(CircleShape).background(ui.cs.error).touchable { val f = rec?.stop(); rec = null; onDone(f) },
                    contentAlignment = Alignment.Center,
                ) { Sym("stop", 32f, ui.cs.onError, label = "Stop recording") }
            }
        }
    }
}
