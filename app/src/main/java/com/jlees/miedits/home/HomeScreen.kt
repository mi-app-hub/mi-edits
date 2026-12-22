// The home page: your recent projects, newest edit first, as a grid of thumbnails (or a list), with the main bar at the
// bottom to search, start a new edit, and reach Recently Deleted and Settings. Tap a project to open it; hold it for its menu.
package com.jlees.miedits.home

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.Sheet
import com.jlees.miedits.data.ProjectsLayout
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.clock
import com.jlees.miedits.projects.folderCounts
import com.jlees.miedits.projects.shortDate
import com.jlees.miedits.projects.duration
import com.jlees.miedits.projects.visibleProjects
import com.jlees.miedits.projects.homeEmpty
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

@Composable
fun HomeScreen(vm: EditsViewModel, statusDp: Float, navDp: Float, imeDp: () -> Float, dragSheet: (Sheet, Float) -> Unit, releaseSheet: (Boolean) -> Unit) {
    val ui = LocalUi.current
    // (a folder deleted or gone with a restore: All Projects again)
    val shown = remember(vm.projects.projects, vm.query, vm.homeKind, vm.homeFolder) { visibleProjects(vm.projects.projects, vm.query, vm.homeKind, vm.homeFolder) }
    // deleting from the phone (Android asks first; older Androids are asked here): the Gallery reads the phone again after
    var galleryRefresh by remember { mutableIntStateOf(0) }
    // how many of the phone's photos and videos the Gallery shows (null until it knows, or without access)
    var galleryCount by remember { mutableStateOf<Int?>(null) }
    // (forgotten while the Gallery is away: coming back, an old count would read "0" until the new one arrives)
    LaunchedEffect(vm.homeGallery) { if (!vm.homeGallery) galleryCount = null }
    // (the viewer, in App's layer, deletes through it too)
    val deleteFromPhone = com.jlees.miedits.gallery.rememberGalleryDelete(vm) { galleryRefresh++ }
    Box(Modifier.fillMaxSize().background(ui.homeBackground)) {
        Column(Modifier.fillMaxSize().padding(top = statusDp.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = COMFORTABLE_WIDTH.dp).fillMaxSize()) {
                // the page's title and how many there are (as every mi. home), then the switch between the two pages (the
                // mi. page chips: one connected choice), then the page's own filters
                androidx.compose.animation.AnimatedContent(vm.homeGallery, Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 4.dp), label = "home title",
                    transitionSpec = { androidx.compose.animation.fadeIn(Motion.enter(220)) togetherWith androidx.compose.animation.fadeOut(Motion.exit(120)) }) { g ->
                    Column(Modifier.fillMaxWidth()) {
                        // (the folder showing, by name, as mi. Notes' title is)
                        Txt(if (g) "Gallery" else vm.projects.folder(vm.homeFolder)?.name ?: "Projects", 30f, ui.cs.onSurface, ui.extrabold, Modifier.asHeading(), maxLines = 1)
                        Txt(
                            if (g) galleryCount?.let { n ->
                                val (one, many) = when (vm.gallery.videos) { true -> "video" to "videos"; false -> "photo" to "photos"; null -> "photo or video" to "photos and videos" }
                                if (n == 1) "1 $one" else "$n $many"
                            } ?: "Your photos and videos"
                            else (if (shown.size == 1) "1 " else "${shown.size} ") + (vm.homeKind?.label?.lowercase()?.plus(" ") ?: "") + (if (shown.size == 1) "project" else "projects"),
                            13f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 18f,
                        )
                    }
                }
                Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp)) {
                    ConnectedChoice(listOf("projects" to "Projects", "gallery" to "Gallery"), if (vm.homeGallery) "gallery" else "projects") { vm.homeGallery = it == "gallery" }
                    Spacer(Modifier.height(10.dp))
                    androidx.compose.animation.AnimatedContent(vm.homeGallery, label = "home filters",
                        transitionSpec = { androidx.compose.animation.fadeIn(Motion.enter(220)) togetherWith androidx.compose.animation.fadeOut(Motion.exit(120)) }) { g ->
                        if (g) {
                            val opts = listOf<Boolean?>(null, false, true)
                            com.jlees.miedits.effects.Chips(listOf("All", "Photos", "Videos"), opts.indexOf(vm.gallery.videos)) { vm.gallery.videos = opts[it] }
                        } else FolderChips(vm)
                    }
                    Spacer(Modifier.height(10.dp))
                }
                val bottomPad = navDp + 120f; val bottom = bottomPad.dp
                if (vm.homeGallery) com.jlees.miedits.gallery.GalleryView(
                    vm.query, bottomPad, { list, i -> vm.gallery.viewing = list to i }, { item -> deleteFromPhone(listOf(item)) }, { galleryCount = it },
                    places = vm.gallery.places, hiddenUri = { vm.gallery.viewingUri.takeIf { vm.gallery.open() > 0.001f } },
                    videos = vm.gallery.videos, columns = vm.settings.galleryGrid.columns,
                    onColumns = { n -> com.jlees.miedits.data.GalleryGrid.entries.firstOrNull { it.columns == n }?.let { g -> vm.updateSettings { copy(galleryGrid = g) } } },
                    refresh = galleryRefresh,
                )
                else when {
                    shown.isEmpty() -> Box(Modifier.fillMaxSize()) {
                        homeEmpty(vm.query, vm.homeKind, inFolder = vm.homeFolder != null).let { EmptyState(it.icon, it.title, hint = it.hint) }
                    }
                    vm.settings.layout == ProjectsLayout.GRID -> LazyVerticalGrid(
                        GridCells.Fixed(2), Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = bottom),
                        verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(shown, key = { it.id }) { p ->
                            Box(Modifier.animateItem(placementSpec = Motion.spatial()).placedIn(vm.cardPlaces, p.id) { vm.shownProject == p.id && vm.editorOpen() > 0.001f }) { ProjectCard(p, { r -> vm.open(p.id, r) }, { r -> vm.openMenu(p.id, r) }) }
                        }
                    }
                    else -> {
                        val rowH = rowHeight(vm.settings.uiPadding, vm.settings.fontScale) + 8f
                        LazyColumn(
                            Modifier.fillMaxSize(), contentPadding = PaddingValues(start = listSides(), end = listSides(), top = 4.dp, bottom = bottom),
                            verticalArrangement = Arrangement.spacedBy(listGap().dp),
                        ) {
                            items(shown, key = { it.id }) { p ->
                                SwipeActionRow(onDelete = { vm.trash(p.id) }, Modifier.animateItem(placementSpec = Motion.spatial()).placedIn(vm.cardPlaces, p.id) { vm.shownProject == p.id && vm.editorOpen() > 0.001f }) {
                                    ListRowPan { ProjectRow(p, rowH, { r -> vm.open(p.id, r) }, { r -> vm.openMenu(p.id, r) }) }
                                }
                            }
                        }
                    }
                }
            }
        }
        // "no match" from the page being searched: the Gallery's photos, or the projects
        val noMatch = vm.query.isNotBlank() && if (vm.homeGallery) galleryCount == 0 else shown.isEmpty()
        HomePill(vm, navDp, imeDp, noMatch, dragSheet, releaseSheet)
        // (a photo or video from the Gallery opens full screen over everything, grown out of its tile: App's viewer layer)
    }
}

/** Whether project [id]'s cover waits to be drawn: its editor fully over the page (App). */
val LocalCoverHold = androidx.compose.runtime.staticCompositionLocalOf<(String) -> Boolean> { { false } }

/** A project's cover picture (its first clip's first frame), read off the main thread; null for audio. */
@Composable
fun rememberCover(p: Project): Bitmap? {
    val ctx = LocalContext.current
    val hold = LocalCoverHold.current
    // from memory at once when it's there; else from the disk cache (or drawn) off the main thread; again whenever what it's
    // drawn from changes (an Erase or Enhance too)
    // (again once its first video's preview copy is made: a file this phone couldn't decode is drawn from that)
    val b by produceState(MediaFiles.coverNow(p), MediaFiles.coverKey(p), p.clips.firstOrNull { it.hasVideo }?.uri?.let { com.jlees.miedits.media.Proxies.ready[it] }) {
        // (not while its editor covers the page: drawn again unseen at every edit, a new file each time, the speed audit
        // 2026-12-21; drawn as the editor starts closing, so it's there as it lands)
        androidx.compose.runtime.snapshotFlow { hold(p.id) }.first { !it }
        value = withContext(Dispatchers.IO) { MediaFiles.cover(ctx, p) }
    }
    return b
}

/** What a project is: "Video · 0:31". */
internal fun kindAndLength(p: Project) = if (p.kind == Kind.PHOTO) "Photo" else "${p.kind.label} · ${clock(p.duration())}"


/**
 * A project's tap (open) and hold (its menu, with a haptic; a screen-reader action too), each handed where the project
 * is on screen (window px) so what opens grows out of it. [press]: the card's own, its ripple drawn over the cover.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.projectTouch(onOpen: (Rect?) -> Unit, onMenu: (Rect?) -> Unit, press: MutableInteractionSource? = null): Modifier {
    val haptics = LocalHaptics.current
    // (its place, worked out when it's tapped: measured at every frame of a scroll before, the speed audit 2026-12-21)
    val at = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    fun where() = at[0].windowBounds()
    return onGloballyPositioned { at[0] = it }
        .semantics { customActions = listOf(CustomAccessibilityAction("Project menu") { onMenu(where()); true }) }
        .combinedClickable(press, if (press != null) null else androidx.compose.material3.ripple(), onLongClick = { haptics?.longPress(); onMenu(where()) }, onClick = { onOpen(where()) })
}


@Composable
internal fun ProjectCard(p: Project, onOpen: (Rect?) -> Unit, onMenu: (Rect?) -> Unit) {
    val ui = LocalUi.current
    val press = remember { MutableInteractionSource() }
    val corner = ui.radius.coerceAtMost(20).dp
    Column(Modifier.fillMaxWidth().projectTouch(onOpen, onMenu, press)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(corner)).background(ui.cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            val b = rememberCover(p)
            if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Sym(p.kind.icon, 40f, ui.cs.onSurfaceVariant)
            // exporting: dimmed, with how far it's got along its bottom
            Exporting(p, Modifier.matchParentSize())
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
internal fun ProjectRow(p: Project, rowH: Float, onOpen: (Rect?) -> Unit, onMenu: (Rect?) -> Unit) {
    val ui = LocalUi.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = rowH.dp).listRow().projectTouch(onOpen, onMenu).then(LocalRowActions.current)
            .padding(horizontal = 15.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIconTile {
            val b = rememberCover(p)
            if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Sym(p.kind.icon, 22f, ui.cs.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Txt(p.name, 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
            val job = com.jlees.miedits.export.Exports.current?.takeIf { it.projectId == p.id }
            if (job != null) Txt(job.preparing ?: "Exporting ${Math.round(job.progress * 100)}%", 12f, ui.cs.primary, ui.semibold, maxLines = 1)
            else Row {
                Txt(shortDate(p.editedAt), 12f, ui.cs.primary, ui.semibold, Modifier.padding(end = 6.dp), maxLines = 1)
                Txt(kindAndLength(p), 12f, ui.cs.onSurfaceVariant, ui.regular, maxLines = 1)
            }
        }
    }
}

/** [p] exporting: its cover dimmed, "Exporting 40%" and a bar filling along the bottom. Nothing otherwise. */
@Composable
private fun Exporting(p: Project, modifier: Modifier) {
    val job = com.jlees.miedits.export.Exports.current?.takeIf { it.projectId == p.id } ?: return
    val ui = LocalUi.current
    Box(modifier.background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        Txt(job.preparing ?: "Exporting ${Math.round(job.progress * 100)}%", 14f, androidx.compose.ui.graphics.Color.White, ui.bold)
        androidx.compose.material3.LinearProgressIndicator(progress = { job.progress }, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
            color = ui.cs.primary, trackColor = androidx.compose.ui.graphics.Color.Transparent, gapSize = 0.dp, drawStopIndicator = {})
    }
}


/**
 * The projects page's folders, as mi. Notes' (the user, 2026-12-21): All Projects, then each folder (held: Rename or
 * Delete Folder), then + for a new one. Video, Audio or Photo alone is the ⋮ menu's Show.
 */
@Composable
private fun FolderChips(vm: EditsViewModel) {
    val ui = LocalUi.current
    val haptics = LocalHaptics.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        // (how many each holds after its name, as mi-brand's chips say it; the usability audit 2026-12-21)
        val counts = remember(vm.projects.projects) { folderCounts(vm.projects.projects) }
        FolderChip("All Projects", vm.homeFolder == null, counts[null] ?: 0, onClick = { vm.homeFolder = null })
        vm.projects.folders.forEach { f ->
            FolderChip(f.name, vm.homeFolder == f.id, counts[f.id] ?: 0, onClick = { vm.homeFolder = f.id }, onLongClick = { haptics?.longPress(); vm.ask = com.jlees.miedits.Ask.FolderMenu(f.id) })
        }
        // (the chips' own grey: a step lighter, it sat beside them as something else)
        Box(Modifier.minimumInteractiveComponentSize().size(40.dp).clip(CircleShape).background(ui.cs.surfaceContainerHighest)
            .touchable { vm.askNewFolder() },
            contentAlignment = Alignment.Center) {
            Sym("create_new_folder", 20f, ui.cs.onSurfaceVariant, label = "New Folder")
        }
    }
}

/** A folder's chip (the effects' Chip, with a hold for its menu): a tab to a screen reader, saying which is showing. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FolderChip(label: String, on: Boolean, count: Int, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val ui = LocalUi.current
    val bg by androidx.compose.animation.animateColorAsState(if (on) ui.cs.primaryContainer else ui.cs.surfaceContainerHighest, label = "chip")
    Box(Modifier.minimumInteractiveComponentSize().height(40.dp).clip(CircleShape).background(bg)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClick?.let { "Rename or delete" })
        .semantics { role = androidx.compose.ui.semantics.Role.Tab; selected = on }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        val fg = if (on) ui.cs.onPrimaryContainer else ui.cs.onSurfaceVariant
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(label, 14f, fg, ui.semibold, maxLines = 1)
            Txt("$count", 12f, fg.copy(alpha = 0.7f), ui.semibold, Modifier.padding(start = 6.dp), maxLines = 1)
        }
    }
}
