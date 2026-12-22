// The editors' Pill: full width at the bottom, never more than six tools. With nothing selected it holds Add, Record,
// Text (a video) and the project's Settings (both editors play from their transport row; Fit is beside the time); select
// something and it turns into that thing's tools, Split first and More last (the rest, in a panel). Its gestures, as mi. Notes' editor Pill's: swipe it right to undo, left to redo (the Pill stays put while
// its tools give way to the arrow, ticking where letting go acts), and up to go back to your projects, the editor
// shrinking away under the finger. Its content swaps as the browser's find bar takes over its Pill: the old slides away
// left and fades as the new slides in from the right.
package com.jlees.miedits.editor

import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics

import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.onSizeChanged
import com.jlees.miedits.home.MainBarButtons
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.OverlayKind
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * One of the Pill's icons. [on]: its panel is open (a primaryContainer circle behind it). [label]: what a screen reader
 * says; [caption]: the word under its icon (the user, 2026-12-14: no guessing what an icon does).
 */
class PillTool(val icon: String, val label: String, val enabled: Boolean = true, val on: Boolean = false, val caption: String = label,
    /** A mode bar's one action (the photo editor's Erase): drawn filled, and not "on" (read as selected, the audit 2026-12-20). */
    val filled: Boolean = false, val onClick: () -> Unit)

/** dp of upward drag that takes the editor all the way back to the projects. */
const val CLOSE_DRAG = 220f
/** How far (0..1) a swipe up has to go for letting go to close the editor. */
private const val CLOSE_AT = 0.12f
/** How far (dp) a sideways swipe has to go before letting go undoes or redoes. */
private const val SWIPE_ARM = 28f

@Composable
fun BoxScope.EditorPill(
    tools: List<PillTool>, navDp: Float,
    /** Its undo and redo (the sideways swipes); null where there's nothing to undo (the Gallery's viewer). */
    ed: EditorState?,
    /** A swipe up: how far the finger has gone (dp, negative up), then whether letting go closes the editor. */
    onClose: (Float) -> Unit, onCloseRelease: (Boolean) -> Unit,
    /** How far the editor has opened (0..1), and the home bar's Pill (window px) this Pill comes out of as it does. */
    open: () -> Float = { 1f }, from: () -> Rect? = { null },
    /**
     * The open tool's controls, held inside the Pill above its tools: the Pill grows up to fit them (and shrinks back),
     * as mi. Browser's search Pill grows to hold its suggestions. Null: none open.
     */
    panel: (@Composable ColumnScope.() -> Unit)? = null,
    /** Which panel [panel] is (a tool): changing it cross-fades from one to the next while the Pill resizes. */
    panelKey: Any? = null,
    /** A swipe down on its tools: puts the open panel away. */
    onSwipeDown: (() -> Unit)? = null,
    /** The whole width, whatever its tools, and no swipes (a [bar] with a slider: Crop's Straighten). */
    sliderBar: Boolean = false,
    /**
     * Its own row in place of [tools]' (laid out from the middle): a mode with buttons pinned to the Pill's ends, the
     * photo editor's erase bar (the user, 2026-12-20). The Pill's swipes stay, unless [sliderBar].
     */
    bar: (@Composable BoxScope.() -> Unit)? = null,
    /** Its height (px) as it grows and shrinks, for the editor above to end where it begins. */
    onHeight: (Int) -> Unit = {},
    /** [from] is the home bar's Pill (its buttons fade out of it): else another editor's Pill, the same kind of Pill. */
    fromHome: Boolean = true,
    /** Where it sits, for the Pill that morphs to and from the home bar's, and an editor opened over this one. */
    onPlaced: (androidx.compose.ui.layout.LayoutCoordinates) -> Unit = {},
    /** Hidden while the editor isn't fully open: the morphing Pill (App) stands in for it. */
    hidden: () -> Boolean = { false },
    /** What its swipe up is, to a screen reader. */
    backTo: String = backLabel(fromHome),
) {
    val ui = LocalUi.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    var up by remember { mutableStateOf<Boolean?>(null) } // which way this swipe goes, once it's clear
    var closing by remember { mutableFloatStateOf(0f) }
    // the swipe below outlives this composition: it reads today's history and handlers
    val edNow by rememberUpdatedState(ed)
    val close by rememberUpdatedState(onClose)
    val closeRelease by rememberUpdatedState(onCloseRelease)
    val corner = if (ui.radius >= 20) 35.dp else (ui.radius * 2).dp
    // each panel by its key, so the one going away keeps its own content as it fades (and while the Pill shrinks back)
    val panels = remember { HashMap<Any?, @Composable ColumnScope.() -> Unit>() }
    var lastKey by remember { mutableStateOf(panelKey) }
    if (panel != null) { panels[panelKey] = panel; lastKey = panelKey }
    val swipeDown by rememberUpdatedState(onSwipeDown)
    // a panel's handle pulled down: the Pill's top comes down with the finger, its foot and tools staying put, the panel
    // left where it is and cut off from the top as it goes (the user, 2026-12-17)
    val pull = remember { mutableFloatStateOf(0f) }
    // a panel let go of past the close point stays pulled down as it goes; the next one opens from the top, a panel
    // that hands over to another too (the photo editor's spot brush to Spot Edits came in cut off, the audit 2026-12-21)
    remember(panelKey, panel != null) { if (panel != null) pull.floatValue = 0f; 0 }
    // nothing taken while it's hidden (the morphing Pill stands in): a drag there as the editor or viewer closed stopped
    // the close half way and left it on screen for good (the audit 2026-12-21)
    val hiddenNow by rememberUpdatedState(hidden)
    val panelNow by rememberUpdatedState(panel != null)
    val densityNow = LocalDensity.current.density
    // the Pill's swipes, for screen readers on every tool (a row of buttons isn't a place TalkBack lands, so actions put
    // on it were never offered; the usability audit 2026-12-21)
    val pillActions = (ed?.let { e -> listOf(
        CustomAccessibilityAction("Undo") { e.canUndo.also { if (it) e.undo() } },
        CustomAccessibilityAction("Redo") { e.canRedo.also { if (it) e.redo() } },
    ) } ?: emptyList()) + CustomAccessibilityAction(backTo) { onCloseRelease(true); true }
    val blocked by remember { derivedStateOf { hiddenNow() } }
    // One Pill: as the editor opens, this Pill comes out of the home bar's (m = 1 there, 0 in its own place), laid out m
    // of the way between the two and fully round while it moves; the bar's buttons fade out over the first half of the
    // way and the tools in over the second. Its own place is read once per frame (as the sheets' search Pill does)
    val target = from()
    // (read where it's drawn, never here: a Pill opened over the video editor's was built again at every frame of its
    // opening and closing; the speed audit 2026-12-21)
    val openNow by rememberUpdatedState(open); val fromNow by rememberUpdatedState(from)
    val mNow = remember { { if (fromNow() != null) (1f - openNow()).coerceIn(0f, 1f) else 0f } }
    val barShown by remember(fromHome) { derivedStateOf { fromHome && mNow() > 0.5f } }
    var rest by remember { mutableStateOf<Rect?>(null) }
    val restNow = rest
    // as wide as its tools need (the user, 2026-12-19: two or three tools in a full-width Pill looked lost), the whole
    // width for five or six, and for a panel; it glides between
    // (toward the screen's own width, not past it: aimed far wider, the spring reached the edge in a jump; and straight to
    // it as a panel opens, which is laid out once at its own width, not again at every step of a glide)
    val fullW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 20f
    val wantW = if (panel != null || sliderBar) fullW else minOf(fullW, minOf(tools.size, 6) * TOOL_SLOT.value + 16)
    val wideA = remember { androidx.compose.animation.core.Animatable(wantW) }
    LaunchedEffect(wantW, panel != null) { if (panel != null) wideA.snapTo(wantW) else wideA.animateTo(wantW, toolMotion()) }
    val wide = wideA.value.dp
    Box(
        Modifier.align(Alignment.BottomCenter).padding(start = 10.dp, end = 10.dp, bottom = (navDp + 10).dp).widthIn(max = wide).fillMaxWidth()
            .onGloballyPositioned { rest = Rect(it.positionInWindow(), it.size.toSize()); onPlaced(it) }
            .morphToward(if (restNow != null) target else null, restNow) { mNow() }
            .graphicsLayer {
                // out of the home bar's Pill: its corners go from the bar's (round) to its own as it lands, as mi. Notes'.
                // Over another editor's Pill (the same Pill, in the same place): it fades in over that one
                val m = mNow()
                alpha = if (hidden()) 0f else if (fromHome) 1f else 1f - m
                val own = minOf(corner.toPx(), size.height / 2)
                shape = RoundedCornerShape(androidx.compose.ui.util.lerp(own, size.height / 2, if (fromHome) m else 0f).coerceAtLeast(0f))
                shadowElevation = androidx.compose.ui.util.lerp(10f, 6f, m).dp.toPx(); clip = true
            }
            .drawBehind { drawRect(if (fromHome) androidx.compose.ui.graphics.lerp(ui.pillBar, ui.cs.surfaceContainerHigh, mNow()) else ui.pillBar) }
            .onSizeChanged { onHeight(it.height) },
    ) { Column {
        // the open tool's controls, the Pill grown up round them; its own taps stay its own
        androidx.compose.animation.AnimatedVisibility(
            panel != null,
            enter = androidx.compose.animation.expandVertically(Motion.enter(280), expandFrom = Alignment.Bottom) + fadeIn(Motion.enter(220)),
            exit = androidx.compose.animation.shrinkVertically(Motion.exit(180), shrinkTowards = Alignment.Bottom) + fadeOut(Motion.exit(120)),
        ) {
            AnimatedContent(
                // (said as it opens: the panel's name, from the tool that opened it; the usability audit 2026-12-21)
                lastKey, Modifier.fillMaxWidth().semantics { paneTitle = tools.firstOrNull { it.on }?.label ?: "Panel" }.clipToBounds().layout { m, c ->
                    val p = m.measure(c); val cut = pull.floatValue.toInt().coerceIn(0, p.height)
                    layout(p.width, p.height - cut) { p.place(0, -cut) }
                }.blockTouches(), label = "pill panel", contentAlignment = Alignment.BottomCenter,
                transitionSpec = {
                    (fadeIn(Motion.enter(220)) togetherWith fadeOut(Motion.exit(120)))
                        .using(androidx.compose.animation.SizeTransform(clip = true) { _, _ -> Motion.noBounce() })
                },
            ) { k -> panels[k]?.let { androidx.compose.runtime.CompositionLocalProvider(LocalPanelPull provides pull) { Column(Modifier.fillMaxWidth(), content = it) } } }
        }
        Box(
            Modifier.fillMaxWidth().height(70.dp).panGesture(
                // (none over a slider bar: the Pill's swipes take every drag first, and Straighten's never moved; its
                // X and ✓ are the way out)
                enabled = !sliderBar,
                onStart = { up = null; closing = 0f },
                onMove = { x, y ->
                    if (up == null) up = abs(y) > abs(x) && y < 0
                    if (up == true) {
                        val p = (-y / CLOSE_DRAG).coerceIn(0f, 1f)
                        if ((p > CLOSE_AT) != (closing > CLOSE_AT)) haptics?.tick()
                        closing = p; close(y)
                        return@panGesture
                    }
                    if (abs(x) < abs(y)) {
                        // down, a panel open: the Pill's top comes down with the finger as its handle's does, a tick where
                        // letting go puts it away (it did nothing till then; the usability audit 2026-12-21)
                        if (panelNow && y > 0f) {
                            pull.floatValue = y * densityNow
                            val now = y > SWIPE_ARM
                            if (now != armed) { armed = now; haptics?.tick() }
                        }
                        return@panGesture
                    }
                    scope.launch { dx.snapTo(x) }
                    val now = (if (x > 0) edNow?.canUndo == true else edNow?.canRedo == true) && abs(x) > SWIPE_ARM
                    if (now != armed) { armed = now; haptics?.tick() }
                },
                onRelease = { x, y, vx, vy ->
                    if (up == true) {
                        // where it let go (not the last move seen); a flick up closes too, a flick down keeps it
                        val p = (-y / CLOSE_DRAG).coerceIn(0f, 1f)
                        closeRelease(vy < -0.2f || (vy < 0.2f && p > CLOSE_AT))
                    } else {
                        armed = false
                        scope.launch { dx.animateTo(0f, Motion.spatial()) }
                        val acts = abs(x) > SWIPE_ARM || (abs(x) > 8f && abs(vx) > 0.25f)
                        // down: the open panel goes away
                        val down = abs(y) > abs(x) && (y > SWIPE_ARM || vy > 0.25f)
                        if (!down || swipeDown == null) pull.floatValue.takeIf { it > 0f }?.let { from ->
                            scope.launch { androidx.compose.animation.core.animate(from, 0f, animationSpec = Motion.springBack()) { v, _ -> pull.floatValue = v } }
                        }
                        if (down) swipeDown?.invoke()
                        else if (abs(x) > abs(y) && acts) edNow?.let { e -> if (x > 0 && e.canUndo) e.undo() else if (x < 0 && e.canRedo) e.redo() }
                    }
                    up = null
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // its tools fade as a sideways swipe goes, where there's something to undo (right) or redo (left)
        Box(Modifier.fillMaxSize().graphicsLayer {
            val d = dx.value
            val swiped = if ((d > 0f && ed?.canUndo == true) || (d < 0f && ed?.canRedo == true)) 1f - (abs(d) / 32f).coerceIn(0f, 1f) else 1f
            alpha = swiped * (if (fromHome) (1f - mNow() * 2f).coerceIn(0f, 1f) else 1f)
        }) {
            androidx.compose.runtime.CompositionLocalProvider(LocalPillActions provides pillActions) { if (bar != null) bar() else ToolRow(tools) }
        }
        // the home bar's buttons, while it's still mostly the bar's Pill
        if (barShown) Box(Modifier.wrapContentSize(unbounded = true).graphicsLayer { alpha = (mNow() - 0.5f) * 2f }) { MainBarButtons({}, {}, {}) }
        // the arrow on the side the swipe comes from: undo for a swipe right, redo for a swipe left
        if (ed?.canUndo == true) Box(Modifier.align(Alignment.CenterStart).padding(start = 20.dp).graphicsLayer { alpha = (dx.value / 32f).coerceIn(0f, 1f) }) { Sym("undo", 28f, ui.cs.onSurface) }
        if (ed?.canRedo == true) Box(Modifier.align(Alignment.CenterEnd).padding(end = 20.dp).graphicsLayer { alpha = (-dx.value / 32f).coerceIn(0f, 1f) }) { Sym("redo", 28f, ui.cs.onSurface) }
        }
    }
    // (over all of it, so the topmost: a finger already down keeps its gesture)
    if (blocked) Box(Modifier.matchParentSize().blockTouches())
    }
}

/**
 * Where an editor's or the viewer's Pill is: [at] its place now (window px, read each frame, for the Pill that morphs to
 * and from the home bar's), [page] the page it's measured against, [tools] its tools (for the morphing Pill as it
 * leaves). [forget] once it's gone: kept, the app held its whole layout and the editor (its undo history too).
 */
class PillPlace {
    var at: () -> androidx.compose.ui.geometry.Rect? = { null }
    var page: androidx.compose.ui.layout.LayoutCoordinates? = null
    var tools: List<PillTool> = emptyList()
    fun forget() { at = { null }; page = null; tools = emptyList() }
}

/** The Pill's swipes as screen-reader actions, on each of its tools (EditorPill provides them). */
internal val LocalPillActions = androidx.compose.runtime.staticCompositionLocalOf<List<CustomAccessibilityAction>> { emptyList() }

/** [this] drawn only: the same look, no action (a tool going away, the stand-in Pill's): one copy, so a new field can't be missed. */
private fun PillTool.inert() = PillTool(icon, label, enabled, on, caption, filled) {}

/** Where tool [i] of [n] sits, px from the Pill's middle, [slot] apart: the Pill's own row and the stand-in's alike. */
private fun toolOffset(i: Int, n: Int, slot: Float) = (i - (n - 1) / 2f) * slot

/** Each Pill tool's room: the Pill is as wide as its tools' (to the screen's width, where they share it). */
private val TOOL_SLOT = 80.dp
/** The Pill's tools' and its width's one motion: smooth, no overshoot, about 0.4 s (the user, 2026-12-19). */
private fun <T> toolMotion() = androidx.compose.animation.core.spring<T>(dampingRatio = 1f, stiffness = 260f)

/**
 * The Pill's tools, side by side from its middle. When the set changes (the user, 2026-12-19), a tool in both glides to
 * its new place, a new one grows in where it goes (from 60%, fading in) and one that's gone shrinks away where it was;
 * a tool that only changes its look (Play to Pause) just changes. Tools are known by their caption. Places are measured
 * from the middle, not as shares of the width: as the Pill's width glides, a tool that stays doesn't drift with it.
 */
@Composable
private fun ToolRow(tools: List<PillTool>) {
    fun keyOf(t: PillTool) = t.caption
    val shown = tools.take(6); val crowded = tools.size > 5
    val keys = shown.map(::keyOf)
    val slot = toolSlotPx(shown.size)
    val now = shown.mapIndexed { i, t -> t to toolOffset(i, shown.size, slot) }
    // what's just gone: drawn where it was while it goes (worked out as it's composed, not after: a frame later the old
    // ones were gone and the new not yet in, a blank Pill)
    val leaving = remember { androidx.compose.runtime.mutableStateListOf<Pair<PillTool, Float>>() }
    val before = remember { arrayOf(now) }
    val firstShow = remember { booleanArrayOf(true) }
    if (before[0].map { keyOf(it.first) } != keys) {
        val gone = before[0].filter { keyOf(it.first) !in keys }
        leaving.removeAll { keyOf(it.first) in keys }
        leaving.addAll(gone)
    }
    before[0] = now
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                // (one going does nothing and isn't read out: its tap ran the last selection's action on the new one)
        leaving.toList().forEach { g -> key("gone:" + keyOf(g.first)) { ToolSlot(g.second, entering = false, leaving = true, onGone = { leaving.remove(g) }) {
            Box(Modifier.clearAndSetSemantics { }) { ToolButton(g.first.inert(), crowded) }
        } } }
        now.forEach { (t, at) -> key(keyOf(t)) { ToolSlot(at, entering = !firstShow[0], leaving = false) { ToolButton(t, crowded) } } }
    }
    SideEffect { firstShow[0] = false }
}

/** Each of [n] tools' room, px: its own, or a share of the screen's width when they don't all fit (the Pill's padding off). */
@Composable
private fun toolSlotPx(n: Int): Float {
    val full = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 20f - 16f
    return with(LocalDensity.current) { minOf(TOOL_SLOT.value, full / maxOf(1, n)).dp.toPx() }
}

/**
 * [tools] where [ToolRow] puts them at rest: for the Pill that turns into the home bar's and back (App.kt), so its tools
 * don't jump as it hands over to the editor's own (spread evenly, they sat a few dp off).
 */
@Composable
internal fun ToolRowAtRest(tools: List<PillTool>) {
    val shown = tools.take(6); val crowded = tools.size > 5
    val slot = toolSlotPx(shown.size)
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}.blockTouches(), contentAlignment = Alignment.CenterStart) {
        // (a picture of them only: their real taps were live, over everything, while it moved; the usability audit 2026-12-21)
        shown.forEachIndexed { i, t -> ToolSlot(toolOffset(i, shown.size, slot), entering = false, leaving = false) { ToolButton(t.inert(), crowded) } }
    }
}

/** One tool [at] px from the Pill's middle, gliding when that changes; growing in or shrinking away. */
@Composable
private fun ToolSlot(at: Float, entering: Boolean, leaving: Boolean, onGone: () -> Unit = {}, content: @Composable () -> Unit) {
    val x = remember { Animatable(at) }
    LaunchedEffect(at) { if (x.targetValue != at) x.animateTo(at, toolMotion()) }
    // how present it is, 0..1: its size (60% to whole) and how see-through
    val here = remember { Animatable(if (entering) 0f else 1f) }
    // (one that's gone is let go once it's gone: however long the phone's animation speed makes that)
    LaunchedEffect(leaving) { here.animateTo(if (leaving) 0f else 1f, toolMotion()); if (leaving) onGone() }
    Box(Modifier.layout { m, c ->
        val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
        layout(p.width, p.height) { p.place((c.maxWidth / 2f + x.value - p.width / 2f).toInt(), 0) }
    }.graphicsLayer {
        val k = here.value.coerceIn(0f, 1f)
        alpha = k * k; scaleX = 0.6f + 0.4f * k; scaleY = scaleX
    }) { content() }
}

@Composable
internal fun ToolButton(t: PillTool, crowded: Boolean = false) {
    val actions = LocalPillActions.current
    // [PillTool.filled]: the mode's one action (the photo editor's Erase), the accent's lighter fill, not an open tool's
    val filled = t.filled
    val ui = LocalUi.current
    val press = remember { MutableInteractionSource() }
    // an open tool sits in a primaryContainer tile (no pop: no button bounces)
    val bg by animateColorAsState(if (filled) ui.cs.primary else if (t.on) ui.cs.primaryContainer else Color.Transparent, label = "tool")
    // its icon with its name under it, in a rounded tile (an open tool's tinted)
    Column(
        // (at most its own slot: at the largest text sizes captions grew over their neighbours, and their taps with them)
        Modifier.widthIn(min = if (crowded) 48.dp else 56.dp, max = if (crowded) 62.dp else TOOL_SLOT).height(62.dp)
            // (one layer always, its alpha changed: Modifier.alpha(1f) drops its layer, and a tool turned on just after
            // it was dimmed, the erase bar's Erase after Find Objects, lost its fill, the user, 2026-12-20; before the
            // fill, so a dimmed filled tool's fill dims with it)
            .graphicsLayer { alpha = if (t.enabled) 1f else 0.38f }.clip(RoundedCornerShape(18.dp)).background(bg)
            .touchable(t.enabled, press, t.onClick)
            // a button, and whether its panel is open, for screen readers (its full name: the caption is a word); "selected"
            // only when it is (on every tool, plain actions were read as "not selected", toggles); the Pill's swipes too
            .semantics(mergeDescendants = true) { role = androidx.compose.ui.semantics.Role.Button; if (t.on) selected = true; contentDescription = t.label; if (actions.isNotEmpty()) customActions = actions }
            .padding(horizontal = if (crowded) 2.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        val tint = if (filled) ui.cs.onPrimary else if (t.on) ui.cs.onPrimaryContainer else ui.cs.onSurface
        Sym(t.icon, 24f, tint)
        Txt(t.caption, 11f, tint, ui.semibold, Modifier.padding(top = 2.dp), maxLines = 1)
    }
}

/** The tools for [ed]'s current selection, in the Pill's order. */
fun pillTools(
    ed: EditorState,
    onAdd: () -> Unit, onRecord: () -> Unit, onSettings: () -> Unit, onSplit: () -> Unit, onRegionDelete: () -> Unit, onRegionKeep: () -> Unit, onRegionSplit: () -> Unit,
    onEditPhoto: () -> Unit = {}, onEditOverlay: () -> Unit = {}, onText: () -> Unit = {}, onEditSound: () -> Unit = {},
    /** The recorder is open: the mic shows on, and puts it away. */
    recordOn: Boolean = false,
): List<PillTool> {
    fun open(t: Tool) = { ed.tool = if (ed.tool == t) null else t }
    val audio = ed.project.kind == Kind.AUDIO
    val hasMedia = ed.project.clips.isNotEmpty() || ed.project.audio.isNotEmpty()
    return when (ed.selection) {
        // nothing selected: add and record what the edit is made of, play it, see all of it, and the project's own
        // menu (shape or loudness, Export, Rename…). Split belongs to a selected clip. Undo and redo are the Pill's
        // sideways swipes (and buttons in every panel)
        // (an audio project plays from its transport row, so its Pill has the whole sound's Effects there instead)
        null -> listOfNotNull(
            PillTool("add", "Add", on = ed.tool == Tool.ADD, onClick = onAdd),
            PillTool("mic", if (audio) "Record" else "Record Voiceover", on = recordOn, caption = "Record", onClick = onRecord),
            // (both editors play from their transport row, over the timeline)
            // (an audio project's effects are each clip's and layer's own, in its Sound: the whole sound's Effects went, the
            // user, 2026-12-20; a project that has whole-sound effects from before keeps the tool, to change or remove them)
            if (audio) PillTool("equalizer", "Effects", hasMedia, on = ed.tool == Tool.EFFECTS, onClick = open(Tool.EFFECTS)).takeIf { !ed.project.fx.isNone || ed.tool == Tool.EFFECTS } // (kept while its panel's open: Reset there took it from under it)
            else PillTool("title", "Add Text", ed.project.clips.isNotEmpty(), caption = "Text", onClick = onText),
            // (Fit is a small button beside the time in both editors, the user, 2026-12-15 and 2026-12-20: the two Pills alike)
            PillTool("settings", "Project Settings", caption = "Settings", on = ed.tool == Tool.SETTINGS, onClick = onSettings),
        )
        // (the same tools in the same order for the same kind of thing, on the main track or over it: Split, then what
        // it has of Speed, Edit or Adjust, Sound, and More last; the user, 2026-12-17)
        is Selection.Clip -> if (audio) listOf(
            PillTool("content_cut", "Split", onClick = onSplit),
            PillTool("speed", "Speed", on = ed.tool == Tool.SPEED, onClick = open(Tool.SPEED)),
            PillTool("volume_up", "Sound", on = ed.tool == Tool.VOLUME, onClick = open(Tool.VOLUME)),
            PillTool("more_horiz", "More", on = ed.tool == Tool.MORE, onClick = open(Tool.MORE)),
        ) else if (ed.project.clips.firstOrNull { it.id == (ed.selection as Selection.Clip).id }?.still == true) listOf(
            // a photo: edited in the photo editor (looks, light, crop, masks), opened over the video; its Adjust a video's
            // (Framing, looks, the basics: the user, 2026-12-20)
            PillTool("content_cut", "Split", onClick = onSplit),
            PillTool("photo", "Edit Photo", caption = "Edit", onClick = onEditPhoto),
            PillTool("tune", "Adjust", on = ed.tool == Tool.FILTER, onClick = open(Tool.FILTER)),
            PillTool("more_horiz", "More", on = ed.tool == Tool.MORE, onClick = open(Tool.MORE)),
        ) else listOf(
            PillTool("content_cut", "Split", onClick = onSplit),
            PillTool("speed", "Speed", on = ed.tool == Tool.SPEED, onClick = open(Tool.SPEED)),
            PillTool("tune", "Adjust", on = ed.tool == Tool.FILTER, onClick = open(Tool.FILTER)),
            PillTool("volume_up", "Sound", on = ed.tool == Tool.VOLUME, onClick = open(Tool.VOLUME)),
            PillTool("more_horiz", "More", on = ed.tool == Tool.MORE, onClick = open(Tool.MORE)),
        )
        is Selection.Sound -> listOfNotNull(
            PillTool("content_cut", "Split", onClick = onSplit),
            PillTool("speed", "Speed", on = ed.tool == Tool.SPEED, onClick = open(Tool.SPEED)),
            // (the audio editor, for this sound; in one, a layer is edited where it is, as its clips are)
            if (audio) null else PillTool("graphic_eq", "Edit in the Audio Editor", caption = "Edit", onClick = onEditSound),
            PillTool("volume_up", "Sound", on = ed.tool == Tool.VOLUME, onClick = open(Tool.VOLUME)),
            PillTool("more_horiz", "More", on = ed.tool == Tool.MORE, onClick = open(Tool.MORE)),
        )
        // over the video: its words (or sticker, or photo in the photo editor; a video's look), how it looks, how it
        // comes and goes, its shape, and the rest
        is Selection.Overlay -> {
            val o = ed.project.overlays.firstOrNull { it.id == (ed.selection as Selection.Overlay).id }
            // the same for every kind over the video (the user, 2026-12-19): Split, what makes it (a video's Speed, Adjust
            // and Sound, a photo's or text's Edit), Style (size, turn, opacity…; a video's is a page of its Adjust, so its
            // Pill is a clip's), More (trim, duplicate, mask); its way in and out are the bubbles at its ends
            val style = PillTool("palette", "Style", on = ed.tool == Tool.STYLE, onClick = open(Tool.STYLE))
            val more = PillTool("more_horiz", "More", on = ed.tool == Tool.MORE, onClick = open(Tool.MORE))
            val split = PillTool("content_cut", "Split", onClick = onSplit)
            listOf(split) + when (o?.kind) {
                OverlayKind.VIDEO -> listOf(
                    PillTool("speed", "Speed", on = ed.tool == Tool.SPEED, onClick = open(Tool.SPEED)),
                    PillTool("tune", "Adjust", on = ed.tool == Tool.FILTER, onClick = open(Tool.FILTER)),
                    PillTool("volume_up", "Sound", on = ed.tool == Tool.VOLUME, onClick = open(Tool.VOLUME)),
                )
                // (a photo's Adjust as a video's: its Style a page of it, the user, 2026-12-20)
                OverlayKind.PHOTO -> listOf(PillTool("photo", "Edit Photo", caption = "Edit", onClick = onEditOverlay),
                    PillTool("tune", "Adjust", on = ed.tool == Tool.FILTER, onClick = open(Tool.FILTER)))
                OverlayKind.STICKER -> listOf(PillTool("mood", "Change Sticker", on = ed.tool == Tool.STICKER, caption = "Sticker", onClick = open(Tool.STICKER)))
                else -> listOf(PillTool("edit", "Edit Text", caption = "Edit", onClick = onEditOverlay))
            } + listOfNotNull(style.takeIf { o?.kind != OverlayKind.VIDEO && o?.kind != OverlayKind.PHOTO }, more)
        }
        // (Split first, as everything's; no Play: both editors play from their transport row, the user, 2026-12-20)
        is Selection.Region -> listOf(
            PillTool("content_cut", "Split at the Selection's Edges", caption = "Split", onClick = onRegionSplit),
            PillTool("delete", "Delete Selection", caption = "Delete", onClick = onRegionDelete),
            PillTool("crop", "Keep Selection", caption = "Keep", onClick = onRegionKeep),
            PillTool("close", "Clear Selection", caption = "Clear") { ed.selection = null },
        )
        // a join or an end: its transition, and letting go of it
        is Selection.Join, is Selection.Edge -> listOf(
            // (an audio project's joins are crossfades: its panel says so)
            PillTool("swap_horiz", if (audio) "Crossfade" else "Transition", on = ed.tool == Tool.TRANSITION, onClick = open(Tool.TRANSITION)),
            PillTool("close", "Clear Selection", caption = "Clear") { ed.tool = null; ed.selection = null },
        )
    }
}

/** Where the Pill's swipe up goes, as the top bar's back arrow says it: an editor over the video goes back to it (it said "Back to projects" there, the usability audit 2026-12-21). */
internal fun backLabel(fromHome: Boolean) = if (fromHome) "Back to projects" else "Back to the video"
