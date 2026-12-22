// A project's menu, held from its card on the home page, or the editor Pill's Settings: every mi. item menu's layout,
// the project at the top (its cover, name and what it is), its shape (a video, in the editor) or loudness (audio), then Open
// (from the home page) or Export (in the editor), Rename, and Delete Project last under a divider. It slides up from the bottom of the screen.
package com.jlees.miedits.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.editor.EditorPanel
import com.jlees.miedits.editor.Tool
import com.jlees.miedits.home.kindAndLength
import com.jlees.miedits.home.rememberCover
import com.jlees.miedits.projects.shortDate
import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.BackdropKind
import com.jlees.miedits.editor.saveFrame
import com.jlees.miedits.editor.frameDestination
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.photoEdited
import com.jlees.miedits.photo.revertPhoto
import com.jlees.miedits.ui.common.*

/**
 * The open project menu ([EditsViewModel.menuFor]): a panel sliding up from the bottom over everything but dialogs, as
 * the editor's panels do (mi. Notes'), with the screen dimmed behind it. A tap outside, Back, ✕ or dragging its handle
 * down closes it. It keeps showing its project while it slides away.
 */
@Composable
fun BoxScope.ProjectMenu(vm: EditsViewModel) {
    val ui = LocalUi.current
    // Save Frame on Android 8 and 9, where the gallery can't be written without a permission (elsewhere it goes to the
    // gallery, or the picked folder): the system's Save dialog, registered up here so it outlives the menu closing
    val pickFrame = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        if (uri != null) vm.saveFrame(com.jlees.miedits.export.Destination.File(uri))
    }
    var shown by remember { mutableStateOf<Project?>(null) }
    vm.projects[vm.menuFor]?.let { shown = it }
    val p = shown ?: return
    val close = { vm.menuFor = null }
    EditorPanel(
        vm.menuFor != null, onClose = close,
        scrim = true, z = 60f,
    ) {
        // a row acts once: it's still on screen (and tappable) while the menu slides away, and a second tap deleted twice
        ProjectMenuContent(vm, p, act = { f -> if (vm.menuFor != null) { close(); f() } }, saveFrame = {
            if (vm.frameDestination() == null) pickFrame.launch("${com.jlees.miedits.export.safeName(p.name)} ${com.jlees.miedits.projects.clock(vm.editor?.playhead ?: 0).replace(':', '.')}.jpg")
            else vm.saveFrame()
        })
    }
}

/**
 * What a project's menu holds (the home page's held card, and the editor's Settings panel in its Pill): [act] runs a row's
 * action as it closes the menu; [saveFrame] Save Frame, through a picker registered where it outlives the menu.
 */
@Composable
fun ColumnScope.ProjectMenuContent(vm: EditsViewModel, p: Project, act: (() -> Unit) -> Unit, saveFrame: () -> Unit, compact: Boolean = false) {
    val ui = LocalUi.current
    fun once(f: () -> Unit) = act(f)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val inEditor = vm.editor?.project?.id == p.id
    run {
        // the header: the project's cover in a 44dp circle, its name over what it is (not in the editor's panel: its name
        // is in the top bar, and the panel stays short)
        if (!compact) Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(ui.cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                val b = rememberCover(p)
                if (b != null) Image(b.asImageBitmap(), null, Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                else Sym(p.kind.icon, 22f, ui.cs.onSurfaceVariant)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Txt(p.name, 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
                Txt("${kindAndLength(p)} · ${shortDate(p.editedAt)}", 13f, ui.cs.onSurfaceVariant, ui.regular, maxLines = 1)
            }
        }
        // what the project is like: a video's shape, as tiles (only in the editor, where the preview shows it; held on the
        // home page there's nothing to see it change), or an audio project's loudness, as chips
        if (p.kind == Kind.VIDEO && inEditor) {
            MenuHeading("Shape")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Aspect.entries.forEach { s -> ShapeTile(s, on = p.aspect == s, Modifier.weight(1f)) { vm.changeProject(p.id) { copy(aspect = s) } } }
            }
            // around a clip of another shape: black, the clip itself blurred, or a colour
            MenuHeading("Background")
            com.jlees.miedits.effects.Chips(BackdropKind.entries.map { it.label }, p.backdrop.kind.ordinal) { i -> vm.changeProject(p.id) { copy(backdrop = backdrop.copy(kind = BackdropKind.entries[i])) } }
            if (p.backdrop.kind == BackdropKind.COLOR) com.jlees.miedits.effects.Swatches(BACKDROP_COLORS, p.backdrop.color, Modifier.padding(top = 10.dp), label = "Background color") { c ->
                vm.changeProject(p.id) { copy(backdrop = backdrop.copy(color = c)) }
            }
        } else if (p.kind == Kind.AUDIO) {
            // (a row of chips, as a video's Background: the two editors' Settings alike, the user, 2026-12-20)
            MenuHeading("Loudness")
            com.jlees.miedits.effects.Chips(LOUDNESS, if (p.normalize) 1 else 0) { i -> vm.changeProject(p.id) { copy(normalize = i == 1) } }
        }
        // what can be done with it: rows here; in the editor's panel, tiles side by side (panels stay short)
        val rows = buildList {
            if (!inEditor) add(com.jlees.miedits.editor.PanelAction("movie_edit", "Open") { once { vm.open(p.id, vm.menuFrom) } })
            // Export lives here, in the open project's menu (the Pill keeps the tools used while editing)
            if (inEditor) add(com.jlees.miedits.editor.PanelAction("ios_share", "Export") { once {
                // (what's missing, said: the top bar's Export does the same)
                vm.editor?.let { com.jlees.miedits.editor.openExport(it) }
            } })
            if (inEditor && p.kind == Kind.VIDEO && p.clips.isNotEmpty()) add(com.jlees.miedits.editor.PanelAction("photo_camera", "Save Frame") { once(saveFrame) })
            // (a photo's Enhance is in its AI panel, with the other tools that run a model, the user, 2026-12-20)
            // the photo as it came in, whatever's been done (one undo): the editor's history goes when it closes, the original
            // never does (the user, 2026-12-20)
            if (inEditor && p.kind == Kind.PHOTO) add(com.jlees.miedits.editor.PanelAction("history", "Revert to Original",
                enabled = p.clips.firstOrNull()?.photoEdited == true) { once { vm.revertPhoto(ctx, p.id) } })
            add(com.jlees.miedits.editor.PanelAction("edit", "Rename") { once { vm.ask = Ask.RenameProject(p.id) } })
            // its folder (the home page's, as mi. Notes' notes have)
            add(com.jlees.miedits.editor.PanelAction("folder", if (compact) "Folder" else "Move to Folder") { once { vm.ask = Ask.MoveToFolder(p.id) } })
            add(com.jlees.miedits.editor.PanelAction("content_copy", "Duplicate") { once { vm.duplicate(p.id) } })
            // a project that isn't behaving: its files read again and it made to agree with them (projects/Repair.kt)
            add(com.jlees.miedits.editor.PanelAction("auto_fix_high", "Repair") { once { vm.repair(p.id) } })
            add(com.jlees.miedits.editor.PanelAction("delete", if (compact) "Delete" else "Delete Project", danger = true) { once { vm.trash(p.id) } })
        }
        if (compact) com.jlees.miedits.editor.ActionStrip(rows, Modifier.padding(top = 12.dp))
        else {
            Spacer(Modifier.height(8.dp))
            rows.forEach { r ->
                // the destructive row last, under a divider
                if (r.danger) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = ui.cs.outlineVariant)
                MenuRow(r.icon, r.label, danger = r.danger, onClick = r.onClick)
            }
        }
    }
}

/** An audio project's loudness on export: as it is, or evened out (`Project.normalize`). */
internal val LOUDNESS = listOf("As Recorded", "Even Out")

/** A video's background colours: white, black, greys, then soft and bright ones. */
private val BACKDROP_COLORS = listOf(0xFFFFFFFF, 0xFF000000, 0xFF3A3A3C, 0xFFD1D1D6, 0xFFFFD60A, 0xFFFF453A, 0xFFFF2D92, 0xFF0A84FF, 0xFF30D158, 0xFFBF5AF2, 0xFFFFE5D0, 0xFFD6ECFF)

/** A section's heading inside the menu: 13sp bold in the accent. */
@Composable
private fun MenuHeading(text: String) {
    val ui = LocalUi.current
    Txt(text, 13f, ui.cs.primary, ui.bold, Modifier.padding(start = 6.dp, top = 14.dp, bottom = 8.dp).asHeading())
}

/** A tile's look: the accent's container and rounder (18 → 28dp) when on, else the card colour. */
@Composable
private fun Modifier.tileLook(on: Boolean): Modifier {
    val ui = LocalUi.current
    val bg by animateColorAsState(if (on) ui.cs.primaryContainer else ui.cs.surfaceContainerHighest, label = "tile")
    val corner by animateDpAsState(if (on) 28.dp else 18.dp, Motion.spatial(), label = "corner")
    return clip(RoundedCornerShape(corner)).background(bg)
}

/** One shape as a tile: its outline and name; the project's own shape is on (the accent's container, rounder). */
@Composable
private fun ShapeTile(a: Aspect, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ui = LocalUi.current
    val fg = if (on) ui.cs.onPrimaryContainer else ui.cs.onSurfaceVariant
    Column(
        modifier.height(64.dp).tileLook(on).touchable(onClick = onClick)
            .semantics { role = Role.RadioButton; selected = on; contentDescription = "Shape: ${a.label}, ${aspectUse(a)}" },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) { AspectMark(a, fg) }
        // (one word for it, seen and heard: the tile said "Own" while TalkBack said "Original"; the usability audit 2026-12-21)
        Txt(a.label, 11f, fg, ui.semibold, Modifier.padding(top = 4.dp), maxLines = 1, shrinkTo = 8f)
    }
}

/** What each shape is for, read out on its tile. */
private fun aspectUse(a: Aspect) = when (a) {
    Aspect.PORTRAIT -> "Reels, TikTok and Shorts"
    Aspect.SQUARE -> "Square posts"
    Aspect.FOUR_FIVE -> "Instagram feed"
    Aspect.LANDSCAPE -> "YouTube and TV"
    Aspect.ORIGINAL -> "The shape of your first clip"
}

/** A shape drawn as an outlined rectangle of its ratio (Original: a fainter 3:4 one). */
@Composable
private fun AspectMark(a: Aspect, color: Color) {
    val (w, h) = if (a == Aspect.ORIGINAL) 3 to 4 else a.w to a.h
    val s = 24f / maxOf(w, h)
    Box(
        Modifier.size((w * s).dp, (h * s).dp).border(2.dp, color.copy(alpha = if (a == Aspect.ORIGINAL) 0.6f else 1f), RoundedCornerShape(4.dp)),
    )
}
