// The overlays over the preview: each one showing at the playhead drawn where it sits in the frame (its animation read
// while drawing, so playing never recomposes), and the selected one in a frame you can work with your fingers: drag it
// to move it (it snaps to the middle and to level), pinch to size and turn it, or drag the corner handle with one finger
// to do both. Tap one to select it; tap a selected text again to change its words.
package com.jlees.miedits.overlay

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jlees.miedits.editor.EditorState
import com.jlees.miedits.editor.Selection
import com.jlees.miedits.projects.at
import com.jlees.miedits.projects.placedAt
import com.jlees.miedits.projects.largest
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.LocalHaptics
import com.jlees.miedits.ui.common.LocalUi
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** How near (a share of the frame, degrees) a drag or turn has to come to snap to the middle or to level. */
private const val SNAP = 0.02f
private const val SNAP_DEG = 4f

/** Over the preview's picture, the same size as it. [onEditText]: a selected text tapped again. */
@Composable
fun OverlayLayer(ed: EditorState, onEditText: (String) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val ui = LocalUi.current
    val haptics = LocalHaptics.current
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val fw = constraints.maxWidth.toFloat(); val fh = constraints.maxHeight.toFloat()
        if (fw <= 0f || fh <= 0f) return@BoxWithConstraints
        // the ones near the playhead (a video a second early, to be ready): this changes only as one comes or goes
        // (each as it is at the playhead: keyframed, where its keyframes put it then)
        // (as they are, not where keyframes put them: that's read by each one's own item, so this list stays the same while
        // it plays; a photo a second early too, its picture drawn before it shows, the speed audit 2026-12-20)
        val near by remember(ed) { derivedStateOf { ed.project.overlays.filter { ed.playhead in (it.startMs - if (it.media) 1000 else 0) until it.endMs }.sortedBy { it.layer } } }
        // each one's size on screen, px, for finding which one a finger is on
        val sizes = remember { HashMap<String, Size>() }
        // (by bytes: counted by pictures, a pinch's sizes filled it and pushed the useful ones out)
        val textPics = remember { object : android.util.LruCache<Pair<Overlay, Float>, ImageBitmap>(24 shl 20) { override fun sizeOf(key: Pair<Overlay, Float>, value: ImageBitmap) = value.width * value.height * 4 } }
        val photoPics = remember { object : android.util.LruCache<List<Any?>, ImageBitmap>(48 shl 20) { override fun sizeOf(key: List<Any?>, value: ImageBitmap) = value.width * value.height * 4 } }
        var snapX by remember { mutableStateOf(false) }; var snapY by remember { mutableStateOf(false) }
        val selectedId = (ed.selection as? Selection.Overlay)?.id

        // the overlays' pictures cut off at the frame's edges, as the export does (one dragged half out shows half); the
        // selected one's frame and handle are drawn over them, uncut, below, so a handle past the edge can still be held
        Box(Modifier.fillMaxSize().clipToBounds()) { near.forEach { o ->
            // (each its own scope: a keyframed one, read where it is at every frame, recomposes alone, never the layer;
            // the speed audit, 2026-12-20)
            key(o.id) { OverlayItem(o, ed, fw, fh, selectedId, sizes, textPics, photoPics) }
        } }
        // the selected one's frame, and the corner handle that sizes and turns it (where it rests: paused it's shown settled)
        val frame = ui.cs.primary; val handle = ui.cs.onPrimary
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val o = near.firstOrNull { it.id == selectedId && it.on(ed.playhead) }?.at(ed.playhead) ?: return@Canvas
            val sz = sizes[o.id] ?: return@Canvas
            val c = Offset(o.x * fw, o.y * fh)
            if (ed.overlayCropping && (o.kind == OverlayKind.VIDEO || o.kind == OverlayKind.PHOTO)) rotate(o.rotation, c) {
                // cropping: the rest of its picture dimmed round the part kept, that part framed, a handle at each corner
                val sc = shownCrop(o.crop)
                val fullW = sz.width / (sc[2] - sc[0]); val fullH = sz.height / (sc[3] - sc[1])
                val tl = c - Offset(sz.width / 2, sz.height / 2); val full = tl - Offset(sc[0] * fullW, sc[1] * fullH)
                val dim = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)
                // (the dimming kept to the frame, as the picture is; the frame and handles drawn past it, to be held)
                withTransform({ rotate(-o.rotation, c); clipRect(0f, 0f, fw, fh) }) { rotate(o.rotation, c) {
                    drawRect(dim, full, Size(fullW, tl.y - full.y))
                    drawRect(dim, Offset(full.x, tl.y + sz.height), Size(fullW, full.y + fullH - tl.y - sz.height))
                    drawRect(dim, Offset(full.x, tl.y), Size(tl.x - full.x, sz.height))
                    drawRect(dim, Offset(tl.x + sz.width, tl.y), Size(full.x + fullW - tl.x - sz.width, sz.height))
                } }
                drawRect(frame, tl, sz, style = Stroke(2.dp.toPx()))
                listOf(Offset.Zero, Offset(sz.width, 0f), Offset(0f, sz.height), Offset(sz.width, sz.height)).forEach { k ->
                    drawCircle(frame, 9.dp.toPx(), tl + k); drawCircle(handle, 3.dp.toPx(), tl + k)
                }
                return@Canvas
            }
            rotate(o.rotation, c) {
                drawRect(frame, c - Offset(sz.width / 2, sz.height / 2), sz, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                val corner = c + Offset(sz.width / 2, sz.height / 2)
                drawCircle(frame, 11.dp.toPx(), corner); drawCircle(handle, 4.dp.toPx(), corner)
            }
        }
        // guides while a drag snaps to the middle
        if (snapX || snapY) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val g = ui.cs.primary.copy(alpha = 0.7f)
            if (snapX) drawLine(g, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
            if (snapY) drawLine(g, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
        }

        // ---- fingers: find what's under one, then move, size and turn it
        Box(Modifier.fillMaxSize().pointerInput(ed, fw, fh) {
            val d = density.density
            awaitEachGesture { try {
                val down = awaitFirstDown(requireUnconsumed = false)
                val t = ed.playhead
                val shown = ed.project.overlays.filter { it.on(t) }.map { it.at(t) }
                fun local(o: Overlay, p: Offset): Offset {
                    val c = Offset(o.x * fw, o.y * fh); val a = Math.toRadians(-o.rotation.toDouble())
                    val v = p - c
                    return Offset((v.x * cos(a) - v.y * sin(a)).toFloat(), (v.x * sin(a) + v.y * cos(a)).toFloat())
                }
                fun handleOf(o: Overlay): Offset {
                    val s = sizes[o.id] ?: Size.Zero; val a = Math.toRadians(o.rotation.toDouble())
                    val v = Offset(s.width / 2, s.height / 2)
                    return Offset(o.x * fw + (v.x * cos(a) - v.y * sin(a)).toFloat(), o.y * fh + (v.x * sin(a) + v.y * cos(a)).toFloat())
                }
                val sel = shown.firstOrNull { it.id == (ed.selection as? Selection.Overlay)?.id }
                // cropping by hand: a corner crops (its whole picture staying put, the overlay following the part kept),
                // a finger inside moves the picture under the part kept, two fingers zoom it, the part's shape kept
                if (ed.overlayCropping) {
                    val o = sel?.takeIf { it.kind == OverlayKind.VIDEO || it.kind == OverlayKind.PHOTO } ?: return@awaitEachGesture
                    val sz = sizes[o.id] ?: return@awaitEachGesture
                    down.consume()
                    val s0 = shownCrop(o.crop)
                    val fullW = sz.width / (s0[2] - s0[0]); val fullH = sz.height / (s0[3] - s0[1])
                    val hw = sz.width / 2; val hh = sz.height / 2
                    val p0 = local(o, down.position)
                    val corner = listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1).firstOrNull { (cx, cy) -> (p0 - Offset(cx * hw, cy * hh)).getDistance() < 32 * d }
                    val fullLeft = -hw - s0[0] * fullW; val fullTop = -hh - s0[1] * fullH
                    val least = 0.1f
                    // the part kept as it goes (moved and zoomed step by step: worked out from where it began, a finger
                    // left down after a pinch put the zoom back, the user, 2026-12-20)
                    var kept = floatArrayOf(s0[0], s0[1], s0[2] - s0[0], s0[3] - s0[1])
                    var moved = false; var pinched = false
                    // the picture under the part kept moved by [v] on screen (turned as the overlay is; the part shows sz big)
                    fun pan(v: Offset) { val m = local(o, v) - local(o, Offset.Zero); kept = keptPanned(kept, m.x / sz.width, m.y / sz.height) }
                    while (true) {
                        val e = awaitPointerEvent()
                        val pressed = e.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        e.changes.forEach { it.consume() }
                        // (a corner being dragged stays that drag: its sizes are the ones it began with)
                        if (pressed.size >= 2 && !(corner != null && moved && !pinched)) {
                            // zoomed about the kept part's middle, its shape kept, never past its picture, and moved with the fingers
                            pinched = true; moved = true
                            kept = keptZoomed(kept, e.calculateZoom(), least)
                            pan(e.calculatePan())
                        } else {
                            val c = pressed.first()
                            val p = local(o, c.position)
                            if (!moved && (p - p0).getDistance() < viewConfiguration.touchSlop) continue
                            if (corner != null && !pinched) {
                                moved = true
                                var l = s0[0]; var tp = s0[1]; var rt = s0[2]; var bt = s0[3]
                                val sx = (p.x - fullLeft) / fullW; val sy = (p.y - fullTop) / fullH
                                if (corner.first < 0) l = sx.coerceIn(0f, maxOf(0f, rt - least)) else rt = sx.coerceIn(minOf(l + least, 1f), 1f)
                                if (corner.second < 0) tp = sy.coerceIn(0f, maxOf(0f, bt - least)) else bt = sy.coerceIn(minOf(tp + least, 1f), 1f)
                                val rc = o.recropped(l, tp, rt, bt, fw, fh)
                                ed.live { changeOverlay(o.id) { placedAt(t) { copy(x = rc.x, y = rc.y, size = rc.size) }.copy(crop = rc.crop) } }
                                continue
                            }
                            // (the first step past the slop counts from where the finger landed)
                            pan(if (moved) c.position - c.previousPosition else c.position - down.position)
                            moved = true
                        }
                        val (cl, ct, cw, ch) = kept
                        ed.live { changeOverlay(o.id) { copy(crop = crop.withShown(cl, ct, cl + cw, ct + ch)) } }
                    }
                    if (moved) ed.endGesture()
                    return@awaitEachGesture
                }
                val onHandle = sel != null && (down.position - handleOf(sel)).getDistance() < 28 * d
                val hit = if (onHandle) sel else shown.sortedByDescending { it.layer }.firstOrNull { o ->
                    val s = sizes[o.id] ?: return@firstOrNull false
                    val l = local(o, down.position); val slop = 8 * d
                    abs(l.x) <= s.width / 2 + slop && abs(l.y) <= s.height / 2 + slop
                }
                // nothing here, and nothing selected to pinch: left to the preview (a tap there lets go of the selection)
                val target = hit ?: sel ?: return@awaitEachGesture
                if (hit != null) down.consume()
                val wasSelected = sel?.id == target.id
                if (hit != null) ed.selection = Selection.Overlay(target.id)
                val start = target
                val grab = down.position - Offset(start.x * fw, start.y * fh)
                val handle0 = down.position - Offset(start.x * fw, start.y * fh)
                var moved = false; var pinched = false
                var size = start.size; var turn = start.rotation; var px = start.x; var py = start.y
                while (true) {
                    val e = awaitPointerEvent()
                    val pressed = e.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        // pinch and turn, from wherever the fingers are
                        pinched = true; moved = true
                        size = (size * e.calculateZoom()).coerceIn(0.05f, 3f)
                        turn += e.calculateRotation()
                        val pan = e.calculatePan()
                        px = (px + pan.x / fw).coerceIn(0f, 1f); py = (py + pan.y / fh).coerceIn(0f, 1f)
                        ed.live { changeOverlay(target.id) { placedAt(t) { copy(size = size, rotation = snapTurn(turn), x = px, y = py) } } }
                        e.changes.forEach { it.consume() }
                        continue
                    }
                    if (hit == null || pinched) continue // one finger off empty space, or after a pinch: nothing to drag
                    val c = pressed.first()
                    if (!moved && (c.position - down.position).getDistance() < viewConfiguration.touchSlop) continue
                    moved = true
                    c.consume()
                    if (onHandle) {
                        // the corner: its distance from the middle sizes it, its angle turns it
                        val v = c.position - Offset(start.x * fw, start.y * fh)
                        val k = v.getDistance() / handle0.getDistance().coerceAtLeast(1f)
                        val da = Math.toDegrees((atan2(v.y, v.x) - atan2(handle0.y, handle0.x)).toDouble()).toFloat()
                        size = (start.size * k).coerceIn(0.05f, 3f); turn = start.rotation + da
                        ed.live { changeOverlay(target.id) { placedAt(t) { copy(size = size, rotation = snapTurn(turn)) } } }
                    } else {
                        var nx = ((c.position.x - grab.x) / fw).coerceIn(0f, 1f); var ny = ((c.position.y - grab.y) / fh).coerceIn(0f, 1f)
                        val sx = abs(nx - 0.5f) < SNAP; val sy = abs(ny - 0.5f) < SNAP
                        if (sx) nx = 0.5f; if (sy) ny = 0.5f
                        if ((sx && !snapX) || (sy && !snapY)) haptics?.tick()
                        snapX = sx; snapY = sy
                        ed.live { changeOverlay(target.id) { placedAt(t) { copy(x = nx, y = ny) } } }
                    }
                }
                snapX = false; snapY = false
                if (moved) ed.endGesture()
                else if (hit != null && wasSelected && target.kind == OverlayKind.TEXT) onEditText(target.id)
            } finally {
                // (cut short, the preview resized mid-drag: its guides go and its change is one undo step all the same,
                // never left open to merge into the next, the audit 2026-12-20)
                snapX = false; snapY = false; ed.endGesture()
            } }
        })
    }
}

/** A turn within [SNAP_DEG] of level (or a quarter turn) snaps to it. */
private fun snapTurn(deg: Float): Float {
    val q = Math.round(deg / 90f) * 90f
    return if (abs(deg - q) < SNAP_DEG) q else deg
}

/** One overlay over the preview: where it is now ([base] read at the playhead when keyframed), its picture or video. */
@Composable
private fun OverlayItem(base: Overlay, ed: EditorState, fw: Float, fh: Float, selectedId: String?, sizes: HashMap<String, Size>,
                        textPics: android.util.LruCache<Pair<Overlay, Float>, ImageBitmap>, photoPics: android.util.LruCache<List<Any?>, ImageBitmap>) {
                val ctx = LocalContext.current
                val density = LocalDensity.current
                val o = if (base.keys.isEmpty()) base else base.at(ed.playhead)
                // cropping it by hand (its Crop page open): its whole picture, the kept part where it shows, turned about
                // that part's middle (the user, 2026-12-20: crop as a clip's, not sliders; a photo's as a video's)
                val cropView = o.id == selectedId && ed.overlayCropping && (o.kind == OverlayKind.VIDEO || o.kind == OverlayKind.PHOTO)
                // keyframed text grows and shrinks by scaling one picture of it at the largest it gets (not drawn again each
                // frame); while a size is dragged, the picture of when it began, scaled (drawn again at every step, a pinch
                // drew a new picture on the main thread at every frame, the speed audit 2026-12-20)
                val big = remember(if (ed.adjusting) Unit else o.keys to o.size) { if (o.keys.isEmpty()) o.size else o.largest }
                val pic: ImageBitmap? = when (o.kind) {
                    // (kept past the playhead leaving it: scrubbing back and forth drew each one again every pass)
                    OverlayKind.TEXT, OverlayKind.STICKER -> o.copy(size = big, startMs = 0, lengthMs = 0, layer = 0, x = 0f, y = 0f, rotation = 0f, opacity = 1f, animIn = OverlayAnim.NONE, animOut = OverlayAnim.NONE, keys = emptyList(), inMs = 0).let { look ->
                        textPics.get(look to fw) ?: OverlayRender.text(ctx, look, fw.toInt()).asImageBitmap().also { textPics.put(look to fw, it) }
                    }
                    // (its look being dragged, a small draft each step and the whole picture on letting go: drawn whole at
                    // every step on the processor it lagged, the audit 2026-12-20)
                    OverlayKind.PHOTO -> {
                        var settled by remember { mutableStateOf(o.look) }
                        LaunchedEffect(o.look, ed.adjusting) { if (!ed.adjusting) settled = o.look }
                        val drafting = ed.adjusting && o.look != settled
                        // (cropping: drawn whole, once, the part kept framed over it)
                        // (mirrored as it's seen, as a video's: the kept part's frame is drawn on the sides as seen)
                        val drawn = if (cropView) o.copy(crop = com.jlees.miedits.effects.Crop(flipH = o.crop.flipH, flipV = o.crop.flipV), shape = OverlayShape.NONE) else o
                        // (kept by what it's drawn from: it came into view and was drawn again, a moment late, every pass)
                        val k = listOf(o.uri, o.look, drawn.crop, o.masks, drawn.shape, o.key, o.keyStrength, drafting)
                        produceState(photoPics.get(k), k) {
                            value = photoPics.get(k) ?: OverlayRender.photo(ctx, drawn, if (drafting) 240 else 720)?.asImageBitmap()?.also { photoPics.put(k, it) }
                        }.value
                    }
                    OverlayKind.VIDEO -> null
                }
                val w = if (o.media) o.size * fw else (pic?.width ?: 0) * (o.size / big)
                val h = when {
                    o.kind == OverlayKind.PHOTO && cropView -> o.pictureAspect?.let { w / it } ?: w
                    o.kind == OverlayKind.PHOTO && pic != null -> w * pic.height / pic.width
                    o.kind == OverlayKind.VIDEO -> o.pictureAspect?.let { w / it } ?: w
                    else -> (pic?.height ?: 0) * (o.size / big)
                }
                sizes[o.id] = Size(w, h)
                val selected = o.id == selectedId
                val sc = shownCrop(o.crop)
                val bw = if (cropView) w / (sc[2] - sc[0]) else w; val bh = if (cropView) h / (sc[3] - sc[1]) else h
                val bx = if (cropView) o.x * fw - w / 2 - sc[0] * bw else o.x * fw - w / 2
                val by = if (cropView) o.y * fh - h / 2 - sc[1] * bh else o.y * fh - h / 2
                Box(
                    Modifier.offset { IntOffset(bx.roundToInt(), by.roundToInt()) }
                        // (unbounded: an overlay can be bigger than the preview, up to 3×, and a size is otherwise capped at it)
                        .wrapContentSize(Alignment.TopStart, unbounded = true)
                        .size(with(density) { bw.toDp() }, with(density) { bh.toDp() })
                        .graphicsLayer {
                            if (cropView) transformOrigin = androidx.compose.ui.graphics.TransformOrigin((sc[0] + sc[2]) / 2, (sc[1] + sc[3]) / 2)
                            val t = ed.playhead
                            // paused, the selected one shows as it settles (to place it); playing, everything animates
                            val a = if (selected && !ed.playing) AnimState(o.opacity, 0f, 0f, 1f) else o.animAt(t)
                            alpha = if (o.on(t)) a.alpha else 0f
                            translationX = a.dx * fw; translationY = a.dy * fh
                            scaleX = a.scale; scaleY = a.scale
                            rotationZ = o.rotation
                        }
                        // screen readers can't drag: each overlay is an item to select by name, and the selected one can be
                        // moved, sized and centred with actions
                        .semantics {
                            contentDescription = "${o.kind.label}: ${o.text.ifEmpty { o.name }}" + if (selected) ", selected" else ""
                            onClick("Select") { ed.selection = Selection.Overlay(o.id); true }
                            if (selected) customActions = listOf(
                                CustomAccessibilityAction("Move up") { ed.edit { changeOverlay(o.id) { placedAt(ed.playhead) { copy(y = (y - 0.05f).coerceIn(0f, 1f)) } } }; true },
                                CustomAccessibilityAction("Move down") { ed.edit { changeOverlay(o.id) { placedAt(ed.playhead) { copy(y = (y + 0.05f).coerceIn(0f, 1f)) } } }; true },
                                CustomAccessibilityAction("Move left") { ed.edit { changeOverlay(o.id) { placedAt(ed.playhead) { copy(x = (x - 0.05f).coerceIn(0f, 1f)) } } }; true },
                                CustomAccessibilityAction("Move right") { ed.edit { changeOverlay(o.id) { placedAt(ed.playhead) { copy(x = (x + 0.05f).coerceIn(0f, 1f)) } } }; true },
                                CustomAccessibilityAction("Bigger") { ed.edit { changeOverlay(o.id) { placedAt(ed.playhead) { copy(size = (size * 1.15f).coerceAtMost(3f)) } } }; true },
                                CustomAccessibilityAction("Smaller") { ed.edit { changeOverlay(o.id) { placedAt(ed.playhead) { copy(size = (size / 1.15f).coerceAtLeast(0.05f)) } } }; true },
                                CustomAccessibilityAction("Center") { ed.edit { changeOverlay(o.id) { placedAt(ed.playhead) { copy(x = 0.5f, y = 0.5f) } } }; true },
                            )
                        }
                ) {
                    when {
                        // (mirrored as a whole, after its crop: as the export's hflip after its crop)
                        o.kind == OverlayKind.VIDEO -> VideoOverlay(if (cropView) o.copy(crop = com.jlees.miedits.effects.Crop(flipH = o.crop.flipH), shape = OverlayShape.NONE) else o, ed,
                            Modifier.fillMaxSize().then(if (o.crop.flipH) Modifier.graphicsLayer(scaleX = -1f) else Modifier))
                        pic != null -> Image(pic, o.text.ifEmpty { o.name }, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    }
                }
}
