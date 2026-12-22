package com.jlees.miedits.ui.common

import androidx.compose.ui.semantics.CustomAccessibilityAction

import androidx.compose.ui.semantics.customActions

import androidx.compose.ui.semantics.semantics

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A list row that acts on a swipe. Left past a quarter of its width (or a quick fling) deletes: the row slides away
 * and [onDelete] runs. Right edits ([onEdit], when given): the row springs back and the editor opens.
 *
 * Behind the row, the side it uncovers is a coloured panel with the action's icon: red with a trash can for delete,
 * the accent colour with a pencil for edit. Both grow the same way as the row moves, and the icon pops once the swipe
 * has gone far enough to act.
 *
 * @param askDelete the delete swipe asks first: the row is held where it was let go (its red panel solid) and this
 *   gets the answer's callback. No: the row slides back; yes: it's left for the list to remove. Without it, the row
 *   slides away and [onDelete] runs.
 */
/** A swipe row's actions for screen readers: the row's content adds this to its tappable node. */
val LocalRowActions = androidx.compose.runtime.staticCompositionLocalOf<Modifier> { Modifier }

@Composable
fun SwipeActionRow(
    onDelete: () -> Unit, modifier: Modifier = Modifier, onEdit: (() -> Unit)? = null,
    askDelete: ((answer: (Boolean) -> Unit) -> Unit)? = null,
    /** The right swipe's icon and screen-reader name (mi. Notes: pin). */
    editIcon: String = "edit", editLabel: String = "Edit",
    /** The delete's screen-reader name ("Delete Forever" where it can't be undone). */
    deleteLabel: String = "Delete",
    content: @Composable () -> Unit,
) {
    val ui = LocalUi.current
    val corner = ui.radius.dp // the list rows' shape (listRow); a table row's red is rounded the same
    var tx by remember { mutableFloatStateOf(0f) }
    var deleting by remember { mutableStateOf(false) }
    val haptics = LocalHaptics.current
    var armed by remember { mutableStateOf(false) } // past the point where releasing acts: a tick when this changes
    // the spring back runs on its own, not in the drag handler (which would hold the next drag until it ended): grabbing
    // the row again stops it, and the new drag carries on from wherever the row is
    val settleScope = rememberCoroutineScope()
    val settling = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    fun springBack(v: Float) { settling[0] = settleScope.launch { settle(tx, v) { tx = it } } }
    val deleteBg = ui.cs.errorContainer
    val editBg = ui.cs.primaryContainer
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wPx = constraints.maxWidth.toFloat()
        val reach = { abs(tx) / (wPx * 0.25f) } // 1 = far enough to act
        Box(Modifier.fillMaxWidth()) {
            // the panel behind the row: only the side being uncovered, in that action's colour
            Box(
                Modifier.matchParentSize().drawBehind {
                    if (tx == 0f) return@drawBehind
                    val c = if (tx < 0) deleteBg else editBg
                    drawRoundRect(c.copy(alpha = interp(reach(), listOf(0f, 0.3f), listOf(0.4f, 1f))), cornerRadius = CornerRadius(corner.toPx()))
                },
            ) {
                ActionIcon("delete", ui.cs.onErrorContainer, Modifier.align(Alignment.CenterEnd).padding(end = 24.dp)) {
                    if (tx >= 0) 0f else interp(reach(), listOf(0f, 0.35f, 1f, 1.15f), listOf(0.4f, 1f, 1f, 1.25f))
                }
                if (onEdit != null) ActionIcon(editIcon, ui.cs.onPrimaryContainer, Modifier.align(Alignment.CenterStart).padding(start = 24.dp)) {
                    if (tx <= 0) 0f else interp(reach(), listOf(0f, 0.35f, 1f, 1.15f), listOf(0.4f, 1f, 1f, 1.25f))
                }
            }
            // screen readers can't swipe: the same actions, as accessibility actions on the row's own tappable node (the
            // content puts LocalRowActions there: on a wrapper here, the screen reader never reached them)
            val actions = Modifier.semantics {
                customActions = listOfNotNull(
                    // asks first where the swipe does (screen readers never skip a "can't be undone" question)
                    CustomAccessibilityAction(deleteLabel) { askDelete?.invoke { yes -> if (yes) onDelete() } ?: onDelete(); true },
                    onEdit?.let { edit -> CustomAccessibilityAction(editLabel) { edit(); true } },
                )
            }
            Box(
                Modifier.offset { IntOffset(tx.roundToInt(), 0) }.draggable(
                    rememberDraggableState { d ->
                        if (deleting) return@rememberDraggableState
                        tx = (tx + d).coerceAtMost(if (onEdit != null) Float.MAX_VALUE else 0f)
                        val now = abs(tx) > wPx * 0.25f
                        if (now != armed) { armed = now; haptics?.tick() }
                    },
                    Orientation.Horizontal, enabled = !deleting,
                    onDragStarted = { settling[0]?.cancel() },
                    onDragStopped = { v ->
                        armed = false
                        when {
                            askDelete != null && (tx < -wPx * 0.25f || (v < -1200f && tx < -wPx * 0.08f)) -> {
                                deleting = true // held, and not draggable, while you're asked
                                askDelete { yes -> if (!yes) { deleting = false; springBack(0f) } }
                            }
                            tx < -wPx * 0.25f || (v < -1200f && tx < -wPx * 0.08f) -> {
                                deleting = true
                                animate(tx, -wPx, animationSpec = Motion.exit(200)) { value, _ -> tx = value }
                                onDelete()
                            }
                            onEdit != null && (tx > wPx * 0.25f || (v > 1200f && tx > wPx * 0.08f)) -> {
                                onEdit()
                                springBack(v)
                            }
                            else -> springBack(v)
                        }
                    },
                ),
            ) { androidx.compose.runtime.CompositionLocalProvider(LocalRowActions provides actions, content = content) }
        }
    }
}

/**
 * Springs the row back to rest without crossing it: an overshoot would flash the other side's panel (or move a row
 * toward a side that has no action, like the project list's right).
 */
private suspend fun settle(from: Float, velocity: Float, set: (Float) -> Unit) {
    if (from == 0f) return
    val v = if ((velocity < 0) == (from < 0)) 0f else velocity // a fling away from rest isn't carried into the return
    // no bounce: a table row is see-through, so any wobble would flicker the red behind it
    animate(from, 0f, v, Motion.noBounce()) { value, _ -> set(if (from < 0) value.coerceAtMost(0f) else value.coerceAtLeast(0f)) }
}

/** A swipe action's icon on its panel; [scale] is read at draw time, so swiping never recomposes the row. */
@Composable
private fun ActionIcon(name: String, color: Color, modifier: Modifier, scale: () -> Float) {
    Box(modifier.graphicsLayer { val s = scale(); scaleX = s; scaleY = s; alpha = if (s == 0f) 0f else 1f }, contentAlignment = Alignment.Center) {
        Sym(name, 24f, color)
    }
}

/** Piecewise-linear map of [v] from [input] stops to [output] stops, clamped at both ends. */
fun interp(v: Float, input: List<Float>, output: List<Float>): Float {
    if (v <= input.first()) return output.first()
    if (v >= input.last()) return output.last()
    for (i in 0 until input.size - 1) if (v <= input[i + 1]) {
        val t = (v - input[i]) / (input[i + 1] - input[i])
        return output[i] + (output[i + 1] - output[i]) * t
    }
    return output.last()
}
