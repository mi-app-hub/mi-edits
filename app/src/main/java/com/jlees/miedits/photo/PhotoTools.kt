// The photo editor's Crop and Masks tools: what they draw over the photo (the crop frame with its thirds and handles;
// a mask's handles and, tinted red, where it applies) with the gestures that move them, and their panels' controls.
// Modelled on LightCraft's CropTool and MaskTool (MIT), the mi. way. Positions are fractions of the picture.
package com.jlees.miedits.photo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import kotlinx.coroutines.flow.conflate
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jlees.miedits.effects.Chips
import com.jlees.miedits.effects.Crop
import com.jlees.miedits.effects.flippedAsSeen
import com.jlees.miedits.effects.upsideDownAsSeen
import com.jlees.miedits.effects.mirroredAsSeen
import com.jlees.miedits.effects.flippedVerticallyAsSeen
import com.jlees.miedits.effects.rotatedClockwise
import com.jlees.miedits.effects.movedCorner
import com.jlees.miedits.effects.KEYSTONE_NONE
import com.jlees.miedits.effects.LookPanel
import com.jlees.miedits.effects.LookSlider
import com.jlees.miedits.effects.MASK_SECTIONS
import com.jlees.miedits.effects.Mask
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.effects.Stroke as BrushStroke
import com.jlees.miedits.effects.maskStrength
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Where a picture of [aspect] (w/h) sits when fitted into a [box] (px): its rectangle. */
fun fitIn(box: Size, aspect: Float): Rect {
    if (box.width <= 0f || box.height <= 0f) return Rect.Zero
    val w = min(box.width, box.height * aspect); val h = w / aspect
    val l = (box.width - w) / 2; val t = (box.height - h) / 2
    return Rect(l, t, l + w, t + h)
}

// ---- Crop

/** The aspect ratios offered (null: free; 0: the photo's own). */
val CROP_RATIOS = listOf<Pair<String, Float?>>("Free" to null, "Original" to 0f, "1:1" to 1f, "4:5" to 0.8f, "3:4" to 0.75f, "16:9" to 16f / 9f, "9:16" to 9f / 16f)

/**
 * The crop frame over the turned (uncropped) photo, fitted into [frame]: the outside dimmed, thirds lines, corner
 * handles. Drag a corner or edge to resize (keeping [ratio] when one is chosen, w/h of the turned picture's pixels,
 * [tw]×[th]), drag inside to move.
 */
@Composable
fun CropOverlay(crop: Crop, ratio: Float?, tw: Int, th: Int, frame: Rect, onChange: (Crop) -> Unit, onDone: () -> Unit) {
    // gestures outlive a composition: they call today's callbacks (and values), never the first ones they saw
    @Suppress("NAME_SHADOWING") val onChange by rememberUpdatedState(onChange)
    @Suppress("NAME_SHADOWING") val onDone by rememberUpdatedState(onDone)
    val now by rememberUpdatedState(crop)
    val r by rememberUpdatedState(ratio)
    val f by rememberUpdatedState(frame)
    Canvas(
        Modifier.fillMaxSize()
            .semantics {
                contentDescription = "Crop frame: drag its corners or edges to resize, inside it to move"
                // (what a drag does, for a screen reader: dragging was the only way, the audit 2026-12-20)
                customActions = CROP_NUDGES.map { n -> CustomAccessibilityAction(n.label) { onChange(nudgedCrop(now, n, ratio?.let { if (it == 0f) tw.toFloat() / th else it }, tw, th)); onDone(); true } }
            }
            .pointerInput(tw, th) {
                var grab = 0 // 1..4 corners (tl, tr, br, bl), 5..8 edges (l, t, r, b), 9 move
                detectDragGestures(
                    onDragStart = { o ->
                        val c = now; val fr = f
                        val l = fr.left + c.left * fr.width; val t = fr.top + c.top * fr.height
                        val rr = fr.left + c.right * fr.width; val b = fr.top + c.bottom * fr.height
                        val near = 32.dp.toPx()
                        grab = when {
                            hypot(o.x - l, o.y - t) < near -> 1; hypot(o.x - rr, o.y - t) < near -> 2
                            hypot(o.x - rr, o.y - b) < near -> 3; hypot(o.x - l, o.y - b) < near -> 4
                            abs(o.x - l) < near && o.y in t..b -> 5; abs(o.y - t) < near && o.x in l..rr -> 6
                            abs(o.x - rr) < near && o.y in t..b -> 7; abs(o.y - b) < near && o.x in l..rr -> 8
                            o.x in l..rr && o.y in t..b -> 9
                            else -> 0
                        }
                    },
                    onDragEnd = { onDone() }, onDragCancel = { onDone() },
                ) { ch, d ->
                    if (grab == 0) return@detectDragGestures
                    ch.consume()
                    val c = now; val fr = f
                    val dx = d.x / fr.width; val dy = d.y / fr.height
                    onChange(draggedCrop(c, grab, dx, dy, r?.let { if (it == 0f) tw.toFloat() / th else it }, tw, th))
                }
            },
    ) {
        val c = crop; val fr = frame
        val rect = Rect(fr.left + c.left * fr.width, fr.top + c.top * fr.height, fr.left + c.right * fr.width, fr.top + c.bottom * fr.height)
        val dim = Color.Black.copy(alpha = 0.55f)
        drawRect(dim, Offset(fr.left, fr.top), Size(fr.width, rect.top - fr.top))
        drawRect(dim, Offset(fr.left, rect.bottom), Size(fr.width, fr.bottom - rect.bottom))
        drawRect(dim, Offset(fr.left, rect.top), Size(rect.left - fr.left, rect.height))
        drawRect(dim, Offset(rect.right, rect.top), Size(fr.right - rect.right, rect.height))
        val line = Color.White
        drawRect(line, rect.topLeft, rect.size, style = Stroke(1.5.dp.toPx()))
        for (k in 1..2) {
            drawLine(line.copy(alpha = 0.5f), Offset(rect.left + rect.width * k / 3, rect.top), Offset(rect.left + rect.width * k / 3, rect.bottom), 1.dp.toPx())
            drawLine(line.copy(alpha = 0.5f), Offset(rect.left, rect.top + rect.height * k / 3), Offset(rect.right, rect.top + rect.height * k / 3), 1.dp.toPx())
        }
        val arm = 18.dp.toPx(); val sw = 4.dp.toPx()
        for ((p, sx, sy) in listOf(Triple(rect.topLeft, 1f, 1f), Triple(rect.topRight, -1f, 1f), Triple(rect.bottomRight, -1f, -1f), Triple(rect.bottomLeft, 1f, -1f))) {
            drawLine(line, p, Offset(p.x + arm * sx, p.y), sw); drawLine(line, p, Offset(p.x, p.y + arm * sy), sw)
        }
    }
}

/** The Crop panel: the shape, turning and flipping, and straightening. */
@Composable
fun CropControls(crop: Crop, ratio: Int, framing: Boolean, onFraming: (Boolean) -> Unit, onRatio: (Int) -> Unit, onChange: (Crop) -> Unit, onDone: () -> Unit,
                 place: com.jlees.miedits.projects.Placement = com.jlees.miedits.projects.Placement(), onResetPlace: () -> Unit = {},
                 /** Straighten or Perspective opened: the Pill turns into its bar (X and ✓), the photo big. */
                 onMode: (CropMode) -> Unit = {}) {
    // Crop (the part kept, turned, straightened) or Border (room round it, filled)
    com.jlees.miedits.ui.common.ConnectedChoice(listOf("crop" to "Crop", "border" to "Border"), if (framing) "border" else "crop") { onFraming(it == "border") }
    Spacer(Modifier.height(8.dp))
    if (framing) return BorderControls(crop, onChange, onDone, place, onResetPlace)
    // the shapes, the whole width to scroll through (no Reset beside them: Undo takes a crop back, the user, 2026-12-20)
    Chips(CROP_RATIOS.map { it.first }, ratio, Modifier.fillMaxWidth().padding(bottom = 8.dp), onRatio)
    // and what's done to the photo, a square tile each, as the looks' (Google Photos' crop, the user, 2026-12-20); one
    // that's changed the photo ringed
    // (five: they scroll sideways, as every row of choices does)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        com.jlees.miedits.effects.SquareTile("Straighten", "straighten", picked = false, on = crop.straighten != 0f, onWord = "changed") { onMode(CropMode.STRAIGHTEN) }
        // (turning swaps which way is across: the kept part and the perspective turn with it)
        com.jlees.miedits.effects.SquareTile("Rotate", "rotate_90_degrees_cw", picked = false, on = crop.quarter != 0, onWord = "changed") { onChange(crop.rotatedClockwise()); onDone() }
        com.jlees.miedits.effects.SquareTile("Perspective", "transform", picked = false, on = crop.keystone.isNotEmpty(), onWord = "changed") { onMode(CropMode.PERSPECTIVE) }
        com.jlees.miedits.effects.SquareTile("Mirror", "flip", picked = false, on = crop.mirroredAsSeen, onWord = "changed") { onChange(crop.flippedAsSeen()); onDone() }
        // top to bottom (the user, 2026-12-20: Mirror is left to right; a half turn isn't the same as either)
        com.jlees.miedits.effects.SquareTile("Flip", "flip_vertical", picked = false, on = crop.upsideDownAsSeen, onWord = "changed") { onChange(crop.flippedVerticallyAsSeen()); onDone() }
    }
}

/** Crop's tools that take the photo over a while, the Pill a bar with X and ✓ (Straighten's slider, Perspective's corners). */
enum class CropMode { STRAIGHTEN, PERSPECTIVE }

/**
 * Straighten's bar, in place of the Pill's tools: X pinned at the left (puts it back), the slider between (degrees,
 * -45..45, as Google Photos' dial), ✓ pinned at the right (keeps it).
 */
@Composable
fun BoxScope.StraightenBar(value: Float, onCancel: () -> Unit, onDone: () -> Unit, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(ERASE_SLOT), contentAlignment = Alignment.Center) { com.jlees.miedits.editor.ToolButton(com.jlees.miedits.editor.PillTool("close", "Cancel straightening", caption = "Cancel", onClick = onCancel)) }
        Box(Modifier.weight(1f)) {
            LookSlider("Straighten", value / 45f, format = { v -> val d = Math.round(v * 450) / 10f; (if (d > 0) "+" else "") + "$d°" }, bare = true) { onChange(Math.round(it * 450) / 10f) }
            // (the bar alone between X and ✓: no name, no number; a screen reader still hears its degrees)
        }
        Box(Modifier.width(ERASE_SLOT), contentAlignment = Alignment.Center) { com.jlees.miedits.editor.ToolButton(com.jlees.miedits.editor.PillTool("check", "Done straightening", caption = "Done", onClick = onDone)) }
    }
}

/** Perspective's bar ([ModeBar]): Cancel, Reset (every corner back), Done. Pure, for its test. */
fun perspectiveTools(changed: Boolean, onCancel: () -> Unit, onReset: () -> Unit, onDone: () -> Unit) = listOf(
    com.jlees.miedits.editor.PillTool("close", "Cancel perspective", caption = "Cancel", onClick = onCancel),
    com.jlees.miedits.editor.PillTool("restart_alt", "Reset the corners", changed, caption = "Reset", onClick = onReset),
    com.jlees.miedits.editor.PillTool("check", "Done with perspective", caption = "Done", onClick = onDone),
)

/**
 * Perspective's corners over the turned photo fitted into [frame]: a handle at each, dragged anywhere on the photo (the
 * four sides needn't stay square: the part they hold is drawn out to the whole photo), the rest dimmed, thirds drawn
 * across the shape.
 */
@Composable
fun PerspectiveOverlay(keystone: List<Float>, frame: Rect, onChange: (List<Float>) -> Unit) {
    val k = keystone.takeIf { it.size == 8 } ?: KEYSTONE_NONE
    val now by rememberUpdatedState(k)
    val f by rememberUpdatedState(frame)
    @Suppress("NAME_SHADOWING") val onChange by rememberUpdatedState(onChange)
    Canvas(
        Modifier.fillMaxSize().semantics {
            contentDescription = "Perspective: drag the corners"
            customActions = (0..3).flatMap { i ->
                listOf("in" to 1f, "out" to -1f).map { (word, way) ->
                    CustomAccessibilityAction("${CORNER_NAMES[i].replaceFirstChar { it.uppercase() }} corner $word") { onChange(nudgedCorner(now, i, way)); true }
                }
            }
        }.pointerInput(Unit) {
            var corner = -1
            detectDragGestures(
                onDragStart = { o ->
                    val fr = f
                    fun at(i: Int) = Offset(fr.left + now[2 * i] * fr.width, fr.top + now[2 * i + 1] * fr.height)
                    val nearest = (0..3).minBy { (at(it) - o).getDistance() }
                    corner = if ((at(nearest) - o).getDistance() < 48.dp.toPx()) nearest else -1
                },
                onDragEnd = { corner = -1 }, onDragCancel = { corner = -1 },
            ) { ch, d ->
                if (corner < 0) return@detectDragGestures
                ch.consume()
                onChange(movedCorner(now, corner, d.x / f.width, d.y / f.height))
            }
        },
    ) {
        val fr = frame
        fun at(i: Int) = Offset(fr.left + k[2 * i] * fr.width, fr.top + k[2 * i + 1] * fr.height)
        val quad = androidx.compose.ui.graphics.Path().apply { moveTo(at(0).x, at(0).y); for (i in 1..3) lineTo(at(i).x, at(i).y); close() }
        // the rest of the photo dimmed: only what's inside is kept
        val outside = androidx.compose.ui.graphics.Path().apply {
            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
            addRect(fr); addPath(quad)
        }
        drawPath(outside, Color.Black.copy(alpha = 0.5f))
        // thirds across it, each line from side to side (straight in the photo once it's corrected)
        fun lerp(a: Offset, b: Offset, t: Float) = a + (b - a) * t
        for (t in listOf(1f / 3, 2f / 3)) {
            drawLine(Color.White.copy(alpha = 0.6f), lerp(at(0), at(1), t), lerp(at(3), at(2), t), 1.dp.toPx())
            drawLine(Color.White.copy(alpha = 0.6f), lerp(at(0), at(3), t), lerp(at(1), at(2), t), 1.dp.toPx())
        }
        drawPath(quad, Color.White, style = Stroke(2.dp.toPx()))
        for (i in 0..3) {
            drawCircle(Color.Black.copy(alpha = 0.35f), 13.dp.toPx(), at(i))
            drawCircle(Color.White, 11.dp.toPx(), at(i))
        }
    }
}

/**
 * [c] with its frame dragged by [grab] (1-4 corners from the top-left round, 5-8 sides left, top, right, bottom, 9 the
 * whole frame) by [dx], [dy] (shares of the picture), kept to [want] (width / height, or null: free) on a [tw]×[th]
 * picture. A shape that can't follow (9:16 on a wide photo, already the full height) holds the dragged side back
 * instead of giving way: it went on widening while its chip said 9:16 (the audit 2026-12-20). Pure.
 */
fun draggedCrop(c: Crop, grab: Int, dx: Float, dy: Float, want: Float?, tw: Int, th: Int): Crop {
    val minF = 0.08f
    var l = c.left; var t = c.top; var rr = c.right; var b = c.bottom
    when (grab) {
        9 -> { val w = rr - l; val h = b - t; l = (l + dx).coerceIn(0f, 1f - w); t = (t + dy).coerceIn(0f, 1f - h); rr = l + w; b = t + h }
        else -> {
            val leftSide = grab in listOf(1, 4, 5); val topSide = grab in listOf(1, 2, 6)
            if (leftSide) l = (l + dx).coerceIn(0f, rr - minF)
            if (grab in listOf(2, 3, 7)) rr = (rr + dx).coerceIn(l + minF, 1f)
            if (topSide) t = (t + dy).coerceIn(0f, b - minF)
            if (grab in listOf(3, 4, 8)) b = (b + dy).coerceIn(t + minF, 1f)
            // a chosen shape: the height follows the width (or the width the height, from a top or bottom edge)
            if (want != null) {
                if (grab == 6 || grab == 8) {
                    var w = (b - t) * th * want / tw
                    if (w > 1f) { w = 1f; val h = w * tw / want / th; if (grab == 6) t = b - h else b = t + h }
                    val cx = (l + rr) / 2; l = (cx - w / 2).coerceIn(0f, 1f - w); rr = l + w
                } else {
                    var h = (rr - l) * tw / want / th
                    if (h > 1f) { h = 1f; val w = h * th * want / tw; if (leftSide) l = rr - w else rr = l + w }
                    if (topSide) t = (b - h).coerceAtLeast(0f).also { b = it + h } else b = (t + h).coerceAtMost(1f).also { t = it - h }
                }
            }
        }
    }
    return c.copy(left = l, top = t, right = rr, bottom = b)
}

/**
 * The ratio chip for [i] (CROP_RATIOS') once the photo's turned a quarter: the same shape on its side where there's one
 * (16:9 and 9:16; Free, Original and 1:1 are themselves), else Free (4:5 turned is 5:4, not a chip): left as it was, the
 * next drag snapped the frame back to the unturned shape (the audit 2026-12-20). Pure.
 */
fun turnedRatio(i: Int): Int {
    val r = CROP_RATIOS.getOrNull(i)?.second ?: return 0
    if (r == 0f || r == 1f) return i
    return CROP_RATIOS.indexOfFirst { it.second != null && it.second != 0f && kotlin.math.abs(it.second!! - 1f / r) < 1e-3f }.takeIf { it >= 0 } ?: 0
}

/** A step a screen reader can take with the crop frame (what a drag does). */
enum class CropNudge(val label: String) { SMALLER("Crop smaller"), BIGGER("Crop bigger"), LEFT("Move crop left"), RIGHT("Move crop right"), UP("Move crop up"), DOWN("Move crop down") }
val CROP_NUDGES = CropNudge.entries

/**
 * [c] with its frame taken a step by [n] for a screen reader: a tenth smaller or bigger about its middle (its shape
 * kept, held on the picture), or moved a twentieth of the picture (as dragging inside it, [draggedCrop]). Pure.
 */
fun nudgedCrop(c: Crop, n: CropNudge, want: Float?, tw: Int, th: Int): Crop {
    val step = 0.05f
    return when (n) {
        CropNudge.LEFT -> draggedCrop(c, 9, -step, 0f, want, tw, th)
        CropNudge.RIGHT -> draggedCrop(c, 9, step, 0f, want, tw, th)
        CropNudge.UP -> draggedCrop(c, 9, 0f, -step, want, tw, th)
        CropNudge.DOWN -> draggedCrop(c, 9, 0f, step, want, tw, th)
        CropNudge.SMALLER, CropNudge.BIGGER -> {
            val cx = (c.left + c.right) / 2; val cy = (c.top + c.bottom) / 2
            val hw = (c.right - c.left) / 2; val hh = (c.bottom - c.top) / 2
            // bigger as far as the picture lets it, about where it is; smaller no less than the drag's least
            val most = minOf(cx / hw, (1f - cx) / hw, cy / hh, (1f - cy) / hh)
            val k = if (n == CropNudge.BIGGER) minOf(1.1f, most) else if (minOf(hw, hh) * 0.9f < 0.04f) 1f else 0.9f
            c.copy(left = cx - hw * k, right = cx + hw * k, top = cy - hh * k, bottom = cy + hh * k)
        }
    }
}

/** The perspective's corners, in order, as a screen reader names them. */
val CORNER_NAMES = listOf("top-left", "top-right", "bottom-right", "bottom-left")

/** [k] with corner [i] pulled in towards the middle ([way] 1) or pushed back out (-1) a step, as dragging it ([movedCorner]). Pure. */
fun nudgedCorner(k: List<Float>, i: Int, way: Float): List<Float> {
    val step = 0.03f * way
    val dx = if (i == 0 || i == 3) step else -step; val dy = if (i == 0 || i == 1) step else -step
    return movedCorner(k, i, dx, dy)
}

/** A step a screen reader can take with a gradient's or an oval's place (what dragging its handles does). */
enum class MaskNudge(val label: String) { LEFT("Move left"), RIGHT("Move right"), UP("Move up"), DOWN("Move down"), BIGGER("Bigger"), SMALLER("Smaller") }

/** What [kind] can be nudged by: both move; an oval also grows and shrinks. Pure. */
fun maskNudges(kind: MaskKind) = if (kind == MaskKind.RADIAL) MaskNudge.entries else MaskNudge.entries.take(4)

/** [m] moved a twentieth of the picture, or (an oval) a tenth bigger or smaller, held on the picture. Pure. */
fun nudgedMask(m: Mask, n: MaskNudge): Mask {
    val s = 0.05f
    fun c(v: Float) = v.coerceIn(0f, 1f)
    return when (n) {
        MaskNudge.LEFT -> m.copy(x1 = c(m.x1 - s), x2 = c(m.x2 - s))
        MaskNudge.RIGHT -> m.copy(x1 = c(m.x1 + s), x2 = c(m.x2 + s))
        MaskNudge.UP -> m.copy(y1 = c(m.y1 - s), y2 = c(m.y2 - s))
        MaskNudge.DOWN -> m.copy(y1 = c(m.y1 + s), y2 = c(m.y2 + s))
        MaskNudge.BIGGER -> m.copy(rx = (m.rx * 1.1f).coerceIn(0.02f, 1f), ry = (m.ry * 1.1f).coerceIn(0.02f, 1f))
        MaskNudge.SMALLER -> m.copy(rx = (m.rx * 0.9f).coerceIn(0.02f, 1f), ry = (m.ry * 0.9f).coerceIn(0.02f, 1f))
    }
}

/** The canvas shapes a photo can be fitted into (0: its own, plus the border). */
private val CANVASES = listOf("Original" to 0f, "1:1" to 1f, "4:5" to 0.8f, "9:16" to 9f / 16f, "16:9" to 16f / 9f)
private val FILL_COLORS = listOf(0xFFFFFFFF, 0xFF000000, 0xFF8E8E93, 0xFFF2E8DA, 0xFFFFD60A, 0xFFFF453A, 0xFFFF2D92, 0xFF0A84FF, 0xFF30D158, 0xFFBF5AF2)

/**
 * A border round the photo and the shape of the whole picture (the photo fitted inside it), with what fills the room:
 * a colour, the photo blurred, or the photo mirrored out past its edges.
 */
@Composable
private fun BorderControls(crop: Crop, onChange: (Crop) -> Unit, onDone: () -> Unit,
                           place: com.jlees.miedits.projects.Placement, onResetPlace: () -> Unit) {
    val ui = LocalUi.current
    // the shape it's fitted into and the border's size: all there is to it (no fingers on the photo, the user, 2026-12-20)
    CanvasChips(crop, place, onChange, onResetPlace, onDone)
    BorderSlider(crop, onChange, onDone)
    // what fills the room round it (the room imagined from the photo is the AI panel's Fill Border)
    Chips(com.jlees.miedits.effects.BorderFill.entries.map { it.label }, crop.fill.ordinal, Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp)) { i ->
        onChange(crop.copy(fill = com.jlees.miedits.effects.BorderFill.entries[i])); onDone()
    }
    if (crop.fill == com.jlees.miedits.effects.BorderFill.COLOR) com.jlees.miedits.effects.Swatches(FILL_COLORS, crop.fillColor, label = "Border color") { c ->
        onChange(crop.copy(fillColor = c)); onDone()
    }
}

// ---- Masks (Spot Edits: the Pill's name for them)

/** A way to start a spot edit: what it's for, and the mask it makes (already changing the photo, so it shows). */
class SpotStart(val icon: String, val label: String, val kind: MaskKind, val make: (id: String, aspect: Float) -> Mask)

/**
 * Said once, the first time Spot Edits opens (the user, 2026-12-20): what it does, an advanced feature not many need,
 * still being made easier. In the developer's own voice: one person makes the app, so "I", never "we".
 */
const val SPOT_EDITS_NOTE = "Spot Edits change the color and effects of just part of a photo, not the whole thing. It's an advanced feature not many people need, and I'm still working on making it easier to use."

/** Whether Spot Edits' note is due: it's [opening] and it hasn't been shown on this install. Pure. */
fun spotEditsNoteDue(opening: Boolean, s: com.jlees.miedits.data.Settings) = opening && !s.spotEditsNoted

/** The starting points: a selection found by tapping, then the plain shapes (no presets: the user, 2026-12-20). */
val SPOT_STARTS = listOf(
    // found by tapping it (photo/Segmenter.kt): the thing itself, or everything but it (Spot Edits', not AI's: a
    // selection is a spot edit, and in AI it moved you here, the user, 2026-12-20)
    SpotStart("auto_awesome", "Select Subject", MaskKind.SUBJECT) { id, _ -> Mask(id, "Subject", MaskKind.SUBJECT) },
    SpotStart("wallpaper", "Select Background", MaskKind.SUBJECT) { id, _ -> Mask(id, "Background", MaskKind.SUBJECT, invert = true) },
    SpotStart("gradient", "Gradient", MaskKind.LINEAR) { id, _ -> Mask(id, "Gradient", MaskKind.LINEAR, x1 = 0.5f, y1 = 0.1f, x2 = 0.5f, y2 = 0.55f) },
    SpotStart("radio_button_checked", "Oval", MaskKind.RADIAL) { id, a -> Mask(id, "Oval", MaskKind.RADIAL, rx = 0.25f, ry = 0.25f * a) },
    SpotStart("draw", "Brush", MaskKind.BRUSH) { id, _ -> Mask(id, "Brush", MaskKind.BRUSH) },
)

/**
 * What a screen reader says of a mask's layer: how it's used (a brush said "drag its handles", and has none, the
 * usability audit 2026-12-21).
 */
internal fun maskSpoken(m: Mask, ai: Boolean): String = when {
    ai -> "${m.name}: brush over or tap what to mark"
    m.kind == MaskKind.SUBJECT -> "${m.name}: tap something in the photo to select it"
    m.kind.painted -> "${m.name}: paint over the photo where it applies"
    else -> "${m.name}: drag its handles to move it"
}

/** A tap at ([x], [y]) (shares of the photo) while marking: a stroke of one point, which Find Objects takes as the whole thing there. */
internal fun tapMark(m: Mask, x: Float, y: Float, b: BrushSettings): Mask = m.copy(strokes = m.strokes + BrushStroke(listOf(x), listOf(y), b.size, b.soft, false))

/** The brush's settings while painting (not saved: each stroke keeps its own). */
data class BrushSettings(val size: Float = 0.08f, val soft: Float = 0.5f, val erase: Boolean = false)

/**
 * Over the (uncropped) photo fitted into [frame]: [mask] tinted in the accent where it applies, and its handles ([ai]:
 * Erase's and Isolate's marking instead, an outline in the accent round what's marked over a faint fill, the stroke
 * being drawn solid; the user, 2026-12-20: not red, and the AI's apart from the spot edits'). Linear: drag
 * either end (full strength, none) or the line between to move both. Radial: drag the middle to move, the edge dots to
 * size it. Brush: draw to paint ([brush]).
 */
@Composable
fun MaskOverlay(mask: Mask, aspect: Float, frame: Rect, brush: BrushSettings, onChange: (Mask) -> Unit, onDone: () -> Unit, onPick: (Float, Float) -> Unit = { _, _ -> }, shown: Mask = mask, ai: Boolean = false) {
    // gestures outlive a composition: they call today's callbacks (and values), never the first ones they saw
    @Suppress("NAME_SHADOWING") val onChange by rememberUpdatedState(onChange)
    @Suppress("NAME_SHADOWING") val onDone by rememberUpdatedState(onDone)
    @Suppress("NAME_SHADOWING") val onPick by rememberUpdatedState(onPick)
    val now by rememberUpdatedState(mask)
    val f by rememberUpdatedState(frame)
    val b by rememberUpdatedState(brush)
    val accent = LocalUi.current.cs.primary
    // where the mask applies, as a small picture in the accent (redrawn a moment after it stops changing)
    var tint by remember { mutableStateOf<ImageBitmap?>(null) }
    // the stroke being drawn (the AI's marking draws it solid till it's let go)
    var drawing by remember { mutableStateOf<BrushStroke?>(null) }
    // ([shown]: what's tinted, when it isn't the mask being drawn: Erase shows only what it found)
    // one drawing at a time, the newest wanted next (a restart per finger move left every one it started running, piled up
    // on the cores while painting); the AI's marking waits for the stroke to be let go (it's drawn solid till then)
    val wanted by rememberUpdatedState(TintWanted(shown, aspect, accent.toArgb(), ai, drawing != null))
    LaunchedEffect(Unit) {
        snapshotFlow { wanted }.conflate().collect { w ->
            if (w.ai && w.drawing) return@collect
            tint = withContext(Dispatchers.Default) { maskTint(w.mask, w.aspect, w.color, w.ai) }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize()
                .semantics {
                    contentDescription = maskSpoken(mask, ai)
                    if (!mask.kind.painted) customActions = maskNudges(mask.kind).map { n -> CustomAccessibilityAction(n.label) { onChange(nudgedMask(now, n)); onDone(); true } }
                    // (a screen reader can't brush: it marks what a tap in the middle would, the whole thing there)
                    else if (ai) customActions = listOf(CustomAccessibilityAction("Mark what's in the middle") { onChange(tapMark(now, 0.5f, 0.5f, b)); onDone(); true })
                }
                // a found subject: a tap finds what's there (a drag touches it up with the brush, below)
                .pointerInput(mask.id, mask.kind, ai) {
                    // (a tap counts at once: waiting to see if it was a double tap held every one back, the audit; two
                    // fingers zoom here)
                    if (mask.kind == MaskKind.SUBJECT) detectTapGestures { o -> onPick(((o.x - f.left) / f.width).coerceIn(0f, 1f), ((o.y - f.top) / f.height).coerceIn(0f, 1f)) }
                    // the AI's marking: a tap marks what's there too (Find Objects selects the whole of it, as Select
                    // Subject's tap; only drags did anything before)
                    else if (ai) detectTapGestures { o ->
                        onChange(tapMark(now, ((o.x - f.left) / f.width).coerceIn(0f, 1f), ((o.y - f.top) / f.height).coerceIn(0f, 1f), b))
                        onDone()
                    }
                }
                .pointerInput(mask.id, mask.kind) {
                    var grab = 0
                    var stroke: BrushStroke? = null
                    var before = emptyList<BrushStroke>() // the strokes there as this one began
                    fun fx(x: Float) = ((x - f.left) / f.width).coerceIn(0f, 1f)
                    fun fy(y: Float) = ((y - f.top) / f.height).coerceIn(0f, 1f)
                    detectDragGestures(
                        onDragStart = { o ->
                            val m = now; val fr = f
                            fun px(x: Float, y: Float) = Offset(fr.left + x * fr.width, fr.top + y * fr.height)
                            val near = 36.dp.toPx()
                            grab = when (m.kind) {
                                MaskKind.LINEAR -> when {
                                    (o - px(m.x1, m.y1)).getDistance() < near -> 1
                                    (o - px(m.x2, m.y2)).getDistance() < near -> 2
                                    else -> 3
                                }
                                MaskKind.RADIAL -> when {
                                    (o - px(m.x1 + m.rx, m.y1)).getDistance() < near -> 4
                                    (o - px(m.x1, m.y1 + m.ry)).getDistance() < near -> 5
                                    else -> 3
                                }
                                MaskKind.BRUSH, MaskKind.SUBJECT -> { stroke = BrushStroke(listOf(fx(o.x)), listOf(fy(o.y)), b.size, b.soft, b.erase); drawing = stroke; before = m.strokes; onChange(m.copy(strokes = withStroke(before, stroke!!))); 6 }
                            }
                        },
                        onDragEnd = { stroke = null; drawing = null; onDone() }, onDragCancel = { stroke = null; drawing = null; onDone() },
                    ) { ch, d ->
                        ch.consume()
                        val m = now; val fr = f
                        val dx = d.x / fr.width; val dy = d.y / fr.height
                        onChange(when (grab) {
                            1 -> m.copy(x1 = (m.x1 + dx).coerceIn(0f, 1f), y1 = (m.y1 + dy).coerceIn(0f, 1f))
                            2 -> m.copy(x2 = (m.x2 + dx).coerceIn(0f, 1f), y2 = (m.y2 + dy).coerceIn(0f, 1f))
                            3 -> m.copy(x1 = (m.x1 + dx).coerceIn(0f, 1f), y1 = (m.y1 + dy).coerceIn(0f, 1f), x2 = (m.x2 + dx).coerceIn(0f, 1f), y2 = (m.y2 + dy).coerceIn(0f, 1f))
                            4 -> m.copy(rx = (m.rx + dx).coerceIn(0.02f, 1f))
                            5 -> m.copy(ry = (m.ry + dy).coerceIn(0.02f, 1f))
                            6 -> {
                                val s = stroke ?: return@detectDragGestures
                                val grown = s.copy(x = s.x + fx(ch.position.x), y = s.y + fy(ch.position.y))
                                stroke = grown; drawing = grown
                                // (onto the strokes as it began: the first move comes before the mask is drawn again, and
                                // "the last stroke" was then the one before, which each new stroke took away, the audit)
                                m.copy(strokes = withStroke(before, grown))
                            }
                            else -> m
                        })
                    }
                },
        ) {
            val m = mask; val fr = frame
            // the tint over the photo as it's shown, zoomed or not (drawn here, not as a sized Image: a layout size is
            // capped at the view's, so a zoomed-in photo's tint came out shrunk and off where it was painted)
            tint?.let { t ->
                drawImage(t, dstOffset = androidx.compose.ui.unit.IntOffset(kotlin.math.round(fr.left).toInt(), kotlin.math.round(fr.top).toInt()),
                    dstSize = androidx.compose.ui.unit.IntSize(kotlin.math.round(fr.width).toInt().coerceAtLeast(1), kotlin.math.round(fr.height).toInt().coerceAtLeast(1)))
            }
            fun px(x: Float, y: Float) = Offset(fr.left + x * fr.width, fr.top + y * fr.height)
            // the AI's stroke as it's drawn: solid in the accent with a soft glow round it (its marking once let go)
            if (ai) drawing?.takeIf { !it.erase && it.x.isNotEmpty() }?.let { s ->
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(px(s.x[0], s.y[0]).x, px(s.x[0], s.y[0]).y)
                    if (s.x.size == 1) lineTo(px(s.x[0], s.y[0]).x + 0.1f, px(s.x[0], s.y[0]).y)
                    for (k in 1 until s.x.size) px(s.x[k], s.y[k]).let { lineTo(it.x, it.y) }
                }
                val w = (s.size * kotlin.math.min(fr.width, fr.height)).coerceAtLeast(2f)
                // (only on the photo, as what it marks is)
                clipRect(fr.left, fr.top, fr.right, fr.bottom) {
                    drawPath(path, accent.copy(alpha = 0.18f), style = Stroke(w + 6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                    // (see-through enough to see what's under it, the user, 2026-12-20)
                    drawPath(path, accent.copy(alpha = 0.55f), style = Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                }
            }
            val ring = 9.dp.toPx(); val sw = 2.dp.toPx()
            fun handle(p: Offset, filled: Boolean) {
                drawCircle(Color.Black.copy(alpha = 0.35f), ring + 2.dp.toPx(), p)
                if (filled) drawCircle(Color.White, ring, p) else drawCircle(Color.White, ring, p, style = Stroke(sw * 1.5f))
            }
            when (m.kind) {
                MaskKind.LINEAR -> {
                    val a = px(m.x1, m.y1); val bb = px(m.x2, m.y2)
                    val dir = (bb - a); val len = dir.getDistance().coerceAtLeast(1f)
                    val perp = Offset(-dir.y / len, dir.x / len) * (max(fr.width, fr.height))
                    drawLine(Color.White, a - perp, a + perp, sw)
                    drawLine(Color.White.copy(alpha = 0.6f), bb - perp, bb + perp, sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
                    drawLine(accent, a, bb, sw)
                    handle(a, true); handle(bb, false)
                }
                MaskKind.RADIAL -> {
                    val c = px(m.x1, m.y1)
                    val rx = m.rx * fr.width; val ry = m.ry * fr.height
                    drawOval(Color.White, Offset(c.x - rx, c.y - ry), Size(rx * 2, ry * 2), style = Stroke(sw))
                    val inner = (1f - m.feather).coerceIn(0.05f, 1f)
                    drawOval(Color.White.copy(alpha = 0.5f), Offset(c.x - rx * inner, c.y - ry * inner), Size(rx * 2 * inner, ry * 2 * inner), style = Stroke(sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                    handle(c, true); handle(px(m.x1 + m.rx, m.y1), false); handle(px(m.x1, m.y1 + m.ry), false)
                }
                MaskKind.BRUSH, MaskKind.SUBJECT -> {}
            }
        }
    }
}

/** What [MaskOverlay]'s tint is drawn from. */
private data class TintWanted(val mask: Mask, val aspect: Float, val color: Int, val ai: Boolean, val drawing: Boolean)

/** [before] (the strokes there as a stroke began) with [drawing] (that stroke, so far) after them. Pure. */
fun withStroke(before: List<BrushStroke>, drawing: BrushStroke): List<BrushStroke> = before + drawing

/**
 * Where [m] applies, as a picture in [color] (ARGB) of a size quick to draw: a spot edit's tint by its strength, or
 * ([ai]) the AI's marking ([markPixels]).
 */
private fun maskTint(m: Mask, aspect: Float, color: Int, ai: Boolean): ImageBitmap {
    val w = if (ai) 480 else 200; val h = (w / aspect).toInt().coerceIn(20, if (ai) 1440 else 600)
    val alpha = if (m.kind.painted) PhotoRender.brushAlpha(m, w, h) else null
    val wts = FloatArray(w * h) { i ->
        val x = i % w; val y = i / w
        maskStrength(m, alpha, i, (x + 0.5f) / w, (y + 0.5f) / h)
    }
    val rgb = color and 0xFFFFFF
    val px = if (ai) markPixels(wts, w, h, rgb) else IntArray(w * h) { i -> ((wts[i] * SPOT_TINT * 255).toInt().coerceIn(0, 255) shl 24) or rgb }
    return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** A spot edit's tint at full strength: the accent, plainer than the AI's marking's fill (not red, the user, 2026-12-20). */
private const val SPOT_TINT = 0.4f
/** The AI's marking's fill: very faint, so the outline is what reads. */
private const val MARK_FILL = 0.1f

/**
 * The AI's marking (Erase's, Isolate's) at [w]×[h] from each pixel's weight ([wts]: over half is marked): [edge] px of
 * solid [rgb] round what's marked, the photo's own edge included, and a very faint fill of it inside. Pure.
 */
internal fun markPixels(wts: FloatArray, w: Int, h: Int, rgb: Int, edge: Int = 2): IntArray {
    val fill = ((MARK_FILL * 255).toInt() shl 24) or rgb
    val solid = (0xFF shl 24) or rgb
    fun marked(x: Int, y: Int) = x in 0 until w && y in 0 until h && wts[y * w + x] > 0.5f
    return IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        if (!marked(x, y)) 0
        else {
            var border = false
            for (dy in -edge..edge) { for (dx in -edge..edge) if (dx * dx + dy * dy <= edge * edge && !marked(x + dx, y + dy)) { border = true; break }; if (border) break }
            if (border) solid else fill
        }
    }
}

/**
 * The Spot Edits panel: a chip per mask and buttons to add one; the chosen mask's switches (shown, inverted, Edit on
 * Photo, clear its painting, delete) and its own light and colour. Placing and painting it is the Pill's ([spotTools]),
 * the photo big meanwhile: here, the brush and the hints made the photo tiny (the user, 2026-12-20).
 */
@Composable
fun MaskControls(
    masks: List<Mask>, chosen: String?, onChoose: (String) -> Unit, onAdd: (SpotStart) -> Unit,
    onChange: (Mask) -> Unit, onDelete: (Mask) -> Unit, onDone: () -> Unit,
    /** Back to placing or painting it on the photo, the Pill small ([spotTools]). */
    onPlace: () -> Unit,
) {
    val ui = LocalUi.current
    // start from what you want done (each one changes the photo straight away), or a plain shape to set up yourself;
    // with edits made, the starts fold into a + beside them, leaving room for the chosen one's controls
    var adding by remember { mutableStateOf(false) }
    androidx.compose.animation.AnimatedVisibility(masks.isEmpty() || adding,
        enter = androidx.compose.animation.expandVertically(com.jlees.miedits.ui.common.Motion.enter(250)) + androidx.compose.animation.fadeIn(com.jlees.miedits.ui.common.Motion.enter(200)),
        exit = androidx.compose.animation.shrinkVertically(com.jlees.miedits.ui.common.Motion.exit(180)) + androidx.compose.animation.fadeOut(com.jlees.miedits.ui.common.Motion.exit(120))) {
        // (Erase is the AI panel's)
        com.jlees.miedits.editor.ActionStrip(SPOT_STARTS.map { st -> com.jlees.miedits.editor.PanelAction(st.icon, st.label) { adding = false; onAdd(st) } }, Modifier.padding(bottom = 6.dp))
    }
    if (masks.isEmpty()) return
    val m = masks.firstOrNull { it.id == chosen } ?: masks.first()
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.jlees.miedits.editor.RoundIconButton(if (adding) "close" else "add", if (adding) "Close" else "New spot edit", on = adding) { adding = !adding }
        Chips(masks.map { it.name + if (it.on) "" else " (hidden)" }, masks.indexOf(m), Modifier.weight(1f)) { onChoose(masks[it].id) }
    }
    // picking a new one: only the choices (the chosen one's controls under them made the panel tall, the photo small)
    if (adding) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.IconButton(onClick = { onChange(m.copy(on = !m.on)); onDone() }) { Sym(if (m.on) "visibility" else "visibility_off", 22f, ui.cs.onSurfaceVariant, label = if (m.on) "Hide mask" else "Show mask") }
        androidx.compose.material3.IconButton(onClick = { onChange(m.copy(invert = !m.invert)); onDone() }) { Sym("invert_colors", 22f, if (m.invert) ui.cs.primary else ui.cs.onSurfaceVariant, label = if (m.invert) "Don't invert" else "Invert") }
        androidx.compose.material3.IconButton(onClick = onPlace) { Sym("draw", 22f, ui.cs.onSurfaceVariant, label = "Edit on photo") }
        if (m.kind.painted && m.strokes.isNotEmpty()) androidx.compose.material3.IconButton(onClick = { onChange(m.copy(strokes = emptyList())); onDone() }) { Sym("reset_image", 22f, ui.cs.onSurfaceVariant, label = "Clear painting") }
        Spacer(Modifier.weight(1f))
        androidx.compose.material3.IconButton(onClick = { onDelete(m) }) { Sym("delete", 22f, ui.cs.error, label = "Delete this spot edit") }
    }
    LookPanel(m.look, { onChange(m.copy(look = it)) }, onDone, MASK_SECTIONS, Modifier.padding(top = 4.dp))
}

// ---- Adjust (Looks first, then the sections, as a video's Adjust: the user, 2026-12-20)

/**
 * A photo's Adjust: Auto pinned first (set from the picture), then Looks and every section of the look (Light, Color,
 * Curve, Mix, Grading, Effects, Detail), one at a time; Reset in its header. A video's Adjust is the same with fewer
 * settings (ToolPanels' AdjustPanel).
 */
@Composable
fun PhotoAdjust(vm: com.jlees.miedits.EditsViewModel, look: com.jlees.miedits.effects.Look, source: android.graphics.Bitmap?, onChange: (com.jlees.miedits.effects.Look) -> Unit,
                onDone: () -> Unit, onAuto: () -> Unit, onReset: () -> Unit) {
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) } // 0: Looks, then each section
    val sections = com.jlees.miedits.effects.LOOK_SECTIONS
    com.jlees.miedits.editor.PanelHeader("Adjust", trailing = { if (!look.isNone) com.jlees.miedits.editor.ResetButton { onReset() } })
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.jlees.miedits.effects.AutoChip(look.auto, onAuto)
        com.jlees.miedits.effects.NoneDivider(Modifier.fillMaxHeight())
        Chips(listOf("Looks") + sections.map { it.label }, page, Modifier.weight(1f)) { page = it }
    }
    if (page == 0) com.jlees.miedits.effects.LooksPage(vm, look, source, onChange, onDone)
    else LookPanel(look, onChange, onDone, listOf(sections[page - 1]))
}

// ---- AI (the Pill's first tool: every photo tool that runs a model, in one place, the user, 2026-12-20)

/** The AI panel's pages, each a tile. */
enum class AiPage(val label: String, val icon: String) {
    ERASE("Erase", "ink_eraser"), ISOLATE("Isolate", "person"), ENHANCE("Enhance", "deblur"), FILL("Fill Border", "photo_size_select_large"),
}

/**
 * The AI pages a photo has: a photo project's every one; a photo on a video's timeline only Erase (Enhance and Fill
 * Border work on a photo project's own photo, and the room round a photo in a video is the video's frame); a photo over
 * the video none (it keeps only its look, crop and masks). Pure.
 */
fun aiPages(inVideo: Boolean, overlay: Boolean): List<AiPage> = when {
    overlay -> emptyList()
    inVideo -> listOf(AiPage.ERASE)
    else -> AiPage.entries
}

/**
 * What Erase or Isolate has marked (the user, 2026-12-20: each stroke adds to it, never starts it again): the [strokes]
 * looked at so far, what Find Objects found for them ([found], a mask picture in the cache), and those it found nothing
 * for, or drawn with Paint Only ([painted]).
 */
data class Marking(val strokes: List<com.jlees.miedits.effects.Stroke> = emptyList(), val found: String? = null, val painted: List<com.jlees.miedits.effects.Stroke> = emptyList()) {
    /** As [base] (the marking's own mask) to erase, isolate and show: what's found, what's painted and [pending] (drawn, not yet looked at). */
    fun mask(base: Mask, pending: List<com.jlees.miedits.effects.Stroke>) = base.copy(image = found, strokes = painted + pending)
    /** [all] (every stroke drawn) with the new ones looked at: [newFound] what's found for them and before, or none found (they're painted). */
    fun after(all: List<com.jlees.miedits.effects.Stroke>, newFound: String?) =
        if (newFound != null) copy(strokes = all, found = newFound) else copy(strokes = all, painted = painted + all.drop(strokes.size))
}

/** The marking's own Undo and Redo, a stroke at a time (EditorState.steps: the editor's Undo takes these first). */
class MarkHistory {
    var now by mutableStateOf(Marking()); private set
    private val undos = androidx.compose.runtime.mutableStateListOf<Marking>()
    private val redos = androidx.compose.runtime.mutableStateListOf<Marking>()
    val canUndo get() = undos.isNotEmpty()
    val canRedo get() = redos.isNotEmpty()
    fun commit(m: Marking) { undos.add(now); redos.clear(); now = m }
    fun undo(): Marking? { val p = undos.removeLastOrNull() ?: return null; redos.add(now); now = p; return p }
    fun redo(): Marking? { val n = redos.removeLastOrNull() ?: return null; undos.add(now); now = n; return n }
    fun clear() { undos.clear(); redos.clear(); now = Marking() }
}

/**
 * The Pill while erasing, as other photo editors' (the user, 2026-12-20): Close at the left, Find Objects or Paint Only in
 * the middle, and at the right Done, which once something's marked ([painted]) is Erase ([busy]: erasing or finding,
 * dimmed), back to Done when it's erased. Pure, for its test.
 */
fun eraseTools(painted: Boolean, busy: Boolean, find: Boolean, onClose: () -> Unit, onFind: (Boolean) -> Unit, onDone: () -> Unit, onErase: () -> Unit,
               /** Isolate's bar (the same, its action Isolate: what's marked kept, the rest see-through). */
               isolate: Boolean = false,
               /** Erasing or isolating now: Close waits (it took away what was found mid-run, the audit 2026-12-20). */
               running: Boolean = false) = listOf(
    com.jlees.miedits.editor.PillTool("close", if (isolate) "Stop isolating" else "Stop erasing", !running, caption = "Close", onClick = onClose),
    com.jlees.miedits.editor.PillTool("auto_awesome", "Find objects: brush over or round something and all of it is found", caption = "Find Objects", on = find) { onFind(true) },
    com.jlees.miedits.editor.PillTool("brush", "Paint only: just what's painted", caption = "Paint Only", on = !find) { onFind(false) },
    if (painted && isolate) com.jlees.miedits.editor.PillTool("person", if (busy) "Isolating" else "Keep only what's marked", !busy, caption = "Isolate", filled = true, onClick = onErase)
    else if (painted) com.jlees.miedits.editor.PillTool("ink_eraser", if (busy) "Erasing" else "Erase what's marked", !busy, caption = "Erase", filled = true, onClick = onErase)
    else com.jlees.miedits.editor.PillTool("check", if (isolate) "Done isolating" else "Done erasing", caption = "Done", onClick = onDone),
)

/**
 * The Pill of a tool used on the photo itself (Erase's, a spot edit's while it's placed or painted: [eraseTools],
 * [spotTools]): the first pinned at the Pill's left, the modes right in its middle, and pinned at its right the last,
 * Done, or the mode's one action (Erase) in the accent's lighter fill (a Pill tool as the others, set apart from an open
 * tool's darker one, the user, 2026-12-20). The ends in slots of one width, so the modes stay centred and nothing moves
 * when Done and Erase change places.
 */
@Composable
fun BoxScope.ModeBar(tools: List<com.jlees.miedits.editor.PillTool>) {
    val first = tools.first(); val last = tools.last()
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(ERASE_SLOT), contentAlignment = Alignment.Center) { com.jlees.miedits.editor.ToolButton(first) }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
            tools.drop(1).dropLast(1).forEach { com.jlees.miedits.editor.ToolButton(it) }
        }
        // (its own fill eases in and out as Done and the action change places; a crossfade over it stuck half-way, its
        // fill never showing, seen 2026-12-20)
        Box(Modifier.width(ERASE_SLOT), contentAlignment = Alignment.Center) { com.jlees.miedits.editor.ToolButton(last) }
    }
}

/**
 * The Pill while a spot edit is placed or painted on the photo (the user, 2026-12-20: as Erase's, the Pill small so the
 * photo's big to work on): Close at the left (out of Spot Edits), Add or Remove for a painted one or Invert for a
 * shape in the middle, Done at the right (on to its look, in the Spot Edits panel). Pure, for its test.
 */
fun spotTools(kind: MaskKind, rubbing: Boolean, inverted: Boolean, onClose: () -> Unit, onRub: (Boolean) -> Unit, onInvert: () -> Unit, onDone: () -> Unit) = buildList {
    add(com.jlees.miedits.editor.PillTool("close", "Close Spot Edits", caption = "Close", onClick = onClose))
    if (kind.painted) {
        // (the brush adds to the selection or takes some of it away: Add and Remove, not Paint and Erase, which read as the
        // AI's Erase of the photo itself, the user, 2026-12-20)
        add(com.jlees.miedits.editor.PillTool("add", "Add: brush more into the selection", caption = "Add", on = !rubbing) { onRub(false) })
        add(com.jlees.miedits.editor.PillTool("remove", "Remove: brush some of the selection away", caption = "Remove", on = rubbing) { onRub(true) })
    } else add(com.jlees.miedits.editor.PillTool("invert_colors", if (inverted) "Don't invert" else "Invert: change everything else instead", caption = "Invert", on = inverted, onClick = onInvert))
    add(com.jlees.miedits.editor.PillTool("check", "Done: adjust it", caption = "Done", onClick = onDone))
}

/** [ModeBar]'s end slots (Close's, and Done's or Erase's): a Pill tool's room, alike so the modes are centred. */
private val ERASE_SLOT = 80.dp

/** One AI tool's button ([about]: a line over it, only where it's needed), dimmed when it can't run. */
@Composable
fun AiAction(icon: String, label: String, about: String? = null, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    val ui = LocalUi.current
    if (about != null) Txt(about, 13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(start = 4.dp, bottom = 4.dp), lineHeight = 18f)
    val on = enabled && !busy
    Button(onClick = onClick, Modifier.fillMaxWidth().padding(top = 6.dp).height(52.dp), enabled = on, colors = ButtonDefaults.buttonColors(containerColor = ui.cs.primary, contentColor = ui.cs.onPrimary)) {
        Sym(icon, 20f, if (on) ui.cs.onPrimary else ui.cs.onSurface.copy(alpha = 0.38f), Modifier.padding(end = 8.dp))
        Txt(label, 16f, if (on) ui.cs.onPrimary else ui.cs.onSurface.copy(alpha = 0.38f), ui.bold)
    }
}

/**
 * The shapes a photo can be fitted into, the whole width; Reset framing before them only for a photo moved in its frame
 * by two fingers before that gesture went (the user, 2026-12-20: the border is the slider and the shapes alone).
 */
@Composable
private fun CanvasChips(crop: Crop, place: com.jlees.miedits.projects.Placement, onChange: (Crop) -> Unit, onResetPlace: () -> Unit, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!place.isNone) {
            com.jlees.miedits.editor.RoundIconButton("restart_alt", "Reset framing") { onResetPlace() }
            com.jlees.miedits.effects.NoneDivider(Modifier.fillMaxHeight())
        }
        Chips(CANVASES.map { it.first }, CANVASES.indexOfFirst { kotlin.math.abs(it.second - crop.canvas) < 0.001f }.coerceAtLeast(0), Modifier.weight(1f)) { i ->
            onChange(crop.copy(canvas = CANVASES[i].second)); onDone()
        }
    }
}

/** The border round the photo, each side a share of its shorter side (shown as a percentage of it, 0..100). */
@Composable
private fun BorderSlider(crop: Crop, onChange: (Crop) -> Unit, onDone: () -> Unit) =
    LookSlider("Border", crop.border, 0f..0.5f, format = { "${Math.round(it * 200)}%" }, onDone = onDone) { onChange(crop.copy(border = it)) }

/** What Fill Border needs first, or null when it can run: the slider and the shapes make room (no pinching). Pure. */
fun fillHint(blockers: List<String>, room: Boolean): String? = when {
    blockers.isNotEmpty() -> "Delete the spot edits first (${blockers.joinToString()}): the photo moves and they'd stay behind."
    room -> null
    else -> "Add a border, or pick a shape, to make room round it."
}

/**
 * Fill Border's page: the photo shown in its frame, the shapes it can be fitted into and the border, as Crop's Border,
 * then Fill Border, once there's room round it ([room]); no trip to Crop first (the user, 2026-12-20).
 */
@Composable
fun FillControls(crop: Crop, place: com.jlees.miedits.projects.Placement, room: Boolean, busy: Boolean, onChange: (Crop) -> Unit, onResetPlace: () -> Unit, onDone: () -> Unit, onFill: () -> Unit,
                 /** The spot edits in its way ([fillBlockers]), named, or none. */
                 blockers: List<String> = emptyList()) {
    CanvasChips(crop, place, onChange, onResetPlace, onDone)
    BorderSlider(crop, onChange, onDone)
    AiAction("auto_awesome", "Fill Border", fillHint(blockers, room), enabled = room && blockers.isEmpty(), busy = busy, onClick = onFill)
}

// ---- Export

/** The photo Export panel: the format, the size, the quality, about how big it will be, and Export. */
@Composable
fun PhotoExportPanel(
    /** What the photo's saved at for a size's longest side ([photoExportSize]): its chips and its estimate say the truth. */
    sizeFor: (Int) -> Pair<Int, Int>, onExport: (PhotoOptions) -> Unit) {
    val ui = LocalUi.current
    var o by remember { mutableStateOf(PhotoOptions()) }
    // (laid out as the video's and audio's Export: its header, then each choice under its heading)
    com.jlees.miedits.editor.PanelHeader("Export")
    com.jlees.miedits.ui.settings.SectionHeader(null, "Format")
    com.jlees.miedits.ui.common.ConnectedChoice(PhotoFormat.entries.map { it.name to it.label }, o.format.name) { o = o.copy(format = PhotoFormat.valueOf(it)) }
    com.jlees.miedits.ui.settings.SectionHeader(null, "Size")
    Chips(PhotoSize.entries.map { s -> s.label + sizeFor(s.edge).let { (w, h) -> if (w > 0) " · $w × $h" else "" } }, o.size.ordinal) { o = o.copy(size = PhotoSize.entries[it]) }
    if (o.format.lossy) LookSlider("Quality", o.quality / 100f, 0.5f..1f) { o = o.copy(quality = (it * 100).toInt().coerceIn(50, 100)) }
    val bytes = sizeFor(o.size.edge).let { (w, h) -> photoEstimate(w, h, o) }
    Txt("About ${android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, bytes.toLong())}", 13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(start = 4.dp, top = 10.dp))
    Button(onClick = { onExport(o) }, Modifier.fillMaxWidth().padding(top = 14.dp).height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = ui.cs.primary, contentColor = ui.cs.onPrimary)) {
        Sym("ios_share", 20f, ui.cs.onPrimary, Modifier.padding(end = 8.dp)); Txt("Export", 16f, ui.cs.onPrimary, ui.bold)
    }
}

/** [crop] reshaped to [ratio] (null: free, 0: the photo's own) as large as fits, about its middle. With the other crop rules, tested (the structure audit 2026-12-21). Pure. */
internal fun withRatio(crop: Crop, ratio: Float?, w: Int, h: Int): Crop {
    if (ratio == null || w <= 0 || h <= 0) return crop
    val (tw, th) = if (crop.quarter % 2 == 1) h to w else w to h
    val want = if (ratio == 0f) tw.toFloat() / th else ratio // (Original: the picture as it's turned, as the crop frame draws it)
    // the largest rectangle of that shape inside the turned picture, as fractions
    var fw = 1f; var fh = (tw / want) / th
    if (fh > 1f) { fh = 1f; fw = (th * want) / tw }
    val cx = ((crop.left + crop.right) / 2).coerceIn(fw / 2, 1f - fw / 2); val cy = ((crop.top + crop.bottom) / 2).coerceIn(fh / 2, 1f - fh / 2)
    return crop.copy(left = cx - fw / 2, right = cx + fw / 2, top = cy - fh / 2, bottom = cy + fh / 2)
}
