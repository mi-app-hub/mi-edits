// An open project. At the top, the mi. standard's bar: back, the project's name and its facts, and Export. A video: the
// preview, then the playhead's time on a bar that's also the divider (drag it to give the timeline more or less room),
// the timeline (it keeps the height you gave it and scrolls), and the full-width editor Pill at the bottom. An audio
// project: the whole recording's waveform where the preview would be, the same bar and divider, its level meter, and a
// timeline of big waveforms with its layers under it. Panels slide up from the bottom and make room as [roomFor] says
// (over the editor, lifting its timeline, or the editor shrinking above them), so the preview and timeline stay usable. Back (or swiping the Pill up) closes a panel, then the selection,
// then the project.
package com.jlees.miedits.editor

import com.jlees.miedits.projects.hasKeyAt
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.flow.collectLatest
import com.jlees.miedits.projects.toggleKeyAt
import androidx.compose.ui.semantics.contentDescription

import androidx.compose.ui.semantics.semantics

import androidx.compose.ui.layout.onSizeChanged
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.drawBehind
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
import com.jlees.miedits.photo.PhotoEditorScreen
import com.jlees.miedits.overlay.addText
import androidx.compose.ui.zIndex

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AnimatedVisibilityScope.EditorScreen(
    vm: EditsViewModel, ed: EditorState, statusDp: Float, navDp: Float, enter: EnterTransition, exit: ExitTransition,
    /** Opened over another editor (a video's sound in the audio editor): Done brings the edit back to it. */
    onDone: (() -> Unit)? = null,
    /** A swipe up on its Pill: how far the finger has gone (dp), the project shrinking back into its card with it (App). */
    onShrink: (Float) -> Unit = {},
    /** …and let go short of closing: it grows back. */
    onShrinkRelease: () -> Unit = {},
) {
    val nested = onDone != null
    fun close() { ed.playing = false; if (onDone != null) onDone() else vm.closeEditor() }
    val ui = LocalUi.current
    val ctx = LocalContext.current
    // (what the screen itself needs of the project, read so that a drag's every step doesn't rebuild it all; what
    // a panel or the timeline needs, each reads for itself; the speed audit, 2026-12-20)
    val pid = remember(ed) { ed.project.id }
    val video by remember(ed) { derivedStateOf { ed.project.kind == Kind.VIDEO } }
    val noMedia by remember(ed) { derivedStateOf { ed.project.clips.isEmpty() && ed.project.audio.isEmpty() } }
    var recording by remember { mutableStateOf(false) }

    // ---- the system's pickers: clips for the main track, music, a video's sound, and where to save (when asked)
    // a video's clips from the phone's photo picker (Google Photos on a Pixel), an audio project's sounds from its files
    val pickVisual = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { vm.addMedia(it) }
    val pickSounds = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addMedia(it) }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addMedia(it, asSound = true, soundKind = AudioKind.MUSIC) }
    val pickFromVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { u -> vm.addMedia(listOf(u), asSound = video, soundKind = AudioKind.MUSIC) } }
    val pickOverlay = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::addOverlayMedia) }
    val pickCaptions = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::addCaptionsFile) }
    var relinking by remember { mutableStateOf<String?>(null) }
    // Settings' Save Frame on Android 8 and 9 (the system's Save dialog), registered here so it outlives the panel closing
    val pickFrame = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { u -> if (u != null) vm.saveFrame(com.jlees.miedits.export.Destination.File(u)) }
    val pickRelink = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> val from = relinking; relinking = null; if (u != null && from != null) vm.relink(from, u) }
    var pendingExport by remember { mutableStateOf<ExportOptions?>(null) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val o = pendingExport; pendingExport = null
        if (uri != null && o != null) vm.export(o, Destination.File(uri))
    }
    fun launchClips() = if (video) pickVisual.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) else pickSounds.launch(arrayOf("audio/*"))
    // a photo on the timeline opened in the photo editor, over this one; a sound on a lane in the audio editor
    var editingPhoto by remember { mutableStateOf<String?>(null) }
    var editingSound by remember { mutableStateOf<AudioClip?>(null) }
    var editingOverlay by remember { mutableStateOf<String?>(null) } // a photo over the video, in the photo editor
    // words over the video: asked for, several lines allowed
    fun editText(id: String) {
        val o = ed.project.overlays.firstOrNull { it.id == id } ?: return
        vm.ask = Ask.Name("Edit Text", o.text, "Done", "Your words", multiline = true) { t -> ed.edit { changeOverlay(id) { copy(text = t) } } }
    }
    // a new project opens straight onto its picker
    LaunchedEffect(Unit) { if (vm.pickOnOpen && !nested) { vm.pickOnOpen = false; launchClips() } }

    // ---- the microphone: asked the first time Record is used, in a mi. dialog first, then Android's
    // (turned down twice, Android stops asking and answers at once: Allow opens the app's settings, as the Gallery's
    // does, instead of a dead end, the usability audit 2026-12-21)
    var micAskedAt by remember { mutableLongStateOf(0L) }
    val micAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        when {
            granted -> recording = true
            com.jlees.miedits.media.MediaFiles.answeredUnasked(micAskedAt) -> com.jlees.miedits.media.MediaFiles.openAppSettings(ctx)
            else -> Notices.show("Microphone access is off", long = true)
        }
    }
    fun record() {
        ed.playing = false
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) recording = true
        else vm.ask = Ask.Alert("Allow mi. Edits to use the microphone?", "It's used to record voiceovers and sounds. Recordings stay on your phone.", "Allow", cancel = "Not Now") { micAskedAt = System.currentTimeMillis(); micAsk.launch(Manifest.permission.RECORD_AUDIO) }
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

    /** Starts an export (false when one is already running: it says which, rather than seeming to save). */
    fun export(o: ExportOptions): Boolean {
        // (read now, not from when this was first made: the Pill's panels keep this function, and the name may have changed)
        val p = ed.project
        Exports.current?.let { j ->
            Notices.show(if (j.projectId == pid) "${ed.project.name} is already exporting" else "Wait for \"${j.name}\" to finish exporting", long = true)
            return false
        }
        askNotifications()
        val to = vm.destination(if (!video || o.soundOnly) com.jlees.miedits.data.ExportKind.AUDIO else com.jlees.miedits.data.ExportKind.VIDEO)
        if (to != null) vm.export(o, to)
        else {
            pendingExport = o
            val ext = if (!video || o.soundOnly) o.audio.ext else o.video.ext
            saveAs.launch("${safeName(ed.project.name)}.$ext")
        }
        return true
    }
    val actions = remember(ed) { PanelActions(::launchClips, { pickMusic.launch(arrayOf("audio/*")) }, { pickFromVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, ::record, ::export, { from -> relinking = from; pickRelink.launch(arrayOf("video/*", "audio/*", "image/*")) },
        editSound = { id -> ed.project.audio.firstOrNull { it.id == id }?.let { ed.tool = null; ed.playing = false; editingSound = it } },
        addText = { vm.ask = Ask.Name("Add Text", "", "Add", "Your words", multiline = true) { t -> ed.addText(t) } },
        pickOverlay = { pickOverlay.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
        pickCaptions = { pickCaptions.launch(arrayOf("application/x-subrip", "text/*", "application/octet-stream")) },
        freeze = { ed.tool = null; vm.freezeFrame() }, reverse = { id -> ed.tool = null; vm.reverseClip(id) },
        saveFrame = {
            if (vm.frameDestination() == null) pickFrame.launch("${com.jlees.miedits.export.safeName(ed.project.name)} ${com.jlees.miedits.projects.clock(ed.playhead).replace(':', '.')}.jpg")
            else vm.saveFrame()
        }) }

    BackHandler {
        when {
            recording -> {}
            ed.tool != null -> ed.tool = null
            ed.selection != null -> ed.selection = null
            else -> close()
        }
    }
    // a tool open for something no longer selected closes (the clip was deleted, the selection cleared)
    var selectedKind by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ed.selection) {
        val kind = selectionKind(ed.project, ed.selection)
        ed.tool = toolAfterSelection(ed.tool, selectedKind, kind, ed.selection != null)
        selectedKind = kind
    }

    // the recorder is a menu like the others: another one opened puts it away (a take under way is kept)
    LaunchedEffect(ed.tool) { if (ed.tool != null) recording = false }
    // what's done, for a bug report's steps (logic/Problems.kt): no names, only kinds and counts
    LaunchedEffect(ed) { val pr = ed.project
        com.jlees.miedits.logic.Breadcrumbs.note("Opened a ${pr.kind.name.lowercase()} project: ${pr.clips.size} clips (${pr.clips.count { it.still }} photos), ${pr.audio.size} sounds, " +
            "${pr.overlays.size} overlays (${pr.overlays.groupBy { it.kind.name.lowercase() }.map { (k, v) -> "${v.size} $k" }.joinToString()}), " +
            "transitions: ${(0 until (pr.clips.size - 1).coerceAtLeast(0)).map { pr.transitionAfter(it).kind.name.lowercase() }.filter { it != "cut" }.distinct().joinToString().ifEmpty { "none" }}") }
    LaunchedEffect(ed.tool) { ed.tool?.let { com.jlees.miedits.logic.Breadcrumbs.note("Opened ${it.name.lowercase()}") } }
    LaunchedEffect(ed.selection?.let { it::class }) { ed.selection?.let { s -> com.jlees.miedits.logic.Breadcrumbs.note("Selected a ${s::class.simpleName?.lowercase()}" +
        ((s as? Selection.Clip)?.let { c -> ed.project.clips.firstOrNull { it.id == c.id }?.let { if (it.still) " (photo)" else if (it.keys.isNotEmpty()) " (keyframed)" else "" } } ?: "")) } }
    LaunchedEffect(ed.playing) { if (ed.playing) com.jlees.miedits.logic.Breadcrumbs.note("Pressed Play at ${ed.playhead / 1000}s") }

    // a tool that changes how something looks, opened: the preview shows it (the playhead into the clip or overlay if it
    // was elsewhere; Adjust on one clip with another under the playhead looked like it did nothing, 2026-12-15)
    LaunchedEffect(ed.tool, ed.selection) {
        if (ed.tool !in PREVIEW_TOOLS) return@LaunchedEffect
        // (a clip's or overlay's: a sound has no picture to show)
        val span = selectedSpan(ed.project, ed.selection.takeIf { it !is Selection.Sound })?.let { (a, b) -> a until b }
        if (span != null && !span.isEmpty() && ed.playhead !in span) { ed.playing = false; ed.playhead = span.first + minOf(1000L, (span.last - span.first) / 3) }
    }
    // how far a swipe up on the Pill has taken the editor back to the projects (0..1): it shrinks away under the finger
    val closing = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    var pillPx by remember { mutableIntStateOf(0) }  // the Pill's height, a panel in it or not: the editor ends above it
    val density = androidx.compose.ui.platform.LocalDensity.current
    // the editor ends above the Pill, read as it's laid out (the Pill already moves smoothly: a second spring on top of
    // its own made the editor lag behind it)
    // The preview never goes below PREVIEW_MIN (30% of the screen, at least 220dp: the user, 2026-12-15, the old 120dp
    // left it unseeable); a panel taller than the room left above that covers the timeline instead of squeezing the
    // preview (menus needn't keep every layer behind them in view, the user, 2026-12-15)
    val windowDp = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height / density.density
    val previewMin = maxOf(220f, windowDp * 0.3f)
    // the least the editor's content may shrink to: the top bar, the preview at its least, the time row, the transport and a sliver of timeline
    // (the audio editor's own rows too: its level meter and transport, lifted with its timeline as a video's are; left
    // out, a tall panel covered the selected layer on a small phone, the audit 2026-12-20)
    val rows = TRANSPORT.value + (if (video) 0f else METER_ROW)
    val contentFloor = TOP_BAR.value + previewMin + 56f + rows + 48f
    // how the editor makes room for what's open in the Pill ([Room]): over it, nothing moving (Add, Record, Adjust,
    // Settings); the timeline brought up over the preview to keep what's being changed in sight (Speed, Volume, More); or
    // the editor shrinking above it (the rest)
    // the Pill's height with nothing open in it: the least it's been with nothing open (as a panel goes away the Pill is
    // still shrinking, and taking that height for its rest moved everything behind it, the user, 2026-12-15)
    var restPx by remember { mutableIntStateOf(0) }
    // a panel going away keeps its room till the Pill is back to its own size: falling back to FIT as it shrank moved
    // everything behind it as it went (the user, 2026-12-15)
    val lastRoom = remember { arrayOf(Room.FIT) }
    // (the audio editor's too: its panels slide over it, or lift its timeline, as the video's; squeezed, it moved rigidly
    // with every panel, the user, 2026-12-20)
    val openRoom = if (ed.tool != null || recording) roomFor(ed.tool, recording) else null
    if (openRoom != null) lastRoom[0] = openRoom
    // (the Pill's height read through a derived state: read here, every frame of a panel growing or shrinking rebuilt the
    // whole editor, the audit 2026-12-20)
    val pillAboveRest by remember { derivedStateOf { restPx > 0 && pillPx > restPx + 2 } }
    // where an open panel's top is (px down the window, read as the Pill grows) and how high a lifted timeline may go
    val windowPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toFloat()
    val panelTop = { with(density) { windowPx - (navDp + 10f).dp.toPx() - pillPx } }
    val topLimit = with(density) { (statusDp.dp + TOP_BAR).toPx() }
    val roomMode = openRoom ?: if (pillAboveRest) lastRoom[0] else Room.FIT
    val bottom = { if (roomMode != Room.FIT) navDp + 20f + maxOf(70f, restPx / density.density)
        else minOf(navDp + 20f + maxOf(70f, pillPx / density.density), maxOf(navDp + 90f, windowDp - statusDp - contentFloor)) }
    // and the tallest a panel inside the Pill may be: over the whole preview if it needs it, never over the time, the
    // transport and a timeline's least (TIMELINE_LEAST), rather than scrolling inside (the user, 2026-12-16)
    val exportMax = (windowDp - statusDp - TOP_BAR.value - navDp - 20f - 70f - 16f).coerceAtLeast(200f).dp
    // (something selected: its row is what's kept, under the pinned ruler, as tall as that row is: a clip's taller than a
    // sound's; the user, 2026-12-17)
    var selRow by remember { mutableStateOf(0.dp to 0.dp) }
    val least = if (ed.selection != null && selRow.second > selRow.first) selRow.second - selRow.first + RULER_ROOM else TIMELINE_LEAST
    val panelMax = (windowDp - statusDp - TOP_BAR.value - 56f - rows - least.value - navDp - 20f - 70f - 16f).coerceAtLeast(200f).dp
    // the timeline's height, as its divider was last dragged (kept between projects); the preview takes the rest
    // (at first as small as it goes, so the preview is as big as it can be: the user, 2026-12-14)
    // how tall what's on the timeline is (its tracks and lanes): a panel opening takes the room under it first
    var timelineContent by remember { mutableStateOf(0.dp) }
    var timelineDp by remember { mutableFloatStateOf(vm.settings.editorTimelineDp.takeIf { it > 0 }?.toFloat() ?: 110f) }
    // 0 → 1 as the editor opens (1 → 0 as it closes): its Pill comes out of the home bar's Pill over this
    val open by transition.animateFloat(
        transitionSpec = { if (targetState == EnterExitState.Visible) Motion.enter(300) else Motion.exit(180) }, label = "editor open",
    ) { if (it == EnterExitState.Visible) 1f else 0f }
    // a tap anywhere but a clip (the preview, the name bar, empty timeline) lets go of the selection
    // (not with a panel open: what's behind it stays usable, and the panel stays, the user, 2026-12-15)
    val deselect = Modifier.pointerInput(ed) { detectTapGestures { if (ed.tool == null) ed.selection = null } }

    Box(Modifier.fillMaxSize().blockTouches()) {
        // the editor's ground and content grow out of what opened it ([enter], [exit]); a project opens onto the same
        // ground it was picked from
        // the timeline's area (from the time row down, behind the Pill too) on a slightly different ground from the
        // preview's, so the two read as separate parts; its top corners follow the Corners setting
        val timelineGround = rowTileColor()
        val groundCorner = ui.radius.coerceAtMost(28).dp
        var ground by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
        var timelineTop by remember { mutableFloatStateOf(-1f) }
        val markTimelineTop = Modifier.onGloballyPositioned { c -> ground?.takeIf { it.isAttached }?.let { timelineTop = it.localPositionOf(c, androidx.compose.ui.geometry.Offset.Zero).y } }
        Box(
            // a swipe up on the Pill lifts and shrinks the editor with the finger; the Pill itself stays where it is
            Modifier.fillMaxSize().closingLift({ closing.value }).animateEnterExit(enter = enter, exit = exit).background(ui.homeBackground)
                .onGloballyPositioned { ground = it }
                .drawBehind {
                    if (timelineTop < 0f) return@drawBehind
                    val r = androidx.compose.ui.geometry.CornerRadius(groundCorner.toPx())
                    drawPath(androidx.compose.ui.graphics.Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, timelineTop, size.width, size.height + r.x, topLeftCornerRadius = r, topRightCornerRadius = r))
                    }, timelineGround)
                },
        ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = statusDp.dp).paddingDp(bottom = bottom), contentAlignment = Alignment.TopCenter) {
            val room = maxHeight
            // (the divider's drag outlives a composition: the room it may take is read now, as panels open and close)
            val roomNow by rememberUpdatedState(room)
            // (and the density and the preview's least: the phone turned or its display size changed, the editor stays)
            val densityNow by rememberUpdatedState(density); val previewMinNow by rememberUpdatedState(previewMin)
            Column(Modifier.widthIn(max = COMFORTABLE_WIDTH.dp).fillMaxSize()) {
                TopBar(vm, ed, if (nested) ::close else null) {
                    // Export: the export menu, as the project menu's Export opens it (the user, 2026-12-17); tapped again,
                    // put away (no Pill tool is lit for it to tap again; the usability audit 2026-12-21)
                    if (ed.tool == Tool.EXPORT) ed.tool = null else openExport(ed)
                }
                if (video) {
                    // the preview keeps at least previewMin; the timeline at least 110dp, and as much as it was given past that
                    // (the top bar and the divider take the rest)
                    // (the transport row under the time takes TRANSPORT)
                    val chosen = timelineDp.dp.coerceIn(110.dp, maxOf(110.dp, room - previewMin.dp - 56.dp - TRANSPORT - TOP_BAR))
                    // a panel open: the timeline first gives up the room it isn't using (what's on it all still shows), so the
                    // preview keeps all it can; with no panel, the height it was dragged to
                    val timeline by androidx.compose.animation.core.animateDpAsState(
                        (if (ed.tool != null && roomMode == Room.FIT && timelineContent > 0.dp) minOf(chosen, maxOf(110.dp, timelineContent)) else chosen)
                            // (and never so tall the preview's squeezed under previewMin by a tall panel: the timeline scrolls instead)
                            .coerceAtMost(maxOf(48.dp, room - previewMin.dp - 56.dp - TRANSPORT - TOP_BAR)), Motion.noBounce(), label = "timeline")
                    PreviewView(ed, Modifier.weight(1f).fillMaxWidth().then(deselect).padding(horizontal = 12.dp, vertical = 8.dp), onEditText = ::editText, onBackground = { ed.selection = null; ed.tool = Tool.SETTINGS })
                    // Speed, Volume, More: what's being changed kept in sight above the panel, the timeline (with the time
                    // and transport) brought up over the preview as far as it takes, the preview never shrinking for it
                    val tlScroll = rememberScrollState()
                    val lift = rememberRowLift(roomMode == Room.TIMELINE, tlScroll, selRow.second, panelTop, topLimit)
                    val blockAt = lift.at
                    Box(Modifier.onGloballyPositioned { lift.top.floatValue = it.boundsInWindow().top }) {
                    Column(Modifier.graphicsLayer { translationY = -lift.lifted.value }
                        .background(timelineGround, androidx.compose.foundation.shape.RoundedCornerShape(topStart = groundCorner, topEnd = groundCorner))
                        .onGloballyPositioned { blockAt[0] = it }) {
                    InfoRow(ed, Modifier.then(markTimelineTop).then(deselect).pointerInput(Unit) {
                        // the divider: dragging it up gives the timeline more room, down gives it to the preview
                        detectVerticalDragGestures(
                            onDragEnd = { vm.updateSettings { copy(editorTimelineDp = timelineDp.toInt()) } },
                        ) { change, dy -> change.consume(); timelineDp = (timelineDp - dy / densityNow.density).coerceIn(110f, maxOf(110f, roomNow.value - previewMinNow - 56f - TRANSPORT.value - TOP_BAR.value)) }
                    }, divider = true, onFit = { ed.zoomToFit(density.density) })
                    // play and move through it, as the audio editor does: to the start, back 5s, play, forward 5s, loop
                    // (the same row, size and spacing as the audio editor's)
                    // working on how it looks (colour, a text's style or animation, a mask): the transport and timeline slide away
                    // and the preview takes their room, so the change can be seen; they come back as the panel closes
                    val focus = ed.tool in PREVIEW_TOOLS && roomMode == Room.FIT
                    androidx.compose.animation.AnimatedVisibility(
                        !focus,
                        enter = androidx.compose.animation.expandVertically(Motion.enter(280)) + androidx.compose.animation.fadeIn(Motion.enter(200)),
                        exit = androidx.compose.animation.shrinkVertically(Motion.exit(200)) + androidx.compose.animation.fadeOut(Motion.exit(120)),
                    ) {
                        Column {
                            if (!noMedia) TransportRow(ed, Modifier.then(deselect).padding(horizontal = 12.dp, vertical = 4.dp))
                            // the main track kept in view: rows of overlays above it (or a short timeline) mustn't push the
                            // clips themselves out of sight; it scrolls only when they'd be hidden, never fighting the finger
                            var mainTrack by remember { mutableStateOf(0.dp to 0.dp) }
                            // (or, in a panel that keeps it in sight, what's selected)
                            // (a menu open on what's selected: its row; in a panel that lifts the timeline, scrolled to just
                            // under the pinned ruler, so it shows however tall the panel, the user, 2026-12-17)
                            val keepSel = ed.tool != null && ed.selection != null && selRow.second > 0.dp
                            // (a lifting panel's room at the bottom and its scroll kept while it closes, roomMode staying
                            // TIMELINE till the Pill's back: on ed.tool it went at once and the timeline jumped, the audit)
                            val holdSel = roomMode == Room.TIMELINE && ed.selection != null && selRow.second > 0.dp
                            val keep = if (keepSel || holdSel) selRow else mainTrack
                            // (the timeline's height a key only when it matters: while it animated, the hold's scroll
                            // restarted at every frame from a standstill, the audit 2026-12-20)
                            LaunchedEffect(keep, if (holdSel) androidx.compose.ui.unit.Dp.Unspecified else timeline, roomMode) {
                                val (top, bottom) = keep
                                if (bottom <= 0.dp) return@LaunchedEffect
                                val topPx = with(density) { (top + 4.dp).toPx() }.toInt(); val bottomPx = with(density) { (bottom + 4.dp + 8.dp).toPx() }.toInt()
                                val view = with(density) { timeline.toPx() }.toInt()
                                when {
                                    holdSel -> tlScroll.animateScrollTo(with(density) { (top + 4.dp - RULER_ROOM + 8.dp).toPx() }.toInt().coerceAtLeast(0), Motion.spatial())
                                    bottomPx > tlScroll.value + view -> tlScroll.animateScrollTo(minOf(topPx, bottomPx - view), Motion.spatial())
                                    topPx < tlScroll.value -> tlScroll.animateScrollTo(topPx, Motion.spatial())
                                }
                            }
                            Box(Modifier.fillMaxWidth().height(timeline)) {
                            // (no overscroll: its stretch moved the pinned ruler, which stays put whatever scrolls under it, the user, 2026-12-20)
                            Column(Modifier.fillMaxSize().then(deselect).verticalScroll(tlScroll, overscrollEffect = null)) {
                                if (noMedia) StartHere(true, ed.adding, Modifier.height(timeline)) { launchClips() }
                                else TimelineView(ed, 64.dp, vm.settings.twoFingerUndo, onTransition = { i -> ed.project.clips.getOrNull(i)?.let { ed.selection = Selection.Join(it.id); ed.tool = Tool.TRANSITION } },
                                    Modifier.onSizeChanged { sz -> timelineContent = with(density) { sz.height.toDp() } }.padding(top = 4.dp, bottom = 12.dp).onGloballyPositioned { blockAt[1] = it },
                                    scrollsVertically = true, onMainTrack = { t, b -> mainTrack = t to b }, onSelectedRow = { t, b -> selRow = t to b },
                                    // (its top is 4dp down the scrolling area: pinned by the whole scroll, the ruler stays those 4dp down)
                                    pinnedTop = { tlScroll.value.toFloat() }, rulerGround = timelineGround)
                                // (room under the last row, so even the bottom one can come up under the ruler)
                                // (none under the empty project's Start Here: no rows to measure, and it scrolled away)
                                if (!noMedia) Spacer(Modifier.roomUnder(holdSel, tlScroll, { with(density) { timelineContent.roundToPx() } }, with(density) { timeline.roundToPx() }))
                            }
                            }
                        }
                    }
                    }
                    }
                } else {
                    Box(Modifier.size(0.dp)) { PreviewView(ed) } // plays the sound; the overview shows it
                    var overviewDp by remember { mutableFloatStateOf(vm.settings.audioOverviewDp.toFloat()) }
                    var overviewNow by remember { mutableFloatStateOf(0f) }
                    val empty = noMedia
                    // where the video editor has its preview: the whole recording at a glance, to scrub through
                    if (!empty) {
                        // (its height as the divider under it was last dragged, as the video's preview and timeline; else a share)
                        // (held to the room there is now: dragged tall, then the phone turned, or restored from a taller
                        // phone, it took all of it and the time, transport and timeline went, the audit 2026-12-20)
                        WaveOverview(ed, (if (overviewDp > 0f) Modifier.height(overviewHeight(overviewDp, room.value).dp) else Modifier.weight(0.38f)).fillMaxWidth()
                            .onSizeChanged { overviewNow = it.height / density.density }.padding(start = 20.dp, end = 20.dp, top = 12.dp))
                        OverviewRuler(ed, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                    }
                    // Speed, Sound, More, Crossfade: the time, meter, transport and timeline brought up over the overview,
                    // on a spring, just far enough that what's selected sits above the panel, as the video editor's
                    // timeline (nothing squeezed; the other panels slide over it, nothing behind moving: [roomFor])
                    val audioScroll = rememberScrollState()
                    val lift = rememberRowLift(roomMode == Room.TIMELINE, audioScroll, selRow.second, panelTop, topLimit)
                    val blockAt = lift.at
                    Box(Modifier.weight(1f).onGloballyPositioned { lift.top.floatValue = it.boundsInWindow().top }) {
                    Column(Modifier.fillMaxSize().graphicsLayer { translationY = -lift.lifted.value }
                        .background(timelineGround, androidx.compose.foundation.shape.RoundedCornerShape(topStart = groundCorner, topEnd = groundCorner))
                        .onGloballyPositioned { blockAt[0] = it }) {
                    InfoRow(ed, Modifier.then(markTimelineTop).then(deselect).then(if (empty) Modifier else Modifier.pointerInput(Unit) {
                        // the divider, as the video editor's: dragging it up gives the timeline more room, down the overview
                        detectVerticalDragGestures(
                            onDragStart = { overviewDp = if (overviewDp <= 0f) overviewNow else overviewHeight(overviewDp, roomNow.value) },
                            onDragEnd = { vm.updateSettings { copy(audioOverviewDp = overviewDp.toInt()) } },
                        ) { change, dy -> change.consume(); overviewDp = overviewHeight(overviewDp + dy / densityNow.density, roomNow.value) }
                    }), divider = !empty, onFit = { ed.zoomToFit(density.density) })
                    if (!empty) {
                        // the tool rows: how loud it is now, and the transport
                        LevelMeter(ed, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                        TransportRow(ed, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                    if (empty) StartHere(false, ed.adding, Modifier.weight(1f)) { launchClips() }
                    // the main track at the top, a fixed height with room under it for keyframes and two layers (more
                    // scroll under the pinned ruler): it never moves to make way for either (the user, 2026-12-20)
                    else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().then(deselect)) {
                        val main = audioMainHeight(maxHeight); val boxHeight = maxHeight
                        // (in a panel that lifts it, what's selected scrolled to just under the pinned ruler, as the video's)
                        val keepSel = roomMode == Room.TIMELINE && ed.selection != null && selRow.second > 0.dp
                        var audioContent by remember { mutableIntStateOf(0) }
                        LaunchedEffect(keepSel, selRow) {
                            if (keepSel) audioScroll.animateScrollTo(with(density) { (selRow.first + 4.dp - RULER_ROOM + 8.dp).toPx() }.toInt().coerceAtLeast(0), Motion.spatial())
                        }
                        Column(Modifier.fillMaxSize().verticalScroll(audioScroll, overscrollEffect = null)) {
                            TimelineView(ed, main, vm.settings.twoFingerUndo,
                                onTransition = { i -> ed.project.clips.getOrNull(i)?.let { ed.selection = Selection.Join(it.id); ed.tool = Tool.TRANSITION } },
                                Modifier.onSizeChanged { audioContent = it.height }.padding(top = 4.dp).onGloballyPositioned { blockAt[1] = it }, scrollsVertically = true,
                                onSelectedRow = { t, b -> selRow = t to b },
                                pinnedTop = { audioScroll.value.toFloat() }, rulerGround = timelineGround)
                            // (room under the last row, so even the bottom one can come up under the ruler)
                            Spacer(Modifier.roomUnder(keepSel, audioScroll, { audioContent }, with(density) { boxHeight.roundToPx() }))
                        }
                    }
                    }
                    }
                }
                if (ed.adding) Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(36.dp)) }
            }
        }

        }

        // (made again only when what's on it can change: built at every step of a drag, as the project changed under it,
        // the editor recomposed at touch rate; the speed audit, 2026-12-20)
        val toolsKey by remember(ed) { derivedStateOf { listOf(selectionKind(ed.project, ed.selection), ed.selection, ed.project.kind, ed.project.clips.isNotEmpty(), ed.project.audio.isNotEmpty(), ed.project.fx.isNone) } }
        val tools = remember(toolsKey, ed.tool, recording) { pillTools(
            ed,
            onAdd = { ed.tool = if (ed.tool == Tool.ADD) null else Tool.ADD },
            // the mic again puts the recorder away (a take under way is kept, as Back does)
            onRecord = { if (recording) recording = false else { ed.tool = null; record() } }, recordOn = recording,
            onText = { ed.tool = null; recording = false; actions.addText() },
            onSettings = { ed.tool = if (ed.tool == Tool.SETTINGS) null else Tool.SETTINGS },
            onEditPhoto = { (ed.selection as? Selection.Clip)?.let { ed.tool = null; ed.playing = false; editingPhoto = it.id } },
            onEditOverlay = {
                (ed.selection as? Selection.Overlay)?.let { s ->
                    ed.tool = null; ed.playing = false
                    if (ed.project.overlays.firstOrNull { it.id == s.id }?.kind == OverlayKind.PHOTO) editingOverlay = s.id else editText(s.id)
                }
            },
            onEditSound = { (ed.selection as? Selection.Sound)?.let { actions.editSound(it.id) } },
            onSplit = {
                when (val s = ed.selection) {
                    is Selection.Sound -> ed.edit { splitAudioAt(s.id, ed.playhead) }
                    is Selection.Overlay -> { val before = ed.project; ed.edit { splitOverlay(s.id, ed.playhead) }; if (ed.project == before) Notices.show("Move the playhead inside it to split it") }
                    else -> {
                        // a clip picked splits only where the playhead is inside it (not whichever other clip is there)
                        val picked = (s as? Selection.Clip)?.id?.let { id -> ed.project.clips.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
                        val inside = picked == null || ed.project.clipIndexAt(ed.playhead) == picked
                        val before = ed.project
                        if (inside) ed.edit { splitAt(ed.playhead) }
                        if (ed.project == before) Notices.show(if (picked != null) "Move the playhead inside the picked clip to split it" else "Move the playhead inside a clip to split it")
                    }
                }
            },
            onRegionDelete = { (ed.selection as? Selection.Region)?.let { r -> ed.edit { deleteRange(r.from, r.to) }; ed.selection = null; ed.playhead = minOf(r.from, r.to) } },
            onRegionKeep = { (ed.selection as? Selection.Region)?.let { r -> ed.edit { keepRange(r.from, r.to) }; ed.selection = null; ed.playhead = 0 } },
            onRegionSplit = { (ed.selection as? Selection.Region)?.let { r -> ed.edit { splitAt(maxOf(r.from, r.to)).splitAt(minOf(r.from, r.to)) }; ed.selection = null } },
        ) }
        // opened over another editor: what it adds comes from there, and Done goes back to it
        val shownTools = if (nested && ed.selection == null) tools.filter { it.icon != "add" && it.icon != "mic" }
            .map { if (it.icon == "settings") PillTool("check", "Done", onClick = ::close) else it } else tools
        // a tool's panel (or the recorder) is held inside the Pill, which grows up round it; swiping the Pill down (or
        // its tool again) puts it away. A voiceover is recorded over the video playing (as LibreCuts does), and goes
        // where recording started
        var recordAt by remember { mutableLongStateOf(0L) }
        val openTool = ed.tool
        val panel: (@Composable ColumnScope.() -> Unit)? = when {
            recording -> { { RecorderContent(if (video) "Voiceover" else "Record",
                if (video) "Records from the microphone while the video plays, and goes where the playhead was when you started. Stop keeps it; putting this away mid-take keeps it too." else "Records from the microphone into a new clip. Stop keeps it; putting this away mid-take keeps it too.",
                onStart = { recordAt = ed.playhead; if (video && ed.project.clips.isNotEmpty()) ed.playing = true }) { file ->
                recording = false
                ed.playing = false
                if (file != null) vm.addRecording(file, ed, recordAt)
            } } }
            openTool != null -> { { ToolPanelContent(vm, ed, openTool, actions) } }
            else -> null
        }
        val panelOpen by rememberUpdatedState(panel != null)
        // pinned: it comes out of the home bar's Pill as the editor opens (and goes back as it closes, or as a swipe up
        // lifts the editor); the audio editor's over the video comes in over the video editor's, in its place
        if (!nested) SideEffect { vm.editorPill.tools = shownTools }
        // (Export: over the editor, nothing behind it needed, all the room under the top bar: never scrolled, the user, 2026-12-17)
        CompositionLocalProvider(LocalPanelMax provides if (ed.tool == Tool.EXPORT) exportMax else panelMax) { EditorPill(shownTools, navDp, ed, open = { open }, from = { if (nested) vm.editorPill.at() else null }, fromHome = !nested,
            hidden = { !nested && vm.editorOpen() < 0.999f },
            onPlaced = { c -> if (!nested) vm.editorPill.at = { pillAtRest(vm, c) } },
            panel = panel, panelKey = if (recording) "recorder" else openTool, onSwipeDown = swipeDownFor(recording) { ed.tool = null }, onHeight = { pillPx = it; if (!panelOpen) restPx = if (restPx == 0) it else minOf(restPx, it) },
            // a swipe up: over the video editor, this one lifts away with the finger; else the project shrinks back into
            // its card with it (as a note does in mi. Notes)
            onClose = { dy -> if (nested) scope.launch { closing.snapTo((-dy / CLOSE_DRAG).coerceIn(0f, 1f)) } else onShrink(dy) },
            onCloseRelease = { close ->
                if (close) close()
                else if (nested) scope.launch { closing.animateTo(0f, Motion.springBack()) } else onShrinkRelease()
            },
        ) }
        // this project exporting: nothing can change under it (the export reads the project as it was when it began).
        // Its progress and Cancel over everything; Close back to the projects (the home page's tile shows it going on there)
        val exporting = Exports.current?.takeIf { it.projectId == pid && !nested }
        LaunchedEffect(exporting != null) { if (exporting != null) { ed.playing = false; ed.tool = null } }
        // saved while it was being watched here: the screen stays, saying so, with Close and Open Video (the user,
        // 2026-12-17); one that finished after leaving the editor doesn't come back up on opening it again
        var watching by remember { mutableStateOf(false) }
        var done by remember { mutableStateOf<Exports.Saved?>(null) }
        var failedHere by remember { mutableStateOf<Exports.Failed?>(null) }
        if (exporting != null) watching = true
        val saved = Exports.saved
        val failed = Exports.failed
        LaunchedEffect(saved, failed, exporting) {
            if (watching && exporting == null) {
                if (saved != null && saved.projectId == pid) done = saved
                else if (failed != null && failed.projectId == pid) failedHere = failed
                watching = false
            }
        }
        fun closeDone() { done = null; if (Exports.saved?.projectId == pid) Exports.saved = null; close() }
        androidx.compose.animation.AnimatedVisibility(exporting != null || done != null || failedHere != null, Modifier.zIndex(50f).fillMaxSize(),
            enter = androidx.compose.animation.fadeIn(Motion.enter(200)), exit = androidx.compose.animation.fadeOut(Motion.exit(150))) {
            var job by remember { mutableStateOf(exporting) }
            if (exporting != null) job = exporting
            val ctx = androidx.compose.ui.platform.LocalContext.current
            BackHandler { if (failedHere != null) failedHere = null else if (done != null) closeDone() else close() }
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)).blockTouches(), contentAlignment = Alignment.Center) {
                ExportProgress(job, done, onCancel = { Exports.cancel(ctx) }, onBack = { close() }, onClose = ::closeDone,
                    onOpen = { s -> openSaved(ctx, s) }, failed = failedHere, onDismissFailed = { failedHere = null })
            }
        }
        // files coming in: over everything, no edits meanwhile, Cancel (ImportProgress)
        val importing = ed.importing?.takeIf { exporting == null }
        androidx.compose.animation.AnimatedVisibility(importing != null, Modifier.zIndex(49f).fillMaxSize(),
            enter = androidx.compose.animation.fadeIn(Motion.enter(200)), exit = androidx.compose.animation.fadeOut(Motion.exit(150))) {
            var imp by remember { mutableStateOf(importing) }
            if (importing != null) imp = importing
            BackHandler { imp?.job?.cancel() }
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)).blockTouches(), contentAlignment = Alignment.Center) {
                imp?.let { i -> ImportProgress(i, onCancel = { i.job?.cancel() }) }
            }
        }
        // the audio editor over the video, for a sound on a lane: its whole edit comes back on Done, as one undo
        androidx.compose.animation.AnimatedVisibility(
            editingSound != null, Modifier.zIndex(30f).fillMaxSize(),
            enter = EnterTransition.None, exit = ExitTransition.None,
        ) {
            var shown by remember { mutableStateOf(editingSound) }
            if (editingSound != null) shown = editingSound
            shown?.let { s ->
                val sub = remember(s) { EditorState(soundAsProject(s), forSound = true) {} }
                val away = remember(s) { KeptAway { vm.keepWhileAway(it) } }
                androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                    sub.endGesture(); away.leaving(ed.project, if (sub.project != soundAsProject(s)) ed.project.withSoundEdited(s, sub.project) else ed.project)
                }
                EditorScreen(vm, sub, statusDp, navDp, NESTED_IN, NESTED_OUT, onDone = {
                    sub.endGesture()
                    if (sub.project != soundAsProject(s)) ed.edit { withSoundEdited(s, sub.project) }
                    away.done(ed.project)
                    editingSound = null
                })
            }
        }
        // the photo editor over the video, for a photo on its timeline: Done (or Back, or swiping its Pill up) comes back
        androidx.compose.animation.AnimatedVisibility(
            editingPhoto != null, Modifier.zIndex(30f).fillMaxSize(),
            enter = EnterTransition.None, exit = ExitTransition.None,
        ) {
            var shownId by remember { mutableStateOf(editingPhoto) }
            if (editingPhoto != null) shownId = editingPhoto
            shownId?.let { id ->
                PhotoEditorScreen(vm, ed, statusDp, navDp, NESTED_IN, NESTED_OUT, clipId = id, inVideo = true, onClose = { editingPhoto = null })
            }
        }
        // a photo over the video, the same way: edited as a photo of its own, its edits brought back on Done
        androidx.compose.animation.AnimatedVisibility(
            editingOverlay != null, Modifier.zIndex(30f).fillMaxSize(),
            enter = EnterTransition.None, exit = ExitTransition.None,
        ) {
            var shownId by remember { mutableStateOf(editingOverlay) }
            if (editingOverlay != null) shownId = editingOverlay
            val o = shownId?.let { id -> ed.project.overlays.firstOrNull { it.id == id } }
            if (o != null) {
                val sub = remember(o.id) { EditorState(Project("overlay:${o.id}", o.name, Kind.PHOTO, clips = listOf(o.asClip()), createdAt = 0)) {} }
                fun Project.withSub() = withOverlayPhotoEdited(o.id, sub.project.clips.firstOrNull())
                val away = remember(o.id) { KeptAway { vm.keepWhileAway(it) } }
                androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                    sub.endGesture(); away.leaving(ed.project, ed.project.withSub())
                }
                PhotoEditorScreen(vm, sub, statusDp, navDp, NESTED_IN, NESTED_OUT, inVideo = true, onClose = {
                    sub.endGesture()
                    ed.edit { withSub() }
                    away.done(ed.project)
                    editingOverlay = null
                })
            }
        }
    }
}

/** The tools for how a video looks: while one is open, the preview takes the timeline's room (it's what's being changed, or the timeline isn't needed). */
private val PREVIEW_TOOLS = setOf(Tool.FILTER, Tool.STYLE, Tool.MASK, Tool.STICKER)

/** The editor's top bar's height (dp), for sharing out the room under it; the video's transport row's. */
private val TOP_BAR = 56.dp
private val TRANSPORT = 68.dp // the transport row: its 60dp play button and 4dp above and below
/** The least of the timeline a panel leaves showing: the ruler and a lane, so a clip, a sound or a text shows. */
private val TIMELINE_LEAST = 72.dp
/** Over the selected row while a panel keeps it: the pinned ruler and a little room. */
private val RULER_ROOM = 36.dp
/**
 * Room under the timeline's last row, so even the bottom one can be scrolled up under the ruler: all of [viewportPx]
 * while a panel that lifts the timeline holds the selected row there ([holding]); after, only as much as [scroll] still
 * reaches past the rows alone ([contentPx]), shrinking as it comes back. Taken away at once, the scroll snapped to the
 * new end, the timeline jumping as the panel finished closing (the audit 2026-12-20). Read at layout: scrolling never
 * recomposes.
 */
private fun Modifier.roomUnder(holding: Boolean, scroll: androidx.compose.foundation.ScrollState, contentPx: () -> Int, viewportPx: Int) = this.then(Modifier.layout { m: androidx.compose.ui.layout.Measurable, _: androidx.compose.ui.unit.Constraints ->
    val h = roomUnderPx(holding, scroll.value, contentPx(), viewportPx)
    val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(0, h))
    layout(0, h) { p.place(0, 0) }
})

/** [roomUnder]'s height: the whole [viewportPx] while [holding], else what a scroll at [scrollPx] still needs past [contentPx]. Pure. */
internal fun roomUnderPx(holding: Boolean, scrollPx: Int, contentPx: Int, viewportPx: Int): Int =
    if (holding) viewportPx else (scrollPx + viewportPx - contentPx).coerceIn(0, viewportPx)

/**
 * How far the time, transport and timeline are lifted for a panel ([Room.TIMELINE]): [rowBottom] (the selected row's
 * bottom, px down the window) brought [gap] above [panelTop], never past [topLimit] (under the top bar) for a block
 * whose top is at [blockTop]. Pure.
 */
internal fun liftPx(rowBottom: Float, panelTop: Float, blockTop: Float, topLimit: Float, gap: Float): Float =
    (rowBottom + gap - panelTop).coerceIn(0f, (blockTop - topLimit).coerceAtLeast(0f))

/** A panel's lift ([Room.TIMELINE]), alike in both editors: where the lifted block sits ([top]), it and its timeline ([at], set as they're placed), the lift on its spring. */
private class RowLift(val at: Array<androidx.compose.ui.layout.LayoutCoordinates?>, val top: androidx.compose.runtime.MutableFloatState, val lifted: State<Float>)

/**
 * The time, transport and timeline lifted ([on]) just far enough that the selected row (its bottom [rowBottom] down the
 * timeline, scrolled by [scroll]) sits above the panel ([panelTop], px down the window, read as it moves), never under
 * the top bar ([topLimit]). One for the video and audio editors (each had its own copy, the ponytail audit 2026-12-21).
 */
@Composable
private fun rememberRowLift(on: Boolean, scroll: androidx.compose.foundation.ScrollState, rowBottom: androidx.compose.ui.unit.Dp, panelTop: () -> Float, topLimit: Float): RowLift {
    val top = remember { mutableFloatStateOf(0f) }
    val at = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(2) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val lifted = liftOnSpring {
        scroll.value // (read: the row moves as the timeline scrolls)
        val b = at[0]; val tv = at[1]
        if (!on || b == null || tv == null || !b.isAttached || !tv.isAttached || rowBottom <= 0.dp) 0f else with(density) {
            liftPx(top.floatValue + b.localPositionOf(tv, androidx.compose.ui.geometry.Offset.Zero).y + rowBottom.toPx(), panelTop(), top.floatValue, topLimit, 12.dp.toPx())
        }
    }
    return RowLift(at, top, lifted)
}

/**
 * [target] (a lift, px) followed on a spring, worked out and animated outside composition: read in it, every frame of a
 * timeline scroll or a panel growing rebuilt the whole editor (the audit, 2026-12-20). Read it in a graphics layer.
 */
@Composable
private fun liftOnSpring(target: () -> Float): State<Float> {
    val now by rememberUpdatedState(target)
    val a = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { snapshotFlow { now() }.collectLatest { a.animateTo(it, Motion.noBounce()) } }
    return a.asState()
}

/** The audio editor's level meter's row (dp): its bar and padding. */
private const val METER_ROW = 18f
/** The least the audio editor's time, meter, transport and timeline take under its overview (dp): its divider stops there. */
private const val AUDIO_BLOCK_LEAST = 300f
/** The audio editor's overview at [saved] dp (its divider's), held to what [roomDp] (the editor's height) leaves. Pure. */
internal fun overviewHeight(saved: Float, roomDp: Float): Float = saved.coerceIn(80f, maxOf(80f, roomDp - TOP_BAR.value - AUDIO_BLOCK_LEAST))

/**
 * The top bar (mi. standard §3b): back to the projects at the left, the project's name (tap to rename) over what it is,
 * and Export at the right; the project's menu is the Pill's Settings.
 */
@Composable
private fun TopBar(vm: EditsViewModel, ed: EditorState, done: (() -> Unit)?, onSave: () -> Unit) {
    val ui = LocalUi.current
    Row(Modifier.fillMaxWidth().height(TOP_BAR).padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.FilledTonalIconButton(onClick = { if (done != null) done() else { ed.playing = false; vm.closeEditor() } }) {
            Sym("arrow_back", 24f, ui.cs.onSecondaryContainer, label = if (done != null) "Back to the video" else "Back to projects")
        }
        // under the name, while the videos' preview copies are made (media/Proxies.kt): what's happening and how far,
        // never over the picture (it plays meanwhile, just not as smoothly, the user, 2026-12-15)
        val videos = ed.project.clips.filter { it.hasVideo && !it.still }.map { it.uri }.distinct()
        val making = videos.filter { it in com.jlees.miedits.media.Proxies.pending }
        Column(
            Modifier.weight(1f).padding(start = 8.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                .then(if (done != null) Modifier else Modifier.touchable { vm.ask = Ask.RenameProject(ed.project.id) })
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Txt(ed.project.name, 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
            // what it is at a glance under its name (the user, 2026-12-16: the header looked blank)
            if (making.isEmpty()) Txt(projectFacts(ed.project), 12f, ui.cs.onSurfaceVariant, ui.semibold, maxLines = 1)
            else {
                val ready = videos.count { it in com.jlees.miedits.media.Proxies.ready }
                val all = ready + making.size
                val part by androidx.compose.animation.core.animateFloatAsState(
                    (ready + making.sumOf { (com.jlees.miedits.media.Proxies.pending[it] ?: 0f).toDouble() }.toFloat()) / all.coerceAtLeast(1), label = "copies")
                Txt("Making preview copies · $ready of $all", 11f, ui.cs.onSurfaceVariant, ui.semibold, maxLines = 1)
                androidx.compose.material3.LinearProgressIndicator(progress = { part }, Modifier.padding(top = 3.dp).fillMaxWidth(0.8f).height(3.dp),
                    color = ui.cs.primary, trackColor = ui.cs.surfaceContainerHighest, drawStopIndicator = {})
            }
        }
        if (done != null) { com.jlees.miedits.ui.common.SoftButton(onClick = done) { Txt("Done", 16f, ui.cs.primary, ui.bold) }; return@Row }
        // (the project's menu is the Pill's Settings, a panel like the others: no ⋮ here, the user, 2026-12-15)
        if (ed.project.clips.isNotEmpty() || ed.project.audio.isNotEmpty()) com.jlees.miedits.photo.ExportButton(onSave)
    }
}

/**
 * Where the playhead is (in the middle, over the timeline's playhead), and an export's progress. It's also the divider
 * between the preview (an audio project's overview) and the timeline: a small grip shows it can be dragged.
 */
@Composable
private fun InfoRow(ed: EditorState, modifier: Modifier = Modifier, divider: Boolean = false, onFit: () -> Unit) {
    val ui = LocalUi.current
    val job = Exports.current
    Column(modifier.fillMaxWidth()) {
        if (divider) Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 36.dp, height = 4.dp).background(ui.cs.outlineVariant, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)))
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
            val busy = ed.busy
            if (busy != null) {
                // a long job on this project (reversing): how far, and a way to stop it
                Txt("${busy.label} ${Math.round(busy.progress * 100)}%", 13f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.align(Alignment.CenterStart))
                com.jlees.miedits.ui.common.SoftButton(onClick = busy.cancel, Modifier.align(Alignment.CenterEnd)) { Txt("Cancel", 14f, ui.cs.primary, ui.bold) }
            } else if (job != null && job.projectId == ed.project.id) {
                Txt("Exporting ${Math.round(job.progress * 100)}%", 13f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.align(Alignment.CenterStart))
            } else Row(Modifier.align(Alignment.CenterStart)) {
                // undo and redo always here beside the time, dimmed when there's nothing (the user, 2026-12-15: not at
                // the very top); the Pill's sideways swipes are the quick way
                androidx.compose.material3.IconButton(onClick = ed::undo, enabled = ed.canUndo) { Sym("undo", 22f, ui.cs.onSurface.copy(alpha = if (ed.canUndo) 1f else 0.38f), label = "Undo") }
                androidx.compose.material3.IconButton(onClick = ed::redo, enabled = ed.canRedo) { Sym("redo", 22f, ui.cs.onSurface.copy(alpha = if (ed.canRedo) 1f else 0.38f), label = "Redo") }
            }
            // the whole edit in view, on the time's other side; beside it, a keyframe for what's selected, at the playhead
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                // (the audio editor's too: a clip's volume keyframed there as well; its Fit here too, as a video's, the user, 2026-12-20)
                KeyButton(ed)
                if (ed.project.clips.isNotEmpty() || ed.project.audio.isNotEmpty()) androidx.compose.material3.IconButton(onClick = onFit) {
                    Sym("fit_screen", 22f, ui.cs.onSurface, label = "Show the whole edit")
                }
            }
            // the time in the middle, right over the playhead, then the length
            Row(verticalAlignment = Alignment.Bottom) {
                Txt(clockTenths(ed.playhead), 16f, ui.cs.onSurface, ui.bold, scaled = false)
                Txt(" / ${clock(ed.project.duration())}", 13f, ui.cs.onSurfaceVariant, ui.semibold, scaled = false)
            }
            // under it, small, how long what's selected is (the user, 2026-12-20): laid over the room below the time, so
            // the time and everything else stay exactly where they were
            selectedSpan(ed.project, ed.selection)?.let { (a, b) ->
                Txt(spanLength(b - a), 11f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.align(Alignment.Center).offset(y = 18.dp), scaled = false, maxLines = 1)
            }
        }
    }
}

/** Where the selected clip, sound or overlay starts and ends on the timeline (ms); null for anything else. Pure. */
internal fun selectedSpan(p: com.jlees.miedits.projects.Project, s: Selection?): Pair<Long, Long>? = when (s) {
    is Selection.Clip -> p.clips.indexOfFirst { it.id == s.id }.takeIf { it >= 0 }?.let { i -> p.clipStarts()[i].let { a -> a to a + p.clips[i].length() } }
    is Selection.Sound -> p.audio.firstOrNull { it.id == s.id }?.let { it.startMs to it.endMs() }
    is Selection.Overlay -> p.overlays.firstOrNull { it.id == s.id }?.let { it.startMs to it.endMs }
    else -> null
}

/** A selection's length to the hundredth: "2.43 s" under a minute, else as the clock ("1:05.20"). */
internal fun spanLength(ms: Long): String {
    val hundredths = (ms.coerceAtLeast(0) % 1000 / 10).toString().padStart(2, '0')
    return if (ms < 60_000) "${ms / 1000}.$hundredths s" else "${clock(ms)}.$hundredths"
}

/**
 * A keyframe for what's selected (a clip's framing, an overlay's place, size and turn) at the playhead: a diamond,
 * filled when there's one there (tapped, it's taken away), outlined when not (tapped, one is made of how it is now).
 * Shown while a clip or overlay under the playhead is selected. Once there's one, every change made to it at another
 * moment makes a keyframe there (Keyframes.kt), so moving the playhead and moving the thing is how it's animated.
 */
@Composable
private fun KeyButton(ed: EditorState) {
    val ui = LocalUi.current
    val p = ed.project; val t = ed.playhead
    val id = keyTarget(ed) ?: return
    val on = p.hasKeyAt(id, t)
    val fill = ui.cs.primary; val line = ui.cs.onSurface
    androidx.compose.material3.IconButton(onClick = {
        ed.edit { toggleKeyAt(id, t) }
    }, Modifier.semantics { contentDescription = if (on) "Remove keyframe" else "Add keyframe" }) {
        androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
            val r = size.minDimension / 2 * 0.8f; val c = center
            val d = androidx.compose.ui.graphics.Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close() }
            if (on) drawPath(d, fill) else drawPath(d, line, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        }
    }
}

/**
 * What [KeyButton] keyframes: the selected clip or overlay when the playhead is on it; none in a video's sound opened
 * in the audio editor (its pieces go back as sounds, which have no keyframes: [EditorState.forSound]). Pure.
 */
internal fun keyTarget(ed: EditorState): String? {
    if (ed.forSound) return null
    val p = ed.project; val t = ed.playhead
    return when (val s = ed.selection) {
        // (an audio project's clip too: its volume keyframed, as a video's clip's; the user, 2026-12-20)
        is Selection.Clip -> p.clips.indexOfFirst { it.id == s.id }.takeIf { it >= 0 && (p.clips[it].hasVideo || p.kind == Kind.AUDIO) }?.let { i ->
            val st = p.clipStarts()[i]; s.id.takeIf { t in st..st + p.clips[i].length() } }
        is Selection.Overlay -> p.overlays.firstOrNull { it.id == s.id && t in it.startMs..it.endMs }?.id
        else -> null
    }
}

/** Why [p] can't be exported yet ("Add a clip to export"), or null when it can. Pure. */
internal fun exportBlocker(p: Project): String? = when {
    p.kind == Kind.PHOTO && p.clips.isEmpty() -> "Pick a photo to export"
    p.kind == Kind.VIDEO && p.clips.isEmpty() -> "Add a clip to export"
    p.clips.isEmpty() && p.audio.isEmpty() -> "Add some sound to export"
    else -> null
}

/** The export menu over [ed], or a notice of what's missing: the top bar's Export and the project menu's, alike (two
 *  copies of this had drifted, the audit 2026-12-20). */
internal fun openExport(ed: EditorState) {
    exportBlocker(ed.project)?.let { return Notices.show(it) }
    ed.playing = false; ed.selection = null; ed.tool = Tool.EXPORT
}

/**
 * What a swipe down on the Pill does: puts the open panel away, or, while recording (the recorder stays till it's
 * stopped), nothing at all, so the panel the swipe pulled down springs back (given a callback that did nothing, it was
 * left cut off, Stop out of sight; the changes audit 2026-12-22). Pure.
 */
internal fun swipeDownFor(recording: Boolean, close: () -> Unit): (() -> Unit)? = if (recording) null else close

/**
 * An editor opened inside the video's (a photo over it, a sound): what it's done put in the store as the app's left
 * ([leaving], [save]), and set right on Done ([done]): undone after coming back, nothing changed the video's project
 * and nothing saved it, so the undone edits came back at the next opening (the changes audit 2026-12-22).
 */
internal class KeptAway(private val save: (Project) -> Unit) {
    private var kept = false
    /** The app's being left: [withSub], the video's project with this editor's edits, kept if it differs from [now]. */
    fun leaving(now: Project, withSub: Project) { if (withSub != now) { save(withSub); kept = true } }
    /** Done: the video's project as it now is saved again if something was kept while away. */
    fun done(now: Project) { if (kept) { save(now); kept = false } }
}

/** A project at a glance, for the top bar: "0:42 · 12 clips · 2 sounds · 9:16". Pure. */
internal fun projectFacts(p: Project): String {
    fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"
    val parts = arrayListOf(com.jlees.miedits.projects.clock(p.duration()))
    if (p.clips.isNotEmpty()) parts += count(p.clips.size, "clip")
    if (p.audio.isNotEmpty()) parts += count(p.audio.size, "sound")
    if (p.overlays.isNotEmpty()) parts += count(p.overlays.size, "overlay")
    if (p.kind == Kind.VIDEO && p.clips.any { it.hasVideo }) parts += if (p.aspect != com.jlees.miedits.projects.Aspect.ORIGINAL) p.aspect.label else {
        // its own shape: as a ratio when it's a plain one, else its size
        val (w, h) = com.jlees.miedits.export.frameSize(p, com.jlees.miedits.export.Quality.STANDARD)
        val g = generateSequence(w to h) { (a, b) -> if (b == 0) null else b to a % b }.last().first.coerceAtLeast(1)
        if (w / g <= 32 && h / g <= 32) "${w / g}:${h / g}" else "$w×$h"
    }
    return parts.joinToString(" · ")
}

/** How the editor makes room for what's open in the Pill (the user, 2026-12-15). */
internal enum class Room {
    /** The panel over the editor's bottom, nothing behind it moving: adding, recording, colour, the project's settings. */
    OVER,
    /** Nothing shrinking: the timeline brought up (over the preview, as far as it takes) so the row being changed shows
     *  above the panel: speed, volume, More. */
    TIMELINE,
    /** The editor shrinking above the panel, the timeline giving up its room first. */
    FIT,
}

internal fun roomFor(tool: Tool?, recording: Boolean): Room = when {
    recording || tool == Tool.ADD || tool == Tool.FILTER || tool == Tool.SETTINGS || tool == Tool.EXPORT -> Room.OVER
    // (Transition too: the clip, join or end it's for stays in view, the user, 2026-12-19)
    tool == Tool.SPEED || tool == Tool.VOLUME || tool == Tool.MORE || tool == Tool.TRANSITION -> Room.TIMELINE
    else -> Room.FIT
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

/** An editor opened over the video editor (a sound's, a photo's): its content slides up into place, its Pill stays put. */
private val NESTED_IN = androidx.compose.animation.slideInVertically(Motion.enter(300)) { it / 3 } + androidx.compose.animation.fadeIn(Motion.enter(200))
private val NESTED_OUT = androidx.compose.animation.slideOutVertically(Motion.exit(180)) { it / 3 } + androidx.compose.animation.fadeOut(Motion.exit(150))

/**
 * The editor lifting and shrinking as its Pill is swiped up ([c]: 0..1), rounding its corners as it goes. A spring back
 * carries [c] a little below 0: kept at 0 (a negative corner throws, and crashed the app on a Pixel, 2026-12-14).
 */
internal fun Modifier.closingLift(c: () -> Float, lift: Float = CLOSE_DRAG) = graphicsLayer {
    val k = c().coerceIn(0f, 1f)
    translationY = -k * lift * density
    scaleX = 1f - 0.12f * k; scaleY = 1f - 0.12f * k
    alpha = 1f - 0.5f * k
    shape = androidx.compose.foundation.shape.RoundedCornerShape((28 * k).dp); clip = k > 0f
}

/**
 * Where the editor's Pill sits when the editor is open (window px), whatever the editor's growing layer is doing: measured
 * against the editor's page inside that layer (full screen at rest), so the Pill that morphs between it and the home
 * bar's goes straight along the bottom and never rides the shrinking editor (the user, 2026-12-14).
 */
internal fun pillAtRest(vm: EditsViewModel, c: androidx.compose.ui.layout.LayoutCoordinates): androidx.compose.ui.geometry.Rect? = pillIn(vm.editorPill.page, c)

/** A Pill's place ([c]) measured against the page it's on ([page], scaled as it grows), so the growing never moves it. */
internal fun pillIn(page: androidx.compose.ui.layout.LayoutCoordinates?, c: androidx.compose.ui.layout.LayoutCoordinates): androidx.compose.ui.geometry.Rect? {
    if (!c.isAttached) return null
    val pg = page?.takeIf { it.isAttached } ?: return c.boundsInWindow()
    return pg.localBoundingBoxOf(c, clipBounds = false)
}

/**
 * The panel left open after the selection changes to [kind] (null: nothing selected) from [wasKind]: one about a
 * selection closes when nothing is selected or another kind of thing is (an overlay with a clip's Speed open: its
 * panel would be empty; the join beside an open clip keeps Transition); Add, Export and Settings close once something
 * is picked; Effects with nothing selected is the whole sound's. Pure, tested (the structure audit 2026-12-21).
 */
internal fun toolAfterSelection(tool: Tool?, wasKind: String?, kind: String?, selected: Boolean): Tool? {
    val needsSelection = tool !in listOf(null, Tool.ADD, Tool.EXPORT, Tool.EFFECTS, Tool.STICKER, Tool.SETTINGS)
    val switched = wasKind != null && kind != null && kind != wasKind && !(kind == "transition" && tool == Tool.TRANSITION)
    return when {
        needsSelection && (!selected || switched) -> null
        selected && tool in listOf(Tool.ADD, Tool.EXPORT, Tool.SETTINGS) -> null
        // (Sticker, open on a sticker or from Add, isn't a clip's: it stayed open as Add a Sticker beside a clip's Pill)
        selected && tool == Tool.STICKER && kind != "overlay:STICKER" -> null
        else -> tool
    }
}
