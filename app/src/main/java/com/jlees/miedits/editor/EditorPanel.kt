// A panel up from the bottom of the editor, as mi. Notes' format panel is: edge to edge, a handle to drag it away, a
// close button, then its controls (scrolling when they're tall). It slides up over the editor Pill, and the editor
// above shrinks to stay clear of it ([onSize]), so the preview and timeline stay in view and can still be used.
package com.jlees.miedits.editor

import androidx.compose.ui.draw.drawWithContent

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.launch

/**
 * The panel while [open] (it slides up over 300, down over 180, and keeps its last content while it goes); all of its
 * content shows at once. [scrim]: dims what's behind (black at 50%, a tap there closes it), for a
 * panel that's a menu rather than a tool used beside the editor. [z]: its layer among its siblings.
 */
@Composable
fun BoxScope.EditorPanel(
    open: Boolean, onClose: () -> Unit, scrim: Boolean = false, z: Float = 5f, content: @Composable ColumnScope.() -> Unit,
) {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(1f) } // 1: below the screen, 0: in place
    val drag = remember { Animatable(0f) }  // how far the handle has pulled it down (px)
    var heightPx by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) {
        if (open) drag.snapTo(0f)
        slide.animateTo(if (open) 0f else 1f, if (open) Motion.enter(300) else Motion.exit(180))
    }
    BackHandler(open) { onClose() }
    if (!open && slide.value >= 1f) return
    if (scrim) Box(
        Modifier.fillMaxSize().zIndex(z).graphicsLayer { alpha = 1f - slide.value }.background(Color.Black.copy(alpha = 0.5f))
            .blockTouches { if (open) onClose() },
    )
    Column(
        Modifier.align(Alignment.BottomCenter).zIndex(z).widthIn(max = COMFORTABLE_WIDTH.dp).fillMaxWidth()
            .onSizeChanged { heightPx = it.height.toFloat() }
            .graphicsLayer {
                translationY = slide.value * size.height + drag.value
                shape = RoundedCornerShape(topStart = ui.radius.dp, topEnd = ui.radius.dp); clip = true; shadowElevation = 8.dp.toPx()
            }
            // a step up from what's under it (mi-brand: menus and pop-up panels on surfaceContainer and above), a
            // hairline along its top
            .background(ui.cs.surfaceContainerHigh)
            .drawBehind { drawLine(ui.cs.outlineVariant.copy(alpha = 0.6f), androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(size.width, 0f), 1.dp.toPx()) }
            .blockTouches() // its own taps stay its own
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        // the handle: drag it down to put the panel away (it follows the finger; past a third, or flicked, it closes)
        Box(
            Modifier.fillMaxWidth().height(44.dp).draggable(
                rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } },
                Orientation.Vertical,
                onDragStopped = { v -> if (drag.value > heightPx / 3f || v > 1500f) onClose() else scope.launch { drag.animateTo(0f, Motion.spatial()) } },
            ),
        ) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(width = 36.dp, height = 4.dp).background(ui.cs.outlineVariant, RoundedCornerShape(2.dp)))
            FilledTonalIconButton(onClick = onClose, Modifier.align(Alignment.CenterEnd).padding(end = 16.dp, top = 6.dp).size(34.dp)) {
                Sym("close", 20f, ui.cs.onSecondaryContainer, label = "Close")
            }
        }
        // all of it at once (the user, 2026-12-09: nothing in a menu scrolls); the scroll is only a last resort for a
        // screen too short to hold it (landscape on a small phone)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp), content = content)
    }
}

/**
 * A tool's controls inside the editor Pill (EditorPill's panel): a handle to pull down (putting it away), then the
 * controls, all of them at once.
 */
@Composable
fun PillPanel(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val ui = LocalUi.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    // pulled down by its handle: the whole drawer follows the finger (the Pill's own pull, LocalPanelPull), else this
    val shared = LocalPanelPull.current
    val own = remember { mutableFloatStateOf(0f) }
    val pull = shared ?: own
    val now by rememberUpdatedState(onClose)
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().graphicsLayer { if (shared == null) translationY = own.floatValue.coerceAtLeast(0f) * 0.5f }) {
        // (a handle big enough to grab easily, the user, 2026-12-17)
        Box(
            Modifier.fillMaxWidth().height(32.dp).draggable(
                rememberDraggableState { d -> pull.floatValue = (pull.floatValue + d).coerceAtLeast(0f) }, Orientation.Vertical,
                onDragStopped = { v ->
                    // (closed where the finger let go: set back to 0 here, the panel jumped up to its full height for a
                    // frame and then shrank away, the user, 2026-12-21; the Pill starts the next one from the top)
                    if (pull.floatValue > with(density) { 64.dp.toPx() } || v > 1500f) now()
                    else scope.launch { androidx.compose.animation.core.animate(pull.floatValue, 0f, animationSpec = Motion.springBack()) { x, _ -> pull.floatValue = x } }
                },
            )
                // (a tap puts it away too, for everyone: a drag or a swipe was the only visible way, the usability audit 2026-12-21)
                .touchable { now() }
                .semantics { contentDescription = "Close"; onClick("Close") { now(); true } },
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(width = 48.dp, height = 5.dp).background(ui.cs.outlineVariant, RoundedCornerShape(3.dp))) }
        // at most about 42% of the screen (the user, 2026-12-14: a tall panel squeezed the photo above too small to edit;
        // on a short screen up to 60%, so the panel stays usable); a panel longer than that scrolls, a fade at its foot
        // saying there's more
        val screenH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.toFloat()
        // (the video editor says how tall: down to its preview's least, LocalPanelMax; elsewhere 42% of the screen)
        val most = LocalPanelMax.current ?: maxOf(screenH * 0.42f, minOf(240f, screenH * 0.6f)).dp
        val scroll = rememberScrollState()
        val fade = ui.cs.surfaceContainerHigh
        Column(
            Modifier.heightIn(max = most).verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
                .drawWithContent {
                    drawContent()
                    if (scroll.canScrollForward) drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade), startY = scroll.value + scroll.viewportSize - 28.dp.toPx(), endY = (scroll.value + scroll.viewportSize).toFloat()),
                        topLeft = androidx.compose.ui.geometry.Offset(-16.dp.toPx(), (scroll.value + scroll.viewportSize - 28.dp.toPx())),
                        size = androidx.compose.ui.geometry.Size(size.width + 32.dp.toPx(), 28.dp.toPx()),
                    )
                },
            content = content,
        )
    }
}

/**
 * An action that explains itself by its icon (rotate, flip, reset, align): a 48dp round tonal button, its name for
 * screen readers only. Text inside small side-by-side buttons ends up cut to a couple of letters on narrow phones.
 * [on]: a toggle that's on, in the accent's container.
 */
@Composable
fun RoundIconButton(icon: String, label: String, enabled: Boolean = true, on: Boolean = false, onClick: () -> Unit) {
    val ui = LocalUi.current
    androidx.compose.material3.FilledTonalIconButton(
        onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp),
        colors = if (on) androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(containerColor = ui.cs.primaryContainer) else androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(),
    ) { Sym(icon, 22f, if (on) ui.cs.onPrimaryContainer else ui.cs.onSecondaryContainer, label = label) }
}

/** One of a panel's actions, as a tile in an [ActionStrip]. [danger]: destructive (Delete), in the error colours. */
class PanelAction(val icon: String, val label: String, val danger: Boolean = false, val on: Boolean = false, val enabled: Boolean = true, val onClick: () -> Unit)

/**
 * A panel's actions side by side in one row (scrolling sideways when there are more than fit): an icon in a round
 * tile with its name under it. Far shorter than a list of rows, so the preview above keeps its room.
 */
@Composable
fun ActionStrip(actions: List<PanelAction>, modifier: Modifier = Modifier, rows: Int = 1) {
    val ui = LocalUi.current
    // in [rows] rows scrolling sideways together, filled a row at a time (More: twice as many in view at once, the user,
    // 2026-12-17); one that can't be done now is shown dimmed and does nothing
    val scroll = rememberScrollState()
    val perRow = ((actions.size + rows - 1) / rows).coerceAtLeast(1)
    val textScale = (androidx.compose.ui.platform.LocalDensity.current.fontScale * ui.fontScale).coerceIn(1f, 1.8f)
    Column(modifier.fillMaxWidth().horizontalScroll(scroll), verticalArrangement = Arrangement.spacedBy(4.dp)) { actions.chunked(perRow).forEachIndexed { r, row ->
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        row.forEachIndexed { j, a -> val i = r * perRow + j
            if (i == 1 && com.jlees.miedits.effects.isNoneLabel(actions[0].label)) com.jlees.miedits.effects.NoneDivider(Modifier.fillMaxHeight().padding(vertical = 8.dp))
            val bg = when { a.danger -> ui.cs.errorContainer; a.on -> ui.cs.primaryContainer; else -> ui.cs.secondaryContainer }
            val fg = when { a.danger -> ui.cs.onErrorContainer; a.on -> ui.cs.onPrimaryContainer; else -> ui.cs.onSecondaryContainer }
            Column(
                // (every tile as tall as the tallest: a two-line name doesn't leave its neighbours short; wider with the text
                // size, as the sliders' names are: "Sound from Video" broke mid-word; the usability audit 2026-12-21)
                Modifier.width(76.dp * textScale).fillMaxHeight().clip(RoundedCornerShape(16.dp)).touchable(a.enabled, onClick = a.onClick)
                    .graphicsLayer { alpha = if (a.enabled) 1f else 0.38f }
                    // the one that's on said, and ringed, not told by its colour alone (the usability audit 2026-12-21)
                    .semantics(mergeDescendants = true) { contentDescription = a.label; role = androidx.compose.ui.semantics.Role.Button; if (a.on) selected = true }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).background(bg)
                    .then(if (a.on) Modifier.border(2.dp, ui.cs.primary, androidx.compose.foundation.shape.CircleShape) else Modifier), contentAlignment = Alignment.Center) { Sym(a.icon, 24f, fg) }
                Txt(a.label, 12f, when { a.danger -> ui.cs.error; a.on -> ui.cs.primary; else -> ui.cs.onSurface }, if (a.on) ui.bold else ui.semibold, Modifier.padding(top = 6.dp), maxLines = 2,
                    align = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 14f)
            }
        }
    } } }
}

/** How far the open panel's handle has pulled the Pill down (px): the Pill moves by it, the whole drawer with the finger. */
val LocalPanelPull = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableFloatState?> { null }

/** How tall a panel inside the Pill may be, when its editor says (the video editor: down to its preview's least). */
val LocalPanelMax = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.unit.Dp?> { null }
