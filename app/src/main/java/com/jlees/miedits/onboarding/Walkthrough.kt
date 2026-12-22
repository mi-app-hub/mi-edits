// The gesture walkthrough: a hands-on tour over a light copy of mi. Edits itself, everything where it really is: the home
// page (its header, projects and the main bar at the bottom), the Converter and Settings sliding in from their sides
// with their search Pills, the Pill turning into search, and an open project with its timeline and Pill. It teaches only
// the gestures: the buttons explain themselves. Each step asks for the real gesture and the copy responds as the app
// does; a caption card says what to try, ticking it off as you do. Nothing real is touched: no projects or settings
// change, except the flag that it was seen. Shows once to everyone (Settings.walkthroughSeen), and again from
// Settings › About › Gesture Walkthrough. Modelled on mi. Notes' walkthrough (the mi. standard's).
package com.jlees.miedits.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.home.EdgeButton
import com.jlees.miedits.home.MainBarButtons
import com.jlees.miedits.ui.common.*
import com.jlees.miedits.ui.settings.Item
import com.jlees.miedits.ui.settings.segment
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** One thing a step asks you to try: a line in the caption's checklist. [leaves]: going back out of the step's page. */
private enum class Task(val label: String, val leaves: Boolean = false) {
    LEAVE_CONVERT("Swipe the search Pill left to go back", leaves = true),
    LEAVE_SETTINGS("Swipe the search Pill right to go back", leaves = true),
    DRAG("Drag the timeline to move through it"),
    PINCH("Pinch it to zoom in or out"),
    TAP("Tap a clip to see its tools"),
    UNDO("Swipe the Pill right to undo"),
    REDO("Swipe it left to redo"),
}

/** The two pages the main bar's Pill opens, and the side each comes in from. */
private enum class Page(val title: String, val fromLeft: Boolean) { CONVERT("Converter", true), SETTINGS("Settings", false) }

/** The tour. [inside]: the caption once the step's page is open. [chips]: what the step needs, ticked off as it's done. */
private enum class Step(val title: String, val text: String, val inside: String = "", val chips: List<Task> = emptyList(), val page: Page? = null) {
    HOLD("Hold a Project", "Hold a project for its menu: Open, Rename and Delete Project."),
    CONVERT("Converter", "Swipe the Pill right for the Converter.", "Turn a file into another kind here: a video into a GIF, a photo into a PDF.",
        listOf(Task.LEAVE_CONVERT), Page.CONVERT),
    SETTINGS("Settings", "Swipe the Pill left for Settings.", "Every setting is here. Inside a section, swipe its Pill right to go up a level.",
        listOf(Task.LEAVE_SETTINGS), Page.SETTINGS),
    SEARCH("Search", "Hold the Pill to search your projects."),
    OPEN("Open a Project", "Tap a project to open it."),
    TIMELINE("The Timeline", "The playhead stays in the middle and the edit slides under it.", chips = listOf(Task.DRAG, Task.PINCH, Task.TAP)),
    UNDO("Undo and Redo", "In a project, swipe its Pill right to undo and left to redo.", chips = listOf(Task.UNDO, Task.REDO)),
    TOOLS("Tools Open in the Pill", "Tap a tool on the Pill and the Pill grows to hold it. Tap the tool again, or swipe the Pill down, to put it away. Play and skip from the row above the timeline."),
    BACK("Back to Your Projects", "Swipe the project's Pill up to go back to your projects."),
    DONE("You're All Set", "That's the basics. The Gallery (at the top of your projects) starts a project from any photo or video. Enjoy mi. Edits."),
}

/** Which way the fingertip hint moves. */
private enum class Move { HOLD, UP, LEFT, RIGHT, PINCH }

/** A sample project on the copy's home page. */
private class GuideProject(val id: String, val name: String, val details: String, val video: Boolean)

private val GUIDE_PROJECTS = listOf(
    GuideProject("beach", "Beach Day", "Video · 0:31", true),
    GuideProject("intro", "Podcast Intro", "Audio · 1:12", false),
    GuideProject("city", "City Walk", "Video · 0:48", true),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Walkthrough(vm: EditsViewModel) {
    // a file shared or opened in opens its project at once, and the launcher's New Edit asks at once: the tour waits for them
    if (vm.settings.walkthroughSeen || vm.editor != null || vm.ask != null) return
    val ui = LocalUi.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val px = density.density
    val screenW = LocalConfiguration.current.screenWidthDp.toFloat()

    // holding the Pill to search is only taught while that gesture is on (Settings › Gestures)
    val steps = remember(vm.settings.longPressSearch) { Step.entries.filter { it != Step.SEARCH || vm.settings.longPressSearch } }
    var step by remember { mutableStateOf(steps.first()) }
    var stepDone by remember { mutableStateOf(false) }
    val lit = remember { mutableStateListOf<Task>() }
    fun finish() = vm.updateSettings { copy(walkthroughSeen = true) }
    fun advance() { val i = steps.indexOf(step); if (i < steps.lastIndex) { step = steps[i + 1]; stepDone = false; lit.clear() } }
    fun complete() {
        if (stepDone) return
        stepDone = true; haptics?.tick()
        val at = step
        scope.launch { delay(900); if (step == at) advance() }
    }
    fun rowsDone() = step.chips.filterNot { it.leaves }.all { it in lit }
    fun light(t: Task) {
        if (t !in step.chips || t in lit) return
        lit += t; haptics?.tick()
        if (step.chips.all { it in lit }) complete()
    }
    BackHandler { finish() }

    // ---- the copy's state
    val open = remember { Animatable(0f) }     // the open project: 0 its card … 1 filling the screen
    var undone by remember { mutableStateOf(false) } // its last clip taken back by an undo
    val pageP = remember { Animatable(0f) }    // the step's page: 0 away … 1 in place
    val search = remember { Animatable(0f) }   // the Pill turning into the search field
    var held by remember { mutableStateOf<String?>(null) }
    var barRect by remember { mutableStateOf<Rect?>(null) }
    var toolRect by remember { mutableStateOf<Rect?>(null) }
    var trackRect by remember { mutableStateOf<Rect?>(null) }
    var pagePillRect by remember { mutableStateOf<Rect?>(null) }
    var rowRect by remember { mutableStateOf<Rect?>(null) }
    var restRect by remember { mutableStateOf<Rect?>(null) }
    var pageOpened by remember { mutableStateOf(false) }
    val cardRects = remember { mutableStateMapOf<String, Rect>() }
    val openId = "beach" // the project the tour opens
    LaunchedEffect(step) { pageP.snapTo(0f); pageOpened = false }

    Box(Modifier.fillMaxSize().zIndex(1000f).background(ui.homeBackground).blockTouches()) {
        val topPad = with(density) { WindowInsets.statusBars.getTop(this).toDp() }

        // ---- the home page, as the app lays it out
        Column(Modifier.fillMaxSize().padding(top = topPad)) {
            Column(Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 4.dp)) {
                Txt("Projects", 30f, ui.cs.onSurface, ui.extrabold, maxLines = 1)
                Txt("${GUIDE_PROJECTS.size} projects", 13f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 18f)
            }
            // the projects as a grid of covers, two across, as the app draws them
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                listOf(0, 1).forEach { col ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        GUIDE_PROJECTS.filterIndexed { i, _ -> i % 2 == col }.forEach { g ->
                            val lift by animateFloatAsState(if (held == g.id) 0.94f else 1f, Motion.fastSpatial(), label = "held")
                            Box(
                                Modifier.onGloballyPositioned { cardRects[g.id] = it.boundsInRoot() }
                                    .graphicsLayer {
                                        scaleX = lift; scaleY = lift
                                        alpha = if (g.id == openId && open.value > 0f) 0f else 1f // the project is out of its card
                                    }
                                    .combinedClickable(onClick = {
                                        if (step == Step.OPEN && g.id == openId) scope.launch { open.animateTo(1f, Motion.switcher); complete() }
                                    }, onLongClick = {
                                        if (step == Step.HOLD) { haptics?.longPress(); held = g.id; complete(); scope.launch { delay(700); held = null } }
                                    }),
                            ) { GuideCard(g) }
                        }
                    }
                }
            }
        }

        // ---- the main bar, where it always is: Converter · ( search  +  ⋮ ) · Settings
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            val s = search.value
            // the project or a page over it: the edge buttons go with it (as in the app), and the centre Pill hides
            // while the morphing Pill stands in for it
            val away = maxOf(open.value, pageP.value)
            Box(Modifier.align(Alignment.CenterStart).graphicsLayer { alpha = (1f - s) * (1f - away) }) { EdgeButton("transform", "Converter") {} }
            Box(
                Modifier.onGloballyPositioned { barRect = it.boundsInRoot() }
                    .graphicsLayer { alpha = if (maxOf(open.value, pageP.value) > 0.001f) 0f else 1f }
                    .pillLongPress(step == Step.SEARCH) {
                        scope.launch { search.animateTo(1f, Motion.noBounce()); complete(); delay(800); search.animateTo(0f, Motion.exit(200)) }
                    }
                    .panGesture(
                        onMove = { x, _ -> step.page?.let { p -> val pull = (if (p.fromLeft) x else -x) / screenW; if (pull > 0f) scope.launch { pageP.snapTo(pull.coerceIn(0f, 1f)) } } },
                        onRelease = { x, _, vx, _ ->
                            val p = step.page ?: return@panGesture
                            val pull = (if (p.fromLeft) x else -x) / screenW
                            val toward = (if (p.fromLeft) vx else -vx) * px * 1000f // px/s
                            val go = com.jlees.miedits.home.sheetOpens(pull, toward)
                            if (go) pageOpened = true
                            scope.launch { pageP.animateTo(if (go) 1f else 0f, Motion.switcher) }
                        },
                    )
                    .shadow(6.dp, CircleShape).background(ui.cs.surfaceContainerHigh, CircleShape)
                    .then(if (s > 0f) Modifier.fillMaxWidth(lerp(0.5f, 1f, s)) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (s < 0.5f) Box(Modifier.graphicsLayer { alpha = 1f - s * 2f }) {
                    MainBarButtons(onSearch = {}, onNew = {}, onMenu = {}) // its buttons explain themselves: the tour is for gestures
                } else Box(Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 10.dp).graphicsLayer { alpha = (s - 0.5f) * 2f }, contentAlignment = Alignment.Center) {
                    GuideField("Search projects")
                }
            }
            Box(Modifier.align(Alignment.CenterEnd).graphicsLayer { alpha = (1f - s) * (1f - away) }) { EdgeButton("settings", "Settings") {} }
        }

        // ---- the open project, growing out of its card and shrinking back into it when its Pill is swiped up; its
        // timeline drags, pinches and selects; sideways on its Pill undoes and redoes, taking its last clip back
        if (open.value > 0f) GuideEditor(
            open.value, from = cardRects[openId], undone = undone,
            onTool = { toolRect = it }, onTrack = { trackRect = it },
            onDrag = { light(Task.DRAG) }, onPinch = { light(Task.PINCH) }, onTap = { light(Task.TAP) },
            timelineLive = step == Step.TIMELINE,
            toolSwipe = Modifier.panGesture(
                onMove = { x, y -> if (step == Step.BACK && y < 0 && -y > abs(x)) scope.launch { open.snapTo((1f + y / 220f).coerceIn(0.05f, 1f)) } },
                onRelease = { x, y, _, _ ->
                    when {
                        step == Step.UNDO && abs(x) > abs(y) && x > 28f && !undone -> { undone = true; light(Task.UNDO) }
                        step == Step.UNDO && abs(x) > abs(y) && x < -28f && undone -> { undone = false; light(Task.REDO) }
                        step == Step.BACK -> {
                            val close = -y / 220f > 0.12f
                            scope.launch { open.animateTo(if (close) 0f else 1f, if (close) Motion.exit(220) else Motion.switcher); if (close) complete() }
                        }
                    }
                },
            ),
        )

        // ---- the step's page, sliding in from its side with the finger
        val page = step.page
        if (page != null && pageP.value > 0f) GuidePage(
            page, pageP.value, onPill = { pagePillRect = it }, onRow = { rowRect = it },
            pillSwipe = Modifier.panGesture(
                onMove = { x, _ -> if (rowsDone()) { val pull = (if (page.fromLeft) -x else x) / screenW; scope.launch { pageP.snapTo((1f - pull).coerceIn(0f, 1f)) } } },
                onRelease = { x, _, vx, _ ->
                    if (!rowsDone()) return@panGesture
                    val pull = (if (page.fromLeft) -x else x) / screenW
                    val back = pull > 0.25f || (if (page.fromLeft) -vx else vx) * px * 1000f > 500f
                    scope.launch { pageP.animateTo(if (back) 0f else 1f, Motion.switcher) }
                    if (back) step.chips.firstOrNull { it.leaves }?.let(::light)
                },
            ),
        )

        // where the project's Pill and the pages' search Pills sit (one place for all, measured once, never drawn)
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.systemBars)
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp).height(70.dp).onGloballyPositioned { restRect = it.boundsInRoot() })
        // ---- one Pill, always: as the project shrinks back (or a page slides in or out), its Pill turns into the bar's
        // (the app's own: a copy here had lost its guard against a spring's overshoot, the structure audit 2026-12-21)
        com.jlees.miedits.ui.MorphingPill(
            from = { restRect }, to = { barRect },
            m = { when { open.value > 0f -> 1f - open.value; pageP.value > 0f -> 1f - pageP.value; else -> 1f } }, z = 7f,
        ) {
            if (open.value > 0f) GuideTools() else GuideField("Search", Modifier.width(with(density) { ((restRect?.width ?: 0f) - 20 * px).toDp() }))
        }

        // ---- what to try next: where the fingertip acts it out, and the one thing not dimmed (none inside a page)
        val pageOpen = page != null && pageP.value > 0f
        val hint: Pair<Rect?, Move> = when {
            stepDone || step == Step.DONE -> null to Move.HOLD
            step == Step.UNDO -> toolRect to if (Task.UNDO in lit) Move.LEFT else Move.RIGHT
            step == Step.BACK -> toolRect to Move.UP
            step == Step.TIMELINE -> trackRect to when { Task.DRAG !in lit -> Move.LEFT; Task.PINCH !in lit -> Move.PINCH; else -> Move.HOLD }
            step == Step.HOLD -> cardRects[GUIDE_PROJECTS.first().id] to Move.HOLD
            step == Step.OPEN -> cardRects[openId] to Move.HOLD
            step == Step.SEARCH -> barRect to Move.HOLD
            page == null -> null to Move.HOLD
            !pageOpen -> barRect to if (page.fromLeft) Move.RIGHT else Move.LEFT
            !rowsDone() -> rowRect to Move.RIGHT
            else -> pagePillRect to if (page.fromLeft) Move.LEFT else Move.RIGHT
        }
        val spot = if (pageOpen) null else hint.first

        // ---- dim everything but what to try
        val dim by animateFloatAsState(if (spot == null) 0f else 0.5f, label = "dim")
        Canvas(Modifier.fillMaxSize().zIndex(8f).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(Color.Black.copy(alpha = dim))
            spot?.let { r ->
                val pad = 8.dp.toPx()
                drawRoundRect(Color.Transparent, Offset(r.left - pad, r.top - pad), Size(r.width + pad * 2, r.height + pad * 2), CornerRadius(minOf(r.height / 2 + pad, 28.dp.toPx())), blendMode = BlendMode.Clear)
            }
        }

        // ---- the fingertip, acting out what to do next
        hint.first?.let { FingerHint(hint.second, it) }

        // ---- the caption: at the top, out of the Pill's way; while a page or the project is open it moves down to sit
        // above their Pills, so their headers stay in view
        val low = (pageOpen && pageP.value > 0.5f) || open.value > 0.5f || step == Step.HOLD || step == Step.OPEN || step == Step.DONE
        val bias by animateFloatAsState(if (low) 1f else -1f, spring(0.85f, 300f), label = "caption")
        Box(Modifier.fillMaxSize().zIndex(9f).windowInsetsPadding(WindowInsets.systemBars).padding(top = 8.dp, bottom = 96.dp)) {
            Column(
                Modifier.align(BiasAlignment(0f, bias)).padding(horizontal = 16.dp).widthIn(max = COMFORTABLE_WIDTH.dp).fillMaxWidth()
                    .shadow(8.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(ui.cs.surfaceContainerHigh).padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        steps.forEach { s -> Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(if (steps.indexOf(s) <= steps.indexOf(step)) ui.cs.primary else ui.cs.outlineVariant)) }
                    }
                    if (step != Step.DONE) com.jlees.miedits.ui.common.SoftButton(onClick = ::finish, Modifier.padding(start = 8.dp)) { Txt("Skip", 15f, ui.cs.primary, ui.semibold) }
                }
                Txt(step.title, 22f, ui.cs.onSurface, ui.extrabold, Modifier.padding(top = 8.dp))
                Txt(if (pageP.value >= 1f && step.inside.isNotEmpty()) step.inside else step.text, 15f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(top = 4.dp), lineHeight = 22f)
                // a page's checklist shows once it's open; going back joins it once its row task is done
                val shown = when {
                    page == null -> step.chips
                    !pageOpened -> emptyList()
                    else -> step.chips.filter { rowsDone() || !it.leaves }
                }
                if (shown.isNotEmpty()) Column(Modifier.padding(top = 12.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) { shown.forEach { Check(it.label, it in lit) } }
                if (step == Step.DONE) Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.Center) {
                    Button(onClick = ::finish) { Txt("Start Editing", 15f, ui.cs.onPrimary, ui.semibold) }
                } else Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.animation.AnimatedVisibility(
                        stepDone,
                        enter = androidx.compose.animation.scaleIn(spring(0.5f, 500f), initialScale = 0.5f) + androidx.compose.animation.fadeIn(Motion.enter(150)),
                        exit = androidx.compose.animation.fadeOut(Motion.exit(100)),
                    ) { Row(verticalAlignment = Alignment.CenterVertically) { Sym("check", 20f, ui.cs.primary, Modifier.padding(end = 6.dp)); Txt("Nice!", 15f, ui.cs.primary, ui.semibold) } }
                    Spacer(Modifier.weight(1f))
                    com.jlees.miedits.ui.common.SoftButton(onClick = {
                        // skipping a step leaves the copy where that step would have
                        scope.launch {
                            when (step) {
                                Step.OPEN -> open.snapTo(1f)
                                Step.UNDO -> undone = false
                                Step.BACK -> open.snapTo(0f)
                                else -> pageP.snapTo(0f)
                            }
                            advance()
                        }
                    }) { Txt("Next", 15f, ui.cs.onSurfaceVariant, ui.semibold) }
                }
            }
        }
    }
}

/** A copy of a project's card, as the home page's grid draws it: its cover, its name, then when and what. */
@Composable
private fun GuideCard(g: GuideProject) {
    val ui = LocalUi.current
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(ui.radius.coerceAtMost(20).dp))
                .background(if (g.video) ui.cs.tertiaryContainer else ui.cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) { Sym(if (g.video) "movie" else "graphic_eq", 40f, if (g.video) ui.cs.onTertiaryContainer else ui.cs.onSurfaceVariant) }
        Txt(g.name, 16f, ui.cs.onSurface, ui.bold, Modifier.padding(start = 4.dp, top = 8.dp), maxLines = 1)
        Row(Modifier.padding(start = 4.dp)) {
            Txt("Today", 12f, ui.cs.primary, ui.semibold, maxLines = 1)
            Txt(" · ${g.details}", 12f, ui.cs.onSurfaceVariant.copy(alpha = 0.8f), ui.semibold, maxLines = 1)
        }
    }
}

/** The copy's editor Pill tools with nothing selected, icons only. */
private val GUIDE_TOOLS = listOf("add", "mic", "title", "fit_screen", "settings")

@Composable
private fun GuideTools() = Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) { GUIDE_TOOLS.forEach { Sym(it, 28f, LocalUi.current.cs.onSurface) } }

/**
 * A copy of an open project, [p] of the way out of [from] (its card): the top bar, a preview, the time, a timeline of
 * three clips (two after an [undone]), and its Pill. While [timelineLive], the timeline drags ([onDrag]), pinches
 * ([onPinch]) and selects a clip on a tap ([onTap]) as the real one does.
 */
@Composable
private fun GuideEditor(
    p: Float, from: Rect?, undone: Boolean, onTool: (Rect) -> Unit, onTrack: (Rect) -> Unit,
    onDrag: () -> Unit, onPinch: () -> Unit, onTap: () -> Unit, timelineLive: Boolean, toolSwipe: Modifier,
) {
    val ui = LocalUi.current
    var shift by remember { mutableFloatStateOf(0f) } // how far the timeline was dragged (px)
    var zoom by remember { mutableFloatStateOf(1f) }
    var selected by remember { mutableStateOf<Int?>(null) }
    val live by rememberUpdatedState(timelineLive)
    val clips = listOf(ui.cs.primaryContainer, ui.cs.tertiaryContainer, ui.cs.secondaryContainer).let { if (undone) it.take(2) else it }
    Box(
        Modifier.fillMaxSize().zIndex(5f).graphicsLayer {
            val w = size.width; val h = size.height
            val o = from ?: Rect(w * 0.4f, h * 0.8f, w * 0.6f, h * 0.9f)
            val s0 = (o.width / w).coerceIn(0.05f, 1f)
            val sc = lerp(s0, 1f, p)
            transformOrigin = TransformOrigin(0f, 0f); scaleX = sc; scaleY = sc
            translationX = lerp(o.left, 0f, p); translationY = lerp(o.top, 0f, p)
            shape = RoundedCornerShape(lerp(20.dp.toPx() / s0, 0f, p).coerceAtLeast(0f)); clip = true // a spring can carry p past 1
            shadowElevation = if (p < 1f) 8.dp.toPx() else 0f
        }.background(ui.homeBackground).blockTouches().windowInsetsPadding(WindowInsets.systemBars),
    ) {
        Column(Modifier.fillMaxWidth()) {
            // the top bar: back, the project's name, ⋮
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(ui.cs.secondaryContainer), contentAlignment = Alignment.Center) { Sym("arrow_back", 24f, ui.cs.onSecondaryContainer) }
                Txt("Beach Day", 16f, ui.cs.onSurface, ui.bold, Modifier.weight(1f).padding(start = 16.dp), maxLines = 1)
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Sym("more_vert", 24f, ui.cs.onSurface) }
            }
            // the preview
            Box(Modifier.padding(horizontal = 48.dp, vertical = 8.dp).fillMaxWidth().aspectRatio(9f / 12f).clip(RoundedCornerShape(4.dp))
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(ui.cs.tertiaryContainer, ui.cs.primaryContainer))))
            Txt(if (undone) "0:03.2 / 0:21" else "0:03.2 / 0:31", 14f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.align(Alignment.End).padding(end = 20.dp, top = 8.dp), scaled = false)
            // the timeline: clips under a fixed playhead
            Box(
                Modifier.fillMaxWidth().height(96.dp).onGloballyPositioned { onTrack(it.boundsInRoot()) }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, z, _ ->
                            if (!live) return@detectTransformGestures
                            if (z != 1f) { zoom = (zoom * z).coerceIn(0.5f, 2.5f); onPinch() }
                            else if (abs(pan.x) > 0f) { shift += pan.x; onDrag() }
                        }
                    },
            ) {
                Row(
                    Modifier.align(Alignment.CenterStart).padding(start = 180.dp).graphicsLayer { translationX = shift },
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    clips.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(width = (96 * zoom).dp, height = 64.dp).clip(RoundedCornerShape(8.dp)).background(c)
                                .then(if (selected == i) Modifier.border(2.5.dp, ui.cs.primary, RoundedCornerShape(8.dp)) else Modifier)
                                .combinedClickable(onClick = { if (live) { selected = i; onTap() } }),
                        )
                    }
                }
                // the playhead, fixed in the middle
                Box(Modifier.align(Alignment.Center).width(2.dp).fillMaxHeight().background(ui.cs.onSurface))
            }
        }
        // its Pill, where the editor's sits
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp).height(70.dp)
                .onGloballyPositioned { onTool(it.boundsInRoot()) }.then(toolSwipe)
                .graphicsLayer { alpha = if (p < 0.999f) 0f else 1f } // the morphing Pill stands in while it moves
                .shadow(10.dp, RoundedCornerShape(35.dp)).clip(RoundedCornerShape(35.dp)).background(ui.pillBar).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly,
        ) { GUIDE_TOOLS.forEach { Sym(it, 28f, ui.cs.onSurface) } }
    }
}

/** A copy of the Converter or Settings, [p] of the way in from its side, with its search Pill at the bottom. */
@Composable
private fun GuidePage(page: Page, p: Float, onPill: (Rect) -> Unit, onRow: (Rect) -> Unit, pillSwipe: Modifier) {
    val ui = LocalUi.current
    Box(
        Modifier.fillMaxSize().zIndex(6f)
            .graphicsLayer { translationX = (if (page.fromLeft) -1f else 1f) * size.width * (1f - p); shadowElevation = 8.dp.toPx() }
            .background(ui.cs.surfaceContainerLow).blockTouches().windowInsetsPadding(WindowInsets.systemBars),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(page.title, 28f, ui.cs.onSurface, ui.extrabold, Modifier.weight(1f), maxLines = 1)
                Box(Modifier.size(48.dp).clip(CircleShape).background(ui.cs.secondaryContainer), contentAlignment = Alignment.Center) { Sym("close", 24f, ui.cs.onSecondaryContainer) }
            }
            if (page == Page.CONVERT) {
                Txt("Turn a file into another kind: a video into a GIF or its sound, a photo into a PDF.", 13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(top = 12.dp, end = 12.dp), lineHeight = 18f)
                // the page's file card and a row of choices
                Row(Modifier.padding(top = 16.dp, end = 12.dp).fillMaxWidth().clip(RoundedCornerShape(ui.radius.coerceAtLeast(12).dp)).background(ui.cs.surfaceContainerHighest)
                    .onGloballyPositioned { onRow(it.boundsInRoot()) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(ui.cs.secondaryContainer), contentAlignment = Alignment.Center) { Sym("movie", 22f, ui.cs.onSecondaryContainer) }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Txt("Beach Day.mp4", 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
                        Txt("MP4 · 24.1 MB", 13f, ui.cs.onSurfaceVariant, ui.regular, maxLines = 1)
                    }
                }
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("GIF", "MP3", "WebM", "PNG").forEachIndexed { i, label ->
                        Box(Modifier.height(40.dp).clip(CircleShape).background(if (i == 0) ui.cs.primaryContainer else ui.cs.surfaceContainerHigh).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                            Txt(label, 14f, if (i == 0) ui.cs.onPrimaryContainer else ui.cs.onSurfaceVariant, ui.semibold)
                        }
                    }
                }
            } else Column(Modifier.padding(top = 16.dp, end = 12.dp)) {
                // Settings' own rows, in their rounded block
                listOf(Triple("movie", "Projects", "How projects appear and keep their media"), Triple("palette", "Look & Feel", "Colors, UI and haptics"), Triple("vibration", "Gestures", "How gestures work throughout mi. Edits"))
                    .forEachIndexed { i, (icon, title, sub) ->
                        Box(Modifier.segment(i, 3)) { Item(icon, title, sub, trailing = { Sym("chevron_right", 22f, ui.cs.onSurfaceVariant) }) }
                    }
            }
        }
        // its search Pill, where the real one sits
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp).height(70.dp)
                .onGloballyPositioned { onPill(it.boundsInRoot()) }.then(pillSwipe)
                .graphicsLayer { alpha = if (p < 0.999f) 0f else 1f } // the morphing Pill stands in while it moves
                .shadow(10.dp, RoundedCornerShape(35.dp)).clip(RoundedCornerShape(35.dp)).background(ui.pillBar).padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) { GuideField("Search") }
    }
}

/** The copies' search field: the Pill's lighter field with the search symbol and [text]. */
@Composable
private fun GuideField(text: String, modifier: Modifier = Modifier.fillMaxWidth()) {
    val ui = LocalUi.current
    Row(modifier.height(49.dp).background(ui.pillField, RoundedCornerShape((ui.radius * 1.5f).dp)).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Sym("search", 24f, ui.cs.onSurfaceVariant, Modifier.padding(end = 12.dp))
        Txt(text, 16f, ui.cs.onSurfaceVariant, ui.semibold, maxLines = 1)
    }
}

/** A translucent fingertip acting out [move] over [at], on a loop (two for a pinch, spreading apart). */
@Composable
private fun FingerHint(move: Move, at: Rect) {
    val ui = LocalUi.current
    // with Remove animations on, the fingertip shows still, halfway through its move
    val t = if (ReducedMotion.on) 0.5f else rememberInfiniteTransition("hint").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, delayMillis = 300, easing = androidx.compose.animation.core.FastOutSlowInEasing)), "t").value
    val density = LocalDensity.current
    val size = 30.dp
    @Composable
    fun Tip(dx: Float, dy: Float) = Box(
        Modifier.zIndex(10f).graphicsLayer {
            val half = size.toPx() / 2
            translationX = at.center.x - half + dx * density.density
            translationY = at.center.y - half + dy * density.density
            val s = if (move == Move.HOLD) 1f - 0.2f * (if (t < 0.7f) t / 0.7f else 1f) else 1f
            scaleX = s; scaleY = s
            alpha = if (move == Move.HOLD) 0.7f else 0.8f * sin(PI * t).toFloat()
        }.size(size).clip(CircleShape).background(Color.White.copy(alpha = 0.6f)).border(2.dp, ui.cs.primary, CircleShape),
    )
    when (move) {
        Move.HOLD -> Tip(0f, 0f)
        Move.UP -> Tip(0f, -110f * t)
        Move.RIGHT -> Tip(90f * t, 0f)
        Move.LEFT -> Tip(-90f * t, 0f)
        Move.PINCH -> { Tip(-12f - 40f * t, 0f); Tip(12f + 40f * t, 0f) }
    }
}

/** One line of a step's checklist: an empty circle, then a check that pops once it's done. */
@Composable
private fun Check(label: String, on: Boolean) {
    val ui = LocalUi.current
    val circle by animateColorAsState(if (on) ui.cs.primary else Color.Transparent, label = "check")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(circle).border(2.dp, if (on) ui.cs.primary else ui.cs.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (on) Sym("check", 16f, ui.cs.onPrimary) }
        Txt(label, 14f, if (on) ui.cs.onSurface else ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(start = 10.dp))
    }
}
