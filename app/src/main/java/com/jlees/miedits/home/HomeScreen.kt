// The home page: your recent projects, newest edit first, as a grid of thumbnails (or a list), with the main bar at the
// bottom to search, start a new edit, and reach Recently Deleted and Settings. Tap a project to open it; hold it for its menu.
package com.jlees.miedits.home

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.zIndex
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.Sheet
import com.jlees.miedits.data.ProjectsLayout
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.clock
import com.jlees.miedits.projects.duration
import com.jlees.miedits.projects.visibleProjects
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

@Composable
fun HomeScreen(vm: EditsViewModel, statusDp: Float, navDp: Float, imeDp: () -> Float, pillHidden: Boolean, dragSheet: (Sheet, Float) -> Unit, releaseSheet: (Boolean) -> Unit) {
    val ui = LocalUi.current
    val shown = remember(vm.projects.projects, vm.query) { visibleProjects(vm.projects.projects, vm.query) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var menuFrom by remember { mutableStateOf<Rect?>(null) } // the held project's card or row (window px): its menu grows from it
    Box(Modifier.fillMaxSize().background(ui.homeBackground)) {
        Column(Modifier.fillMaxSize().padding(top = statusDp.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = COMFORTABLE_WIDTH.dp).fillMaxSize()) {
                Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 4.dp)) {
                    Txt("Projects", 30f, ui.cs.onSurface, ui.extrabold, maxLines = 1)
                    Txt(if (shown.size == 1) "1 project" else "${shown.size} projects", 13f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 18f)
                }
                val bottom = (navDp + 120).dp
                when {
                    shown.isEmpty() -> Box(Modifier.fillMaxSize()) {
                        if (vm.query.isNotBlank()) EmptyState("search", "No Matches") else EmptyState("movie", "No Edits Yet")
                    }
                    vm.settings.layout == ProjectsLayout.GRID -> LazyVerticalGrid(
                        GridCells.Fixed(2), Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = bottom),
                        verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(shown, key = { it.id }) { p ->
                            Box(Modifier.animateItem(placementSpec = Motion.spatial())) { ProjectCard(p, { r -> vm.open(p.id, r) }, { r -> menuFrom = r; menuFor = p.id }) }
                        }
                    }
                    else -> {
                        val rowH = rowHeight(vm.settings.uiPadding, vm.settings.fontScale) + 8f
                        LazyColumn(
                            Modifier.fillMaxSize(), contentPadding = PaddingValues(start = listSides(), end = listSides(), top = 4.dp, bottom = bottom),
                            verticalArrangement = Arrangement.spacedBy(listGap().dp),
                        ) {
                            items(shown, key = { it.id }) { p ->
                                SwipeActionRow(onDelete = { vm.trash(p.id) }, Modifier.animateItem(placementSpec = Motion.spatial())) {
                                    ListRowPan { ProjectRow(p, rowH, { r -> vm.open(p.id, r) }, { r -> menuFrom = r; menuFor = p.id }) }
                                }
                            }
                        }
                    }
                }
            }
        }
        HomePill(vm, navDp, imeDp, vm.query.isNotBlank() && shown.isEmpty(), pillHidden, dragSheet, releaseSheet)
        ProjectMenu(vm, menuFor, menuFrom, navDp) { menuFor = null }
    }
}

/** A project's cover picture (its first clip's first frame), read off the main thread; null for audio. */
@Composable
fun rememberCover(p: Project): Bitmap? {
    val ctx = LocalContext.current
    val first = p.clips.firstOrNull { it.hasVideo }
    val b by produceState<Bitmap?>(null, first?.uri, first?.inMs) { value = withContext(Dispatchers.IO) { MediaFiles.cover(ctx, p) } }
    return b
}

/** What a project is: "Video · 0:31". */
private fun kindAndLength(p: Project) = "${if (p.kind == Kind.VIDEO) "Video" else "Audio"} · ${clock(p.duration())}"

/** A project's whole details line, for its menu: "Video · 0:31 · Tuesday". */
private fun details(p: Project) = "${kindAndLength(p)} · ${shortDate(p.editedAt)}"

/**
 * A project's tap (open) and hold (its menu, with a haptic; a screen-reader action too), each handed where the project
 * is on screen (window px) so what opens grows out of it. [press]: the card's own, its ripple drawn over the cover.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.projectTouch(onOpen: (Rect?) -> Unit, onMenu: (Rect?) -> Unit, press: MutableInteractionSource? = null): Modifier {
    val haptics = LocalHaptics.current
    val at = remember { arrayOfNulls<Rect>(1) }
    return onGloballyPositioned { at[0] = it.boundsInWindow() }
        .semantics { customActions = listOf(CustomAccessibilityAction("Project menu") { onMenu(at[0]); true }) }
        .combinedClickable(press, if (press != null) null else androidx.compose.material3.ripple(), onLongClick = { haptics?.longPress(); onMenu(at[0]) }, onClick = { onOpen(at[0]) })
}

@Composable
private fun ProjectCard(p: Project, onOpen: (Rect?) -> Unit, onMenu: (Rect?) -> Unit) {
    val ui = LocalUi.current
    val press = remember { MutableInteractionSource() }
    val corner = ui.radius.coerceAtMost(20).dp
    Column(Modifier.pressScale(press).fillMaxWidth().projectTouch(onOpen, onMenu, press)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(corner)).background(ui.cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            val b = rememberCover(p)
            if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Sym(if (p.kind == Kind.VIDEO) "movie" else "graphic_eq", 40f, ui.cs.onSurfaceVariant)
            // the card's ripple, shown over the picture in its shape (only drawn: the card itself takes the tap and hold)
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(corner)).indication(press, androidx.compose.material3.ripple()))
        }
        Txt(p.name, 16f, ui.cs.onSurface, ui.bold, Modifier.padding(start = 4.dp, top = 8.dp), maxLines = 1)
        // the date in the accent, then what it is
        Row(Modifier.padding(start = 4.dp)) {
            Txt(shortDate(p.editedAt), 12f, ui.cs.primary, ui.semibold, maxLines = 1)
            Txt(" · ${kindAndLength(p)}", 12f, ui.cs.onSurfaceVariant.copy(alpha = 0.8f), ui.semibold, maxLines = 1)
        }
    }
}

@Composable
private fun ProjectRow(p: Project, rowH: Float, onOpen: (Rect?) -> Unit, onMenu: (Rect?) -> Unit) {
    val ui = LocalUi.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = rowH.dp).listRow().projectTouch(onOpen, onMenu)
            .padding(horizontal = 15.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIconTile {
            val b = rememberCover(p)
            if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Sym(if (p.kind == Kind.VIDEO) "movie" else "graphic_eq", 22f, ui.cs.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Txt(p.name, 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
            Row {
                Txt(shortDate(p.editedAt), 12f, ui.cs.primary, ui.semibold, Modifier.padding(end = 6.dp), maxLines = 1)
                Txt(kindAndLength(p), 12f, ui.cs.onSurfaceVariant, ui.regular, maxLines = 1)
            }
        }
    }
}

/**
 * A held project's choices (open, rename, delete): a menu panel growing out of its card ([from], window px),
 * below it, or above it when there's no room. A tap outside or Back closes it.
 */
@Composable
private fun BoxScope.ProjectMenu(vm: EditsViewModel, id: String?, from: Rect?, navDp: Float, close: () -> Unit) {
    val ui = LocalUi.current
    val density = LocalDensity.current
    var shown by remember { mutableStateOf<Project?>(null) }
    var anchor by remember { mutableStateOf<Rect?>(null) }
    vm.projects[id]?.let { shown = it; anchor = from }
    val p = shown ?: return
    val open = id != null
    BackHandler(open) { close() }
    if (open) Box(Modifier.fillMaxSize().zIndex(20f).blockTouches(close))
    val win = LocalWindowInfo.current.containerSize
    val a = anchor
    // below the card when about a menu's height fits there (above the Pill), else above it
    val below = a == null || a.bottom + with(density) { (MENU_HEIGHT + 120 + navDp).dp.toPx() } < win.height
    val origin = TransformOrigin(0.5f, if (below) 0f else 1f)
    val shape = RoundedCornerShape(ui.radius.coerceIn(12, 28).dp)
    AnimatedVisibility(
        open,
        Modifier.zIndex(21f).layout { m, c ->
            val gap = 8.dp.roundToPx(); val margin = 20.dp.roundToPx()
            val pl = m.measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = minOf(c.maxWidth - 2 * margin, 280.dp.roundToPx())))
            val x = ((a?.center?.x ?: (c.maxWidth / 2f)) - pl.width / 2f).toInt().coerceIn(margin, maxOf(margin, c.maxWidth - pl.width - margin))
            val y = when {
                a == null -> (c.maxHeight - pl.height) / 2
                below -> a.bottom.toInt() + gap
                else -> (a.top.toInt() - gap - pl.height).coerceAtLeast(margin)
            }
            layout(c.maxWidth, c.maxHeight) { pl.place(x, y) }
        },
        enter = fadeIn(tween(120)) + scaleIn(Motion.noBounce(), initialScale = 0.85f, transformOrigin = origin),
        exit = fadeOut(Motion.exit(100)) + scaleOut(Motion.exit(120), targetScale = 0.9f, transformOrigin = origin),
    ) {
        Column(Modifier.shadow(10.dp, shape).background(ui.cs.surfaceContainer, shape).blockTouches().padding(16.dp)) {
            // the item menu's header: the project's cover in a 44dp circle, its name over what it is
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(ui.cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                    val b = rememberCover(p)
                    if (b != null) Image(b.asImageBitmap(), null, Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                    else Sym(if (p.kind == Kind.VIDEO) "movie" else "graphic_eq", 22f, ui.cs.onSurfaceVariant)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Txt(p.name, 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
                    Txt(details(p), 13f, ui.cs.onSurfaceVariant, ui.regular, maxLines = 1)
                }
            }
            MenuRow("movie_edit", "Open") { close(); vm.open(p.id, a) }
            MenuRow("edit", "Rename") { close(); vm.ask = com.jlees.miedits.Ask.RenameProject(p.id) }
            // the destructive row last, under a divider
            androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp), color = ui.cs.outlineVariant)
            MenuRow("delete", "Delete Project", danger = true) { close(); vm.trash(p.id) }
        }
    }
}

/** About how tall the project menu is (dp), to choose whether it fits below its card. */
private const val MENU_HEIGHT = 260

/** An action row in a choice list: at least 48 tall, 12dp corners, a 22dp symbol, the label. */
@Composable
fun MenuRow(icon: String, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val ui = LocalUi.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).touchable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sym(icon, 22f, if (danger) ui.cs.error else ui.cs.onSurfaceVariant, Modifier.padding(end = 16.dp))
        Txt(label, 15f, if (danger) ui.cs.error else ui.cs.onSurface, ui.semibold, maxLines = 1)
    }
}

/** When something happened, briefly: the time today, the weekday this week, else the date. */
fun shortDate(ms: Long): String {
    val now = Calendar.getInstance(); val then = Calendar.getInstance().apply { timeInMillis = ms }
    return when {
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR) -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))
        System.currentTimeMillis() - ms in 0 until 6 * 86_400_000L -> java.text.SimpleDateFormat("EEEE", java.util.Locale.getDefault()).format(Date(ms))
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) -> java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(Date(ms))
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))
    }
}
