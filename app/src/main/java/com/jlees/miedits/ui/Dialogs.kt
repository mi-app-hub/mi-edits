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
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.folderCounts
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
            Box(Modifier.fillMaxSize()) {
                // the dim, a layer of its own behind the card: holding the card, its tap ("Close") gathered the whole
                // dialog's text into one button for screen readers. Only a dim that closes says Close
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.5f)).blockTouches(if (dismissOnScrim) onDismiss else null))
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.animateEnterExit(enter = scaleIn(Motion.enter(250), initialScale = 0.9f), exit = scaleOut(Motion.exit(120), targetScale = 0.95f)),
                        contentAlignment = Alignment.Center, content = content,
                    )
                }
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
    // an action acts once: the card stays on screen (and tappable) while it fades out, and a second tap confirmed twice
    fun once(f: () -> Unit) { if (vm.ask === ask) { close(); f() } }
    // anything but the alert's confirm: Cancel, Back, a tap outside
    val dismiss = { val a = vm.ask; vm.ask = null; (a as? Ask.Alert)?.onCancel?.invoke(); Unit }
    // a form loses what was typed if the dim closed it; an alert or a choice loses nothing
    ModalFrame(vm.ask != null, dismiss, dismissOnScrim = ask !is Ask.RenameProject && ask !is Ask.Name) {
        when (ask) {
            Ask.NewEdit -> DialogCard("New Edit", actions = { DialogAction("Cancel") { close() } }) {
                // straight into the editor: a new video takes its first clip's shape (changeable in its menu)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(Kind.VIDEO, Kind.AUDIO, Kind.PHOTO).forEach { k -> KindTile(k, Modifier.weight(1f)) { once { vm.newProject(k) } } }
                }
            }
            is Ask.RenameProject -> RenameDialog(vm.projects[ask.id]?.name.orEmpty(), close) { vm.rename(ask.id, it) }
            // a project's folder: none, one of the folders (its own ticked), or a new one it goes straight into
            is Ask.MoveToFolder -> DialogCard("Move to Folder", actions = { DialogAction("Cancel") { close() } }) {
                val now = vm.projects[ask.id]?.folder?.takeIf { vm.projects.folder(it) != null }
                (listOf<com.jlees.miedits.projects.Folder?>(null) + vm.projects.folders).forEach { f ->
                    FolderChoice(if (f == null) "apps" else "folder", f?.name ?: "All Projects Only", on = now == f?.id, radio = true) { once { vm.moveTo(ask.id, f?.id) } }
                }
                FolderChoice("create_new_folder", "New Folder", on = false) {
                    vm.askNewFolder { f -> vm.moveTo(ask.id, f.id) }
                }
            }
            // a folder's: renamed, or deleted (its projects stay, in All Projects; Undo puts it back)
            // (the folder as it was kept while the card fades out after Delete Folder: it went blank as it went)
            is Ask.FolderMenu -> remember(ask.id) { mutableStateOf<com.jlees.miedits.projects.Folder?>(null) }.also { k -> vm.projects.folder(ask.id)?.let { k.value = it } }.value?.let { f ->
                DialogCard(f.name, actions = { DialogAction("Cancel") { close() } }) {
                    // how many it holds, before Delete Folder (they stay, in All Projects)
                    val n = folderCounts(vm.projects.projects)[f.id] ?: 0
                    Txt(if (n == 1) "1 project" else "$n projects", 14f, LocalUi.current.cs.onSurfaceVariant, LocalUi.current.regular, Modifier.padding(start = 8.dp, bottom = 4.dp))
                    FolderChoice("edit", "Rename Folder", on = false) { vm.ask = Ask.Name("Rename Folder", f.name, save = "Rename") { vm.projects.renameFolder(f.id, it) } }
                    FolderChoice("delete", "Delete Folder", on = false, danger = true) { once { vm.deleteFolder(f.id) } }
                }
            }
            is Ask.Name -> RenameDialog(ask.initial, close, ask.title, ask.save, ask.placeholder, ask.multiline) { ask.onSave(it) }
            is Ask.Alert -> DialogCard(ask.title, actions = {
                if (ask.confirm != null) { DialogAction(ask.cancel) { dismiss() }; DialogAction(ask.confirm, ask.destructive, main = true) { once { ask.onConfirm() } } }
                else DialogAction("Done", main = true) { dismiss() }
            }) { Txt(ask.message, 14f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 20f) }
        }
    }
}

/** [p] as a GitHub bug report, filled in (Feedback.problemReport), in the browser: submitting it is the person's. */
fun openReport(ctx: android.content.Context, p: com.jlees.miedits.logic.Problem) {
    val phone = "${android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}"
    val url = com.jlees.miedits.logic.Feedback.problemReport(com.jlees.miedits.BuildConfig.VERSION_NAME, phone, p)
    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { com.jlees.miedits.ui.common.Notices.show("No browser here to open GitHub") }
}

/**
 * Something that went wrong (logic/Problems.kt), over everything: what failed and while doing what, the error itself
 * (to read or copy), and Report, the GitHub bug form filled in with it (nothing sent until it's submitted there).
 */
@Composable
fun ProblemDialog() {
    val ui = LocalUi.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var shown by remember { mutableStateOf<com.jlees.miedits.logic.Problem?>(null) }
    val now = com.jlees.miedits.logic.Problems.current
    if (now != null) shown = now
    val p = shown ?: return
    val close = { com.jlees.miedits.logic.Problems.current = null }
    ModalFrame(now != null, close) {
        DialogCard(p.title, actions = {
            DialogAction("Close") { close() }
            DialogAction("Report", main = true) { close(); openReport(ctx, p) }
        }) {
            Txt("While: ${p.what}", 14f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 20f)
            androidx.compose.foundation.text.selection.SelectionContainer(Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(max = 200.dp)
                .clip(RoundedCornerShape(12.dp)).background(ui.cs.surfaceContainerHighest).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(10.dp)) {
                Txt(p.details.ifBlank { "(no details)" }, 11f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 15f)
            }
            Txt("Report opens a bug report on GitHub with this filled in, and what you did just before. Nothing is sent until you submit it there.",
                12f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(top = 10.dp), lineHeight = 17f)
        }
    }
}

@Composable
private fun RenameDialog(initial: String, close: () -> Unit, title: String = "Rename", save: String = "Save", placeholder: String = "Name", multiline: Boolean = false, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val fr = remember { FocusRequester() }
    // after the dialog's own animation, so the keyboard comes up into a dialog that's already in place
    LaunchedEffect(Unit) { delay(300); fr.requestFocus() }
    DialogCard(title, actions = {
        DialogAction("Cancel") { close() }
        DialogAction(save, main = true) { if (text.isNotBlank()) { close(); onSave(text.trim()) } }
    }) { ClearableField(text, { text = it }, fr, placeholder = placeholder, multiline = multiline, selectAll = !multiline) }
}

/** A kind of edit as a square tile with a little drawing of it (a filmstrip, a waveform, a landscape), its name under it. */
@Composable
private fun KindTile(kind: Kind, modifier: Modifier, onClick: () -> Unit) {
    val ui = LocalUi.current
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(modifier.clip(RoundedCornerShape(16.dp)).touchable(source = press, onClick = onClick).padding(bottom = 6.dp)
        .semantics(mergeDescendants = true) { contentDescription = "New ${kind.label.lowercase()} edit" },
        horizontalAlignment = Alignment.CenterHorizontally) {
        val bg = ui.cs.primaryContainer; val fg = ui.cs.onPrimaryContainer
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(bg)) {
            val w = size.width; val h = size.height
            when (kind) {
                Kind.VIDEO -> {
                    // a filmstrip: frames between sprocket holes
                    drawRect(fg.copy(alpha = 0.18f), androidx.compose.ui.geometry.Offset(0f, h * 0.22f), androidx.compose.ui.geometry.Size(w, h * 0.56f))
                    for (i in 0..5) {
                        val x = w * (0.05f + i * 0.165f)
                        drawRoundRect(fg.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(x, h * 0.13f), androidx.compose.ui.geometry.Size(w * 0.08f, h * 0.05f), androidx.compose.ui.geometry.CornerRadius(4f))
                        drawRoundRect(fg.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(x, h * 0.82f), androidx.compose.ui.geometry.Size(w * 0.08f, h * 0.05f), androidx.compose.ui.geometry.CornerRadius(4f))
                    }
                    for (i in 0..2) drawRoundRect(fg.copy(alpha = 0.35f + i * 0.2f), androidx.compose.ui.geometry.Offset(w * (0.06f + i * 0.31f), h * 0.28f), androidx.compose.ui.geometry.Size(w * 0.26f, h * 0.44f), androidx.compose.ui.geometry.CornerRadius(8f))
                }
                Kind.AUDIO -> {
                    // a waveform
                    val bars = 13
                    for (i in 0 until bars) {
                        val a = (0.25f + 0.75f * kotlin.math.abs(kotlin.math.sin(i * 1.3f + 0.6f))) * h * 0.32f
                        val x = w * (0.12f + i * 0.0635f)
                        drawLine(fg, androidx.compose.ui.geometry.Offset(x, h / 2 - a), androidx.compose.ui.geometry.Offset(x, h / 2 + a), w * 0.035f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                }
                else -> {
                    // a landscape under a sun
                    drawCircle(fg.copy(alpha = 0.6f), w * 0.1f, androidx.compose.ui.geometry.Offset(w * 0.68f, h * 0.32f))
                    val hills = androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, h); lineTo(0f, h * 0.7f); lineTo(w * 0.3f, h * 0.42f); lineTo(w * 0.5f, h * 0.6f); lineTo(w * 0.68f, h * 0.48f); lineTo(w, h * 0.72f); lineTo(w, h); close()
                    }
                    drawPath(hills, fg.copy(alpha = 0.8f))
                }
            }
        }
        Txt(kind.label, 15f, ui.cs.onSurface, ui.semibold, Modifier.padding(top = 8.dp), maxLines = 1)
    }
}

/** One choice in a folder dialog: its icon and name, ticked when it's the one now. */
@Composable
private fun FolderChoice(icon: String, label: String, on: Boolean, danger: Boolean = false, radio: Boolean = false, onClick: () -> Unit) {
    val ui = LocalUi.current
    // ([radio]: one of a set, each said selected or not, as mi-brand's choice rows; the usability audit 2026-12-21)
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).touchable(onClick = onClick)
        .semantics(mergeDescendants = true) { if (radio) { role = androidx.compose.ui.semantics.Role.RadioButton; selected = on } else if (on) selected = true }
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Sym(icon, 22f, if (danger) ui.cs.error else if (on) ui.cs.primary else ui.cs.onSurfaceVariant)
        Txt(label, 15f, if (danger) ui.cs.error else ui.cs.onSurface, if (on) ui.bold else ui.semibold, Modifier.weight(1f).padding(start = 16.dp), maxLines = 1)
        if (on) Sym("check", 22f, ui.cs.primary)
    }
}
