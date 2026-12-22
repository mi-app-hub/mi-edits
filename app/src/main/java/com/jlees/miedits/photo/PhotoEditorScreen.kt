// The photo editor (mi. standard §3b, as the video editor): the top bar (back, the name over what it is, Export), the
// photo (pinch to zoom, double-tap to fit, hold to see the original), a row under it with undo and redo, and Compare (as
// the other editors' time row), and the Pill: AI · Adjust · Crop · Spot Edits · Settings (the user, 2026-12-20: every
// tool that runs a model in AI; Looks the first page of Adjust, as a video's; Settings a panel in the Pill, as the other
// editors'). Each tool's panel slides up from the bottom and the photo shrinks to stay in view above it. Swipe the Pill
// right to undo, left to redo, up to go back.
// It edits one clip of the open project: a photo project's own photo, or a photo on a video's timeline ([inVideo]: the
// photo editor opened over the video editor, its last tool Done instead of Settings, back to the video when finished).
// Every change is the project's (EditorState), so undo, saving and the video's preview all follow it.
package com.jlees.miedits.photo

import androidx.compose.foundation.gestures.calculateRotation
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.editor.EditorPill
import com.jlees.miedits.editor.closingLift
import com.jlees.miedits.editor.EditorState
import com.jlees.miedits.editor.PillTool
import com.jlees.miedits.editor.Tool
import com.jlees.miedits.editor.addMedia
import com.jlees.miedits.ui.ProjectMenuContent
import com.jlees.miedits.effects.Crop
import com.jlees.miedits.export.Destination
import com.jlees.miedits.export.safeName
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.projects.Project
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.animation.core.VectorConverter
import kotlinx.coroutines.withContext
import androidx.compose.ui.zIndex
import java.util.UUID

/** The photo shown in the editor is drawn at most this big on its longer side (the export draws it at its own size). */
private const val VIEW_EDGE = 1200
/** A draft's (drawn on every change while a finger moves): small, so it keeps up. Zoomed in, the part on screen is drawn instead, sharp. */
private const val DRAFT_EDGE = 560

/** The part of the photo on screen while zoomed in ([view]: fractions of the finished picture), drawn at its own resolution. */
private class Part(val image: androidx.compose.ui.graphics.ImageBitmap, val view: android.graphics.RectF)

private enum class PhotoTool { AI, ADJUST, CROP, MASKS }

@Composable
fun AnimatedVisibilityScope.PhotoEditorScreen(
    vm: EditsViewModel, ed: EditorState, statusDp: Float, navDp: Float, enter: EnterTransition, exit: ExitTransition,
    clipId: String? = null, inVideo: Boolean = false, onClose: () -> Unit = { ed.playing = false; vm.closeEditor() },
    /** A swipe up on its Pill: how far the finger has gone (dp), the project shrinking back into its card with it (App). */
    onShrink: (Float) -> Unit = {},
    /** …and let go short of closing: it grows back. */
    onShrinkRelease: () -> Unit = {},
) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val p = ed.project
    val clip: Clip? = if (clipId != null) p.clips.firstOrNull { it.id == clipId } else p.clips.firstOrNull()
    // over a video, its photo gone (Undo went back past adding it): back to the video, rather than offering to pick one
    val closeNow by rememberUpdatedState(onClose)
    LaunchedEffect(inVideo, clip == null) { if (inVideo && clipId != null && clip == null) closeNow() }
    var tool by remember { mutableStateOf<PhotoTool?>(null) }
    var comparing by remember { mutableStateOf(false) } // the top bar's Compare held
    var cropRatio by remember { mutableIntStateOf(0) }
    var framing by remember { mutableStateOf(false) } // the Crop panel on Border
    // Crop's Straighten or Perspective open: the Pill its bar (X puts the crop back as it was, ✓ keeps it, one undo)
    var cropMode by remember { mutableStateOf<CropMode?>(null) }
    var cropAtOpen by remember { mutableStateOf<Crop?>(null) } // the crop as the mode opened: X brings it back
    // the ratio chip follows the photo's turn however it's turned (Rotate, or its Undo and Redo: tapped only, an Undo
    // left 9:16 on a 16:9 frame, and the next drag snapped it, the audit 2026-12-20)
    val turnedNow = (clip?.crop?.quarter ?: 0) % 2
    var turnedWas by remember { mutableIntStateOf(turnedNow) }
    LaunchedEffect(turnedNow) { if (turnedNow != turnedWas) { cropRatio = turnedRatio(cropRatio); turnedWas = turnedNow } }
    var chosenMask by remember { mutableStateOf<String?>(null) }
    // a spot edit being placed or painted on the photo: the Pill a small bar (spotTools), as Erase's (the user, 2026-12-20)
    var placing by remember { mutableStateOf(false) }
    // the AI panel's pages (what this photo can use) and the one open
    val aiPagesHere = remember(inVideo, clipId) { aiPages(inVideo, overlay = inVideo && clipId == null) }
    // (none at first: a tile's tapped, the user, 2026-12-20)
    var aiPage by remember { mutableStateOf<AiPage?>(null) }
    var brush by remember { mutableStateOf(BrushSettings()) }
    // Erase open (the AI panel's): what's painted to go (a brush mask of its own, not the photo's), and whether it's running
    var erasing by remember { mutableStateOf<com.jlees.miedits.effects.Mask?>(null) }
    var erasingNow by remember { mutableStateOf(false) }
    // Isolate open (the same bar and marking, its action keeping what's marked and the rest see-through)
    var isolating by remember { mutableStateOf(false) }
    // Find Objects (Erase's default): after each stroke, the thing brushed over or round is found and added (its image)
    var findObjects by remember { mutableStateOf(true) }
    var findingNow by remember { mutableStateOf(false) }
    var findJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // what's marked, stroke by stroke, and its own Undo (each stroke adds to it: drawing again never starts it afresh)
    val marks = remember { MarkHistory() }
    /** Strokes drawn and not yet looked at. */
    fun pending() = erasing?.strokes?.drop(marks.now.strokes.size).orEmpty()
    /** What Erase or Isolate takes (and shows): everything found, what's painted, and what's just been drawn. */
    fun erasable(): com.jlees.miedits.effects.Mask? = erasing?.let { marks.now.mask(it, pending()) }
    // AI put away: Erase with it, and no tile picked next time
    LaunchedEffect(tool) { if (tool != PhotoTool.AI) { erasing = null; aiPage = null }; if (tool != PhotoTool.MASKS) placing = false; if (tool != PhotoTool.CROP && cropMode != null) { ed.endGesture(); cropMode = null } }
    // Spot Edits opened the very first time: a note, once (it's an advanced part, being made friendlier)
    LaunchedEffect(tool) {
        if (spotEditsNoteDue(tool == PhotoTool.MASKS, vm.settings)) {
            vm.updateSettings { copy(spotEditsNoted = true) }
            vm.ask = Ask.Alert("Spot Edits", SPOT_EDITS_NOTE)
        }
    }
    // Erase put away: what it looked for goes too
    LaunchedEffect(erasing == null) { if (erasing == null) { isolating = false; marks.clear(); findJob?.cancel(); findingNow = false } }
    // (only once a run's done with it: Back, Export or a swipe down mid-erase took the found mask from under it, and it
    // erased only the tapped dots, the audit 2026-12-20)
    // (nor while an Erase left running in the background reads it: reopening the editor deleted it, the audit 2026-12-21)
    val forget = mayForgetFound(erasing != null, erasingNow, AiWork.clip != null)
    LaunchedEffect(forget) { if (forget) withContext(Dispatchers.IO) { Segmenter.forgetFound(ctx) } }
    // the photo as the editor reads it (for Looks' tiles, Select Subject and Find Objects)
    val source = remember(clip?.picture) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(clip?.picture) { source.value = clip?.let { c -> withContext(Dispatchers.IO) { PhotoRender.decode(ctx, c.picture, VIEW_EDGE) } } }
    /** What's painted to erase looked at again (a stroke ended, Find Objects turned on or off). */
    fun refind() {
        val m = erasing ?: return
        findJob?.cancel(); findingNow = false
        val base = marks.now
        val new = m.strokes.drop(base.strokes.size).takeIf { it.isNotEmpty() } ?: return
        if (!findObjects) return run { marks.commit(base.after(m.strokes, null)); ed.clearRedo() }
        findJob = scope.launch {
            findingNow = true
            // (the photo still being read, just after an Erase landed: waited for, not taken as Paint Only, which erased
            // only the line, the audit 2026-12-21; one that can't be read is painted)
            val photo = awaitValue(10_000) { source.value }
                ?: return@launch run { findingNow = false; if (erasing?.strokes == m.strokes && marks.now == base) { marks.commit(base.after(m.strokes, null)); ed.clearRedo() } }
            // only the new strokes, added to what was found before (Erase takes a pixel more round it; Isolate the
            // model's own soft edge)
            val found = Segmenter.find(ctx, photo, new, grow = !isolating, previous = base.found)
            findingNow = false
            // (only if nothing's been drawn or undone since)
            if (erasing?.strokes == m.strokes && marks.now == base) { marks.commit(base.after(m.strokes, found)); ed.clearRedo() }
        }
    }
    // while marking, Undo and Redo go a stroke at a time (then on to the photo's edits)
    val markSteps = remember {
        EditorState.Steps(
            canUndo = { marks.canUndo || pending().isNotEmpty() },
            canRedo = { marks.canRedo },
            undo = {
                findJob?.cancel(); findingNow = false
                erasing?.let { m -> if (pending().isNotEmpty()) erasing = m.copy(strokes = marks.now.strokes) else marks.undo()?.let { erasing = m.copy(strokes = it.strokes) } }
            },
            redo = { findJob?.cancel(); findingNow = false; marks.redo()?.let { n -> erasing = erasing?.copy(strokes = n.strokes) } },
        )
    }
    SideEffect { ed.steps = if (erasing != null) markSteps else null }
    // (left however it's left, over a video too: a crop mode's change, one gesture, ended and saved, or the video's
    // preview waited for it and it wasn't saved till some later edit, the audit 2026-12-20)
    DisposableEffect(Unit) { onDispose { ed.steps = null; ed.endGesture() } }
    var pillPx by remember { mutableIntStateOf(0) } // the Pill's height, a panel in it or not: the photo ends above it

    // ---- picking the photo (a new photo project opens straight onto it)
    // the phone's photo picker (Google Photos on a Pixel), photos only
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.addMedia(listOf(uri)) }
    val photosOnly = androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    LaunchedEffect(Unit) { if (vm.pickOnOpen && clip == null) { vm.pickOnOpen = false; pick.launch(photosOnly) } }

    // ---- saving a copy (asked where, when exports ask every time)
    var pendingExport by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = PhotoOptionsSaver) { mutableStateOf<PhotoOptions?>(null) }
    fun runExport(o: PhotoOptions, to: Destination) {
        val c = clip ?: return
        Notices.show("Exporting ${p.name}")
        vm.viewModelScope.launch {
            val saved = exportPhoto(ctx, c, p.name, o.copy(datedAt = vm.exportDate(p)), to)
            Notices.show(if (saved != null) "Saved ${p.name}" else "Couldn't save the photo", done = saved != null)
            if (saved != null) vm.exported(p.id)
        }
    }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { uri ->
        val o = pendingExport; pendingExport = null
        if (uri != null && o != null) runExport(o, Destination.File(uri))
    }

    /** A change to this photo's clip: [live] while a finger moves (one undo for the drag), else an edit of its own. */
    fun change(live: Boolean = true, f: Clip.() -> Clip) {
        val id = clip?.id ?: return
        val g: Project.() -> Project = { copy(clips = clips.map { if (it.id == id) it.f() else it }) }
        if (live) ed.live(g) else ed.edit(g)
    }
    val done = { ed.endGesture() }
    // (a crop mode's changes are one gesture, ended by ✓; X sets the crop back first, so there's nothing to undo)
    fun openCropMode(m: CropMode) { ed.endGesture(); cropAtOpen = clip?.crop; cropMode = m }
    fun doneCropMode() { ed.endGesture(); cropMode = null }
    // (the gesture under way put back as it was: nothing left to undo, nothing lost from before)
    fun cancelCropMode() {
        ed.cancelGesture()
        // (a gesture ended underneath it, by Redo or an Enhance landing: what's left of the mode's change set back too)
        cropAtOpen?.let { b -> if (clip?.crop != b) change(live = false) { copy(crop = b) } }
        cropMode = null
    }

    BackHandler {
        when {
            ed.tool == Tool.EXPORT || ed.tool == Tool.SETTINGS -> ed.tool = null
            erasing != null -> { erasing = null; tool = null }
            placing -> placing = false
            cropMode != null -> cancelCropMode()
            tool != null -> tool = null
            else -> onClose()
        }
    }

    val closing = remember { androidx.compose.animation.core.Animatable(0f) }
    val open by transition.animateFloat(
        transitionSpec = { if (targetState == EnterExitState.Visible) com.jlees.miedits.ui.common.Motion.enter(300) else com.jlees.miedits.ui.common.Motion.exit(180) }, label = "photo open",
    ) { if (it == EnterExitState.Visible) 1f else 0f }
    val bottomDp = navDp + 20f + maxOf(70f, pillPx / density.density)
    val bottom by animateFloatAsState(bottomDp, Motion.noBounce(), label = "photo bottom")

    Box(Modifier.fillMaxSize().blockTouches()) {
        // a swipe up on the Pill lifts and shrinks the photo with the finger; the Pill itself stays where it is
        Box(Modifier.fillMaxSize().closingLift({ closing.value }, 220f).animateEnterExit(enter = enter, exit = exit).background(ui.homeBackground)) {
            Column(Modifier.fillMaxSize().padding(top = statusDp.dp).paddingDp(bottom = { bottom }), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = COMFORTABLE_WIDTH.dp).fillMaxSize()) {
                    // Export: the export menu, as the project menu's Export opens it
                    TopBar(vm, ed, clip, inVideo, onClose) {
                        // (a mode on the Pill ends first: its bar held the panel back, and Export came up later, unasked)
                        // (tapped again, put away)
                        if (ed.tool == Tool.EXPORT) ed.tool = null else {
                            if (cropMode != null) doneCropMode(); placing = false; erasing = null
                            ed.selection = null; ed.tool = Tool.EXPORT
                        }
                    }
                    // (over a video with its photo gone, it's closing: nothing to pick while it slides away)
                    if (clip == null && inVideo && clipId != null) Spacer(Modifier.weight(1f))
                    else if (clip == null) {
                        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Sym("photo", 50f, ui.cs.onSurfaceVariant)
                            Txt("No Photo Yet", 16f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(top = 10.dp, bottom = 20.dp))
                            if (!ed.adding) Button({ pick.launch(photosOnly) }, Modifier.height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = ui.cs.primary, contentColor = ui.cs.onPrimary)) {
                                Sym("add_photo_alternate", 20f, ui.cs.onPrimary, Modifier.padding(end = 8.dp)); Txt("Pick a Photo", 16f, ui.cs.onPrimary, ui.bold)
                            }
                        }
                    } else {
                        // under the top bar (and, being earlier, the Pill): a zoomed-in photo goes behind them
                        // (Erase, the AI panel's, paints over the photo as a spot edit does)
                        // (and Fill Border shows it in its frame, as Crop's Border: its shapes and border slider make room round it)
                        val fillPage = tool == PhotoTool.AI && aiPage == AiPage.FILL
                        PhotoView(clip, if (tool == PhotoTool.AI && erasing != null) PhotoTool.MASKS else if (fillPage) PhotoTool.CROP else tool, framing || fillPage, comparing, cropRatio, chosenMask, brush, erasing, erasable(), if (findingNow) "Finding…" else null,
                            Modifier.weight(1f).fillMaxWidth().zIndex(-1f), { c -> change { c } }, done, { erasing = it }, { refind() },
                            perspective = tool == PhotoTool.CROP && cropMode == CropMode.PERSPECTIVE, inCropMode = tool == PhotoTool.CROP && cropMode != null)
                        PhotoInfoRow(ed) { comparing = it }
                    }
                }
            }
        }

        // ---- the Pill: the photo's tools, then Settings (its menu, Export there, a panel as the other editors') or, over a
        // video, Done
        fun stopErasing() { erasing = null; tool = null }
        /** Isolate: what's marked kept, the rest see-through, cropped round it; one undo, and done. */
        fun isolateNow() {
            val c = clip ?: return
            val marked = erasable()
            if (AiWork.clip != null && !erasingNow) return Notices.show("One moment: ${AiWork.label.lowercase()} first")
            if (marked == null || erasing?.strokes?.isNotEmpty() != true || erasingNow) return
            erasingNow = true
            // (only if still isolating: closed meanwhile, whatever's open now stays)
            vm.retouch(ctx, ed.project.id, c, marked, isolate = true, busy = { erasingNow = it }) { if (erasing != null) stopErasing() }
        }
        fun eraseNow() {
            val c = clip ?: return
            val painted = erasable()
            // one model at a time on a photo (Enhance, Select Subject): they'd overwrite each other
            if (AiWork.clip != null && !erasingNow) return Notices.show("One moment: ${AiWork.label.lowercase()} first")
            if (painted == null || erasing?.strokes?.isNotEmpty() != true || erasingNow) return
            erasingNow = true
            // erased: ready for the next, still erasing till Close or Done (the user, 2026-12-20); Undo now undoes it
            vm.retouch(ctx, ed.project.id, c, painted, isolate = false, busy = { erasingNow = it }) { erasing = erasing?.copy(strokes = emptyList(), image = null); marks.clear() }
        }
        // the spot edit being placed (none left: placing ends)
        val spot = clip?.takeIf { placing && tool == PhotoTool.MASKS }?.let { c -> c.masks.firstOrNull { it.id == chosenMask } ?: c.masks.firstOrNull() }
        val tools = if (erasing != null) eraseTools(
            painted = erasing?.strokes?.isNotEmpty() == true, busy = erasingNow || findingNow, find = findObjects, running = erasingNow,
            onClose = ::stopErasing, onFind = { findObjects = it }, onDone = ::stopErasing, onErase = { if (isolating) isolateNow() else eraseNow() },
            isolate = isolating,
        ) else if (cropMode == CropMode.PERSPECTIVE && clip != null) perspectiveTools(clip.crop.keystone.isNotEmpty(), ::cancelCropMode,
            onReset = { change { copy(crop = crop.copy(keystone = emptyList())) } }, onDone = ::doneCropMode,
        ) else if (cropMode == CropMode.STRAIGHTEN) listOf(
            PillTool("close", "Cancel straightening", caption = "Cancel", onClick = ::cancelCropMode), PillTool("check", "Done straightening", caption = "Done", onClick = ::doneCropMode),
        ) else if (spot != null) spotTools(spot.kind, rubbing = brush.erase, inverted = spot.invert,
            onClose = { placing = false; tool = null }, onRub = { brush = brush.copy(erase = it) },
            onInvert = { change(live = false) { copy(masks = masks.map { if (it.id == spot.id) it.copy(invert = !it.invert) else it }) } },
            onDone = { placing = false },
        ) else listOf(
            PillTool("auto_awesome", "AI tools", clip != null && aiPagesHere.isNotEmpty(), caption = "AI", on = tool == PhotoTool.AI) { ed.tool = null; tool = if (tool == PhotoTool.AI) null else PhotoTool.AI },
            PillTool("tune", "Adjust", clip != null, on = tool == PhotoTool.ADJUST) { ed.tool = null; tool = if (tool == PhotoTool.ADJUST) null else PhotoTool.ADJUST },
            PillTool("crop_rotate", "Crop", clip != null, on = tool == PhotoTool.CROP) { ed.tool = null; tool = if (tool == PhotoTool.CROP) null else PhotoTool.CROP },
            PillTool("auto_fix_high", "Spot Edits", clip != null, on = tool == PhotoTool.MASKS) { ed.tool = null; tool = if (tool == PhotoTool.MASKS) null else PhotoTool.MASKS },
            if (inVideo) PillTool("check", "Done", onClick = onClose)
            else PillTool("settings", "Project settings", caption = "Settings", on = ed.tool == Tool.SETTINGS) { tool = null; ed.tool = if (ed.tool == Tool.SETTINGS) null else Tool.SETTINGS },
        )
        // ---- the tools' panels: held inside the Pill, which grows up round them (tapping the tool again, or swiping
        // the Pill down, puts one away); Export, from the project's menu, the same way
        val shown = tool
        /** A spot edit started: made, numbered when there's one of its name, chosen. */
        fun addSpot(c: Clip, st: SpotStart) {
            fun add() {
                val made = st.make(UUID.randomUUID().toString(), if (c.width > 0 && c.height > 0) c.width.toFloat() / c.height else 1f)
                // numbered when there's one of its name already ("Sky 2")
                val n = c.masks.count { it.name == made.name || it.name.startsWith(made.name + " ") }
                val m = if (n == 0) made else made.copy(name = "${made.name} ${n + 1}")
                change(live = false) { copy(masks = masks + m) }; chosenMask = m.id
                // straight onto the photo to place or paint it, the Pill small; Done, then its look
                placing = true; brush = brush.copy(erase = false)
                if (m.kind == com.jlees.miedits.effects.MaskKind.SUBJECT && m.image == null) Notices.show("Tap what you'd like to select")
            }
            // Select Subject's model isn't in the app: downloaded once, from GitHub, when you say so
            if (st.kind == com.jlees.miedits.effects.MaskKind.SUBJECT) vm.withModels(ctx, "Select Subject", listOf(Models.SELECT)) { add() } else add()
        }
        val panel: (@Composable ColumnScope.() -> Unit)? = when {
            // the project's settings, as the other editors' (its menu, compact: Export, Rename, Duplicate, Repair, Delete)
            ed.tool == Tool.SETTINGS -> { { com.jlees.miedits.editor.PillPanel(onClose = { ed.tool = null }) {
                ProjectMenuContent(vm, p, act = { f: () -> Unit -> ed.tool = null; f() }, saveFrame = {}, compact = true)
            } } }
            clip == null -> null
            // a crop mode: its bar alone, the photo as big as it gets
            cropMode != null -> null
            // placing a spot edit: only what's for drawing it over the bar (a gradient's dots need nothing)
            spot != null -> if (spot.kind == com.jlees.miedits.effects.MaskKind.LINEAR) null else { { com.jlees.miedits.editor.PillPanel(onClose = { placing = false }) {
                if (spot.kind.painted) {
                    com.jlees.miedits.effects.LookSlider("Brush Size", brush.size, 0.01f..0.3f) { brush = brush.copy(size = it.coerceAtLeast(0.01f)) }
                    com.jlees.miedits.effects.LookSlider("Softness", brush.soft, 0f..1f) { brush = brush.copy(soft = it) }
                } else com.jlees.miedits.effects.LookSlider("Feather", spot.feather, 0f..1f, onDone = done) { f ->
                    change { copy(masks = masks.map { if (it.id == spot.id) it.copy(feather = f.coerceIn(0.02f, 1f)) else it }) }
                }
            } } }
            ed.tool == Tool.EXPORT -> { { com.jlees.miedits.editor.PillPanel(onClose = { ed.tool = null }) {
                val c = clip
                PhotoExportPanel({ edge -> photoExportSize(edge, c.width, c.height, c.crop) }) { o ->
                    ed.tool = null
                    val to = vm.destination(com.jlees.miedits.data.ExportKind.PHOTO)
                    if (to != null) runExport(o, to) else { pendingExport = o; saveAs.launch("${safeName(p.name)}.${o.format.ext}") }
                }
            } } }
            shown != null -> { { com.jlees.miedits.editor.PillPanel(onClose = { tool = null }) {
                val c = clip
                when (shown) {
                    PhotoTool.AI -> if (erasing != null) {
                        // erasing: the brush's size over the erase bar, nothing else, so the
                        // photo's big to paint on
                        com.jlees.miedits.effects.LookSlider("Brush Size", brush.size, 0.01f..0.3f) { brush = brush.copy(size = it.coerceAtLeast(0.01f)) }
                    } else {
                        com.jlees.miedits.editor.PanelHeader("AI", info = "These run on your phone: your photo is never sent anywhere. Each one's model is downloaded once, from mi. Edits' GitHub, the first time you use it.")
                        // a tile each, as the looks' (the user, 2026-12-20)
                        // (scrolling sideways, as every row of choices: on a narrow phone the last tile was squeezed, the audit)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            aiPagesHere.forEach { pg ->
                                com.jlees.miedits.effects.SquareTile(pg.label, pg.icon, picked = aiPage == pg, on = false) {
                                    aiPage = pg
                                    // Erase: straight into erasing, Find Objects first (its model with Erase's, so brushing
                                    // round something works from the first stroke)
                                    if (pg == AiPage.ERASE) vm.withModels(ctx, "Erase", listOf(Models.ERASE, Models.SELECT)) {
                                        findObjects = true; isolating = false; erasing = com.jlees.miedits.effects.Mask("erase", "Erase", com.jlees.miedits.effects.MaskKind.BRUSH)
                                    }
                                    // Isolate: the same marking (Select Subject's model), its action keeping only what's marked
                                    if (pg == AiPage.ISOLATE) vm.withModels(ctx, "Isolate", listOf(Models.SELECT)) {
                                        findObjects = true; isolating = true; erasing = com.jlees.miedits.effects.Mask("erase", "Isolate", com.jlees.miedits.effects.MaskKind.BRUSH)
                                    }
                                }
                            }
                        }
                        val working = AiWork.clip != null
                        when (aiPage) {
                            AiPage.ENHANCE -> {
                                val already = Retouch.isEnhanced(c.picture)
                                AiAction("deblur", if (working && AiWork.clip == c.id) "${AiWork.label}…" else if (already) "Enhanced" else "Enhance",
                                    enabled = !already, busy = working) { vm.enhance(ctx, p.id) }
                            }
                            AiPage.FILL -> FillControls(crop = c.crop, c.place, room = fillRoom(c), busy = working,
                                onChange = { cr -> change { copy(crop = cr) } },
                                onResetPlace = { change(live = false) { copy(place = com.jlees.miedits.projects.Placement()) } }, onDone = done,
                                onFill = { vm.fillBorder(ctx, p.id, c.id) }, blockers = fillBlockers(c.masks).map { it.name })
                            else -> {}
                        }
                    }
                    PhotoTool.ADJUST -> PhotoAdjust(vm, c.look, source.value, { l -> change { copy(look = l) } }, done,
                        onReset = { change(live = false) { copy(look = com.jlees.miedits.effects.Look()) } }, onAuto = {
                        // on: from the photo as it is before its look (the editor's own decode of it); off: what was there before
                        if (c.look.auto) change(live = false) { copy(look = com.jlees.miedits.effects.AutoLook.removed(look)) }
                        else source.value?.let { b -> scope.launch {
                            // (a camera's raw file gets a raw developer's fuller lift; an erased or enhanced copy is a finished photo)
                            val auto = withContext(Dispatchers.Default) { com.jlees.miedits.effects.AutoLook.of(b, raw = c.base == null && com.jlees.miedits.media.MediaFiles.isRaw(ctx, c.uri)) }
                            change(live = false) { copy(look = com.jlees.miedits.effects.AutoLook.applied(look, auto)) }
                        } }
                    })
                    PhotoTool.CROP -> { com.jlees.miedits.editor.PanelHeader("Crop"); CropControls(c.crop, cropRatio, framing, { framing = it }, { i -> cropRatio = i; change(live = false) { copy(crop = withRatio(crop, CROP_RATIOS[i].second, width, height)) } }, { cr -> change { copy(crop = cr) } }, done,
                        c.place, { change(live = false) { copy(place = com.jlees.miedits.projects.Placement()) } }, onMode = ::openCropMode) }
                    PhotoTool.MASKS -> { com.jlees.miedits.editor.PanelHeader("Spot Edits"); MaskControls(
                        c.masks, chosenMask, { chosenMask = it },
                        onAdd = { st -> addSpot(c, st) },
                        onChange = { m -> change { copy(masks = masks.map { if (it.id == m.id) m else it }) } },
                        onDelete = { m -> change(live = false) { copy(masks = masks.filterNot { it.id == m.id }) }; if (chosenMask == m.id) chosenMask = null },
                        onDone = done,
                        onPlace = { brush = brush.copy(erase = false); placing = true },
                    ) }
                    null -> {}
                }
            } } }
            else -> null
        }
        // (comes out of the home bar's Pill; over a video, out of the video editor's)
        if (!inVideo) SideEffect { vm.editorPill.tools = tools }
        EditorPill(tools, navDp, ed, open = { open }, from = { if (inVideo) vm.editorPill.at() else null }, fromHome = !inVideo,
            hidden = { !inVideo && vm.editorOpen() < 0.999f },
            onPlaced = { c -> if (!inVideo) vm.editorPill.at = { com.jlees.miedits.editor.pillAtRest(vm, c) } },
            panel = panel, panelKey = if (ed.tool == Tool.EXPORT) "export" else if (ed.tool == Tool.SETTINGS) "settings" else if (erasing != null) "erase" else if (spot != null) "spot" else if (cropMode != null) "crop-$cropMode" else shown,
            onSwipeDown = { erasing = null; placing = false; if (cropMode != null) doneCropMode(); tool = null; ed.tool = null },
            bar = if (erasing != null || spot != null || cropMode == CropMode.PERSPECTIVE) ({ ModeBar(tools) })
                else if (cropMode == CropMode.STRAIGHTEN && clip != null) ({ StraightenBar(clip.crop.straighten, ::cancelCropMode, ::doneCropMode) { v -> change { copy(crop = crop.copy(straighten = v)) } } })
                else null,
            sliderBar = cropMode == CropMode.STRAIGHTEN, onHeight = { pillPx = it },
            // a swipe up: over a video, this one lifts away with the finger; else the project shrinks back into its card
            onClose = { dy -> if (inVideo) scope.launch { closing.snapTo((-dy / com.jlees.miedits.editor.CLOSE_DRAG).coerceIn(0f, 1f)) } else onShrink(dy) },
            onCloseRelease = { close -> if (close) onClose() else if (inVideo) scope.launch { closing.animateTo(0f, Motion.springBack()) } else onShrinkRelease() },
        )
    }
}

/**
 * Where a zoomed-in photo may be seen: out to the screen's sides ([side], the view's padding) and down behind the Pill,
 * but not above the view's top, so the top bar stays clear.
 */
private class ZoomedClip(private val side: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rectangle(androidx.compose.ui.geometry.Rect(-side, 0f, size.width + side, size.height * 3f))
}

@Composable
private fun TopBar(vm: EditsViewModel, ed: EditorState, clip: Clip?, inVideo: Boolean, onClose: () -> Unit, onSave: () -> Unit) {
    val ui = LocalUi.current
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.FilledTonalIconButton(onClick = onClose) { Sym("arrow_back", 24f, ui.cs.onSecondaryContainer, label = if (inVideo) "Back to the video" else "Back to projects") }
        Column(
            Modifier.weight(1f).padding(start = 8.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                .then(if (inVideo) Modifier else Modifier.touchable { vm.ask = Ask.RenameProject(ed.project.id) }).padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Txt(if (inVideo) clip?.name ?: "Photo" else ed.project.name, 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
            // what it is at a glance under its name, as the other editors' ("4032×3024 · 2 spot edits")
            if (clip != null) Txt(photoFacts(clip), 12f, ui.cs.onSurfaceVariant, ui.semibold, maxLines = 1)
        }
        // (no undo, redo or ⋮ here: undo and redo in the row under the photo, the project's menu the Pill's Settings, as
        // the other editors', the user, 2026-12-20)
        if (inVideo) com.jlees.miedits.ui.common.SoftButton(onClick = onClose) { Txt("Done", 16f, ui.cs.primary, ui.bold) }
        else if (clip != null) ExportButton(onSave)
    }
}


/**
 * Under the photo, as the video and audio editors' time row: undo and redo at the left (always there, dimmed when there's
 * nothing), Compare at the right (held, the original; the visible way to do what holding the photo does).
 */
@Composable
private fun PhotoInfoRow(ed: EditorState, onCompare: (Boolean) -> Unit) {
    val ui = LocalUi.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.IconButton(onClick = ed::undo, enabled = ed.canUndo) { Sym("undo", 22f, ui.cs.onSurface.copy(alpha = if (ed.canUndo) 1f else 0.38f), label = "Undo") }
        androidx.compose.material3.IconButton(onClick = ed::redo, enabled = ed.canRedo) { Sym("redo", 22f, ui.cs.onSurface.copy(alpha = if (ed.canRedo) 1f else 0.38f), label = "Redo") }
        Spacer(Modifier.weight(1f))
        val compare by rememberUpdatedState(onCompare)
        // (a screen reader can't hold: for it a button that shows the original and puts the photo back, the audit 2026-12-20)
        var shownByTap by remember { mutableStateOf(false) }
        Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .pointerInput(Unit) { detectTapGestures(onPress = { compare(true); tryAwaitRelease(); compare(false); shownByTap = false }) }
            .semantics {
                contentDescription = "Hold to see the original"
                role = androidx.compose.ui.semantics.Role.Button
                onClick(if (shownByTap) "Show your edits" else "Show the original") { shownByTap = !shownByTap; compare(shownByTap); true }
            }, contentAlignment = Alignment.Center) {
            Sym("compare", 22f, ui.cs.onSurface)
        }
    }
}

/** Whether a [w1]×[h1] picture is the same shape as a [w2]×[h2] one (within 1%): the original zoomed as the edited photo is. Pure. */
internal fun sameShape(w1: Int, h1: Int, w2: Int, h2: Int): Boolean =
    w1 > 0 && h1 > 0 && w2 > 0 && h2 > 0 && kotlin.math.abs(w1.toFloat() / h1 - w2.toFloat() / h2) < 0.01f * (w2.toFloat() / h2)

/** A photo at a glance, for the top bar: its size as it'll be saved, and its spot edits ("4032×3024 · 2 spot edits"). Pure. */
internal fun photoFacts(c: Clip): String {
    val (w, h) = PhotoRender.cropSize(c.width.coerceAtLeast(1), c.height.coerceAtLeast(1), c.crop)
    val spots = c.masks.size
    return "$w×$h" + if (spots == 0) "" else " · " + if (spots == 1) "1 spot edit" else "$spots spot edits"
}

/**
 * The photo with its edits, drawn a moment after they stop changing (the last drawing stays up meanwhile). With Crop
 * open, the whole turned photo under the crop frame; with Masks open, the uncropped photo under the chosen mask's
 * handles; otherwise the finished photo, which can be zoomed, and held to see the original.
 */
@Composable
private fun PhotoView(
    clip: Clip, tool: PhotoTool?, framing: Boolean, comparing: Boolean, cropRatio: Int, chosenMask: String?, brush: BrushSettings,
    erasing: com.jlees.miedits.effects.Mask?, erasable: com.jlees.miedits.effects.Mask?, busy: String?, modifier: Modifier, onChange: (Clip) -> Unit, onDone: () -> Unit,
    onErasing: (com.jlees.miedits.effects.Mask) -> Unit, onErasingDone: () -> Unit,
    /** Crop's Perspective open: the turned photo as it is without its perspective, its corners to drag. */
    perspective: Boolean = false,
    /** A crop mode open (Straighten): the crop frame's drags are part of its one gesture, ended by its ✓ or put back by its X. */
    inCropMode: Boolean = false,
) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var src by remember(clip.picture) { mutableStateOf<Bitmap?>(null) }
    // a Select Subject running (one at a time), and the clip as it is when it finishes (a tap's result lands on today's)
    var selecting by remember { mutableStateOf(false) }
    val working = AiWork.clip == clip.id
    val clipNow by rememberUpdatedState(clip)
    LaunchedEffect(clip.picture) { src = withContext(Dispatchers.IO) { PhotoRender.decode(ctx, clip.picture, VIEW_EDGE) } }
    // the original shows while the photo is held, or the top bar's Compare is
    var holding by remember { mutableStateOf(false) }
    val before = holding || comparing
    // the original: the photo's own file (Clip.uri, never changed), read the first time it's asked for; drawn over the
    // edited one while held, whatever's been done (an AI result, colour, crop, spot edits; the user, 2026-12-20: it
    // showed the edited picture without its colour only)
    var original by remember(clip.uri) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(clip.uri, before) { if (before && original == null) original = withContext(Dispatchers.IO) { PhotoRender.decode(ctx, clip.uri, VIEW_EDGE)?.asImageBitmap() } }
    val drawn = when (tool) {
        // cropping: the whole photo under the frame (no border); framing: the photo as it will be, border and all
        PhotoTool.CROP -> if (framing) clip
            else if (perspective) clip.copy(crop = Crop(quarter = clip.crop.quarter, flipH = clip.crop.flipH, flipV = clip.crop.flipV), place = com.jlees.miedits.projects.Placement())
            else clip.copy(crop = clip.crop.unframed().copy(left = 0f, top = 0f, right = 1f, bottom = 1f), place = com.jlees.miedits.projects.Placement())
        PhotoTool.MASKS -> clip.copy(crop = Crop(), place = com.jlees.miedits.projects.Placement())
        else -> clip
    }
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    // zoomed in: the photo at its own resolution (up to the largest it's saved at), for the part on screen; let go a few
    // seconds after zooming back out (it's tens of MB)
    val zoomedIn = zoom > 1.05f
    val zoomedInNow by rememberUpdatedState(zoomedIn)
    var srcHi by remember(clip.picture) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(clip.picture, zoomedIn) {
        if (zoomedIn) { if (srcHi == null) srcHi = withContext(Dispatchers.IO) { PhotoRender.decode(ctx, clip.picture, PHOTO_MAX_EDGE, cache = false) } }
        else { delay(3000); srcHi = null }
    }
    val fullSrc = src
    // a quick draft (a quarter of the size, with small colour tables) on every change, so a slider follows the finger,
    // then the full picture once changes stop for a moment. Zoomed in, the part on screen is drawn sharp instead (a
    // whole-photo draft there flickered soft over it)
    val draft = remember(src) { src?.let { s -> val k = DRAFT_EDGE.toFloat() / maxOf(s.width, s.height); if (k < 1f) Bitmap.createScaledBitmap(s, (s.width * k).toInt().coerceAtLeast(1), (s.height * k).toInt().coerceAtLeast(1), true) else s } }
    // drafts are never cancelled by the next change (a finger moving faster than they draw would see none): each one
    // finishes, then the newest edit is drawn; the full picture once nothing has changed for a moment
    val wanted by rememberUpdatedState(Triple(src, drawn, before))
    // (read fresh each time: the loop below starts before the photo has loaded, when there's no draft yet)
    val draftNow by rememberUpdatedState(draft)
    val fullFor = remember { arrayOfNulls<Any>(1) } // what the full picture shown was drawn for: a late draft never covers it
    LaunchedEffect(Unit) {
        snapshotFlow { wanted }.conflate().collect { w ->
            val s = w.first ?: return@collect
            val small = draftNow
            if (small == null || small === s || shown == null || fullFor[0] == w || zoomedInNow) return@collect
            val d = PhotoRender.render(small, w.second, skipLook = w.third, draft = true)
            if (fullFor[0] != wanted) shown = d
        }
    }
    LaunchedEffect(fullSrc, drawn, before) {
        val s = fullSrc ?: return@LaunchedEffect
        delay(if (shown == null) 0 else 220)
        val full = PhotoRender.render(s, drawn, skipLook = before)
        fullFor[0] = Triple(src, drawn, before); shown = full
    }

    // pinch to zoom (and pan while zoomed in), double-tap to zoom in where tapped or back out, a fling carries on. With
    // Crop or Spot Edits open one finger is the tool's (a handle, the brush): zooming and moving take two there
    val handles = tool == PhotoTool.CROP || tool == PhotoTool.MASKS
    val handlesNow by rememberUpdatedState(handles)
    var fling by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Crop and Spot Edits show the photo uncropped (another picture than the finished one): back to its own size, smoothly
    LaunchedEffect(handles) {
        if (zoom == 1f && pan == androidx.compose.ui.geometry.Offset.Zero) return@LaunchedEffect
        fling?.cancel()
        val z0 = zoom; val p0 = pan
        androidx.compose.animation.core.animate(0f, 1f, animationSpec = Motion.spatial()) { t, _ -> zoom = z0 + (1f - z0) * t; pan = p0 * (1f - t) }
    }
    // edge to edge (as wide as the screen, unless it's too tall for that); with Crop or Spot Edits open, 20dp in, so the
    // handles and the brush at its sides aren't taken for the system's back swipe
    val inset by androidx.compose.animation.core.animateDpAsState(if (handles) 20.dp else 0.dp, Motion.noBounce(), label = "photo inset")
    val sidePx = with(LocalDensity.current) { inset.toPx() }
    Column(modifier) {
        // zoomed in, it reaches the screen's sides and goes down behind the Pill (this view sits under it), but never up
        // over the top bar
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = inset, vertical = 8.dp)
                .graphicsLayer { shape = ZoomedClip(sidePx); this.clip = true },
            contentAlignment = Alignment.Center,
        ) {
            val box = with(LocalDensity.current) { Size(maxWidth.toPx(), maxHeight.toPx()) }
            val b = shown
            val blurred by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, b, working) {
                value = if (working && b != null) withContext(Dispatchers.Default) {
                    val k = 200f / maxOf(b.width, b.height)
                    PhotoRender.blurred(Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true), 5f).asImageBitmap()
                } else null
            }
            @OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
            if (b == null) androidx.compose.material3.LoadingIndicator(Modifier.size(36.dp))
            else {
                val frame = fitIn(box, b.width.toFloat() / b.height)
                val haptics = com.jlees.miedits.ui.common.LocalHaptics.current
                // how far it may move at a zoom: until its edges reach the frame's (none at all at its own size)
                val bounds by rememberUpdatedState(frame.size to box)
                fun clamp(p: androidx.compose.ui.geometry.Offset, z: Float): androidx.compose.ui.geometry.Offset {
                    val (f, bx) = bounds
                    val mx = maxOf(0f, (f.width * z - bx.width) / 2); val my = maxOf(0f, (f.height * z - bx.height) / 2)
                    return androidx.compose.ui.geometry.Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
                }
                /** Zoom to [z] about [rel] (a point from the middle), smoothly. */
                fun zoomTo(z: Float, rel: androidx.compose.ui.geometry.Offset) {
                    fling?.cancel()
                    val z0 = zoom; val p0 = pan
                    val p1 = if (z <= 1f) androidx.compose.ui.geometry.Offset.Zero else clamp(rel - (rel - p0) * (z / z0), z)
                    fling = scope.launch {
                        androidx.compose.animation.core.animate(0f, 1f, animationSpec = Motion.spatial()) { t, _ ->
                            zoom = z0 + (z - z0) * t; pan = p0 + (p1 - p0) * t
                        }
                    }
                }
                // the photo's frame as zoomed (the handles are drawn and dragged on it)
                val mid = androidx.compose.ui.geometry.Offset(box.width / 2f, box.height / 2f)
                val zoomedFrame = androidx.compose.ui.geometry.Rect(mid + (frame.topLeft - mid) * zoom + pan, Size(frame.width * zoom, frame.height * zoom))
                // ---- zoomed in: the part on screen drawn at the photo's own resolution, over the whole one. Where the view
                // has settled (a pinch or pan stopped a moment); a draft at once on every change, the finished part after
                var part by remember { mutableStateOf<Part?>(null) }
                val visible = zoomedFrame.intersect(androidx.compose.ui.geometry.Rect(0f, 0f, box.width, box.height))
                val viewNow = if (!zoomedIn || visible.isEmpty) null else android.graphics.RectF(
                    (visible.left - zoomedFrame.left) / zoomedFrame.width, (visible.top - zoomedFrame.top) / zoomedFrame.height,
                    (visible.right - zoomedFrame.left) / zoomedFrame.width, (visible.bottom - zoomedFrame.top) / zoomedFrame.height,
                ) to maxOf(visible.width, visible.height).toInt()
                val viewLatest by rememberUpdatedState(viewNow)
                var settled by remember { mutableStateOf<Pair<android.graphics.RectF, Int>?>(null) }
                LaunchedEffect(Unit) {
                    snapshotFlow { viewLatest }.collectLatest { v -> if (v == null) { settled = null; part = null } else { delay(120); settled = v } }
                }
                val partWanted by rememberUpdatedState(Triple(drawn, before, settled))
                val partFullFor = remember { arrayOfNulls<Any>(1) } // what the finished part shown was drawn for: a late draft never covers it
                fun Bitmap.asPart(v: android.graphics.RectF) = Part(asImageBitmap(), v)
                LaunchedEffect(srcHi) {
                    snapshotFlow { partWanted }.conflate().collect { w ->
                        val hi = srcHi ?: return@collect; val (v, px) = w.third ?: return@collect
                        if (partFullFor[0] == w) return@collect
                        val d = runCatching { PhotoRender.renderPart(hi, w.first, v, px, skipLook = w.second, draft = true) }.getOrNull() ?: return@collect
                        if (partFullFor[0] != partWanted && partWanted.third?.first == v) part = d.asPart(v)
                    }
                }
                LaunchedEffect(srcHi, drawn, before, settled) {
                    val hi = srcHi ?: return@LaunchedEffect; val (v, px) = settled ?: return@LaunchedEffect
                    delay(220)
                    val full = runCatching { PhotoRender.renderPart(hi, drawn, v, px, skipLook = before) }.getOrNull() ?: return@LaunchedEffect
                    partFullFor[0] = Triple(drawn, before, settled); part = full.asPart(v)
                }
                // (the gestures sit outside the zoom, so a finger's movement is the photo's, whatever the zoom; and over the
                // tool's handles, so two fingers there zoom instead of dragging one)
                Box(Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = { o -> zoomTo(if (zoom > 1.05f) 1f else 2.5f, o - androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)) },
                            onPress = {
                                // held a moment: the photo as it was, until let go (not over a tool's handles)
                                if (handlesNow) return@detectTapGestures
                                val job = scope.launch { delay(350); holding = true }
                                tryAwaitRelease(); job.cancel(); holding = false
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        val first = androidx.compose.ui.input.pointer.PointerEventPass.Initial
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = first)
                            fling?.cancel()
                            val vt = androidx.compose.ui.input.pointer.util.VelocityTracker()
                            var moved = false
                            var drift = 0f // one finger's travel before it counts as a pan (a tap's wobble stays a tap)
                            var tracked: androidx.compose.ui.input.pointer.PointerId? = null
                            while (true) {
                                // seen before the handles: a second finger takes the gesture from them
                                val e = awaitPointerEvent(first)
                                val pressed = e.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                // at its own size one finger moves nothing (there's nowhere to go); over handles it's theirs
                                if (pressed.size < 2 && (zoom <= 1.001f || handlesNow)) continue
                                val zc = e.calculateZoom(); val pc = e.calculatePan()
                                if (pressed.size < 2 && !moved) { drift += pc.getDistance(); if (drift < viewConfiguration.touchSlop) continue }
                                val rel = e.calculateCentroid(useCurrent = true) - androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                                val z0 = zoom; val z1 = (z0 * zc).coerceIn(1f, 8f)
                                // the point between the fingers stays under them as it zooms, then follows them 1:1
                                pan = clamp(rel - (rel - pan) * (z1 / z0) + pc, z1)
                                zoom = z1
                                if (zc != 1f || pc != androidx.compose.ui.geometry.Offset.Zero || pressed.size > 1) { moved = true; e.changes.forEach { it.consume() } }
                                // one finger's path for the fling: when that finger lifts and another carries on, start again (or
                                // its jump would read as a flick)
                                pressed.first().let { if (it.id != tracked) { vt.resetTracking(); tracked = it.id }; vt.addPosition(it.uptimeMillis, it.position) }
                            }
                            when {
                                // let go just past its own size: back to it, smoothly
                                zoom < 1.05f -> zoomTo(1f, androidx.compose.ui.geometry.Offset.Zero)
                                moved -> {
                                    val v = vt.calculateVelocity()
                                    fling = scope.launch {
                                        androidx.compose.animation.core.Animatable(pan, androidx.compose.ui.geometry.Offset.VectorConverter)
                                            .animateDecay(androidx.compose.ui.geometry.Offset(v.x, v.y), androidx.compose.animation.core.exponentialDecay()) { pan = clamp(value, zoom) }
                                    }
                                }
                            }
                        }
                    },
                ) {
                    Image(
                        // a model at work on it: a small blurred copy behind the animation, made once (a live blur redrawn
                        // under the animation every frame took the cores the model needed: an Enhance ran 5× slower)
                        blurred ?: b.asImageBitmap(), "The photo",
                        Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
                        contentScale = ContentScale.Fit,
                    )
                    // (drawn where its part of the photo is on screen now: it moves with a pan until it's drawn again)
                    part?.takeIf { zoomedIn && !working }?.let { pt ->
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            val r = pt.view; val f = zoomedFrame
                            val l = f.left + r.left * f.width; val t = f.top + r.top * f.height
                            drawImage(pt.image, dstOffset = androidx.compose.ui.unit.IntOffset(kotlin.math.round(l).toInt(), kotlin.math.round(t).toInt()),
                                dstSize = androidx.compose.ui.unit.IntSize(kotlin.math.round(f.left + r.right * f.width - l).toInt(), kotlin.math.round(f.top + r.bottom * f.height - t).toInt()),
                                filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                        }
                    }
                    when (tool) {
                        PhotoTool.CROP -> if (perspective) PerspectiveOverlay(clip.crop.keystone, zoomedFrame) { k -> onChange(clip.copy(crop = clip.crop.copy(keystone = k))) }
                        else if (!framing) {
                            val (tw, th) = if (clip.crop.quarter % 2 == 1) clip.height to clip.width else clip.width to clip.height
                            CropOverlay(clip.crop, CROP_RATIOS[cropRatio].second, tw.coerceAtLeast(1), th.coerceAtLeast(1), zoomedFrame, { onChange(clip.copy(crop = it)) }, if (inCropMode) ({}) else onDone)
                        }
                        // Erase: painting what's to go (its own brush, firm-edged: the fill is blended in over its edge)
                        PhotoTool.MASKS -> if (erasing != null) MaskOverlay(erasing, b.width.toFloat() / b.height, zoomedFrame, brush.copy(size = brush.size / zoom, soft = 0.3f, erase = false), onErasing, onErasingDone, shown = erasable ?: erasing, ai = true)
                        // (the one the controls show: the chosen one, else the first)
                        else (clip.masks.firstOrNull { it.id == chosenMask } ?: clip.masks.firstOrNull())?.let { m ->
                            MaskOverlay(m, b.width.toFloat() / b.height, zoomedFrame, brush.copy(size = brush.size / zoom), { nm -> onChange(clip.copy(masks = clip.masks.map { if (it.id == nm.id) nm else it })) }, onDone,
                                onPick = { x, y ->
                                    // Select Subject: what's there found on the phone, a moment later (the touch-ups start again)
                                    val photo = src ?: return@MaskOverlay
                                    if (selecting) return@MaskOverlay
                                    // one model at a time (an Enhance running from before would be lost track of)
                                    if (AiWork.clip != null) return@MaskOverlay Notices.show("One moment: ${AiWork.label.lowercase()} first")
                                    selecting = true
                                    scope.launch {
                                        val found = AiWork.whileBusy({ selecting = it }) { AiWork.run(clip.id, "Selecting", determinate = false) { Segmenter.select(ctx, photo, x, y) } }
                                        if (found == null) Notices.show("Couldn't select that")
                                        else { onChange(clipNow.copy(masks = clipNow.masks.map { if (it.id == m.id) it.copy(image = found, x1 = x, y1 = y, strokes = emptyList()) else it })); onDone() }
                                    }
                                })
                        }
                        else -> {}
                    }
                }
                // a model at work on this photo: the animation over it; a quick look while painting (Find Objects): a pill
                if (working) AiWorkingOverlay(
                    // (all of it that shows: as far as the photo itself is drawn, ZoomedClip's reach)
                    zoomedFrame.intersect(androidx.compose.ui.geometry.Rect(-sidePx, 0f, box.width + sidePx, box.height * 3f)),
                    zoomedFrame.intersect(androidx.compose.ui.geometry.Rect(0f, 0f, box.width, box.height)))
                else if (busy != null) Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(ui.cs.inverseSurface).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Txt(busy, 13f, ui.cs.inverseOnSurface, ui.semibold, Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
                }
                if (before) original?.let { o ->
                    // (zoomed as the photo is when it's the same shape: no crop, fill or isolate changed it; else whole)
                    val zoomed = sameShape(o.width, o.height, b.width, b.height)
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        drawRect(ui.homeBackground, androidx.compose.ui.geometry.Offset(-sidePx, 0f), Size(size.width + 2 * sidePx, size.height * 3f))
                    }
                    Image(o, "The original photo", Modifier.fillMaxSize().graphicsLayer { if (zoomed) { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y } }, contentScale = ContentScale.Fit)
                }
                if (before) Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(ui.cs.inverseSurface).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Txt("Original", 13f, ui.cs.inverseOnSurface, ui.semibold)
                }
            }
        }
    }
}


/** The top bar's Export: a tonal capsule opening the export menu (the user, 2026-12-17: once Save, saving in one tap). */
@Composable
fun ExportButton(onClick: () -> Unit) {
    val ui = LocalUi.current
    androidx.compose.material3.FilledTonalButton(onClick = onClick, Modifier.height(40.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
        Sym("ios_share", 18f, ui.cs.onSecondaryContainer, Modifier.padding(end = 6.dp)); Txt("Export", 14f, ui.cs.onSecondaryContainer, ui.bold)
    }
}

/**
 * Whether what Find Objects found may go: Erase put away, none running from here ([erasingNow]) and no AI run going on
 * in the background ([aiRunning]: an Erase left running after the editor closed reads it once its photo's decoded). Pure.
 */
internal fun mayForgetFound(erasing: Boolean, erasingNow: Boolean, aiRunning: Boolean) = !erasing && !erasingNow && !aiRunning

/** [read]'s value once it has one (looked at every 50 ms), or null after [timeoutMs]. */
internal suspend fun <T : Any> awaitValue(timeoutMs: Long, read: () -> T?): T? =
    kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { var v = read(); while (v == null) { kotlinx.coroutines.delay(50); v = read() }; v }
