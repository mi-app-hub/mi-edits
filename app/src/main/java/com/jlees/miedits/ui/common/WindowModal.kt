package com.jlees.miedits.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/**
 * A dialog in a window of its own, over everything: for one opened from inside a panel (an ⓘ, a value typed in), which a
 * ModalFrame would be clipped to. The dim is mi.'s own (black at 50%, fading in), the system's off.
 */
@Composable
fun WindowModal(onDismiss: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        (LocalView.current.parent as? DialogWindowProvider)?.window?.let { w -> w.setDimAmount(0f); w.setWindowAnimations(0) }
        val shown = remember { Animatable(0f) }
        LaunchedEffect(Unit) { shown.animateTo(1f, Motion.enter(200)) }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.background(Color.Black.copy(alpha = 0.5f)).blockTouches(onDismiss), contentAlignment = Alignment.Center) {
            Box(Modifier.graphicsLayer { val s = 0.92f + 0.08f * shown.value; scaleX = s; scaleY = s }, contentAlignment = Alignment.Center, content = content)
        }
    }
}
