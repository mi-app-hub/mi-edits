// Small physical touches that make results feel answered: a shake when there's nothing to find, a chevron that turns.
// No press or pop bounce on buttons (the user, 2026-12-19: "remove the bounce from the button presses"). Short (under ~300ms) and only on moments that matter.
package com.jlees.miedits.ui.common

import androidx.compose.animation.core.keyframes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** An expander's arrow: points down closed, turns (200ms) to point up [open]. */
@Composable
fun Chevron(open: Boolean, size: Float, color: androidx.compose.ui.graphics.Color) {
    val turn by animateFloatAsState(if (open) 180f else 0f, if (open) Motion.enter(200) else Motion.exit(150), label = "chevron")
    Sym("keyboard_arrow_down", size, color, Modifier.graphicsLayer { rotationZ = turn })
}

/** A sideways shake (dp offset) each time [wrong] turns true: three swings over 300ms, as a "no" nod. */
@Composable
fun shakeOffset(wrong: Boolean): Float {
    val x = remember { Animatable(0f) }
    LaunchedEffect(wrong) {
        if (wrong) x.animateTo(0f, keyframes { durationMillis = 300; -8f at 50; 8f at 100; -6f at 150; 6f at 200; -3f at 250 })
    }
    return x.value
}
