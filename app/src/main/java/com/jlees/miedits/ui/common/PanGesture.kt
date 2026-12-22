// A drag read in raw screen coordinates, for controls that move with the finger (the Pill, sheets, handles).
package com.jlees.miedits.ui.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.composed
import kotlin.math.abs

/**
 * PanResponder-like gesture: claims after the touch slop in any direction (Initial pass so it wins over
 * the text field), reports cumulative dx/dy in dp and release velocity in dp/ms.
 */
fun Modifier.panGesture(
    enabled: Boolean = true,
    onStart: () -> Unit = {},
    onMove: (Float, Float) -> Unit,
    onRelease: (Float, Float, Float, Float) -> Unit,
): Modifier = if (!enabled) this else composed {
    // the gesture outlives a composition: it calls today's callbacks (a screen width read after a rotation), never the
    // first ones it saw
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onMove)
    val release by rememberUpdatedState(onRelease)
    pan({ start() }, { x, y -> move(x, y) }, { a, b, c, d -> release(a, b, c, d) })
}

private fun Modifier.pan(onStart: () -> Unit, onMove: (Float, Float) -> Unit, onRelease: (Float, Float, Float, Float) -> Unit): Modifier = pointerInput(Unit) {
    val dens = density
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val tracker = VelocityTracker()
        // Track the finger in raw screen coordinates. The dragged element (pill, sheet header,
        // logo) moves under the finger, so local positions/deltas would feed its own movement back into the
        // gesture: it lags at half speed and oscillates (jitter).
        val first = currentEvent.motionEvent
        val origin = if (first != null) Offset(first.rawX, first.rawY) else null
        var total = Offset.Zero
        tracker.addPosition(down.uptimeMillis, total)
        var claimed = false
        var released = false
        try {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                val me = e.motionEvent
                total = if (me != null && origin != null) Offset(me.rawX, me.rawY) - origin else total + c.positionChangeIgnoreConsumed()
                tracker.addPosition(c.uptimeMillis, total)
                if (!c.pressed) {
                    if (claimed) {
                        c.consume()
                        val v = tracker.calculateVelocity()
                        released = true
                        onRelease(total.x / dens, total.y / dens, v.x / dens / 1000f, v.y / dens / 1000f)
                    }
                    break
                }
                val slop = viewConfiguration.touchSlop
                if (!claimed && (abs(total.x) > slop || abs(total.y) > slop)) { claimed = true; onStart() }
                if (claimed) { c.consume(); onMove(total.x / dens, total.y / dens) }
            }
        } finally {
            // Interrupted (pointer lost, node removed/restarted, multi-touch): always settle so nothing is left half-way.
            if (claimed && !released) onRelease(total.x / dens, total.y / dens, 0f, 0f)
        }
    }
}

/**
 * Holding the Pill still (anywhere on it, its buttons too) calls [onLongPress] once the long-press time passes; moving
 * first leaves the touch to the Pill's swipes. Seen before the buttons see the touch, and the rest of a long press is
 * kept from them, so the button under the thumb doesn't click as well. (Copied from mi-browser's SwitcherSwipes.)
 */
@androidx.compose.runtime.Composable
fun Modifier.pillLongPress(enabled: Boolean, onLongPress: () -> Unit): Modifier {
    val haptics = LocalHaptics.current
    val action by androidx.compose.runtime.rememberUpdatedState(onLongPress)
    return if (!enabled) this else pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            // false: let go or moved in time (a tap or a swipe); null: still held, still, when the time ran out
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed || (c.position - down.position).getDistance() > slop) break
                }
                false
            }
            if (ended != null) return@awaitEachGesture
            // the time ran out, but the app may have been busy (a page drawing for the first time as a swipe began):
            // moves still queued behind that arrive now. Give them a frame; a swipe after all isn't a long press
            val late = withTimeoutOrNull(48) {
                while (true) {
                    val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                    if (!c.pressed || c.isConsumed || (c.position - down.position).getDistance() > slop) return@withTimeoutOrNull true
                }
                @Suppress("UNREACHABLE_CODE") false
            }
            if (late == true) return@awaitEachGesture
            haptics?.longPress()
            action()
            do { val e = awaitPointerEvent(PointerEventPass.Initial); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
        }
    }
}
