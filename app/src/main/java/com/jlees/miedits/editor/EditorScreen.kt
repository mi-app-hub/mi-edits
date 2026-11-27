// An open project. A video: the preview on top, then the project's name and the playhead's time on a bar that's also
// the divider (drag it to give the timeline more or less room), the timeline (it keeps the height you gave it and
// scrolls), and the full-width editor Pill at the bottom. An audio project: no picture, so its one track is a big
// waveform instead. Panels slide up from the bottom and the editor shrinks above them, so the preview and timeline stay
// usable. No top bar: Back (or swiping the Pill up) closes a panel, then the selection, then the project.
package com.jlees.miedits.editor

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.export.Destination
import com.jlees.miedits.export.ExportOptions
import com.jlees.miedits.export.Exports
import com.jlees.miedits.export.safeName
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.*

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AnimatedVisibilityScope.EditorScreen(vm: EditsViewModel, ed: EditorState, statusDp: Float, navDp: Float, enter: EnterTransition, exit: ExitTransition) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val p = ed.project
    val video = p.kind == Kind.VIDEO
    var recording by remember { mutableStateOf(false) }

    // ---- the system's pickers: clips for the main track, music, a video's sound, and where to save (when asked)
    val pickClips = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addMedia(it) }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addMedia(it, asSound = video, soundKind = AudioKind.MUSIC) }
    val pickFromVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> vm.addMedia(listOf(u), asSound = video, soundKind = AudioKind.MUSIC) } }
    var relinking by remember { mutableStateOf<String?>(null) }
    val pickRelink = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> val from = relinking; relinking = null; if (u != null && from != null) vm.relink(from, u) }
    var pendingExport by remember { mutableStateOf<ExportOptions?>(null) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val o = pendingExport; pendingExport = null
        if (uri != null && o != null) vm.export(o, Destination.File(uri))
    }
    fun launchClips() = pickClips.launch(if (video) arrayOf("video/*", "audio/*") else arrayOf("audio/*", "video/*"))
    // a new project opens straight onto its picker
    LaunchedEffect(Unit) { if (vm.pickOnOpen) { vm.pickOnOpen = false; launchClips() } }

    // ---- the microphone: asked the first time Record is used, in a mi. dialog first, then Android's
    val micAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) recording = true else Notices.show("Microphone access is off", long = true)
    }
    fun record() {
        ed.playing = false
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) recording = true
        else vm.ask = Ask.Alert("Allow mi. Edits to use the microphone?", "It's used to record voiceovers and sounds. Recordings stay on your phone.", "Allow", cancel = "Not Now") { micAsk.launch(Manifest.permission.RECORD_AUDIO) }
    }

    // the export's notification (Android 13+): asked the first time something is exported, in a mi. dialog first. The
    // export runs either way; the notification just stays hidden without it
    val notifyAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33 || vm.settings.notifyAsked) return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        vm.updateSettings { copy(notifyAsked = true) }
        vm.ask = Ask.Alert("Allow mi. Edits to show export progress?", "A notification shows how an export is going while you use other apps, and when it's saved.", "Allow", cancel = "Not Now") {
            notifyAsk.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun export(o: ExportOptions) {
        askNotifications()
        val to = vm.destination()
        if (to != null) vm.export(o, to)
        else {
            pendingExport = o
            val ext = if (!video) o.audio.ext else o.video.ext
            saveAs.launch("${safeName(p.name)}.$ext")
        }
    }
    val actions = remember(ed) { PanelActions(::launchClips, { pickMusic.launch(arrayOf("audio/*")) }, { pickFromVideo.launch(arrayOf("video/*")) }, ::record, ::export, { from -> relinking = from; pickRelink.launch(arrayOf("video/*", "audio/*")) }) }

    BackHandler {
        when {
            recording -> {}
            ed.tool != null -> ed.tool = null
            ed.selection != null -> ed.selection = null
            else -> { ed.playing = false; vm.closeEditor() }
        }
    }
    // a tool open for something no longer selected closes (the clip was deleted, the selection cleared)
    LaunchedEffect(ed.selection) {
        val needsSelection = ed.tool !in listOf(null, Tool.ADD, Tool.EXPORT, Tool.PROJECT)
        if (needsSelection && ed.selection == null) ed.tool = null
        if (ed.selection != null && ed.tool in listOf(Tool.ADD, Tool.EXPORT, Tool.PROJECT)) ed.tool = null
    }

    // how far a swipe up on the Pill has taken the editor back to the projects (0..1): it shrinks away under the finger
    val closing = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    var panelPx by remember { mutableIntStateOf(0) }  // the open panel's height (0 none): the editor ends above it
    var recorderPx by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val bottomDp = maxOf(navDp + 90f, maxOf(panelPx, recorderPx) / density.density)
    val bottom by androidx.compose.animation.core.animateFloatAsState(bottomDp, Motion.noBounce(), label = "editor bottom")
    // the timeline's height, as its divider was last dragged (kept between projects); the preview takes the rest
    var timelineDp by remember { mutableFloatStateOf(vm.settings.editorTimelineDp.takeIf { it > 0 }?.toFloat() ?: 230f) }
    // 0 → 1 as the editor opens (1 → 0 as it closes): its Pill comes out of the home bar's Pill over this
    val open by transition.animateFloat(
        transitionSpec = { if (targetState == EnterExitState.Visible) Motion.enter(300) else Motion.exit(180) }, label = "editor open",
    ) { if (it == EnterExitState.Visible) 1f else 0f }
    // a tap anywhere but a clip (the preview, the name bar, empty timeline) lets go of the selection
    val deselect = Modifier.pointerInput(ed) { detectTapGestures { ed.selection = null } }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer {
                val c = closing.value
                translationY = -c * CLOSE_DRAG * density.density
                scaleX = 1f - 0.12f * c; scaleY = 1f - 0.12f * c
                alpha = 1f - 0.5f * c
                shape = androidx.compose.foundation.shape.RoundedCornerShape((28 * c).dp); clip = c > 0f
            }
            .blockTouches(),
    ) {
        // the editor's ground and content grow out of what opened it ([enter], [exit]); a project opens onto the same
        // ground it was picked from
        Box(Modifier.fillMaxSize().animateEnterExit(enter = enter, exit = exit).background(ui.homeBackground)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = statusDp.dp).paddingDp(bottom = { bottom }), contentAlignment = Alignment.TopCenter) {
            val room = maxHeight
            Column(Modifier.widthIn(max = COMFORTABLE_WIDTH.dp).fillMaxSize()) {
                if (video) {
                    // the preview keeps at least 120dp; the timeline at least 110dp, and as much as it was given past that
                    val timeline = timelineDp.dp.coerceIn(110.dp, maxOf(110.dp, room - 120.dp - 56.dp))
                    PreviewView(ed, Modifier.weight(1f).fillMaxWidth().then(deselect).padding(horizontal = 12.dp, vertical = 8.dp))
                    InfoRow(ed, Modifier.then(deselect).pointerInput(Unit) {
                        // the divider: dragging it up gives the timeline more room, down gives it to the preview
                        detectVerticalDragGestures(
                            onDragEnd = { vm.updateSettings { copy(editorTimelineDp = timelineDp.toInt()) } },
                        ) { change, dy -> change.consume(); timelineDp = (timelineDp - dy / density.density).coerceIn(110f, maxOf(110f, room.value - 176f)) }
                    }, divider = true) { ed.tool = if (ed.tool == Tool.PROJECT) null else Tool.PROJECT }
                    Box(Modifier.fillMaxWidth().height(timeline).then(deselect).verticalScroll(rememberScrollState())) {
                        if (p.clips.isEmpty() && p.audio.isEmpty()) StartHere(true, ed.adding, Modifier.height(timeline)) { launchClips() }
                        else TimelineView(ed, 64.dp, vm.settings.twoFingerUndo, onTransition = { i -> ed.selection = Selection.Clip(p.clips[i].id); ed.tool = Tool.TRANSITION }, Modifier.padding(top = 4.dp, bottom = 12.dp), scrollsVertically = true)
                    }
                } else {
                    Box(Modifier.size(0.dp)) { PreviewView(ed) } // plays the sound; nothing to show
                    InfoRow(ed, deselect) { ed.tool = if (ed.tool == Tool.PROJECT) null else Tool.PROJECT }
                    if (p.clips.isEmpty() && p.audio.isEmpty()) StartHere(false, ed.adding, Modifier.weight(1f)) { launchClips() }
                    else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().then(deselect)) {
                        TimelineView(ed, (maxHeight - 40.dp).coerceIn(120.dp, 320.dp), vm.settings.twoFingerUndo, onTransition = {}, Modifier.align(Alignment.Center))
                    }
                }
                if (ed.adding) Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(36.dp)) }
            }
        }

        }

        val tools = pillTools(
            ed,
            onAdd = { ed.tool = if (ed.tool == Tool.ADD) null else Tool.ADD },
            // sounds alone don't make a video yet: it says what's missing rather than greying Export out
            onExport = { if (p.clips.isEmpty()) Notices.show("Add a clip to export") else ed.tool = if (ed.tool == Tool.EXPORT) null else Tool.EXPORT },
            onSplit = {
                when (val s = ed.selection) {
                    is Selection.Sound -> ed.edit { splitAudioAt(s.id, ed.playhead) }
                    else -> { val before = ed.project; ed.edit { splitAt(ed.playhead) }; if (ed.project == before) Notices.show("Move the playhead inside a clip to split it") }
                }
            },
            onRegionDelete = { (ed.selection as? Selection.Region)?.let { r -> ed.edit { deleteRange(r.from, r.to) }; ed.selection = null; ed.playhead = minOf(r.from, r.to) } },
            onRegionKeep = { (ed.selection as? Selection.Region)?.let { r -> ed.edit { keepRange(r.from, r.to) }; ed.selection = null; ed.playhead = 0 } },
            onRegionSplit = { (ed.selection as? Selection.Region)?.let { r -> ed.edit { splitAt(maxOf(r.from, r.to)).splitAt(minOf(r.from, r.to)) }; ed.selection = null } },
        )
        EditorPill(tools, navDp, ed, open = { open }, from = { vm.barPill },
            onClose = { c -> scope.launch { closing.snapTo(c) } },
            onCloseRelease = { close ->
                if (close) { ed.playing = false; vm.closeEditor() }
                else scope.launch { closing.animateTo(0f, Motion.springBack()) }
            },
        )
        // panels come up over the Pill; the editor above ends where they begin
        val panelMax = (LocalConfiguration.current.screenHeightDp * 0.5f).dp
        ToolPanel(vm, ed, panelMax, { panelPx = it }, actions)
        RecorderPanel(recording, { recorderPx = it }, if (video) "Recording Voiceover" else "Recording") { file ->
            recording = false
            if (file != null) vm.addRecording(file)
        }
        val s = vm.settings
        com.jlees.miedits.onboarding.Walkthrough(
            show = !s.editorTourSeen && p.clips.isNotEmpty() && !recording && vm.ask == null && ed.tool == null, title = "Try the Timeline",
            steps = listOf(
                com.jlees.miedits.onboarding.TourStep("Drag the timeline to move through it", com.jlees.miedits.onboarding.Move.LEFT, { ed.trackBounds }) { ed.scrubbed },
                com.jlees.miedits.onboarding.TourStep("Pinch it to zoom in or out", com.jlees.miedits.onboarding.Move.PINCH, { ed.trackBounds }) { ed.zoomed },
                com.jlees.miedits.onboarding.TourStep("Tap a clip to see its tools", com.jlees.miedits.onboarding.Move.TAP, { ed.trackBounds }) { ed.selection is Selection.Clip },
            ),
            statusDp = statusDp,
        ) { vm.updateSettings { copy(editorTourSeen = true) } }
    }
}

/**
 * The project's name (tap for its settings: name, cover, shape, loudness) and where the playhead is. In a video it's
 * also the divider between the preview and the timeline: a small grip shows it can be dragged.
 */
@Composable
private fun InfoRow(ed: EditorState, modifier: Modifier = Modifier, divider: Boolean = false, onProject: () -> Unit) {
    val ui = LocalUi.current
    val job = Exports.current
    Column(modifier.fillMaxWidth()) {
        if (divider) Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 36.dp, height = 4.dp).background(ui.cs.outlineVariant, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)))
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(CircleShape).touchable(onClick = onProject).padding(horizontal = 12.dp, vertical = 10.dp).weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(ed.project.name, 15f, ui.cs.onSurface, ui.bold, Modifier.weight(1f, fill = false), maxLines = 1)
                Chevron(ed.tool == Tool.PROJECT, 20f, ui.cs.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            if (job != null && job.projectId == ed.project.id) Txt("Exporting ${Math.round(job.progress * 100)}%", 13f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(end = 12.dp))
            Txt("${clockTenths(ed.playhead)} / ${clock(ed.project.duration())}", 14f, ui.cs.onSurfaceVariant, ui.semibold, scaled = false)
        }
    }
}

/** An empty project: one button to add what it's made of. */
@Composable
private fun StartHere(video: Boolean, adding: Boolean, modifier: Modifier, onAdd: () -> Unit) {
    val ui = LocalUi.current
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Sym(if (video) "video_library" else "library_music", 50f, ui.cs.onSurfaceVariant)
        Txt(if (video) "No Clips Yet" else "No Sound Yet", 16f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(top = 10.dp, bottom = 20.dp))
        // the screen's one main action: a filled primary button
        if (!adding) Button(onAdd, Modifier.height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = ui.cs.primary, contentColor = ui.cs.onPrimary)) {
            Sym("add", 20f, ui.cs.onPrimary, Modifier.padding(end = 8.dp)); Txt(if (video) "Add Clips" else "Add Audio", 16f, ui.cs.onPrimary, ui.bold)
        }
    }
}
