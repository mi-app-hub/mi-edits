// The home page's Gallery: the phone's photos and videos in a grid (Large, Medium or Small: Settings, or pinch it),
// newest first, filtered to photos or videos and by the home Pill's search. Tap one to see it full screen
// (GalleryViewer); hold one to delete it from the phone (Android asks first). Before mi. Edits may see them, one card
// says why and asks.
package com.jlees.miedits.gallery

import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.jlees.miedits.projects.clock
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.withContext

/**
 * Deleting photos and videos from the phone: Android 11+ asks itself (its own dialog), older Androids are asked here
 * first ([confirm]: a title and what happens, then the deletion). [onDeleted] gets those that went.
 */
/**
 * Deleting from the phone as the Gallery does, for its tiles and the viewer (vm.gallery.delete): Android asks (older
 * Androids, this app), then the viewer goes on to the next one, what was kept of them is forgotten, and it says so;
 * [onDone] then (the Gallery reads the phone again). Here with the Gallery (it was the home page's; the structure audit
 * 2026-12-21).
 */
@Composable
fun rememberGalleryDelete(vm: com.jlees.miedits.EditsViewModel, onDone: () -> Unit): (List<GalleryItem>) -> Unit {
    val done by rememberUpdatedState(onDone)
    val delete = rememberGalleryDeleter(
        confirm = { title, message, go -> vm.ask = com.jlees.miedits.Ask.Alert(title, message, "Delete", destructive = true) { go() } },
    ) { gone ->
        val uris = gone.map { it.uri.toString() }
        vm.gallery.afterDelete(uris); vm.forgetDeletedFromPhone(uris)
        Notices.show(Gallery.deletedNotice(gone.size), done = true); done()
    }
    SideEffect { vm.gallery.delete = delete }
    return delete
}

/** What a delete asked Android about (their links), kept through the app being made again behind its question. */
@Composable
internal fun rememberPendingDelete() = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(ArrayList<String>()) }

@Composable
fun rememberGalleryDeleter(confirm: (String, String, () -> Unit) -> Unit, onDeleted: (List<GalleryItem>) -> Unit): (List<GalleryItem>) -> Unit {
    val ctx = LocalContext.current
    // (kept through the app being killed behind Android's question: it came back with none, "0 deleted", the audit
    // 2026-12-21; their links are all a delete needs)
    var pendingUris by rememberPendingDelete()
    val done by rememberUpdatedState(onDeleted)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val items = pendingUris.map { GalleryItem(android.net.Uri.parse(it), "", false, 0, 0) }; pendingUris = ArrayList()
        if (r.resultCode != Activity.RESULT_OK || items.isEmpty()) return@rememberLauncherForActivityResult
        // Android 10: that was its permission to change another app's photo; delete it now
        if (Build.VERSION.SDK_INT < 30) runCatching { Gallery.deleteNow(ctx, items) }
        done(items)
    }
    return { items ->
        pendingUris = ArrayList(items.map { it.uri.toString() })
        val req = Gallery.deleteRequest(ctx, items)
        if (req != null) launcher.launch(IntentSenderRequest.Builder(req.intentSender).build())
        else confirm(if (items.size == 1) "Delete From Phone?" else "Delete ${items.size} From Phone?", "It's deleted from your phone, not only from mi. Edits. This can't be undone.") {
            try {
                val ask = Gallery.deleteNow(ctx, items)
                if (ask != null) launcher.launch(IntentSenderRequest.Builder(ask).build()) else { pendingUris = ArrayList(); done(items) }
            } catch (e: Exception) { pendingUris = ArrayList(); Notices.show("Couldn't delete that") }
        }
    }
}

/**
 * The Gallery under the home header. [onOpen]: one tapped (the list it's in and which); [onDelete]: one held.
 * [refresh]: bumped to read the phone's gallery again (after a deletion).
 */
@Composable
fun GalleryView(
    query: String, bottomPadding: Float, onOpen: (List<GalleryItem>, Int) -> Unit, onDelete: (GalleryItem) -> Unit, onCount: (Int?) -> Unit,
    /** Photos only (false), videos only (true), or both (null). */
    videos: Boolean?,
    /** Tiles across, and a pinch's change to it (out: bigger tiles, fewer across). */
    columns: Int, onColumns: (Int) -> Unit, refresh: Int,
    /**
     * Where each tile is, for the viewer to grow out of ([ViewerState.places]); [hiddenUri]: the one out of its tile
     * now, scrolled to while it's off the grid's screen so there's a tile to land in.
     */
    places: MutableMap<String, androidx.compose.ui.layout.LayoutCoordinates>, hiddenUri: () -> String?,
) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    var access by remember { mutableStateOf(Gallery.access(ctx)) }
    // what it found last time, at once (no spinner on switching back to it); looked at again below
    var items by remember { mutableStateOf(Gallery.last) }
    var again by remember { mutableIntStateOf(0) }
    var askedAt by remember { mutableLongStateOf(0L) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = Gallery.access(ctx); again++
        // turned down twice, Android stops asking and answers at once: Allow opens the app's settings instead of nothing
        if (access == Access.NONE && com.jlees.miedits.media.MediaFiles.answeredUnasked(askedAt)) com.jlees.miedits.media.MediaFiles.openAppSettings(ctx)
    }
    // back from Android's settings, or photos taken meanwhile: looked at again (only after the app was really away:
    // this also fires the moment the page is shown, which would load it twice)
    var away by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { away = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (away) { away = false; access = Gallery.access(ctx); again++ } }
    // (null while it loads, so access just given shows loading, not "No Photos or Videos")
    LaunchedEffect(access, again, refresh) { if (access == Access.NONE) items = null else { if (items.isNullOrEmpty()) items = null; items = Gallery.load(ctx) } }
    val shown = remember(items, query, videos) {
        items?.let { all -> all.filter { (videos == null || it.video == videos) && (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true)) } }
    }
    LaunchedEffect(shown, access) { onCount(if (access == Access.NONE) null else shown?.size) }

    if (access == Access.NONE) {
        Column(Modifier.fillMaxSize().padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(50.dp))
            Sym("image", 50f, ui.cs.onSurfaceVariant)
            Txt("Your Photos and Videos", 16f, ui.cs.onSurface, ui.semibold, Modifier.padding(top = 10.dp))
            Txt("Let mi. Edits see them to start a project from one here. They stay on your phone.", 13f, ui.cs.onSurfaceVariant, ui.regular,
                Modifier.padding(top = 6.dp, bottom = 20.dp), lineHeight = 18f, align = androidx.compose.ui.text.style.TextAlign.Center)
            Button({ askedAt = System.currentTimeMillis(); ask.launch(Gallery.permissions) }, Modifier.height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = ui.cs.primary, contentColor = ui.cs.onPrimary)) {
                Txt("Allow", 16f, ui.cs.onPrimary, ui.bold)
            }
        }
        return
    }
    // reading a large library takes a moment: say so, rather than a blank page
    val list = shown ?: run {
        Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.Center) {
            @OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class) androidx.compose.material3.LoadingIndicator(Modifier.size(40.dp))
        }
        return
    }
    // pinching the grid changes how many tiles go across; a one-finger drag still scrolls
    val setCols by rememberUpdatedState(onColumns); val colsNow by rememberUpdatedState(columns)
    // the viewer paged to one off screen: the grid follows (as Google Photos'), so the picture flies back into its tile
    // and not over another one (or the middle of the screen, the audit 2026-12-21)
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val listNow by rememberUpdatedState(list); val headers by rememberUpdatedState(if (access == Access.SOME) 1 else 0)
    LaunchedEffect(grid) {
        snapshotFlow { hiddenUri() }.collect { uri ->
            val i = listNow.indexOfFirst { it.uri.toString() == uri }
            if (i >= 0 && grid.layoutInfo.visibleItemsInfo.none { it.key == uri }) grid.scrollToItem(i + headers)
        }
    }
    LazyVerticalGrid(
        GridCells.Fixed(columns), Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                var scale = 1f
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = e.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        scale *= e.calculateZoom()
                        e.changes.forEach { it.consume() }
                        if (scale > 1.3f && colsNow > 3) { setCols(colsNow - 1); scale = 1f }
                        else if (scale < 0.77f && colsNow < 5) { setCols(colsNow + 1); scale = 1f }
                    }
                }
            }
        },
        state = grid,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = bottomPadding.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (access == Access.SOME) item(span = { GridItemSpan(maxLineSpan) }) {
            // Android 14+: only the photos picked were shared
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(16.dp)).background(ui.cs.surfaceContainerHighest).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Txt("Showing the photos you chose", 13f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.weight(1f))
                com.jlees.miedits.ui.common.SoftButton(onClick = { ask.launch(Gallery.permissions) }) { Txt("Choose More", 14f, ui.cs.primary, ui.bold) }
            }
        }
        if (list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().height(200.dp)) { galleryEmpty(query, videos).let { EmptyState(it.icon, it.title, hint = it.hint) } }
        }
        itemsIndexed(list, key = { _, it -> it.uri.toString() }) { i, item ->
            val key = item.uri.toString()
            Box(Modifier.animateItem().placedIn(places, key) { hiddenUri() == key }) { Tile(item, { onOpen(list, i) }, { onDelete(item) }) } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(item: GalleryItem, onOpen: () -> Unit, onDelete: () -> Unit) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val haptics = LocalHaptics.current
    // from memory at once when it's there, else made off the main thread (four at a time: Gallery.loader), fading in
    val thumb by produceState(Gallery.cached(item), item.uri) { if (value == null) value = withContext(Gallery.loader) { Gallery.thumbnail(ctx, item) } }
    val already = remember(item.uri) { thumb != null }
    val fade by androidx.compose.animation.core.animateFloatAsState(if (thumb != null) 1f else 0f, if (already) androidx.compose.animation.core.snap() else Motion.enter(180), label = "thumb")
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).background(ui.cs.surfaceContainerHighest)
            .combinedClickable(interactionSource = press, indication = androidx.compose.material3.ripple(), onClick = onOpen, onLongClickLabel = "Delete from phone", onLongClick = { haptics?.longPress(); onDelete() })
            // (what and when, not a file name: "Photo PXL_20261221_093012345.jpg" said nothing; the usability audit 2026-12-21)
            .semantics { contentDescription = tileSpoken(item) },
    ) {
        thumb?.let { b -> val img = remember(b) { b.asImageBitmap() }; Image(img, null, Modifier.fillMaxSize().graphicsLayer { alpha = fade }, contentScale = ContentScale.Crop) }
        if (item.video) Row(
            Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Sym("play_arrow", 12f, Color.White)
            // (a length the phone doesn't know: the icon alone, not "0:00")
            if (item.durationMs > 0) Txt(clock(item.durationMs), 11f, Color.White, ui.semibold, scaled = false)
        }
    }
}

/** What a screen reader says for a tile: its kind, when it was taken, and a video's length ("Video, Today, 0:31"). Pure. */
internal fun tileSpoken(item: GalleryItem): String = listOfNotNull(if (item.video) "Video" else "Photo", com.jlees.miedits.projects.shortDate(item.takenAt),
    item.durationMs.takeIf { item.video && it > 0 }?.let { com.jlees.miedits.projects.clock(it) }).joinToString(", ")
