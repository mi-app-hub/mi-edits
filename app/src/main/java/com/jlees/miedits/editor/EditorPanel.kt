// A panel up from the bottom of the editor, as mi. Notes' format panel is: edge to edge, a handle to drag it away, a
// close button, then its controls (scrolling when they're tall). It slides up over the editor Pill, and the editor
// above shrinks to stay clear of it ([onSize]), so the preview and timeline stay in view and can still be used.
package com.jlees.miedits.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.launch

/**
 * The panel while [open] (it slides up over 300, down over 180, and keeps its last content while it goes). [start]:
 * buttons in the corner opposite ✕ (undo and redo). [maxHeight]: taller content scrolls inside it. [onSize]: its
 * height (px) while it's open, 0 once it's away.
 */
@Composable
fun BoxScope.EditorPanel(
    open: Boolean, onClose: () -> Unit, onSize: (Int) -> Unit, maxHeight: Dp,
    start: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(1f) } // 1: below the screen, 0: in place
    val drag = remember { Animatable(0f) }  // how far the handle has pulled it down (px)
    var heightPx by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) {
        // its height again on every opening: onSizeChanged only reports a change
        if (open) { drag.snapTo(0f); if (heightPx > 0f) onSize(heightPx.toInt()) }
        slide.animateTo(if (open) 0f else 1f, if (open) Motion.enter(300) else Motion.exit(180))
        if (!open) onSize(0)
    }
    BackHandler(open) { onClose() }
    if (!open && slide.value >= 1f) return
    Column(
        Modifier.align(Alignment.BottomCenter).zIndex(5f).widthIn(max = COMFORTABLE_WIDTH.dp).fillMaxWidth()
            .onSizeChanged { heightPx = it.height.toFloat(); if (open) onSize(it.height) }
            .graphicsLayer {
                translationY = slide.value * size.height + drag.value
                shape = RoundedCornerShape(topStart = ui.radius.dp, topEnd = ui.radius.dp); clip = true; shadowElevation = 8.dp.toPx()
            }
            .background(ui.cs.surfaceContainerLow)
            .blockTouches() // its own taps stay its own
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        // the handle: drag it down to put the panel away (it follows the finger; past a third, or flicked, it closes)
        Box(
            Modifier.fillMaxWidth().height(56.dp).draggable(
                rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } },
                Orientation.Vertical,
                onDragStopped = { v -> if (drag.value > heightPx / 3f || v > 1500f) onClose() else scope.launch { drag.animateTo(0f, Motion.spatial()) } },
            ),
        ) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = 12.dp).size(width = 36.dp, height = 4.dp).background(ui.cs.outlineVariant, RoundedCornerShape(2.dp)))
            Box(Modifier.align(Alignment.CenterStart).padding(start = 12.dp, top = 8.dp)) { start() }
            FilledTonalIconButton(onClick = onClose, Modifier.align(Alignment.CenterEnd).padding(end = 16.dp, top = 8.dp).size(36.dp)) {
                Sym("close", 20f, ui.cs.onSecondaryContainer, label = "Close")
            }
        }
        Column(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp), content = content)
    }
}

/** Undo and redo as buttons, in a panel's corner: the Pill's swipes (right undoes, left redoes) are the quick way. */
@Composable
fun UndoRedo(ed: EditorState) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        HistoryButton("undo", "Undo", ed.canUndo) { ed.undo() }
        HistoryButton("redo", "Redo", ed.canRedo) { ed.redo() }
    }
}

@Composable
private fun HistoryButton(icon: String, label: String, can: Boolean, onClick: () -> Unit) =
    androidx.compose.material3.IconButton(onClick = onClick, enabled = can, modifier = Modifier.size(40.dp).graphicsLayer { alpha = if (can) 1f else 0.38f }) {
        Sym(icon, 22f, LocalUi.current.cs.onSurfaceVariant, label = label)
    }
