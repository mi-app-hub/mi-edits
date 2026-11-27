// mi. Edits' dialogs: starting a new edit (video or audio), renaming a project, alerts and confirmations, all in mi.'s
// frame (ModalFrame) and card (DialogCard).
package com.jlees.miedits.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.Kind
import androidx.compose.foundation.border
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.delay

/**
 * The frame every dialog sits in: black at 50% behind it (fading in over 200, out over 120), the card scaling in from
 * 0.9 (250) and out to 0.95 (120), kept clear of the system bars, cutouts and keyboard. A tap on the dim closes it
 * only when [dismissOnScrim] (nothing would be lost: alerts, pickers); forms need Cancel. Back always closes it.
 */
@Composable
fun ModalFrame(visible: Boolean, onDismiss: () -> Unit, dismissOnScrim: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = visible
    if (!state.currentState && !state.targetState && state.isIdle) return
    BackHandler(visible) { onDismiss() }
    Box(Modifier.fillMaxSize().zIndex(500f)) {
        AnimatedVisibility(state, enter = fadeIn(Motion.enter(200)), exit = fadeOut(Motion.exit(120))) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).blockTouches { if (dismissOnScrim) onDismiss() }
                    .windowInsetsPadding(WindowInsets.safeDrawing).padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.animateEnterExit(enter = scaleIn(Motion.enter(250), initialScale = 0.9f), exit = scaleOut(Motion.exit(120), targetScale = 0.95f)),
                    contentAlignment = Alignment.Center, content = content,
                )
            }
        }
    }
}

@Composable
fun Dialogs(vm: EditsViewModel) {
    val ui = LocalUi.current
    // what's shown stays while it animates out
    var shown by remember { mutableStateOf<Ask?>(null) }
    if (vm.ask != null) shown = vm.ask
    val ask = shown ?: return
    val close = { vm.ask = null }
    // anything but the alert's confirm: Cancel, Back, a tap outside
    val dismiss = { val a = vm.ask; vm.ask = null; (a as? Ask.Alert)?.onCancel?.invoke(); Unit }
    // a form loses what was typed if the dim closed it; an alert or a choice loses nothing
    ModalFrame(vm.ask != null, dismiss, dismissOnScrim = ask !is Ask.RenameProject) {
        when (ask) {
            Ask.NewEdit -> DialogCard("New Edit", actions = { DialogAction("Cancel") { close() } }) {
                // straight into the editor: a new video takes its first clip's shape (changeable in its settings)
                ChoiceRow("movie", "Video", "Clips, music and voiceover") { close(); vm.newProject(Kind.VIDEO, Aspect.ORIGINAL) }
                ChoiceRow("graphic_eq", "Audio", "Trim, fade and clean up a sound") { close(); vm.newProject(Kind.AUDIO) }
            }
            is Ask.RenameProject -> RenameDialog(vm.projects[ask.id]?.name.orEmpty(), close) { vm.projects.rename(ask.id, it) }
            is Ask.Alert -> DialogCard(ask.title, actions = {
                if (ask.confirm != null) { DialogAction(ask.cancel) { dismiss() }; DialogAction(ask.confirm, ask.destructive) { close(); ask.onConfirm() } }
                else DialogAction("Done") { dismiss() }
            }) { Txt(ask.message, 14f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 20f) }
        }
    }
}

/** What each shape is for, in the shape picker. */
fun aspectUse(a: Aspect) = when (a) {
    Aspect.PORTRAIT -> "Reels, TikTok and Shorts"
    Aspect.SQUARE -> "Square posts"
    Aspect.FOUR_FIVE -> "Instagram feed"
    Aspect.LANDSCAPE -> "YouTube and TV"
    Aspect.ORIGINAL -> "The shape of your first clip"
}

/** A row in a choice dialog: an icon (or a drawn [shape]), a label and what it's for. */
@Composable
fun ChoiceRow(icon: String?, label: String, detail: String?, shape: Aspect? = null, on: Boolean = false, onClick: () -> Unit) {
    val ui = LocalUi.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).touchable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(end = 16.dp).size(28.dp), contentAlignment = Alignment.Center) {
            if (shape != null) AspectMark(shape, ui.cs.onSurfaceVariant) else if (icon != null) Sym(icon, 24f, ui.cs.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Txt(label, 15f, ui.cs.onSurface, ui.semibold, maxLines = 1)
            if (detail != null) Txt(detail, 12f, ui.cs.onSurfaceVariant, ui.regular, maxLines = 2)
        }
        if (on) Sym("check", 20f, ui.cs.onSurface)
    }
}

/** A shape drawn as an outlined rectangle of its ratio (Original: a fainter 3:4 one). */
@Composable
fun AspectMark(a: Aspect, color: Color) {
    val (w, h) = if (a == Aspect.ORIGINAL) 3 to 4 else a.w to a.h
    val s = 24f / maxOf(w, h)
    Box(
        Modifier.size((w * s).dp, (h * s).dp).border(2.dp, color.copy(alpha = if (a == Aspect.ORIGINAL) 0.6f else 1f), RoundedCornerShape(4.dp)),
    )
}

@Composable
private fun RenameDialog(initial: String, close: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val fr = remember { FocusRequester() }
    // after the dialog's own animation, so the keyboard comes up into a dialog that's already in place
    LaunchedEffect(Unit) { delay(300); fr.requestFocus() }
    DialogCard("Rename", actions = {
        DialogAction("Cancel") { close() }
        DialogAction("Save") { if (text.isNotBlank()) { close(); onSave(text.trim()) } }
    }) { ClearableField(text, { text = it }, fr, placeholder = "Name") }
}
