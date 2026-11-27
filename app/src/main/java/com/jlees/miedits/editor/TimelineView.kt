// The timeline under the preview: a fixed playhead in the middle with the edit sliding under it. Drag to move through
// it (it carries on after a flick), pinch to zoom, tap a clip or sound to select it, drag a selected one's edges to trim
// it, hold a clip to move it along the main track, and flick a selected clip up or down off the track to delete it.
// The audio editor's one track is tall: hold and drag on it to select a region. A two-finger tap undoes.
// Everything that moves is read while drawing, so scrubbing and zooming redraw without recomposing.
package com.jlees.miedits.editor

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.media.Waveforms
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.LocalHaptics
import com.jlees.miedits.ui.common.LocalUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private val RULER = 22.dp
private val LANE = 40.dp
private val LANE_GAP = 6.dp
private val TRACK_GAP = 10.dp
/** The transition button's radius, and how near (dp) a finger has to be to press it. */
private val JOIN_BUTTON = 13.dp
private const val JOIN_REACH = 24f
/** How far (dp) or fast (px/s) a selected clip has to be flicked off the track to delete it. */
private const val FLICK_DP = 72f
private const val FLICK_SPEED = 1800f

private sealed interface Hit {
    data class Edge(val start: Boolean) : Hit
    data class OnClip(val i: Int) : Hit
    data class OnSound(val id: String) : Hit
    data class Join(val i: Int) : Hit
    data object Empty : Hit
}

private enum class Mode { PENDING, SCRUB, PINCH, TRIM, REORDER, REGION, MOVE_SOUND, FLICK }

@Composable
fun TimelineView(ed: EditorState, mainHeight: Dp, twoFingerUndo: Boolean, onTransition: (Int) -> Unit, modifier: Modifier = Modifier,
    /** In a scrolling area: an up-or-down drag that isn't flicking a clip away is left to it, to scroll. */
    scrollsVertically: Boolean = false) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer()
    val p = ed.project
    val audioProject = p.kind == Kind.AUDIO
    var zoom by remember(ed) { mutableFloatStateOf(60f * density.density / 1000f) } // px per timeline ms; 1s = 60dp
    val lanes = remember(p.audio) { p.audio.map { it.lane }.distinct().sorted() }
    val lanesNow by rememberUpdatedState(lanes) // the gesture below outlives this composition: it reads today's lanes
    val height = RULER + mainHeight + (if (lanes.isEmpty()) 0.dp else TRACK_GAP + (LANE + LANE_GAP) * lanes.size)

    // thumbnails along each video clip (per file, over all of it: a trim never decodes again), and waveforms for every
    // sound, loaded off the main thread as files come
    val thumbs = remember { mutableStateMapOf<String, List<Pair<Long, ImageBitmap>>>() }
    val waves = remember { mutableStateMapOf<String, FloatArray>() }
    val missing = remember { mutableStateMapOf<String, Boolean>() }
    val files = remember(p.clips) { p.clips.distinctBy { it.uri }.map { Triple(it.uri, it.sourceMs, it.hasVideo) } }
    LaunchedEffect(files) {
        files.forEach { (uri, sourceMs, hasVideo) ->
            if (uri !in missing) missing[uri] = !withContext(Dispatchers.IO) { MediaFiles.reachable(ctx, uri) }
            if (hasVideo && !audioProject && uri !in thumbs) thumbs[uri] = withContext(Dispatchers.IO) {
                thumbTimes(sourceMs).mapNotNull { at -> MediaFiles.frame(ctx, uri, at, 160)?.let { at to it.asImageBitmap() } }
            }
        }
    }
    val soundUris = remember(p) { ((if (audioProject) p.clips.map { it.uri } else emptyList()) + p.audio.map { it.uri }).distinct() }
    LaunchedEffect(soundUris) { soundUris.forEach { u -> if (u !in waves) Waveforms.load(ctx, u)?.let { waves[u] = it } } }

    // the item being dragged by its handle, held still where it was grabbed
    var fling by remember { mutableStateOf<Job?>(null) }
    var reorder by remember { mutableStateOf<Pair<Int, Float>?>(null) } // clip index, finger x
    var flickDy by remember { mutableFloatStateOf(0f) }

    val colors = TimelineColors(
        track = ui.cs.surfaceContainerHighest, line = ui.cs.onSurface, primary = ui.cs.primary, onPrimary = ui.cs.onPrimary,
        text = ui.cs.onSurfaceVariant, music = ui.cs.tertiaryContainer, onMusic = ui.cs.onTertiaryContainer,
        voice = ui.cs.secondaryContainer, onVoice = ui.cs.onSecondaryContainer, detached = ui.cs.primaryContainer, onDetached = ui.cs.onPrimaryContainer,
        error = ui.cs.errorContainer, wave = ui.cs.onSurfaceVariant, surface = ui.cs.surface, button = ui.cs.surfaceContainerHigh,
    )
    val transitionIcon = androidx.compose.ui.res.painterResource(com.jlees.miedits.R.drawable.sym_swap_horiz)
    val label = TextStyle(color = ui.cs.onSurfaceVariant, fontSize = 11.sp, fontFamily = ui.font, fontWeight = FontWeight.W600)

    Canvas(
        modifier.fillMaxWidth().height(height)
            .onGloballyPositioned { c ->
                val b = c.boundsInWindow(); val top = b.top + RULER.value * density.density
                ed.trackBounds = androidx.compose.ui.geometry.Rect(b.left, top, b.right, top + mainHeight.value * density.density)
            }
            .semantics {
                // what it is, not where the playhead is (that changes every frame; the name bar shows it)
                contentDescription = "Timeline, ${if (p.clips.size == 1) "1 clip" else "${p.clips.size} clips"}, ${clock(p.duration())} long"
                // screen readers can't drag or tap a clip: step through the clips (selecting each) and the time instead
                customActions = listOf(
                    CustomAccessibilityAction("Next clip") { stepClip(ed, 1) },
                    CustomAccessibilityAction("Previous clip") { stepClip(ed, -1) },
                    CustomAccessibilityAction("Forward 1 second") { ed.playhead = (ed.playhead + 1000).coerceAtMost(ed.project.duration()); true },
                    CustomAccessibilityAction("Back 1 second") { ed.playhead = (ed.playhead - 1000).coerceAtLeast(0); true },
                )
            }
            .pointerInput(ed, twoFingerUndo, mainHeight) {
                val d = density.density
                val rulerPx = RULER.toPx(); val mainPx = mainHeight.toPx(); val lanePx = LANE.toPx(); val laneGapPx = LANE_GAP.toPx(); val gapPx = TRACK_GAP.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downAt = System.currentTimeMillis()
                    val lanes = lanesNow
                    fling?.cancel()
                    val proj = ed.project
                    val starts = proj.clipStarts()
                    val dur = proj.duration()
                    val w = size.width.toFloat()
                    val z0 = zoom
                    val ph0 = ed.playhead
                    fun timeAt(x: Float) = (ph0 + (x - w / 2) / z0).toLong()
                    fun xOf(t: Long) = w / 2 + (t - ph0) * z0
                    val y = down.position.y; val x = down.position.x
                    val onMain = y >= rulerPx && y < rulerPx + mainPx
                    val laneTop = rulerPx + mainPx + gapPx
                    val laneIndex = if (y >= laneTop) ((y - laneTop) / (lanePx + laneGapPx)).toInt() else -1
                    val laneId = lanes.getOrNull(laneIndex)
                    val t = timeAt(x)
                    // what the finger came down on: a selected item's edge first, then a join, then what's under it
                    val sel = ed.selection
                    // the handles sit just outside what's selected: a finger on one, or just inside its edge, grabs it
                    val hw = HANDLE.toPx() + 8 * d; val inside = 10 * d
                    fun edgeAt(a: Float, b: Float): Hit? = when { x in (a - hw)..(a + inside) -> Hit.Edge(true); x in (b - inside)..(b + hw) -> Hit.Edge(false); else -> null }
                    val edge: Hit? = when (sel) {
                        is Selection.Clip -> proj.clips.indexOfFirst { it.id == sel.id }.takeIf { it >= 0 && onMain }?.let { i ->
                            val (a, b) = clipEdges(i, xOf(starts[i]), xOf(starts[i] + proj.clips[i].length()), proj.clips.lastIndex, audioProject, d)
                            edgeAt(a, b)
                        }
                        is Selection.Sound -> proj.audio.firstOrNull { it.id == sel.id }?.takeIf { it.lane == laneId }?.let { s -> edgeAt(xOf(s.startMs), xOf(s.endMs())) }
                        is Selection.Region -> if (!onMain) null else edgeAt(xOf(minOf(sel.from, sel.to)), xOf(maxOf(sel.from, sel.to)))
                        null -> null
                    }
                    // the transition button in the gap between two clips
                    fun joinWithin(reach: Float) = if (!onMain || audioProject) null else (1 until proj.clips.size).firstOrNull { i ->
                        val bx = xOf(starts[i] + proj.transitionAfter(i - 1).ms / 2); val by = rulerPx + mainPx / 2
                        kotlin.math.hypot(x - bx, y - by) < reach * d
                    }?.let { Hit.Join(it - 1) }
                    val hit: Hit = joinWithin(JOIN_BUTTON.value + 2f) ?: edge ?: joinWithin(JOIN_REACH) ?: when {
                        onMain -> proj.clipIndexAt(t).takeIf { it >= 0 }?.let { Hit.OnClip(it) } ?: Hit.Empty
                        laneId != null -> proj.audio.firstOrNull { it.lane == laneId && t in it.startMs..it.endMs() }?.let { Hit.OnSound(it.id) } ?: Hit.Empty
                        else -> Hit.Empty
                    }
                    // what a trim or move started from
                    val selClip = (sel as? Selection.Clip)?.let { s -> proj.clips.firstOrNull { it.id == s.id } }
                    val selSound = (sel as? Selection.Sound)?.let { s -> proj.audio.firstOrNull { it.id == s.id } }
                    val heldSound = (hit as? Hit.OnSound)?.let { h -> proj.audio.firstOrNull { it.id == h.id } }

                    var mode = Mode.PENDING
                    val vt = VelocityTracker()
                    var pointers = 1; var moved = false
                    val longPress = viewConfiguration.longPressTimeoutMillis
                    val slop = viewConfiguration.touchSlop
                    var regionAnchor = t
                    vt.addPosition(down.uptimeMillis, down.position)
                    while (true) {
                        val wait = if (mode == Mode.PENDING) (longPress - (System.currentTimeMillis() - downAt)).coerceAtLeast(1) else Long.MAX_VALUE
                        val e = withTimeoutOrNull(wait) { awaitPointerEvent() }
                        if (e == null) {
                            // held still: pick up a clip to move it, a sound to slide it, or start a region
                            when {
                                audioProject && onMain -> { mode = Mode.REGION; regionAnchor = t; ed.selection = Selection.Region(t, t); haptics?.longPress() }
                                hit is Hit.OnClip && !audioProject -> { mode = Mode.REORDER; reorder = hit.i to x; haptics?.longPress() }
                                heldSound != null -> { mode = Mode.MOVE_SOUND; ed.selection = Selection.Sound(heldSound.id); haptics?.longPress() }
                                else -> mode = Mode.SCRUB
                            }
                            continue
                        }
                        val pressed = e.changes.filter { it.pressed }
                        pointers = maxOf(pointers, pressed.size)
                        if (pressed.size >= 2 && (mode == Mode.PENDING || mode == Mode.PINCH || mode == Mode.SCRUB)) {
                            mode = Mode.PINCH
                            val zc = e.calculateZoom()
                            if (abs(zc - 1f) > 0.002f) { moved = true; ed.zoomed = true; zoom = (zoom * zc).coerceIn(4f * d / 1000f, 600f * d / 1000f) }
                            e.changes.forEach { it.consume() }
                            continue
                        }
                        if (pressed.isEmpty()) {
                            val v = vt.calculateVelocity()
                            when {
                                pointers >= 2 && !moved -> if (twoFingerUndo && ed.canUndo) { ed.undo(); haptics?.tick() }
                                mode == Mode.PENDING -> { e.changes.forEach { it.consume() }; when (hit) {
                                    is Hit.OnClip -> ed.selection = if (sel == Selection.Clip(proj.clips[hit.i].id)) null else Selection.Clip(proj.clips[hit.i].id)
                                    is Hit.OnSound -> ed.selection = if (sel == Selection.Sound(hit.id)) null else Selection.Sound(hit.id)
                                    is Hit.Join -> onTransition(hit.i)
                                    is Hit.Edge -> {}
                                    Hit.Empty -> { ed.selection = null; ed.tool = null }
                                } }
                                mode == Mode.SCRUB -> {
                                    // carries on at the finger's speed, slowing down (it never jumps)
                                    val start = ed.playhead.toFloat(); val vMs = -v.x / z0
                                    fling = scope.launch {
                                        AnimationState(start, vMs).animateDecay(exponentialDecay(frictionMultiplier = 1.4f)) {
                                            val to = value.toLong().coerceIn(0, dur); ed.playhead = to
                                            if (to == 0L || to == dur) cancelAnimation()
                                        }
                                    }
                                }
                                mode == Mode.TRIM || mode == Mode.MOVE_SOUND -> ed.endGesture()
                                mode == Mode.REORDER -> {
                                    val (from, fx) = reorder ?: (0 to 0f)
                                    val to = proj.clips.indices.count { i -> i != from && xOf(starts[i] + proj.clips[i].length() / 2) < fx }
                                    if (to != from) ed.edit { moveClip(from, to) }
                                    reorder = null
                                }
                                mode == Mode.FLICK -> {
                                    val c = selClip
                                    if (c != null && (abs(flickDy) > FLICK_DP * d || abs(v.y) > FLICK_SPEED)) {
                                        haptics?.tick()
                                        ed.deleteWithUndo("Clip deleted") { deleteClip(c.id) }
                                    }
                                    flickDy = 0f
                                }
                                mode == Mode.REGION -> {
                                    val r = ed.selection as? Selection.Region
                                    if (r != null && abs(r.to - r.from) < MIN_CLIP_MS) ed.selection = null
                                }
                                else -> {}
                            }
                            break
                        }
                        val c = e.changes.firstOrNull { it.id == down.id && it.pressed } ?: pressed.first()
                        vt.addPosition(c.uptimeMillis, c.position)
                        val dx = c.position.x - down.position.x; val dy = c.position.y - down.position.y
                        if (mode == Mode.PENDING && (abs(dx) > slop || abs(dy) > slop)) {
                            val vertical = abs(dy) > abs(dx)
                            mode = when {
                                hit is Hit.Edge -> Mode.TRIM
                                hit is Hit.OnClip && selClip?.id == proj.clips[hit.i].id && vertical && !audioProject -> Mode.FLICK
                                // up or down in a scrolling area: the area scrolls (nothing here was consumed, so it can)
                                vertical && scrollsVertically -> break
                                else -> Mode.SCRUB
                            }
                            moved = true
                        }
                        when (mode) {
                            Mode.SCRUB -> { ed.playhead = (ph0 - dx / z0).toLong().coerceIn(0, dur); ed.scrubbed = true }
                            Mode.TRIM -> {
                                val start = (hit as Hit.Edge).start
                                val dms = dx / z0
                                when (val s0 = sel) {
                                    is Selection.Clip -> selClip?.let { c0 -> ed.live { if (start) trimStart(c0.id, c0.inMs + (dms * c0.speed).toLong()) else trimEnd(c0.id, c0.outMs + (dms * c0.speed).toLong()) } }
                                    is Selection.Sound -> selSound?.let { s -> ed.live { if (start) trimAudioStart(s.id, s.inMs + (dms * s.speed).toLong()) else trimAudioEnd(s.id, s.outMs + (dms * s.speed).toLong()) } }
                                    is Selection.Region -> {
                                        val a = minOf(s0.from, s0.to); val b = maxOf(s0.from, s0.to)
                                        ed.selection = if (start) Selection.Region((a + dms.toLong()).coerceIn(0, b), b) else Selection.Region(a, (b + dms.toLong()).coerceIn(a, dur))
                                    }
                                    null -> {}
                                }
                            }
                            Mode.REORDER -> reorder = reorder?.copy(second = c.position.x)
                            Mode.MOVE_SOUND -> heldSound?.let { s -> ed.live { moveAudio(s.id, s.startMs + (dx / z0).toLong()) } }
                            Mode.REGION -> ed.selection = Selection.Region(regionAnchor, timeAt(c.position.x).coerceIn(0, dur))
                            Mode.FLICK -> {
                                val armed = abs(dy) > FLICK_DP * d
                                if (armed != (abs(flickDy) > FLICK_DP * d)) haptics?.tick()
                                flickDy = dy
                            }
                            else -> {}
                        }
                        if (mode != Mode.PENDING) c.consume()
                    }
                }
            },
    ) {
        val w = size.width
        val zz = zoom
        val ph = ed.playhead
        fun xOf(t: Long) = w / 2 + (t - ph) * zz
        val rulerPx = RULER.toPx(); val mainPx = mainHeight.toPx()
        val starts = p.clipStarts()
        val r = 8.dp.toPx()

        drawRuler(ph, zz, rulerPx, label, measurer, colors)

        // ---- the main track
        val top = rulerPx
        p.clips.forEachIndexed { i, c ->
            val x0 = xOf(starts[i]); val x1 = xOf(starts[i] + c.length())
            if (x1 < 0 || x0 > w) return@forEachIndexed
            val lifted = reorder?.first == i
            val fy = if ((ed.selection as? Selection.Clip)?.id == c.id) flickDy else 0f
            val (a, b) = clipEdges(i, x0, x1, p.clips.lastIndex, audioProject, density.density)
            val rect = Rect(a, top + fy, b, top + mainPx + fy)
            if (lifted) return@forEachIndexed // drawn last, under the finger
            drawClip(c, rect, r, thumbs[c.uri], waves[c.uri], audioProject, missing[c.uri] == true, zz, colors, measurer, label)
            if (fy != 0f) drawRoundRect(colors.error.copy(alpha = (abs(fy) / (FLICK_DP * density.density)).coerceIn(0f, 0.8f)), rect.topLeft, rect.size, CornerRadius(r))
        }
        // ---- sound lanes
        val laneTop = rulerPx + mainPx + TRACK_GAP.toPx()
        lanes.forEachIndexed { li, lane ->
            val y0 = laneTop + li * (LANE.toPx() + LANE_GAP.toPx())
            p.audio.filter { it.lane == lane }.forEach { s ->
                val x0 = xOf(s.startMs); val x1 = xOf(s.endMs())
                if (x1 < 0 || x0 > w) return@forEach
                drawSound(s, Rect(x0 + 1.dp.toPx(), y0, x1 - 1.dp.toPx(), y0 + LANE.toPx()), r, waves[s.uri], zz, colors, measurer, label)
            }
        }

        // ---- what's selected: an accent outline with trim handles at its edges
        when (val sel = ed.selection) {
            is Selection.Clip -> p.clips.indexOfFirst { it.id == sel.id }.takeIf { it >= 0 && reorder == null }?.let { i ->
                val (a, b) = clipEdges(i, xOf(starts[i]), xOf(starts[i] + p.clips[i].length()), p.clips.lastIndex, audioProject, density.density)
                drawSelection(Rect(a, top + flickDy, b, top + mainPx + flickDy), r, colors)
            }
            is Selection.Sound -> p.audio.firstOrNull { it.id == sel.id }?.let { s ->
                val y0 = laneTop + lanes.indexOf(s.lane) * (LANE.toPx() + LANE_GAP.toPx())
                drawSelection(Rect(xOf(s.startMs), y0, xOf(s.endMs()), y0 + LANE.toPx()), r, colors)
            }
            is Selection.Region -> {
                val a = xOf(minOf(sel.from, sel.to)); val b = xOf(maxOf(sel.from, sel.to))
                drawRect(colors.primary.copy(alpha = 0.22f), Offset(a, top), Size(b - a, mainPx))
                drawSelection(Rect(a, top, b, top + mainPx), 0f, colors)
            }
            null -> {}
        }

        // joins: a round transition button in the gap between clips (filled once a transition is set); drawn over the
        // selection, whose handle can reach into the gap
        if (!audioProject) for (i in 1 until p.clips.size) {
            val x = xOf(starts[i] + p.transitionAfter(i - 1).ms / 2)
            if (x < -40 || x > w + 40) continue
            val on = p.clips[i - 1].transition.kind != TransitionKind.CUT
            val cy = top + mainPx / 2; val br = JOIN_BUTTON.toPx(); val ic = 9.dp.toPx()
            drawCircle(if (on) colors.line else colors.button, br, Offset(x, cy))
            if (!on) drawCircle(colors.text.copy(alpha = 0.5f), br, Offset(x, cy), style = Stroke(1.dp.toPx()))
            translate(x - ic, cy - ic) { with(transitionIcon) { draw(Size(2 * ic, 2 * ic), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (on) colors.surface else colors.line)) } }
        }

        // ---- a clip being moved: lifted under the finger, with where it would land marked
        reorder?.let { (i, fx) ->
            val c = p.clips.getOrNull(i) ?: return@let
            val len = (c.length() * zz).coerceIn(56.dp.toPx(), 160.dp.toPx())
            val rect = Rect(fx - len / 2, top - 6.dp.toPx(), fx + len / 2, top + mainPx - 6.dp.toPx())
            val to = p.clips.indices.count { k -> k != i && xOf(starts[k] + p.clips[k].length() / 2) < fx }
            val others = p.clips.indices.filter { it != i }
            val markX = if (to >= others.size) xOf(p.clipStarts().let { s -> others.lastOrNull()?.let { s[it] + p.clips[it].length() } ?: 0L }) else xOf(starts[others[to]])
            drawLine(colors.primary, Offset(markX, top), Offset(markX, top + mainPx), 3.dp.toPx())
            drawClip(c, rect, r, thumbs[c.uri], waves[c.uri], audioProject, false, zz, colors, measurer, label)
            drawRoundRect(colors.primary, rect.topLeft, rect.size, CornerRadius(r), style = Stroke(2.dp.toPx()))
        }

        // ---- the playhead, fixed in the middle
        drawLine(colors.line, Offset(w / 2, rulerPx - 4.dp.toPx()), Offset(w / 2, size.height), 2.dp.toPx())
        drawCircle(colors.line, 4.dp.toPx(), Offset(w / 2, rulerPx - 4.dp.toPx()))
    }
}


/** Selects the next or previous clip ([d]) and puts the playhead at its start. */
private fun stepClip(ed: EditorState, d: Int): Boolean {
    val p = ed.project
    val from = (ed.selection as? Selection.Clip)?.let { s -> p.clips.indexOfFirst { it.id == s.id } }?.takeIf { it >= 0 }
    val i = p.stepClip(from, ed.playhead, d) ?: return false
    ed.selection = Selection.Clip(p.clips[i].id)
    ed.playhead = p.clipStarts()[i]
    return true
}
