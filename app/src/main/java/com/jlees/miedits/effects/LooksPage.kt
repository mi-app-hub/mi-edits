// The Looks page, shared by the photo editor and a video clip's Adjust: a tile for each ready-made look, showing the
// picture being edited ([source]) in it, then how much of the chosen one shows, and ways to add your own: the current
// adjustments saved as a look, or a .cube file imported. Holding one of yours offers to delete it.
package com.jlees.miedits.effects

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One tile: its id (null: no look) and name. */
private class Tile(val id: String?, val name: String, val mine: SavedLook? = null)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LooksPage(vm: EditsViewModel, look: Look, source: Bitmap?, onChange: (Look) -> Unit, onDone: () -> Unit) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val tiles = listOf(Tile(null, "None")) + Looks.saved.map { Tile(it.id, it.name, it) } + BUILT_IN_LOOKS.map { Tile(it.id, it.name) }
    // each tile's picture: the source shrunk once, then through each look's colour table, off the main thread and one at
    // a time (each shows as soon as it's drawn), kept for next time (LookThumbs)
    val thumbs = remember { mutableStateMapOf<String?, ImageBitmap>() }
    LaunchedEffect(source, Looks.saved) {
        val src = source ?: return@LaunchedEffect
        thumbs.clear()
        tiles.forEach { t -> withContext(Dispatchers.Default) { LookThumbs.of(src, t.id) }.let { thumbs[t.id] = it } }
    }
    val scope = rememberCoroutineScope()
    // (read when the import finishes, which may be after another tap: today's look, not the one when it began)
    val lookNow by rememberUpdatedState(look); val changeNow by rememberUpdatedState(onChange); val doneNow by rememberUpdatedState(onDone)
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // read and checked off the main thread (a big table is a lot to read)
        scope.launch {
            val (name, id) = withContext(Dispatchers.IO) { com.jlees.miedits.media.MediaFiles.nameOf(ctx, uri).let { it to Looks.importCube(ctx, uri, it) } }
            if (id == null) Notices.show("That isn't a .cube color file") else { changeNow(lookNow.copy(preset = id, presetAmount = 1f)); doneNow(); Notices.show("Added $name", done = true) }
        }
    }
    // (held, or the Delete tile that shows while one of yours is chosen: holding was the only way, the usability audit 2026-12-21)
    fun askDelete(m: SavedLook) {
        vm.ask = Ask.Alert("Delete Look?", "\"${m.name}\" will be removed from your looks. Photos and clips wearing it go back to no look. This can't be undone.", "Delete", destructive = true) {
            Looks.delete(ctx, m.id); if (look.preset == m.id) { onChange(look.copy(preset = null)); onDone() }
        }
    }
    @Composable
    fun LookTile(t: Tile) {
        val on = look.preset == t.id
        Column(
            Modifier.width(76.dp).clip(RoundedCornerShape(16.dp))
                .combinedClickable(
                    onClick = { onChange(look.copy(preset = t.id, presetAmount = if (on) look.presetAmount else 1f)); onDone() },
                    onLongClickLabel = t.mine?.let { "Delete look" },
                    onLongClick = t.mine?.let { m -> { askDelete(m) } },
                )
                .semantics { contentDescription = t.name + if (on) ", chosen" else "" }
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(68.dp).clip(RoundedCornerShape(14.dp)).background(ui.cs.surfaceContainerHighest)
                .border(if (on) 3.dp else 0.dp, if (on) ui.cs.primary else ui.cs.surfaceContainerHighest, RoundedCornerShape(14.dp))) {
                thumbs[t.id]?.let { Image(it, null, Modifier.fillMaxSize().padding(if (on) 3.dp else 0.dp).clip(RoundedCornerShape(11.dp)), contentScale = ContentScale.Crop) }
                if (t.id == null) Box(Modifier.fillMaxSize().padding(if (on) 3.dp else 0.dp).clip(RoundedCornerShape(11.dp)).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                    Sym("block", 26f, Color.White)
                }
                if (t.mine?.cube != null) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(6.dp)).background(ui.cs.inverseSurface.copy(alpha = 0.7f)).padding(horizontal = 4.dp)) {
                    Txt("LUT", 9f, ui.cs.inverseOnSurface, ui.bold, scaled = false)
                }
            }
            Txt(t.name, 12f, if (on) ui.cs.primary else ui.cs.onSurfaceVariant, if (on) ui.bold else ui.semibold, Modifier.padding(top = 4.dp), maxLines = 2, align = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 14f)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
            items(tiles, key = { it.id ?: "none" }) { t ->
                // no look, set apart from the looks
                if (t.id == null) Row(Modifier.height(IntrinsicSize.Min)) { LookTile(t); NoneDivider(Modifier.fillMaxHeight().padding(start = 10.dp, top = 8.dp, bottom = 24.dp)) }
                else LookTile(t)
            }
            // after the looks: save this one as your own, or bring in a .cube file
            item(key = "save") {
                ActionTile("add", "Save", "Save as Look", enabled = !look.copy(presetAmount = 1f).isNone) {
                    vm.ask = Ask.Name("Save as Look", "My Look ${Looks.saved.count { it.look != null } + 1}") { name ->
                        val id = Looks.save(ctx, name, look); onChange(Look(preset = id)); onDone(); Notices.show("Saved $name", done = true)
                    }
                }
            }
            item(key = "import") { ActionTile("upload_file", "Import", "Import .cube file") { import.launch(arrayOf("*/*")) } }
            Looks.saved.firstOrNull { it.id == look.preset }?.let { m -> item(key = "delete") { ActionTile("delete", "Delete", "Delete ${m.name}") { askDelete(m) } } }
        }
        if (look.preset != null) LookSlider("Amount", look.presetAmount, 0f..1f, onDone = onDone) { onChange(look.copy(presetAmount = it)) }
    }
}

/** A tile the size of a look's, for an action (an icon in it, its name under). */
@Composable
private fun ActionTile(icon: String, label: String, spoken: String, enabled: Boolean = true, onClick: () -> Unit) {
    val ui = LocalUi.current
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(16.dp)).touchable(enabled, onClick = onClick)
            .semantics { contentDescription = spoken; role = androidx.compose.ui.semantics.Role.Button }.padding(4.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(68.dp).clip(RoundedCornerShape(14.dp)).background(ui.cs.secondaryContainer), contentAlignment = Alignment.Center) {
            Sym(icon, 26f, ui.cs.onSecondaryContainer)
        }
        Txt(label, 12f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(top = 4.dp), maxLines = 1)
    }
}

/**
 * Look tiles' pictures: a photo shrunk to a tile's size once, then drawn with the look (a draft: a tile is tiny), each
 * kept for as long as the app runs, so opening Looks again shows them at once.
 */
private object LookThumbs {
    /** Per photo (let go with it): its tile-sized copy and the tiles drawn from it, by look. Keyed by the photo itself, so
     *  a new photo can never be shown another's tiles (an identity hash can be reused once the old one is gone). */
    private class Tiles(val small: Bitmap) { val drawn = android.util.LruCache<String, ImageBitmap>(48) }
    private val photos = java.util.WeakHashMap<Bitmap, Tiles>()

    suspend fun of(src: Bitmap, id: String?): ImageBitmap {
        val key = "$id/${Looks.saved.firstOrNull { it.id == id }?.hashCode()}"
        val tiles = synchronized(photos) {
            photos.getOrPut(src) {
                val s = 140f / maxOf(src.width, src.height)
                // (a copy even when it's small already: the value mustn't be the key, or the entry is never let go)
                Tiles(if (s < 1f) Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1), true) else src.copy(Bitmap.Config.ARGB_8888, false))
            }
        }
        tiles.drawn.get(key)?.let { return it }
        val tile = tiles.small
        // drawn whole (its vignette, grain and clarity too, not only its colour), quickly: a tile is tiny
        val out = if (id == null) tile.asImageBitmap()
            else com.jlees.miedits.photo.PhotoRender.render(tile, com.jlees.miedits.projects.Clip("tile", "", "", 0, still = true, look = Look(preset = id)), draft = true).asImageBitmap()
        tiles.drawn.put(key, out)
        return out
    }
}
