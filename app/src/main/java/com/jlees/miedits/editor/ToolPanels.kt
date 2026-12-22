// The panels that open above the editor Pill: one per tool (speed, volume, filter, transition, fades, pitch), More (the
// selected thing's other actions), Add, and Export. (The project's own settings are its menu, ui/ProjectMenu.kt.) Each is an EditorPanel, sliding up from
// the bottom; sliders change the edit live, and a whole drag undoes as one.
package com.jlees.miedits.editor

import com.jlees.miedits.ui.ProjectMenuContent
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.export.AudioFormat
import com.jlees.miedits.export.ExportOptions
import com.jlees.miedits.export.Exports
import com.jlees.miedits.export.Quality
import com.jlees.miedits.export.VideoFormat
import com.jlees.miedits.export.exportPlan
import com.jlees.miedits.export.n
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.*
import com.jlees.miedits.ui.settings.SectionHeader
import com.jlees.miedits.effects.Chips
import com.jlees.miedits.effects.Look
import com.jlees.miedits.effects.LookPanel
import com.jlees.miedits.effects.LookSection
import com.jlees.miedits.effects.LooksPage
import com.jlees.miedits.effects.toLook
import com.jlees.miedits.effects.SoundFx
import com.jlees.miedits.effects.SoundPanel
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.overlay.overlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** What the panels can ask the editor screen for (pickers, the recorder, export). */
class PanelActions(
    val pickClips: () -> Unit, val pickMusic: () -> Unit, val pickFromVideo: () -> Unit, val record: () -> Unit,
    val export: (ExportOptions) -> Unit,
    /** Pick a file to stand in for a missing one (its uri). */
    val relink: (String) -> Unit,
    /** Open a sound on a lane (its id) in the audio editor. */
    val editSound: (String) -> Unit = {},
    /** Over the video: words (asked for), a photo or video picked, captions from a subtitle file. */
    val addText: () -> Unit = {}, val pickOverlay: () -> Unit = {}, val pickCaptions: () -> Unit = {},
    /** The playhead's frame held as a photo; a clip (its id) played backwards. */
    val freeze: () -> Unit = {}, val reverse: (String) -> Unit = {},
    /** The playhead's frame saved as a picture (Settings' Save Frame). */
    val saveFrame: () -> Unit = {},
)

@Composable
fun ToolPanelContent(vm: EditsViewModel, ed: EditorState, shown: Tool, actions: PanelActions) {
    // inside the editor Pill (it grows round it); [shown] is the tool it was opened for, kept while the Pill shrinks back
    PillPanel(onClose = { ed.tool = null }) {
        when (shown) {
            Tool.ADD -> AddPanel(ed, actions)
            Tool.SPEED -> SpeedPanel(ed)
            Tool.VOLUME -> VolumePanel(ed)
            Tool.FILTER -> AdjustPanel(vm, ed)
            Tool.TRANSITION -> TransitionPanel(ed)
            Tool.MORE -> MorePanel(ed, actions)
            Tool.EXPORT -> ExportPanel(ed, actions)
            Tool.EFFECTS -> EffectsPanel(ed)
            Tool.STYLE -> com.jlees.miedits.overlay.StylePanel(ed)
            Tool.MASK -> com.jlees.miedits.overlay.MaskPanel(ed)
            Tool.STICKER -> com.jlees.miedits.overlay.StickerPanel(ed)
            // the project's own settings, as a panel like the others (the user, 2026-12-15: not a sheet of its own)
            Tool.SETTINGS -> ProjectMenuContent(vm, ed.project, act = { f: () -> Unit -> ed.tool = null; f() }, saveFrame = actions.saveFrame, compact = true)
        }
    }
}

// ---- helpers

private fun EditorState.clip(): Clip? = (selection as? Selection.Clip)?.let { s -> project.clips.firstOrNull { it.id == s.id } }
private fun EditorState.sound(): AudioClip? = (selection as? Selection.Sound)?.let { s -> project.audio.firstOrNull { it.id == s.id } }


/**
 * A slider (the shared one, as every panel's): moving it changes the edit live, letting go makes the whole drag one
 * undo; it snaps to [default] with a tick, and its value tapped is typed in.
 */
@Composable
private fun EditSlider(ed: EditorState, label: String, value: Float, range: ClosedFloatingPointRange<Float>, default: Float, format: (Float) -> String, onChange: (Float) -> Unit) =
    com.jlees.miedits.effects.LookSlider(label, value, range, format = format, default = default, onDone = { ed.endGesture() }, onChange = onChange)

private fun pct(f: Float) = "${Math.round(f * 100)}%"
private fun secsOf(s: Float) = "${n(Math.round(s * 10) / 10.0)}s"

// ---- the panels

@Composable
private fun AddPanel(ed: EditorState, a: PanelActions) {
    val video = ed.project.kind == Kind.VIDEO
    fun go(f: () -> Unit): () -> Unit = { ed.tool = null; f() }
    ActionStrip(if (video) listOfNotNull(
        PanelAction("video_library", "Clips", onClick = go(a.pickClips)),
        // (no Text, Voiceover or Record: the Pill has them, the user, 2026-12-17; no Sticker: an emoji goes in as Text)
        PanelAction("picture_in_picture", "Overlay", onClick = go(a.pickOverlay)).takeIf { ed.project.clips.isNotEmpty() },
        PanelAction("music_note", "Music", onClick = go(a.pickMusic)),
        PanelAction("audio_file", "Sound from Video", onClick = go(a.pickFromVideo)),
        PanelAction("closed_caption", "Captions", onClick = go(a.pickCaptions)).takeIf { ed.project.clips.isNotEmpty() },
    ) else listOf(
        PanelAction("library_music", "Audio File", onClick = go(a.pickClips)),
        // (a sound on a lane of its own, under the main track, played over it: layered, as a video's music; the user, 2026-12-20)
        PanelAction("music_note", "Audio Layer", onClick = go(a.pickMusic)),
        PanelAction("audio_file", "Sound from Video", onClick = go(a.pickFromVideo)),
    ))
}

@Composable
private fun SpeedPanel(ed: EditorState) {
    // a video over the video: its speed, as a clip's (the pitch kept)
    ed.overlay()?.takeIf { it.kind == OverlayKind.VIDEO }?.let { o ->
        PanelHeader("Speed", info = "Plays for ${clock(o.lengthMs)} at this speed. Its pitch stays the same.",
            trailing = { if (o.speed != 1f) ResetButton { ed.edit { setOverlaySpeed(o.id, 1f) } } })
        EditSlider(ed, "Speed", o.speed, MIN_SPEED..MAX_SPEED, 1f, { "${n((Math.round(it * 100) / 100.0))}×" }) { v -> ed.live { setOverlaySpeed(o.id, Math.round(v * 20) / 20f) } }
        return
    }
    val c = ed.clip(); val s = ed.sound()
    val speed = c?.speed ?: s?.speed ?: return
    val len = c?.length() ?: s!!.length()
    val warp = c?.warp ?: s!!.warp
    // (its pitch with it wherever there's sound, a video's clip and a sound on a lane as an audio project's clip: the user,
    // 2026-12-20, the two editors alike)
    val hasSound = c == null || c.hasAudio
    PanelHeader(if (hasSound) "Speed and Pitch" else "Speed",
        info = "Plays for ${clock(len)} at this speed. With Warp Audio its pitch follows the speed, as a tape's: higher when faster, lower when slower. Without it the pitch stays the same.",
        trailing = { if (speed != 1f) ResetButton { ed.edit { if (c != null) setSpeed(c.id, 1f) else setAudioSpeed(s!!.id, 1f) } } })
    EditSlider(ed, "Speed", speed, MIN_SPEED..MAX_SPEED, 1f, { "${n((Math.round(it * 100) / 100.0))}×" }) { v ->
        val snapped = Math.round(v * 20) / 20f
        ed.live { if (c != null) setSpeed(c.id, snapped) else setAudioSpeed(s!!.id, snapped) }
    }
    val ui = LocalUi.current
    // Warp Audio: the pitch goes with the speed, as a tape's (higher faster, lower slower)
    if (c == null || c.hasAudio) Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(14.dp))
            // (a switch to screen readers, as Dip Under Speech is: a plain click said nothing of it)
            .switchable(warp) { ed.edit { if (c != null) setWarp(c.id, !warp) else setAudioWarp(s!!.id, !warp) } }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt("Warp Audio", 15f, ui.cs.onSurface, ui.semibold, Modifier.weight(1f))
        com.jlees.miedits.ui.common.MiSwitch(warp)
    }
    // its pitch sits here too, with the speed it's so often changed alongside
    if (hasSound) { Spacer(Modifier.height(12.dp)); PitchSlider(ed, c?.pitch ?: s!!.pitch) { p -> if (c != null) setPitch(c.id, p) else setAudioPitch(s!!.id, p) } }
}

/**
 * Sound (the Pill's, once Volume): the volume on top, then the effects as Adjust lays out its own (SoundPanel: groups,
 * an effect, its strength; the user, 2026-12-16).
 */
@Composable
private fun VolumePanel(ed: EditorState) {
    val ui = LocalUi.current
    val c = ed.clip(); val s = ed.sound()
    // a video over the video: its own sound's volume and effects, as a clip's
    ed.overlay()?.takeIf { it.kind == OverlayKind.VIDEO }?.let { o -> return OverlayVolume(ed, o) }
    if (c != null && (!c.hasAudio || c.audioDetached)) {
        PanelHeader("Sound")
        Txt(if (!c.hasAudio) "This clip has no sound." else "Its sound is on its own lane: select it there.", 14f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(4.dp), lineHeight = 20f)
        return
    }
    // (a keyframed clip's where the playhead is, set there: its volume can change over it, the user, 2026-12-20)
    // (worked out as the playhead moves, but the panel drawn again only when the volume does: read straight, every frame
    // of playback rebuilt it, the audit 2026-12-20)
    val cId = c?.id; val sId = s?.id
    val volNow by androidx.compose.runtime.remember(cId, sId) {
        androidx.compose.runtime.derivedStateOf { cId?.let { ed.project.clipVolumeAt(it, ed.playhead) } ?: sId?.let { id -> ed.project.audio.firstOrNull { it.id == id }?.volume } }
    }
    val vol = volNow ?: return
    fun set(v: Float): Project.() -> Project = { if (c != null) setClipVolumeAt(c.id, ed.playhead, v) else setAudioVolume(s!!.id, v) }
    PanelHeader("Sound", trailing = {
        ResetButton(if (vol == 0f) "Unmute" else "Mute") { ed.edit(set(if (vol == 0f) 1f else 0f)) }
    })
    EditSlider(ed, "Volume", vol, 0f..2f, 1f, ::pct) { v -> ed.live(set(Math.round(v * 100) / 100f)) }
    // (on a keyframe: how its volume goes on to the next, as Framing's ease; the audio editor has no Framing)
    if (c != null) com.jlees.miedits.overlay.KeyEase(ed, c.id)
    // its effects, its fades among them (the sound's alone: from silence and back to it)
    val len = c?.length() ?: s!!.length()
    val fades = com.jlees.miedits.effects.SoundFades(c?.fadeInMs ?: s!!.fadeInMs, c?.fadeOutMs ?: s!!.fadeOutMs, minOf(len / 2, 10_000L)) { i, o ->
        ed.live { if (c != null) setFades(c.id, i, o) else setAudioFades(s!!.id, i, o) }
    }
    SoundPanel(c?.fx ?: s!!.fx, { f -> ed.live { setFx(c?.id, s?.id, f) } }, { ed.endGesture() }, Modifier.padding(top = 8.dp), fades)
    // a sound under a video (or a layer under an audio project's main track) can dip whenever that sound (speech) plays
    if (s != null) Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(14.dp)).switchable(s.duck) { on -> ed.edit { changeSound(s.id) { copy(duck = on) } } }.padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt("Dip Under Speech", 15f, ui.cs.onSurface, ui.semibold)
        InfoButton("Dip Under Speech", if (ed.project.kind == Kind.VIDEO) "Quieter whenever the video's own sound plays, so voices come through. Heard in the export."
            else "Quieter whenever the main track plays, so voices come through. Heard in the export.")
        Spacer(Modifier.weight(1f))
        MiSwitch(s.duck)
    }
}

/** A video over the video: its sound, as a clip's. */
@Composable
private fun OverlayVolume(ed: EditorState, o: Overlay) {
    val ui = LocalUi.current
    if (!o.hasAudio || o.audioDetached) { PanelHeader("Sound"); Txt(if (!o.hasAudio) "This video has no sound." else "Its sound is on its own lane: select it there.", 14f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(4.dp)); return }
    // (keyframed: where the playhead is, set there, as its place and opacity)
    val vol = o.at(ed.playhead).volume
    fun set(v: Float): Project.() -> Project = { changeOverlay(o.id) { placedAt(ed.playhead) { copy(volume = v) } } }
    PanelHeader("Sound", trailing = { ResetButton(if (vol == 0f) "Unmute" else "Mute") { ed.edit(set(if (vol == 0f) 1f else 0f)) } })
    EditSlider(ed, "Volume", vol, 0f..2f, 1f, ::pct) { v -> ed.live(set(Math.round(v * 100) / 100f)) }
    SoundPanel(o.fx, { f -> ed.live { changeOverlay(o.id) { copy(fx = f) } } }, { ed.endGesture() }, Modifier.padding(top = 8.dp))
}

/** A sound's effects: the selected clip's or sound's, or with nothing selected the whole sound's (an audio project's master). */
@Composable
private fun EffectsPanel(ed: EditorState) {
    // (the audio editor's alone: a video over the video's sound effects are in its Sound)
    val c = ed.clip(); val s = ed.sound()
    val fx = c?.fx ?: s?.fx ?: ed.project.fx
    PanelHeader(if (c != null || s != null) "Sound Effects" else "Whole Sound", trailing = { if (!fx.isNone) ResetButton { ed.edit { setFx(c?.id, s?.id, SoundFx()) } } })
    SoundPanel(fx, { f -> ed.live { setFx(c?.id, s?.id, f) } }, { ed.endGesture() })
}

private fun Project.setFx(clip: String?, sound: String?, f: SoundFx): Project = when {
    clip != null -> changeClip(clip) { copy(fx = f) }
    sound != null -> changeSound(sound) { copy(fx = f) }
    else -> copy(fx = f)
}

/**
 * A video clip's Adjust: Looks, then the same Light, Color, Curve, Mix, Grading, Effects and Detail as a photo's (the
 * shared effects/ panels), so a look reads the same on a photo and a clip. A clip saved with the old colour sliders
 * carries them over into its look the first time it's changed.
 */
@Composable
private fun AdjustPanel(vm: EditsViewModel, ed: EditorState) {
    val ctx = LocalContext.current
    // a video over the video: the same looks, on it
    ed.overlay()?.let { o ->
        var page by rememberSaveable { mutableIntStateOf(0) }
        // (named: the timeline that would show which one is away while this is open)
        PanelHeader("Adjust", trailing = { if (!o.look.isNone) ResetButton { ed.edit { changeOverlay(o.id) { copy(look = Look()) } } } })
        // its size, turn, opacity, green screen and crop: a page of its own, pinned first (as Auto was) so it reads as the
        // overlay's own, not a look (the user, 2026-12-19: its Pill is a clip's, its Style here); named as a clip's
        // (the user, 2026-12-20)
        val overlayPage = -1
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.jlees.miedits.effects.PinnedChip("Framing", "crop_rotate", page == overlayPage) { page = overlayPage }
            com.jlees.miedits.effects.NoneDivider(Modifier.fillMaxHeight())
            Chips(listOf("Looks") + com.jlees.miedits.effects.VIDEO_SECTIONS.map { it.label }, page, Modifier.weight(1f)) { page = it }
        }
        fun set(l: Look) = ed.live { changeOverlay(o.id) { copy(look = l) } }
        if (page == overlayPage) com.jlees.miedits.overlay.OverlayPage(ed)
        else if (page == 0) {
            val frame by produceState<android.graphics.Bitmap?>(null, o.uri, o.inMs) { value = withContext(Dispatchers.IO) {
                if (o.kind == OverlayKind.PHOTO) com.jlees.miedits.photo.PhotoRender.decode(ctx, o.uri, 320)
                else MediaFiles.frame(ctx, com.jlees.miedits.media.Proxies.copyOf(ctx, o.uri) ?: o.uri, o.inMs, 320) } }
            LooksPage(vm, o.look, frame, ::set) { ed.endGesture() }
        } else LookPanel(o.look, ::set, { ed.endGesture() }, listOf(com.jlees.miedits.effects.VIDEO_SECTIONS[page - 1]), basic = true)
        return
    }
    val c = ed.clip() ?: return
    val look = c.look
    var page by rememberSaveable { mutableIntStateOf(0) } // 0: Looks, then each section
    // the basics only (the user, 2026-12-15): looks, then light, colour, effects and detail's main settings
    val pages = listOf("Looks") + com.jlees.miedits.effects.VIDEO_SECTIONS.map { it.label }
    PanelHeader("Adjust", trailing = { if (!look.isNone) ResetButton { ed.edit { changeClip(c.id) { copy(look = Look()) } } } })
    // (no Auto: the user, 2026-12-16, didn't like how it looked on video)
    // its zoom and turn (any number of turns: spun between keyframes, the user, 2026-12-20), pinned first as an
    // overlay's own page is; two fingers on the preview do the same and move it
    val framingPage = -1
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.jlees.miedits.effects.PinnedChip("Framing", "crop_rotate", page == framingPage) { page = framingPage }
        com.jlees.miedits.effects.NoneDivider(Modifier.fillMaxHeight())
        Chips(pages, page, Modifier.weight(1f)) { page = it }
    }
    fun set(l: Look) = ed.live { changeClip(c.id) { copy(look = l) } }
    if (page == framingPage) FramingControls(ed, c)
    else if (page == 0) {
        // the looks' tiles show the clip's own first frame in each
        val frame by produceState<android.graphics.Bitmap?>(null, c.picture, c.inMs) { value = withContext(Dispatchers.IO) { frameOf(ctx, c) } }
        LooksPage(vm, look, frame, ::set) { ed.endGesture() }
    } else LookPanel(look, ::set, { ed.endGesture() }, listOf(com.jlees.miedits.effects.VIDEO_SECTIONS[page - 1]), basic = true)
}

/** A clip's zoom, place and turn where the playhead is, set there (into its keyframe there when it has keyframes). */
@Composable
private fun FramingControls(ed: EditorState, c: com.jlees.miedits.projects.Clip) {
    // (redrawn when the framing at the playhead changes, not at every frame of playback, the audit 2026-12-20)
    val plNow by androidx.compose.runtime.remember(c.id) {
        androidx.compose.runtime.derivedStateOf { ed.project.clipPlaceAt(c.id, ed.playhead) ?: ed.project.clips.firstOrNull { it.id == c.id }?.place }
    }
    val pl = plNow ?: c.place
    androidx.compose.runtime.DisposableEffect(Unit) { ed.clipFraming = true; onDispose { ed.clipFraming = false } }
    fun set(f: com.jlees.miedits.projects.Placement.() -> com.jlees.miedits.projects.Placement) = ed.live { placeClipAt(c.id, ed.playhead) { it.f() } }
    com.jlees.miedits.effects.LookSlider("Zoom", pl.scale, 0.2f..4f, format = { "${Math.round(it * 100)}%" }, default = 1f, typed = 0.2f..8f, onDone = { ed.endGesture() }) { v -> set { copy(scale = v) } }
    // where it sits in the frame, a share of the frame's width and height (the user, 2026-12-20: as an overlay's place;
    // two fingers on the preview do it too), as far as its zoom lets its edge reach
    val reach = maxOf(1.5f, 0.5f + pl.scale / 2)
    com.jlees.miedits.effects.LookSlider("Horizontal", pl.x, -1f..1f, format = { "${Math.round(it * 100)}%" }, default = 0f, typed = -reach..reach, onDone = { ed.endGesture() }) { v -> set { copy(x = v) } }
    com.jlees.miedits.effects.LookSlider("Vertical", pl.y, -1f..1f, format = { "${Math.round(it * 100)}%" }, default = 0f, typed = -reach..reach, onDone = { ed.endGesture() }) { v -> set { copy(y = v) } }
    val track = turnTrack(pl.rotation)
    com.jlees.miedits.effects.LookSlider("Rotate", pl.rotation, track, format = { "${Math.round(it)}°" }, default = (track.start + track.endInclusive) / 2,
        typed = -com.jlees.miedits.overlay.MAX_TURN..com.jlees.miedits.overlay.MAX_TURN, onDone = { ed.endGesture() }) { v -> set { copy(rotation = v) } }
    com.jlees.miedits.ui.common.SoftButton({ ed.edit { placeClipAt(c.id, ed.playhead) { it.copy(x = 0f, y = 0f) } } }, Modifier.padding(top = 8.dp)) {
        Txt("Center in Frame", 14f, LocalUi.current.cs.onSecondaryContainer, LocalUi.current.bold)
    }
    com.jlees.miedits.overlay.KeyEase(ed, c.id)
}

/**
 * The bubble at an end tapped (the user, 2026-12-19: transitions on either side of a clip, as between two): the video's
 * opening (from black into the first clip) or closing (the last to black), or an overlay's way in or out (from and to
 * nothing, in place of its Animate). Its kind, then how long.
 */
@Composable
private fun EdgeTransitionPanel(ed: EditorState, e: Selection.Edge) {
    val p = ed.project
    val o = p.overlays.firstOrNull { it.id == e.id }
    PanelHeader(if (e.start) "Transition In" else "Transition Out", info = if (o != null) "How it comes on (In) or goes off (Out). Play to see it."
        else "How the video starts (from black into its first clip) or ends (its last clip to black). Play to see it.")
    if (o != null) {
        val kind = if (e.start) o.animIn else o.animOut
        // (where it shows: the playhead to its start, or to where its way out begins)
        // (halfway through it, where the kind shows: at its very start it was all the way off)
        fun look() { ed.playhead = (if (e.start) o.startMs + o.animMs(true) / 2 else o.endMs - o.animMs(false) / 2).coerceIn(o.startMs, maxOf(o.startMs, o.endMs - 1)) }
        ActionStrip(com.jlees.miedits.projects.OverlayAnim.entries.map { a -> PanelAction(a.icon, a.label, on = kind == a) {
            ed.edit { changeOverlay(o.id) { if (e.start) copy(animIn = a) else copy(animOut = a) } }; look() } })
        if (kind != com.jlees.miedits.projects.OverlayAnim.NONE)
            EditSlider(ed, "Length", (o.animMs(e.start) / 1000f).coerceIn(0.1f, 2f), 0.1f..2f, com.jlees.miedits.projects.ANIM_MS / 1000f, ::secsOf) { v ->
                val ms = Math.round(v * 10) * 100L
                ed.live { changeOverlay(o.id) { if (e.start) copy(animInMs = ms) else copy(animOutMs = ms) } }
            }
        return
    }
    val c = p.clips.firstOrNull { it.id == e.id } ?: return
    val t = p.clipEdge(c.id, e.start) ?: return
    fun look() {
        val q = ed.project; val end = q.clipStarts().last() + q.clips.last().length()
        // (halfway through it, where the kind shows: at the very start it was all black)
        ed.playhead = (if (e.start) (q.edgeIn(true)?.ms ?: 0) / 2 else end - (q.edgeIn(false)?.ms ?: 0) / 2).coerceIn(0, maxOf(0, end - 1))
    }
    ActionStrip(TransitionKind.entries.map { k -> PanelAction(k.icon, k.label, on = t.kind == k) { ed.edit { setClipEdge(c.id, e.start, t.copy(kind = k)) }; look() } })
    if (t.kind != TransitionKind.CUT)
        EditSlider(ed, "Length", ((p.edgeIn(e.start)?.ms ?: t.ms) / 1000f).coerceIn(0.2f, 2f), 0.2f..2f, 0.5f, ::secsOf) { v -> ed.live { setClipEdge(c.id, e.start, t.copy(ms = Math.round(v * 10) * 100L)) } }
}

@Composable
private fun TransitionPanel(ed: EditorState) {
    (ed.selection as? Selection.Edge)?.let { return EdgeTransitionPanel(ed, it) }
    val ui = LocalUi.current
    // the join chosen (tapped in the gap, or a clip's More › Transition): the transition after its clip
    val c = (ed.selection as? Selection.Join)?.let { j -> ed.project.clips.firstOrNull { it.id == j.id } } ?: ed.clip() ?: return
    val i = ed.project.clips.indexOfFirst { it.id == c.id }
    // (an audio project's join: a crossfade or none, its length and what's heard, as a video's transition sounds; the
    // user, 2026-12-20: the audio editor as the video editor)
    val audio = ed.project.kind == Kind.AUDIO
    PanelHeader(if (audio) "Crossfade" else "Transition")
    if (i == ed.project.clips.lastIndex) {
        Txt("Add a clip after this one to choose how it turns into the next.", 14f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(4.dp), lineHeight = 20f)
        return
    }
    // the kinds side by side (the chosen one tinted), then how long, and the same everywhere if wanted
    // (an audio project's two as the same tiles: None and Crossfade, a sound's fade; the user, 2026-12-20)
    val kinds = if (audio) listOf(TransitionKind.CUT, TransitionKind.FADE) else TransitionKind.entries
    ActionStrip(kinds.map { k ->
        val on = if (audio && k == TransitionKind.FADE) c.transition.kind != TransitionKind.CUT else c.transition.kind == k
        PanelAction(k.icon, if (audio && k == TransitionKind.FADE) "Crossfade" else k.label, on = on) { ed.edit { setTransition(c.id, c.transition.copy(kind = k)) } }
    })
    if (c.transition.kind != TransitionKind.CUT) {
        val shown = ed.project.transitionAfter(i).ms
        // (the thumb where the length really is: a short clip caps it)
        EditSlider(ed, "Length", (shown / 1000f).coerceIn(0.2f, 2f), 0.2f..2f, 0.5f, ::secsOf) { v -> ed.live { setTransition(c.id, c.transition.copy(ms = (Math.round(v * 10) * 100L))) } }
        // what's heard over it: both blended, the first clip's till it ends, or the next clip's from its start
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("Sound", 13f, ui.cs.onSurface, ui.semibold, Modifier.padding(start = 4.dp, end = 8.dp))
            InfoButton("Sound", "Blend fades one clip's sound into the next's across the transition. Keep First plays the first clip's sound until the transition ends; Next Right Away starts the next clip's sound as the transition begins.")
            com.jlees.miedits.effects.Chips(TransitionSound.entries.map { it.label }, c.transition.sound.ordinal, Modifier.weight(1f)) { k ->
                ed.edit { setTransition(c.id, c.transition.copy(sound = TransitionSound.entries[k])) }
            }
        }
        com.jlees.miedits.ui.common.SoftButton({
            ed.edit { copy(clips = clips.mapIndexed { j, x -> if (j < clips.lastIndex) x.copy(transition = c.transition) else x }) }
            Notices.show("Used between every clip", done = true)
        }) { Txt("Apply to All", 14f, LocalUi.current.cs.primary, LocalUi.current.bold) }
    }
    // both clips keyframed: their framing can carry on across the join as one motion (Keyframes.kt's framingKeys)
    if (!audio && c.keys.isNotEmpty() && ed.project.clips[i + 1].keys.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt("Framing", 13f, ui.cs.onSurface, ui.semibold, Modifier.padding(start = 4.dp, end = 8.dp))
        InfoButton("Framing", "Smooth carries the zoom, move or turn on across the cut: from this clip's last keyframe to the next clip's first is one smooth motion, through the transition if there is one. Separate keeps each clip's framing to itself.")
        com.jlees.miedits.effects.Chips(listOf("Separate", "Smooth"), if (c.linkNext) 1 else 0, Modifier.weight(1f)) { k ->
            ed.edit { changeClip(c.id) { copy(linkNext = k == 1) } }
        }
    }
}

@Composable
private fun PitchSlider(ed: EditorState, pitch: Int, set: Project.(Int) -> Project) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { EditSlider(ed, "Pitch", pitch.toFloat(), -12f..12f, 0f, { Math.round(it).let { p -> if (p > 0) "+$p" else "$p" } }) { v -> ed.live { set(Math.round(v)) } } }
        InfoButton("Pitch", "In semitones, lower to higher: 12 is an octave. The speed stays the same.")
    }
}

/** Detach Sound's edit [f], and what it says: done, or why not (its volume keyframed: a lane's sound has one volume). */
internal fun detached(ed: EditorState, f: Project.() -> Project) {
    val before = ed.project
    ed.edit(f)
    if (ed.project == before) Notices.show("Take off its volume keyframes first: a sound on its own lane has one volume")
    else Notices.show("Sound detached", done = true)
}

@Composable
private fun MorePanel(ed: EditorState, a: PanelActions) {
    if (ed.selection is Selection.Overlay) return com.jlees.miedits.overlay.OverlayMorePanel(ed, freeze = a.freeze, reverse = a.reverse, relink = a.relink)
    val c = ed.clip(); val s = ed.sound()
    val video = ed.project.kind == Kind.VIDEO
    // Delete in the header, always in reach (at the end of a row of actions it had to be scrolled to)
    if (c == null && s == null) return
    PanelHeader(if (c != null) "Clip" else "Sound", trailing = {
        val ui = LocalUi.current
        com.jlees.miedits.ui.common.SoftButton(danger = true, onClick = {
            ed.tool = null
            if (c != null) ed.deleteWithUndo("Clip deleted") { deleteClip(c.id) } else ed.deleteWithUndo("Sound deleted") { deleteAudio(s!!.id) }
        }) { Sym("delete", 18f, ui.cs.onErrorContainer, Modifier.padding(end = 6.dp)); Txt("Delete", 14f, ui.cs.onErrorContainer, ui.bold) }
    })
    // its file was moved, deleted, or is on another phone (a backup): pick it again
    val ctx = LocalContext.current
    val uri = c?.uri ?: s!!.uri
    val missing by produceState(false, uri) { value = !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.jlees.miedits.media.MediaFiles.reachable(ctx, uri) } }
    // the trim handles' and the long press's buttons: trim to the playhead, move along the track
    fun trim(start: Boolean) {
        ed.tool = null
        val before = ed.project
        ed.edit { if (c != null) trimClipAt(c.id, ed.playhead, start) else trimSoundAt(s!!.id, ed.playhead, start) }
        if (ed.project == before) return Notices.show("Move the playhead inside it to trim")
        // a clip trimmed at its start still starts where it did: the playhead goes there, on the same moment of it
        if (c != null && start) ed.playhead = ed.project.clipStarts()[ed.project.clips.indexOfFirst { it.id == c.id }]
    }
    // its actions in one row, the most used first: a missing file's fix, then duplicating and trimming, then what
    // changes it (its transition, a frame held, backwards, mirrored, its sound apart), then moving it along
    val acts = ArrayList<PanelAction>()
    if (missing) acts += PanelAction("link_off", "Relink") { ed.tool = null; a.relink(uri) }
    acts += PanelAction("content_copy", "Duplicate") { ed.tool = null; ed.edit { if (c != null) duplicateClip(c.id) else duplicateAudio(s!!.id) } }
    acts += PanelAction("first_page", "Trim Start") { trim(true) }
    acts += PanelAction("last_page", "Trim End") { trim(false) }
    // (Speed and the audio editor are on the Pill, the user, 2026-12-17)
    if (c != null && video && !c.still) acts += PanelAction("photo_camera", "Freeze Frame") { a.freeze() }
    // (a sound backwards too, as a clip's and a video's over the video, the user, 2026-12-20)
    if ((c != null && !c.still) || s != null) acts += PanelAction("fast_rewind", "Reverse") { a.reverse(c?.id ?: s!!.id) }
    // a sound to the playhead: its drag on the timeline as a button (the audit, 2026-12-20)
    if (s != null) acts += PanelAction("my_location", "Move to Playhead") { ed.edit { moveAudio(s.id, ed.playhead) } }
    if (c != null && video && !c.still) acts += PanelAction("flip", "Mirror", on = c.crop.flipH) { ed.edit { changeClip(c.id) { copy(crop = crop.copy(flipH = !crop.flipH)) } } }
    // what shows round a clip or photo that doesn't fill the frame (the project's Background: black, blurred or a colour)
    if (c != null && video) acts += PanelAction("format_color_fill", "Background") { ed.selection = null; ed.tool = Tool.SETTINGS }
    if (c != null && video && c.hasAudio && !c.audioDetached) acts += PanelAction("call_split", "Detach Sound") { ed.tool = null; detached(ed) { detachAudio(c.id) } }
    // (no Reset Framing: the framed clip's own button over the preview; no Transition: tap the gap between clips)
    if (c != null) {
        val i = ed.project.clips.indexOfFirst { it.id == c.id }
        acts += PanelAction("arrow_back", "Move Left", enabled = i > 0) { ed.edit { moveClip(i, i - 1) } }
        acts += PanelAction("arrow_forward", "Move Right", enabled = i in 0 until ed.project.clips.lastIndex) { ed.edit { moveClip(i, i + 1) } }
    }
    ActionStrip(acts, rows = 2)
}

@Composable
private fun ExportPanel(ed: EditorState, a: PanelActions) {
    val ui = LocalUi.current
    val p = ed.project
    val video = p.kind == Kind.VIDEO
    var quality by rememberSaveable { mutableStateOf(Quality.STANDARD) }
    var vf by rememberSaveable { mutableStateOf(VideoFormat.MP4) }
    var af by rememberSaveable { mutableStateOf(AudioFormat.MP3) }
    var soundOnly by rememberSaveable { mutableStateOf(false) } // a video's sound alone
    var fps by rememberSaveable { mutableIntStateOf(0) } // frames a second; 0: Auto (the clips' and quality's)
    val o = ExportOptions(quality, vf, af, soundOnly = video && soundOnly, fps = fps)
    val job = Exports.current
    PanelHeader("Export")
    if (job != null) {
        Txt(if (job.projectId == p.id) "Exporting… ${Math.round(job.progress * 100)}%" else "Exporting ${job.name}…", 14f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(4.dp))
        LinearProgressIndicator({ job.progress }, Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp).height(4.dp).clip(RoundedCornerShape(2.dp)))
        val ctx = LocalContext.current
        // (another project's export: "Cancel" alone read as closing this panel, the usability audit 2026-12-21)
        com.jlees.miedits.ui.common.SoftButton({ Exports.cancel(ctx) }, Modifier.fillMaxWidth().height(48.dp), danger = true) { Txt(CANCEL_EXPORT, 15f, ui.cs.onErrorContainer, ui.bold) }
        return
    }
    if (video) ConnectedChoice(listOf("video" to "Video", "sound" to "Audio"), if (soundOnly) "sound" else "video") { soundOnly = it == "sound" }
    if (video && !soundOnly) {
        SectionHeader(null, "Quality")
        ConnectedChoice(Quality.entries.map { it.name to it.label }, quality.name) { quality = Quality.valueOf(it) }
        SectionHeader(null, "Format")
        ConnectedChoice(VideoFormat.entries.map { it.name to it.label }, vf.name) { vf = VideoFormat.valueOf(it) }
        // (a GIF has its own rate)
        if (vf != VideoFormat.GIF) {
            SectionHeader(null, "Frame Rate")
            ConnectedChoice(listOf("0" to "Auto", "24" to "24", "30" to "30", "60" to "60"), fps.toString()) { fps = it.toInt() }
        }
    } else {
        SectionHeader(null, "Format")
        ConnectedChoice(AudioFormat.entries.take(3).map { it.name to it.label }, af.name) { af = AudioFormat.valueOf(it) }
        Spacer(Modifier.height(8.dp))
        ConnectedChoice(AudioFormat.entries.drop(3).map { it.name to it.label }, af.name) { af = AudioFormat.valueOf(it) }
    }
    val plan = remember(p, o) { runCatching { exportPlan(p, o, { it }, "x") }.getOrNull() }
    if (plan != null) {
        val size = android.text.format.Formatter.formatShortFileSize(LocalContext.current, plan.estimateBytes)
        val shape = if (video && !soundOnly) "${if (vf == VideoFormat.GIF) "GIF" else "${plan.width}×${plan.height} · ${com.jlees.miedits.export.frameRate(p, quality, fps)} fps"} · " else ""
        Txt("About $size · $shape${clock(plan.totalMs)}", 13f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(start = 4.dp, top = 14.dp, bottom = 12.dp))
    }
    // the panel's one main action: a filled primary button
    Button({ ed.tool = null; ed.playing = false; a.export(o) }, Modifier.fillMaxWidth().height(52.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ui.cs.primary, contentColor = ui.cs.onPrimary)) {
        Sym("ios_share", 20f, ui.cs.onPrimary, Modifier.padding(end = 8.dp)); Txt("Export", 16f, ui.cs.onPrimary, ui.bold)
    }
}

@Composable
internal fun ResetButton(label: String = "Reset", onClick: () -> Unit) {
    val ui = LocalUi.current
    com.jlees.miedits.ui.common.SoftButton(onClick) { Txt(label, 14f, ui.cs.primary, ui.bold) }
}

/** A clip's first frame, small (a photo on the timeline: its picture), for Auto and the looks' tiles. */
private fun frameOf(ctx: android.content.Context, c: Clip): android.graphics.Bitmap? =
    // (a video from its preview copy when there is one: quick, and what the preview shows; as the timeline's pictures)
    if (c.still) com.jlees.miedits.photo.PhotoRender.decode(ctx, c.picture, 320) else MediaFiles.frame(ctx, com.jlees.miedits.media.Proxies.copyOf(ctx, c.uri) ?: c.uri, c.inMs, 320)

/** The Export panel's button while an export runs: it stops that export, whatever project it's of. */
internal const val CANCEL_EXPORT = "Cancel Export"
