// The selected overlay's panels, opened from its Pill (Split · Edit · Style · More): how it looks (text's
// colour, what's behind it, typeface, alignment; size, turn, opacity, a picture's green screen, a video's crop); the
// shape it's cut to; and the rest (trim, duplicate, mask, delete). Its way in and out (the bubbles at its ends) are editor/ToolPanels.kt's TransitionPanel. Plus
// the sticker picker, for adding one or swapping one. Sliders change it live; a whole drag undoes as one.
package com.jlees.miedits.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jlees.miedits.editor.EditorState
import com.jlees.miedits.editor.Selection
import com.jlees.miedits.editor.deleteWithUndo
import com.jlees.miedits.effects.Chips
import com.jlees.miedits.effects.LookSlider
import com.jlees.miedits.effects.Swatches
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.*
import java.util.UUID

/** The selected overlay, if one is. */
fun EditorState.overlay(): Overlay? = (selection as? Selection.Overlay)?.let { s -> project.overlays.firstOrNull { it.id == s.id } }

/** Text colours: white, black, then bright ones. */
private val TEXT_COLORS = listOf(0xFFFFFFFF, 0xFF000000, 0xFFFFD60A, 0xFFFF453A, 0xFFFF2D92, 0xFF0A84FF, 0xFF30D158, 0xFFBF5AF2, 0xFFFF9F0A)

/** The stickers: emoji, drawn by the phone's own emoji font. */
val STICKERS = listOf(
    "😀", "😂", "🥹", "😍", "🤩", "😎", "🥳", "😭", "😱", "🤯", "🙃", "😴", "🤔", "🫶", "👍", "👏", "🙌", "💪", "✌️", "👀",
    "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "💯", "✨", "🔥", "⭐", "🌟", "⚡", "💥", "🎉", "🎊", "🎈", "🎁", "🏆", "🎯",
    "☀️", "🌙", "🌈", "☁️", "❄️", "🌊", "🌸", "🌻", "🍀", "🌴", "🍕", "🍔", "🍦", "☕", "🍿", "🎂", "📍", "📸", "🎵", "🎬",
    "➡️", "⬅️", "⬆️", "⬇️", "✅", "❌", "❗", "❓", "💬", "💭",
)

@Composable
private fun Title(text: String, trailing: (@Composable () -> Unit)? = null) {
    val ui = LocalUi.current
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(text, 16f, ui.cs.onSurface, ui.bold, Modifier.weight(1f).asHeading(), maxLines = 1)
        trailing?.invoke()
    }
}

@Composable
private fun Label(text: String) {
    val ui = LocalUi.current
    Txt(text, 13f, ui.cs.primary, ui.bold, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp))
}


@Composable
fun StylePanel(ed: EditorState) {
    val o = ed.overlay() ?: return
    // a caption's style can go to all of them at once
    val captions = o.caption && ed.project.overlays.count { it.caption } > 1
    Title("Style", trailing = {
        if (captions) com.jlees.miedits.ui.common.SoftButton({
            ed.edit { copy(overlays = overlays.map { if (it.caption) it.copy(font = o.font, bold = o.bold, color = o.color, back = o.back, backColor = o.backColor, align = o.align, size = o.size, x = o.x, y = o.y) else it }) }
            Notices.show("Applied to every caption", done = true)
        }) { Txt("Apply to All", 14f, LocalUi.current.cs.primary, LocalUi.current.bold) }
    })
    StyleControls(ed)
}

/** How the selected overlay looks and sits: its own panel's, or a video's Adjust's Style page (the user, 2026-12-19). */
@Composable
fun StyleControls(ed: EditorState) {
    val o = ed.overlay() ?: return
    fun set(f: Overlay.() -> Overlay) = ed.live { changeOverlay(o.id, f) }
    if (o.kind == OverlayKind.TEXT) {
        Label("Color")
        Swatches(TEXT_COLORS, o.color) { c -> ed.edit { changeOverlay(o.id) { copy(color = c) } } }
        Label("Behind")
        Chips(TextBack.entries.map { it.label }, o.back.ordinal) { i -> ed.edit { changeOverlay(o.id) { copy(back = TextBack.entries[i]) } } }
        if (o.back == TextBack.BOX || o.back == TextBack.SOFT) {
            Spacer(Modifier.height(10.dp))
            Swatches(TEXT_COLORS, o.backColor, label = "Box color") { c -> ed.edit { changeOverlay(o.id) { copy(backColor = (backColor and 0xFF000000) or (c and 0xFFFFFF)) } } }
        }
        Label("Font")
        Chips(OverlayFont.entries.map { it.label }, o.font.ordinal) { i -> ed.edit { changeOverlay(o.id) { copy(font = OverlayFont.entries[i]) } } }
        Spacer(Modifier.height(8.dp))
        // alignment and bold as icons
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(Triple(-1, "format_align_left", "Align left"), Triple(0, "format_align_center", "Align center"), Triple(1, "format_align_right", "Align right")).forEach { (a, icon, label) ->
                com.jlees.miedits.editor.RoundIconButton(icon, label, on = o.align == a) { ed.edit { changeOverlay(o.id) { copy(align = a) } } }
            }
            Spacer(Modifier.width(6.dp))
            com.jlees.miedits.editor.RoundIconButton("format_bold", "Bold", on = o.bold) { ed.edit { changeOverlay(o.id) { copy(bold = !bold) } } }
        }
    }
    PositionControls(ed)
    if (o.media) {
        Label("Green Screen")
        GreenScreenControls(ed)
    }
}

/** As far as an overlay's turn can be typed, either way: a hundred whole turns. */
const val MAX_TURN = 36000f

/**
 * How the keyframe at the playhead goes on to the next, when the playhead's on one of clip or overlay [id]'s: Smooth
 * (eased in and out), Straight or Hold (the user, 2026-12-20: keyframe ease). Nothing when it isn't on one.
 */
@Composable
fun KeyEase(ed: EditorState, id: String) {
    // (redrawn when the playhead lands on or leaves a keyframe, not at every frame of playback, the audit 2026-12-20)
    val eNow by androidx.compose.runtime.remember(id) { androidx.compose.runtime.derivedStateOf { ed.project.keyEaseAt(id, ed.playhead) } }
    val e = eNow ?: return
    Label("To the Next Keyframe")
    Chips(Ease.entries.map { it.label }, e.ordinal) { i -> ed.edit { easeKeyAt(id, ed.playhead, Ease.entries[i]) } }
}

/** Its size, turn and opacity, and Center in Frame. */
@Composable
fun PositionControls(ed: EditorState) {
    val raw = ed.overlay() ?: return
    // (where it is at the playhead, and set there: keyframed, its own fields are what its keyframes say, not these)
    val o = raw.at(ed.playhead)
    fun set(f: Overlay.() -> Overlay) = ed.live { changeOverlay(raw.id) { placedAt(ed.playhead, f) } }
    // (typed or pinched past the track: as big as a pinch makes it)
    LookSlider("Size", o.size, 0.05f..2f, format = { "${Math.round(it * 100)}%" }, default = 0.5f, typed = 0.05f..3f, onDone = { ed.endGesture() }) { v -> set { copy(size = v) } }
    // any number of turns (the user, 2026-12-20: spun round and round between two keyframes): typed in, or dragged past
    // either end, the track moving on a whole turn with it; it snaps to level within the turn it's in
    val track = turnTrack(o.rotation)
    LookSlider("Rotate", o.rotation, track, format = { "${Math.round(it)}°" }, default = (track.start + track.endInclusive) / 2, typed = -MAX_TURN..MAX_TURN,
        onDone = { ed.endGesture() }) { v -> set { copy(rotation = v) } }
    LookSlider("Opacity", o.opacity, 0f..1f, format = { "${Math.round(it * 100)}%" }, default = 1f, onDone = { ed.endGesture() }) { v -> set { copy(opacity = v) } }
    com.jlees.miedits.ui.common.SoftButton({ ed.edit { changeOverlay(raw.id) { placedAt(ed.playhead) { copy(x = 0.5f, y = 0.5f) } } } }, Modifier.padding(top = 8.dp)) { Txt("Center in Frame", 14f, LocalUi.current.cs.onSecondaryContainer, LocalUi.current.bold) }
    KeyEase(ed, raw.id)
}

/** Green screen: a colour taken out (green or blue screens; or none), and how much of the colours near it. */
@Composable
fun GreenScreenControls(ed: EditorState) {
    val o = ed.overlay() ?: return
    val keys = listOf<Long?>(null, 0x00FF00, 0x0000FF)
    Chips(listOf("Off", "Green", "Blue"), keys.indexOf(o.key).coerceAtLeast(0)) { i -> ed.edit { changeOverlay(o.id) { copy(key = keys[i]) } } }
    if (o.key != null) LookSlider("Strength", o.keyStrength, 0f..1f, format = { "${Math.round(it * 100)}%" }, default = 0.35f, onDone = { ed.endGesture() }) { v -> ed.live { changeOverlay(o.id) { copy(keyStrength = v) } } }
}

/**
 * A video over the video's Overlay page in its Adjust (the user, 2026-12-19): Position, Crop and Green Screen as chips
 * under the page's own row, each's settings right there (its crop had been a menu of its own, out of the Pill's way of
 * going).
 */
@Composable
fun OverlayPage(ed: EditorState) {
    var sub by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    val pages = listOf("Position", "Crop", "Green Screen")
    Chips(pages, sub.coerceAtMost(pages.lastIndex), Modifier.padding(bottom = 8.dp)) { sub = it }
    when (pages[sub.coerceAtMost(pages.lastIndex)]) {
        "Position" -> PositionControls(ed)
        "Crop" -> CropControls(ed)
        else -> GreenScreenControls(ed)
    }
}

@Composable
fun MaskPanel(ed: EditorState) {
    val o = ed.overlay() ?: return
    Title("Mask")
    Chips(OverlayShape.entries.map { it.label }, o.shape.ordinal) { i -> ed.edit { changeOverlay(o.id) { copy(shape = OverlayShape.entries[i]) } } }
}

@Composable
fun OverlayMorePanel(ed: EditorState, freeze: () -> Unit = {}, reverse: (String) -> Unit = {}, relink: (String) -> Unit = {}) {
    val o = ed.overlay() ?: return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val missing by androidx.compose.runtime.produceState(false, o.uri) { value = o.media && !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.jlees.miedits.media.MediaFiles.reachable(ctx, o.uri) } }
    // Delete in the header, always in reach (as a clip's)
    Title(o.kind.label, trailing = {
        val ui = LocalUi.current
        com.jlees.miedits.ui.common.SoftButton(danger = true, onClick = { ed.tool = null; ed.deleteWithUndo("${o.kind.label} deleted") { deleteOverlay(o.id) } }) {
            com.jlees.miedits.ui.common.Sym("delete", 18f, ui.cs.onErrorContainer, Modifier.padding(end = 6.dp)); Txt("Delete", 14f, ui.cs.onErrorContainer, ui.bold)
        }
    })
    // only what isn't on the Pill (the user, 2026-12-19: Trim Start, Trim End, Duplicate and Mask; a video's as a clip's
    // More, Freeze Frame, Reverse, Mirror, Detach Sound, too); Delete in the header. Its stacking is its row on the
    // timeline: held, dragged up or down
    val video = o.kind == OverlayKind.VIDEO
    com.jlees.miedits.editor.ActionStrip(listOfNotNull(
        // its file gone: Relink first, as a clip's (the audit, 2026-12-20)
        com.jlees.miedits.editor.PanelAction("link_off", "Relink") { ed.tool = null; relink(o.uri) }.takeIf { missing },
        // to the playhead, only from inside it (as a clip's): outside, Trim would stretch it or shrink it to nothing
        com.jlees.miedits.editor.PanelAction("first_page", "Trim Start") { trimTo(ed, o, start = true) },
        com.jlees.miedits.editor.PanelAction("last_page", "Trim End") { trimTo(ed, o, start = false) },
        com.jlees.miedits.editor.PanelAction("content_copy", "Duplicate") { ed.tool = null; ed.edit { duplicateOverlay(o.id) } },
        // its drag along the timeline as a button (the audit, 2026-12-20)
        com.jlees.miedits.editor.PanelAction("my_location", "Move to Playhead") { ed.edit { moveOverlay(o.id, ed.playhead) } },
        com.jlees.miedits.editor.PanelAction("photo_camera", "Freeze Frame") { freeze() }.takeIf { video },
        com.jlees.miedits.editor.PanelAction("fast_rewind", "Reverse") { reverse(o.id) }.takeIf { video },
        com.jlees.miedits.editor.PanelAction("flip", "Mirror", on = o.crop.flipH) { ed.edit { changeOverlay(o.id) { copy(crop = crop.copy(flipH = !crop.flipH)) } } }.takeIf { video },
        com.jlees.miedits.editor.PanelAction("call_split", "Detach Sound") { ed.tool = null; com.jlees.miedits.editor.detached(ed) { detachOverlayAudio(o.id) } }.takeIf { video && o.hasAudio && !o.audioDetached },
        com.jlees.miedits.editor.PanelAction("vignette", "Mask") { ed.tool = com.jlees.miedits.editor.Tool.MASK },
    ), rows = if (video) 2 else 1)
}

/** Stickers to add at the playhead (nothing selected) or to swap the selected sticker for. */
@Composable
fun StickerPanel(ed: EditorState) {
    val ui = LocalUi.current
    val swap = ed.overlay()?.takeIf { it.kind == OverlayKind.STICKER }
    Title(if (swap != null) "Change Sticker" else "Add a Sticker")
    STICKERS.chunked(6).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            row.forEach { e ->
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(if (swap?.text == e) ui.cs.primaryContainer else Color.Transparent)
                    .touchable {
                        if (swap != null) ed.edit { changeOverlay(swap.id) { copy(text = e) } }
                        else {
                            val id = UUID.randomUUID().toString()
                            ed.edit { addOverlay(Overlay(id, OverlayKind.STICKER, ed.playhead, OVERLAY_DEFAULT_MS, text = e, size = 0.4f, animIn = OverlayAnim.ZOOM)) }
                            ed.selection = Selection.Overlay(id)
                        }
                        ed.tool = null
                    }.semantics { contentDescription = e }, contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Text(e, fontSize = androidx.compose.ui.unit.TextUnit(28f, androidx.compose.ui.unit.TextUnitType.Sp))
                }
            }
            repeat(6 - row.size) { Spacer(Modifier.size(52.dp)) }
        }
    }
}

/** Words to add at the playhead, as text over the video, selected. */
fun EditorState.addText(text: String) {
    val id = UUID.randomUUID().toString()
    edit { addOverlay(Overlay(id, OverlayKind.TEXT, playhead, OVERLAY_DEFAULT_MS, text = text, size = 0.7f)) }
    selection = Selection.Overlay(id)
}

/** [o]'s start or end edge to the playhead, when the playhead is inside it (leaving it at least the shortest length). */
private fun trimTo(ed: com.jlees.miedits.editor.EditorState, o: Overlay, start: Boolean) {
    val t = ed.playhead
    if (t < o.startMs + OVERLAY_MIN_MS || t > o.endMs - OVERLAY_MIN_MS) return Notices.show("Move the playhead inside it to trim it")
    ed.edit { if (start) trimOverlayStart(o.id, t) else trimOverlayEnd(o.id, t) }
}

/** The shapes a video over the video can be cut to (width / height; 0: its own), centred on its picture. */
private val CROP_SHAPES = listOf("Original" to 0f, "1:1" to 1f, "4:5" to 0.8f, "3:4" to 0.75f, "9:16" to 9f / 16f, "16:9" to 16f / 9f)

/**
 * A video over the video cut to a shape (centred on its picture), or by hand on the preview while this is open (its
 * corners, a finger inside, a pinch: OverlayLayer): the part kept, shares of its picture, as the export's crop.
 */
@Composable
fun CropControls(ed: EditorState) {
    // (a photo over the video crops as a video does, the user, 2026-12-20)
    val o = ed.overlay()?.takeIf { it.kind == OverlayKind.VIDEO || it.kind == OverlayKind.PHOTO } ?: return
    val c = o.crop
    fun setCrop(l: Float, t: Float, r: Float, b: Float, live: Boolean = false) {
        val f: com.jlees.miedits.projects.Project.() -> com.jlees.miedits.projects.Project = { changeOverlay(o.id) { copy(crop = crop.copy(left = l, top = t, right = r, bottom = b)) } }
        if (live) ed.live(f) else ed.edit(f)
    }
    // (Original is the reset: its own edges)
    // the shape it's cut to, the middle of its picture kept
    val own = if (o.width > 0 && o.height > 0) o.width.toFloat() / o.height else 1f
    val shown = (o.pictureAspect ?: own)
    val chosen = if (c.keepsAll) 0 else CROP_SHAPES.indexOfFirst { it.second > 0f && kotlin.math.abs(it.second - shown) < 0.01f }
    Chips(CROP_SHAPES.map { it.first }, chosen) { i ->
        val want = CROP_SHAPES[i].second
        if (want == 0f) setCrop(0f, 0f, 1f, 1f)
        else if (want < own) { val kw = want / own; setCrop((1 - kw) / 2, 0f, (1 + kw) / 2, 1f) }
        else { val kh = own / want; setCrop(0f, (1 - kh) / 2, 1f, (1 + kh) / 2) }
    }
    // by hand on the preview, as a clip's framing (the user, 2026-12-20: not a slider for each edge): open, its whole
    // picture shows there round the part kept (OverlayLayer)
    androidx.compose.runtime.DisposableEffect(Unit) { ed.overlayCropping = true; onDispose { ed.overlayCropping = false } }
    Txt("Drag a corner to crop. Drag inside to move the picture, pinch to zoom it.", 13f, LocalUi.current.cs.onSurfaceVariant, LocalUi.current.regular, Modifier.padding(start = 4.dp, top = 10.dp))
}
