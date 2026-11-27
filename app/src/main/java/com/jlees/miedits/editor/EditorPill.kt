// The editors' Pill: full width at the bottom, never more than five icons. With nothing selected it holds Split, Add,
// Play, Export and Settings; select something and it turns into that thing's four most-used tools and More (the rest,
// in a panel). Its gestures, as mi. Notes' editor Pill's: swipe it right to undo, left to redo (the Pill stays put while
// its tools give way to the arrow, ticking where letting go acts), and up to go back to your projects, the editor
// shrinking away under the finger. Its content swaps as the browser's find bar takes over its Pill: the old slides away
// left and fades as the new slides in from the right.
package com.jlees.miedits.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize
import com.jlees.miedits.home.MainBarButtons
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.launch
import kotlin.math.abs

/** One of the Pill's icons. [on]: its panel is open (a primaryContainer circle behind it). */
class PillTool(val icon: String, val label: String, val enabled: Boolean = true, val on: Boolean = false, val onClick: () -> Unit)

/** dp of upward drag that takes the editor all the way back to the projects. */
const val CLOSE_DRAG = 220f
/** How far (0..1) a swipe up has to go for letting go to close the editor. */
private const val CLOSE_AT = 0.12f
/** How far (dp) a sideways swipe has to go before letting go undoes or redoes. */
private const val SWIPE_ARM = 28f

@Composable
fun BoxScope.EditorPill(
    tools: List<PillTool>, navDp: Float, ed: EditorState,
    /** A swipe up: how far it has gone (0..1), then whether letting go closes the editor. */
    onClose: (Float) -> Unit, onCloseRelease: (Boolean) -> Unit,
    /** How far the editor has opened (0..1), and the home bar's Pill (window px) this Pill comes out of as it does. */
    open: () -> Float = { 1f }, from: () -> Rect? = { null },
) {
    val ui = LocalUi.current
    val density = LocalDensity.current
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
    val pillShape = RoundedCornerShape(if (ui.radius >= 20) 35.dp else (ui.radius * 2).dp)
    // One Pill: as the editor opens, this Pill comes out of the home bar's (m = 1 there, 0 in its own place), laid out m
    // of the way between the two and fully round while it moves; the bar's buttons fade out over the first half of the
    // way and the tools in over the second. Its own place is read once per frame (as the sheets' search Pill does)
    val target = from()
    val m = if (target != null) (1f - open()).coerceIn(0f, 1f) else 0f
    var rest by remember { mutableStateOf<Rect?>(null) }
    val restNow = rest
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = (navDp + 10).dp)
            .onGloballyPositioned { rest = Rect(it.positionInWindow(), it.size.toSize()) }
            .morphToward(if (restNow != null) target else null, restNow, m)
            .graphicsLayer {
                shape = if (m > 0f) RoundedCornerShape(size.height / 2) else pillShape
                shadowElevation = androidx.compose.ui.util.lerp(10f, 6f, m).dp.toPx(); clip = true
            }
            .background(androidx.compose.ui.graphics.lerp(ui.pillBar, ui.cs.surfaceContainerHigh, m)).height(70.dp)
            .panGesture(
                enabled = true,
                onStart = { up = null; closing = 0f },
                onMove = { x, y ->
                    if (up == null) up = abs(y) > abs(x) && y < 0
                    if (up == true) {
                        val p = (-y / CLOSE_DRAG).coerceIn(0f, 1f)
                        if ((p > CLOSE_AT) != (closing > CLOSE_AT)) haptics?.tick()
                        closing = p; close(p)
                        return@panGesture
                    }
                    if (abs(x) < abs(y)) return@panGesture
                    scope.launch { dx.snapTo(x) }
                    val now = (if (x > 0) edNow.canUndo else edNow.canRedo) && abs(x) > SWIPE_ARM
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
                        if (abs(x) > abs(y) && acts) { if (x > 0 && edNow.canUndo) edNow.undo() else if (x < 0 && edNow.canRedo) edNow.redo() }
                    }
                    up = null
                },
            )
            // screen readers can't swipe: the Pill's swipes, as actions on it
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Undo") { ed.canUndo.also { if (it) ed.undo() } },
                    CustomAccessibilityAction("Redo") { ed.canRedo.also { if (it) ed.redo() } },
                    CustomAccessibilityAction("Back to projects") { onCloseRelease(true); true },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        // its tools fade as a sideways swipe goes, where there's something to undo (right) or redo (left)
        Box(Modifier.fillMaxSize().graphicsLayer {
            val d = dx.value
            val swiped = if ((d > 0f && ed.canUndo) || (d < 0f && ed.canRedo)) 1f - (abs(d) / 32f).coerceIn(0f, 1f) else 1f
            alpha = swiped * (1f - m * 2f).coerceIn(0f, 1f)
        }) {
            // the set of tools swaps (and animates) only when the kind of thing selected changes; each kind's last tools
            // are kept, so the outgoing set slides away showing its own, not the new one
            val kind = ed.selection?.let { it::class }
            val shown = remember { HashMap<Any?, List<PillTool>>() }
            shown[kind] = tools
            AnimatedContent(
                kind, Modifier.fillMaxSize(), label = "pill tools",
                transitionSpec = {
                    val px40 = with(density) { 40.dp.roundToPx() }; val px60 = with(density) { 60.dp.roundToPx() }
                    (slideInHorizontally(Motion.spatial()) { px60 } + fadeIn(Motion.enter(200))) togetherWith
                        (slideOutHorizontally(Motion.spatial()) { -px40 } + fadeOut(Motion.exit(120)))
                },
            ) { k ->
                Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    (shown[k] ?: tools).take(5).forEach { ToolButton(it) }
                }
            }
        }
        // the home bar's buttons, while it's still mostly the bar's Pill
        if (m > 0.5f) Box(Modifier.wrapContentSize(unbounded = true).graphicsLayer { alpha = (m - 0.5f) * 2f }) { MainBarButtons({}, {}, {}) }
        // the arrow on the side the swipe comes from: undo for a swipe right, redo for a swipe left
        if (ed.canUndo) Box(Modifier.align(Alignment.CenterStart).padding(start = 20.dp).graphicsLayer { alpha = (dx.value / 32f).coerceIn(0f, 1f) }) { Sym("undo", 28f, ui.cs.onSurface) }
        if (ed.canRedo) Box(Modifier.align(Alignment.CenterEnd).padding(end = 20.dp).graphicsLayer { alpha = (-dx.value / 32f).coerceIn(0f, 1f) }) { Sym("redo", 28f, ui.cs.onSurface) }
    }
}

@Composable
private fun ToolButton(t: PillTool) {
    val ui = LocalUi.current
    val press = remember { MutableInteractionSource() }
    // an open tool sits in a primaryContainer circle, and pops as it opens
    val bg by animateColorAsState(if (t.on) ui.cs.primaryContainer else Color.Transparent, label = "tool")
    val pop = popScale(t.on)
    Box(
        Modifier.size(52.dp).pressScale(press).graphicsLayer { scaleX = pop; scaleY = pop }.clip(CircleShape).background(bg)
            .alpha(if (t.enabled) 1f else 0.38f).touchable(t.enabled, press, t.onClick),
        contentAlignment = Alignment.Center,
    ) { Sym(t.icon, 28f, if (t.on) ui.cs.onPrimaryContainer else ui.cs.onSurface, label = t.label) }
}

/** The tools for [ed]'s current selection, in the Pill's order. */
fun pillTools(
    ed: EditorState,
    onAdd: () -> Unit, onExport: () -> Unit, onSplit: () -> Unit, onRegionDelete: () -> Unit, onRegionKeep: () -> Unit, onRegionSplit: () -> Unit,
): List<PillTool> {
    fun open(t: Tool) = { ed.tool = if (ed.tool == t) null else t }
    val audio = ed.project.kind == Kind.AUDIO
    val hasMedia = ed.project.clips.isNotEmpty() || ed.project.audio.isNotEmpty()
    return when (ed.selection) {
        // Split leads: scrub, split, move on is how most cutting goes, so the clip under the playhead splits with no
        // need to select it first. Undo and redo are the Pill's sideways swipes (and buttons in every panel)
        null -> listOf(
            PillTool("content_cut", "Split at playhead", ed.project.clips.isNotEmpty(), onClick = onSplit),
            PillTool("add", "Add", on = ed.tool == Tool.ADD, onClick = onAdd),
            PillTool(if (ed.playing) "pause" else "play_arrow", if (ed.playing) "Pause" else "Play", hasMedia) { ed.playing = !ed.playing },
            PillTool("ios_share", "Export", hasMedia, on = ed.tool == Tool.EXPORT, onClick = onExport),
            PillTool("settings", "Project settings", on = ed.tool == Tool.PROJECT, onClick = open(Tool.PROJECT)),
        )
        is Selection.Clip -> if (audio) listOf(
            PillTool("content_cut", "Split", onClick = onSplit),
            PillTool("volume_up", "Volume", on = ed.tool == Tool.VOLUME, onClick = open(Tool.VOLUME)),
            PillTool("waves", "Fades", on = ed.tool == Tool.FADES, onClick = open(Tool.FADES)),
            PillTool("speed", "Speed and pitch", on = ed.tool == Tool.SPEED, onClick = open(Tool.SPEED)),
            PillTool("more_horiz", "More", on = ed.tool == Tool.MORE, onClick = open(Tool.MORE)),
        ) else listOf(
            PillTool("content_cut", "Split", onClick = onSplit),
            PillTool("speed", "Speed", on = ed.tool == Tool.SPEED, onClick = open(Tool.SPEED)),
            PillTool("tune", "Filter", on = ed.tool == Tool.FILTER, onClick = open(Tool.FILTER)),
            PillTool("volume_up", "Volume", on = ed.tool == Tool.VOLUME, onClick = open(Tool.VOLUME)),
            PillTool("more_horiz", "More", on = ed.tool == Tool.MORE, onClick = open(Tool.MORE)),
        )
        is Selection.Sound -> listOf(
            PillTool("content_cut", "Split", onClick = onSplit),
            PillTool("volume_up", "Volume", on = ed.tool == Tool.VOLUME, onClick = open(Tool.VOLUME)),
            PillTool("waves", "Fades", on = ed.tool == Tool.FADES, onClick = open(Tool.FADES)),
            PillTool("speed", "Speed", on = ed.tool == Tool.SPEED, onClick = open(Tool.SPEED)),
            PillTool("more_horiz", "More", on = ed.tool == Tool.MORE, onClick = open(Tool.MORE)),
        )
        is Selection.Region -> listOf(
            PillTool("delete", "Delete selection", onClick = onRegionDelete),
            PillTool("crop", "Keep selection", onClick = onRegionKeep),
            PillTool(if (ed.playing) "pause" else "play_arrow", if (ed.playing) "Pause" else "Play") { ed.playing = !ed.playing },
            PillTool("content_cut", "Split at the selection's edges", onClick = onRegionSplit),
            PillTool("close", "Clear selection") { ed.selection = null },
        )
    }
}
