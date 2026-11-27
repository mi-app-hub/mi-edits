// The panels that open above the editor Pill: one per tool (speed, volume, filter, transition, fades, pitch), More (the
// selected thing's other actions), Add, the project's own settings, and Export. Each is an EditorPanel, sliding up from
// the bottom; sliders change the edit live, and a whole drag undoes as one.
package com.jlees.miedits.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.export.AudioFormat
import com.jlees.miedits.export.ExportOptions
import com.jlees.miedits.export.Exports
import com.jlees.miedits.export.Quality
import com.jlees.miedits.export.VideoFormat
import com.jlees.miedits.export.exportPlan
import com.jlees.miedits.export.n
import com.jlees.miedits.home.MenuRow
import com.jlees.miedits.home.rememberCover
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.ChoiceRow
import com.jlees.miedits.ui.aspectUse
import com.jlees.miedits.ui.common.*
import com.jlees.miedits.ui.settings.SectionHeader

/** What the panels can ask the editor screen for (pickers, the recorder, export). */
class PanelActions(
    val pickClips: () -> Unit, val pickMusic: () -> Unit, val pickFromVideo: () -> Unit, val record: () -> Unit,
    val export: (ExportOptions) -> Unit,
    /** Pick a file to stand in for a missing one (its uri). */
    val relink: (String) -> Unit,
)

@Composable
fun BoxScope.ToolPanel(vm: EditsViewModel, ed: EditorState, maxHeight: androidx.compose.ui.unit.Dp, onSize: (Int) -> Unit, actions: PanelActions) {
    // what's shown stays while it slides away
    var shown by remember { mutableStateOf(ed.tool) }
    if (ed.tool != null) shown = ed.tool
    EditorPanel(ed.tool != null, onClose = { ed.tool = null }, onSize = onSize, maxHeight = maxHeight, start = { UndoRedo(ed) }) {
        when (shown) {
            Tool.ADD -> AddPanel(ed, actions)
            Tool.SPEED -> SpeedPanel(ed)
            Tool.VOLUME -> VolumePanel(ed)
            Tool.FILTER -> FilterPanel(ed)
            Tool.TRANSITION -> TransitionPanel(ed)
            Tool.FADES -> FadesPanel(ed)
            Tool.PITCH -> PitchPanel(ed)
            Tool.MORE -> MorePanel(ed, actions)
            Tool.PROJECT -> ProjectPanel(vm, ed)
            Tool.EXPORT -> ExportPanel(ed, actions)
            null -> {}
        }
    }
}

// ---- helpers

private fun EditorState.clip(): Clip? = (selection as? Selection.Clip)?.let { s -> project.clips.firstOrNull { it.id == s.id } }
private fun EditorState.sound(): AudioClip? = (selection as? Selection.Sound)?.let { s -> project.audio.firstOrNull { it.id == s.id } }

@Composable
private fun PanelTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
    val ui = LocalUi.current
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(text, 16f, ui.cs.onSurface, ui.bold, Modifier.weight(1f), maxLines = 1)
        trailing?.invoke()
    }
}

/** A slider with its name and value: moving it changes the edit live; letting go makes the whole drag one undo. */
@Composable
private fun EditSlider(ed: EditorState, label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onChange: (Float) -> Unit) {
    val ui = LocalUi.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(label, 14f, ui.cs.onSurface, ui.semibold, Modifier.weight(1f))
            Txt(valueText, 14f, ui.cs.onSurfaceVariant, ui.bold, scaled = false)
        }
        Slider(value, onChange, valueRange = range, steps = steps, onValueChangeFinished = { ed.endGesture() })
    }
}

private fun pct(f: Float) = "${Math.round(f * 100)}%"
private fun signed(f: Float) = Math.round(f * 100).let { if (it > 0) "+$it" else "$it" }
private fun secs(ms: Long) = "${n(ms / 1000.0)}s"

// ---- the panels

@Composable
private fun AddPanel(ed: EditorState, a: PanelActions) {
    val video = ed.project.kind == Kind.VIDEO
    PanelTitle("Add")
    if (video) {
        MenuRow("video_library", "Clips") { ed.tool = null; a.pickClips() }
        MenuRow("music_note", "Music") { ed.tool = null; a.pickMusic() }
        MenuRow("audio_file", "Sound from a Video") { ed.tool = null; a.pickFromVideo() }
        MenuRow("mic", "Voiceover") { ed.tool = null; a.record() }
    } else {
        MenuRow("library_music", "Audio File") { ed.tool = null; a.pickClips() }
        MenuRow("audio_file", "Sound from a Video") { ed.tool = null; a.pickFromVideo() }
        MenuRow("mic", "Record") { ed.tool = null; a.record() }
    }
}

@Composable
private fun SpeedPanel(ed: EditorState) {
    val c = ed.clip(); val s = ed.sound()
    val speed = c?.speed ?: s?.speed ?: return
    PanelTitle(if (c != null && ed.project.kind == Kind.AUDIO) "Speed and Pitch" else "Speed", trailing = { if (speed != 1f) ResetButton { ed.edit { if (c != null) setSpeed(c.id, 1f) else setAudioSpeed(s!!.id, 1f) } } })
    EditSlider(ed, if (c?.hasVideo == true) "Slow Motion to Fast" else "Slower to Faster", "${n(speed.toDouble())}×", speed, MIN_SPEED..MAX_SPEED) { v ->
        val snapped = Math.round(v * 20) / 20f
        ed.live { if (c != null) setSpeed(c.id, snapped) else setAudioSpeed(s!!.id, snapped) }
    }
    val len = c?.length() ?: s!!.length()
    Txt("Plays for ${clock(len)}. The pitch stays the same.", 13f, LocalUi.current.cs.onSurfaceVariant, LocalUi.current.regular, Modifier.padding(start = 4.dp, top = 4.dp), lineHeight = 18f)
    // an audio project's clip: its pitch sits here too, with the speed it's so often changed alongside
    if (c != null && ed.project.kind == Kind.AUDIO) { Spacer(Modifier.height(12.dp)); PitchSlider(ed, c) }
}

@Composable
private fun VolumePanel(ed: EditorState) {
    val ui = LocalUi.current
    val c = ed.clip(); val s = ed.sound()
    if (c != null && (!c.hasAudio || c.audioDetached)) {
        PanelTitle("Volume")
        Txt(if (!c.hasAudio) "This clip has no sound." else "This clip's sound is on its own lane now. Select it there to change its volume.", 14f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(4.dp), lineHeight = 20f)
        return
    }
    val vol = c?.volume ?: s?.volume ?: return
    PanelTitle("Volume", trailing = {
        ResetButton(if (vol == 0f) "Unmute" else "Mute") { ed.edit { val v = if (vol == 0f) 1f else 0f; if (c != null) setVolume(c.id, v) else setAudioVolume(s!!.id, v) } }
    })
    EditSlider(ed, "Volume", pct(vol), vol, 0f..2f) { v -> ed.live { if (c != null) setVolume(c.id, Math.round(v * 100) / 100f) else setAudioVolume(s!!.id, Math.round(v * 100) / 100f) } }
}

@Composable
private fun FilterPanel(ed: EditorState) {
    val c = ed.clip() ?: return
    val a = c.adjust
    PanelTitle("Filter", trailing = { if (!a.isNone) ResetButton { ed.edit { setAdjust(c.id, Adjust()) } } })
    fun set(f: Adjust.(Float) -> Adjust) = { v: Float -> ed.live { setAdjust(c.id, a.f(Math.round(v * 100) / 100f)) } }
    EditSlider(ed, "Brightness", signed(a.brightness), a.brightness, -1f..1f, onChange = set { copy(brightness = it) })
    EditSlider(ed, "Contrast", signed(a.contrast), a.contrast, -1f..1f, onChange = set { copy(contrast = it) })
    EditSlider(ed, "Saturation", signed(a.saturation), a.saturation, -1f..1f, onChange = set { copy(saturation = it) })
    EditSlider(ed, "Warmth", signed(a.warmth), a.warmth, -1f..1f, onChange = set { copy(warmth = it) })
    EditSlider(ed, "Tint", signed(a.tint), a.tint, -1f..1f, onChange = set { copy(tint = it) })
}

@Composable
private fun TransitionPanel(ed: EditorState) {
    val ui = LocalUi.current
    val c = ed.clip() ?: return
    val i = ed.project.clips.indexOfFirst { it.id == c.id }
    PanelTitle("Transition")
    if (i == ed.project.clips.lastIndex) {
        Txt("Add a clip after this one to choose how it turns into the next.", 14f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(4.dp), lineHeight = 20f)
        return
    }
    TransitionKind.entries.forEach { k ->
        ChoiceRow(k.icon, k.label, null, on = c.transition.kind == k) { ed.edit { setTransition(c.id, c.transition.copy(kind = k)) } }
    }
    if (c.transition.kind != TransitionKind.CUT) {
        val shown = ed.project.transitionAfter(i).ms
        EditSlider(ed, "Length", secs(shown), c.transition.ms / 1000f, 0.2f..2f) { v -> ed.live { setTransition(c.id, c.transition.copy(ms = (Math.round(v * 10) * 100L))) } }
    }
}

@Composable
private fun FadesPanel(ed: EditorState) {
    val c = ed.clip(); val s = ed.sound()
    val len = c?.length() ?: s?.length() ?: return
    val fin = c?.fadeInMs ?: s!!.fadeInMs; val fout = c?.fadeOutMs ?: s!!.fadeOutMs
    val max = (minOf(len / 2, 10_000L) / 1000f).coerceAtLeast(0.1f)
    PanelTitle("Fades", trailing = { if (fin > 0 || fout > 0) ResetButton { ed.edit { if (c != null) setFades(c.id, 0, 0) else setAudioFades(s!!.id, 0, 0) } } })
    fun set(inMs: Long, outMs: Long) = ed.live { if (c != null) setFades(c.id, inMs, outMs) else setAudioFades(s!!.id, inMs, outMs) }
    EditSlider(ed, "Fade In", secs(fin), (fin / 1000f).coerceAtMost(max), 0f..max) { v -> set(Math.round(v * 10) * 100L, fout) }
    EditSlider(ed, "Fade Out", secs(fout), (fout / 1000f).coerceAtMost(max), 0f..max) { v -> set(fin, Math.round(v * 10) * 100L) }
    val ui = LocalUi.current
    Txt("The preview plays without fades; you'll hear them in the export.", 13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(start = 4.dp, top = 4.dp), lineHeight = 18f)
}

@Composable
private fun PitchPanel(ed: EditorState) {
    val c = ed.clip() ?: return
    PanelTitle("Pitch", trailing = { if (c.pitch != 0) ResetButton { ed.edit { setPitch(c.id, 0) } } })
    PitchSlider(ed, c)
}

@Composable
private fun PitchSlider(ed: EditorState, c: Clip) {
    EditSlider(ed, "Pitch", if (c.pitch > 0) "+${c.pitch}" else "${c.pitch}", c.pitch.toFloat(), -12f..12f, steps = 23) { v -> ed.live { setPitch(c.id, Math.round(v)) } }
    Txt("In semitones, lower to higher; 12 is an octave. The speed stays the same.", 13f, LocalUi.current.cs.onSurfaceVariant, LocalUi.current.regular, Modifier.padding(start = 4.dp, top = 4.dp), lineHeight = 18f)
}

@Composable
private fun MorePanel(ed: EditorState, a: PanelActions) {
    val c = ed.clip(); val s = ed.sound()
    val video = ed.project.kind == Kind.VIDEO
    PanelTitle(if (c != null) c.name else s?.name ?: return)
    // its file was moved, deleted, or is on another phone (a backup): pick it again
    val ctx = LocalContext.current
    val uri = c?.uri ?: s!!.uri
    val missing by produceState(false, uri) { value = !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.jlees.miedits.media.MediaFiles.reachable(ctx, uri) } }
    if (missing) MenuRow("link_off", "Relink") { ed.tool = null; a.relink(uri) }
    // the trim handles' and the long press's buttons: trim to the playhead, move along the track
    fun trim(start: Boolean) {
        ed.tool = null
        val before = ed.project
        ed.edit { if (c != null) trimClipAt(c.id, ed.playhead, start) else trimSoundAt(s!!.id, ed.playhead, start) }
        if (ed.project == before) return Notices.show("Move the playhead inside it to trim")
        // a clip trimmed at its start still starts where it did: the playhead goes there, on the same moment of it
        if (c != null && start) ed.playhead = ed.project.clipStarts()[ed.project.clips.indexOfFirst { it.id == c.id }]
    }
    MenuRow("first_page", "Trim Start to Playhead") { trim(true) }
    MenuRow("last_page", "Trim End to Playhead") { trim(false) }
    if (c != null) {
        val i = ed.project.clips.indexOfFirst { it.id == c.id }
        if (i > 0) MenuRow("arrow_back", "Move Left") { ed.edit { moveClip(i, i - 1) } }
        if (i in 0 until ed.project.clips.lastIndex) MenuRow("arrow_forward", "Move Right") { ed.edit { moveClip(i, i + 1) } }
        if (video) {
            MenuRow("swap_horiz", "Transition") { ed.tool = Tool.TRANSITION }
            if (c.hasAudio && !c.audioDetached) MenuRow("call_split", "Detach Audio") { ed.tool = null; ed.edit { detachAudio(c.id) }; Notices.show("Audio detached", done = true) }
        } else MenuRow("graphic_eq", "Pitch") { ed.tool = Tool.PITCH }
        MenuRow("content_copy", "Duplicate") { ed.tool = null; ed.edit { duplicateClip(c.id) } }
        MenuRow("delete", "Delete", danger = true) { ed.tool = null; ed.deleteWithUndo("Clip deleted") { deleteClip(c.id) } }
    } else if (s != null) {
        MenuRow("delete", "Delete", danger = true) { ed.tool = null; ed.deleteWithUndo("Sound deleted") { deleteAudio(s.id) } }
    }
}

/**
 * The project as a whole: its cover and name (tap to rename), what it is, its shape (a video) or loudness (audio), and
 * deleting it.
 */
@Composable
private fun ProjectPanel(vm: EditsViewModel, ed: EditorState) {
    val ui = LocalUi.current
    val p = ed.project
    val video = p.kind == Kind.VIDEO
    val cover = rememberCover(p)
    // the header: the cover in a rounded tile, the name and what it is
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).touchable { vm.ask = Ask.RenameProject(p.id) }.padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(ui.cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            cover?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                ?: Sym(if (video) "movie" else "graphic_eq", 28f, ui.cs.onSurfaceVariant)
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Txt(p.name, 17f, ui.cs.onSurface, ui.bold, maxLines = 1)
            val n = p.clips.size + p.audio.size
            Txt("${if (video) "Video" else "Audio"} · ${clock(p.duration())} · ${if (n == 1) "1 clip" else "$n clips"}", 13f, ui.cs.onSurfaceVariant, ui.regular, maxLines = 1)
        }
        Sym("edit", 20f, ui.cs.onSurfaceVariant, Modifier.padding(end = 8.dp), label = "Rename")
    }
    if (video) {
        SectionHeader(null, "Shape")
        Aspect.entries.forEach { a -> ChoiceRow(null, a.label, aspectUse(a), shape = a, on = p.aspect == a) { ed.edit { copy(aspect = a) } } }
    } else {
        SectionHeader(null, "Sound")
        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(ui.cs.surfaceContainerHighest)) {
            com.jlees.miedits.ui.settings.SwitchItem("auto_fix_high", "Even Out Loudness", "Makes the export about as loud as podcasts and music apps", p.normalize) { on -> ed.edit { copy(normalize = on) } }
        }
    }
    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp), color = ui.cs.outlineVariant)
    MenuRow("delete", "Delete Project", danger = true) { ed.tool = null; vm.trash(p.id) }
}

@Composable
private fun ExportPanel(ed: EditorState, a: PanelActions) {
    val ui = LocalUi.current
    val p = ed.project
    val video = p.kind == Kind.VIDEO
    var quality by rememberSaveable { mutableStateOf(Quality.STANDARD) }
    var vf by rememberSaveable { mutableStateOf(VideoFormat.MP4) }
    var af by rememberSaveable { mutableStateOf(AudioFormat.MP3) }
    val o = ExportOptions(quality, vf, af)
    val job = Exports.current
    PanelTitle("Export")
    if (job != null) {
        Txt(if (job.projectId == p.id) "Exporting… ${Math.round(job.progress * 100)}%" else "Exporting ${job.name}…", 14f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(4.dp))
        LinearProgressIndicator({ job.progress }, Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp).height(4.dp).clip(RoundedCornerShape(2.dp)))
        val ctx = LocalContext.current
        OutlinedButton({ Exports.cancel(ctx) }, Modifier.fillMaxWidth().height(48.dp)) { Txt("Cancel", 15f, ui.cs.primary, ui.bold) }
        return
    }
    if (video) {
        SectionHeader(null, "Quality")
        ConnectedChoice(Quality.entries.map { it.name to it.label }, quality.name) { quality = Quality.valueOf(it) }
        SectionHeader(null, "Format")
        ConnectedChoice(VideoFormat.entries.map { it.name to it.label }, vf.name) { vf = VideoFormat.valueOf(it) }
    } else {
        SectionHeader(null, "Format")
        ConnectedChoice(AudioFormat.entries.take(3).map { it.name to it.label }, af.name) { af = AudioFormat.valueOf(it) }
        Spacer(Modifier.height(8.dp))
        ConnectedChoice(AudioFormat.entries.drop(3).map { it.name to it.label }, af.name) { af = AudioFormat.valueOf(it) }
    }
    val plan = remember(p, o) { runCatching { exportPlan(p, o, { it }, "x") }.getOrNull() }
    if (plan != null) {
        val size = plan.estimateBytes.let { if (it > 1_000_000) "${it / 1_000_000} MB" else "${maxOf(1, it / 1000)} KB" }
        val shape = if (video) "${if (vf == VideoFormat.GIF) "GIF" else "${plan.width}×${plan.height}"} · " else ""
        Txt("About $size · $shape${clock(plan.totalMs)}", 13f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(start = 4.dp, top = 14.dp, bottom = 12.dp))
    }
    // the panel's one main action: a filled primary button
    Button({ ed.tool = null; ed.playing = false; a.export(o) }, Modifier.fillMaxWidth().height(52.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ui.cs.primary, contentColor = ui.cs.onPrimary)) {
        Sym("ios_share", 20f, ui.cs.onPrimary, Modifier.padding(end = 8.dp)); Txt("Export", 16f, ui.cs.onPrimary, ui.bold)
    }
}

@Composable
private fun ResetButton(label: String = "Reset", onClick: () -> Unit) {
    val ui = LocalUi.current
    androidx.compose.material3.TextButton(onClick) { Txt(label, 14f, ui.cs.primary, ui.bold) }
}
