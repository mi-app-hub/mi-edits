// The gesture walkthrough, hands-on, on the real screens: a card at the top lists what to try, a fingertip acts each
// gesture out where it's done, and each step ticks off when you really do it. Once on the home page (the Pill's
// swipes, then +), and once the first time an editor has clips (scrub, zoom, select). Skip is always there; Settings ›
// About › Gesture Walkthrough plays both again.
package com.jlees.miedits.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** How a step's gesture moves: the fingertip acts it out on a loop. */
enum class Move { RIGHT, LEFT, TAP, PINCH }

/** One thing to try: its line in the checklist, the gesture, where it's done (window px), and whether it's done yet. */
class TourStep(val label: String, val move: Move, val at: () -> Rect?, val done: () -> Boolean)

/**
 * The walkthrough card and fingertip while [show]: [steps] in order, each ticking off as its [TourStep.done] turns
 * true, the fingertip on the first one not done. [onFinish] when all are done (after a moment) or on Skip.
 */
@Composable
fun Walkthrough(show: Boolean, title: String, steps: List<TourStep>, statusDp: Float, onFinish: () -> Unit) {
    val ui = LocalUi.current
    // a step once done stays done (the sheet it opened may close again)
    val ticked = remember { mutableStateListOf<Int>() }
    steps.forEachIndexed { i, s -> if (show && i !in ticked && s.done()) ticked += i }
    val current = steps.indices.firstOrNull { it !in ticked }
    LaunchedEffect(show, current) { if (show && current == null) { delay(900); onFinish(); ticked.clear() } }
    AnimatedVisibility(
        show, Modifier.zIndex(300f),
        enter = slideInVertically(Motion.enter(280)) { -it } + fadeIn(Motion.enter(200)),
        exit = slideOutVertically(Motion.exit(160)) { -it } + fadeOut(Motion.exit(140)),
    ) {
        Box(Modifier.fillMaxSize()) {
            val shape = RoundedCornerShape(ui.radius.coerceAtMost(28).dp)
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = (statusDp + 12).dp, start = 12.dp, end = 12.dp).widthIn(max = 520.dp).fillMaxWidth()
                    .shadow(10.dp, shape).clip(shape).background(ui.cs.surfaceContainerHigh).blockTouches().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            ) {
                Txt(title, 18f, ui.cs.onSurface, ui.bold, Modifier.padding(bottom = 10.dp))
                steps.forEachIndexed { i, s -> Check(s.label, i in ticked, Modifier.padding(bottom = 8.dp)) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton({ ticked.clear(); onFinish() }) { Txt(if (current == null) "Done" else "Skip", 14f, ui.cs.primary, ui.bold) }
                }
            }
            current?.let { steps[it].at() }?.let { r -> FingerHint(steps[current].move, r) }
        }
    }
}

/** A translucent fingertip acting out [move] over [at], on a loop (1400ms a go). */
@Composable
private fun FingerHint(move: Move, at: Rect) {
    val ui = LocalUi.current
    val t by rememberInfiniteTransition("hint").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), "t")
    val d = LocalDensity.current.density
    val size = 30.dp
    @Composable
    fun Tip(dx: () -> Float) = Box(
        Modifier.graphicsLayer {
            val half = size.toPx() / 2
            translationX = at.center.x - half + dx() * d
            translationY = at.center.y - half
            val s = if (move == Move.TAP) 1f - 0.25f * sin(PI * t).toFloat() else 1f
            scaleX = s; scaleY = s
            alpha = if (move == Move.TAP) 0.8f else 0.85f * sin(PI * t).toFloat()
        }.size(size).clip(CircleShape).background(Color.White.copy(alpha = 0.6f)).border(2.dp, ui.cs.primary, CircleShape),
    )
    when (move) {
        Move.RIGHT -> Tip { -45f + 90f * t }
        Move.LEFT -> Tip { 45f - 90f * t }
        Move.TAP -> Tip { 0f }
        Move.PINCH -> { Tip { -12f - 40f * t }; Tip { 12f + 40f * t } }
    }
}

/** One line of the checklist: an empty circle, then a primary check that pops once it's done. */
@Composable
private fun Check(label: String, on: Boolean, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val fill by animateColorAsState(if (on) ui.cs.primary else Color.Transparent, label = "check")
    val pop = popScale(on)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(22.dp).graphicsLayer { scaleX = pop; scaleY = pop }.clip(CircleShape).background(fill).border(2.dp, if (on) ui.cs.primary else ui.cs.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (on) Sym("check", 16f, ui.cs.onPrimary) }
        Txt(label, 14f, if (on) ui.cs.onSurface else ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(start = 10.dp))
    }
}
