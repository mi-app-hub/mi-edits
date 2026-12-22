// The timeline under the preview: a fixed playhead in the middle with the edit sliding under it. Drag to move through
// it (it carries on after a flick), pinch to zoom, tap a clip or sound to select it, drag a selected one's edges to trim
// it, hold a clip to move it along the main track, and flick a selected clip up or down off the track to delete it.
// The audio editor's one track is tall: hold and drag on it to select a region. A two-finger tap undoes.
// Everything that moves is read while drawing, so scrubbing and zooming redraw without recomposing.
package com.jlees.miedits.editor

import com.jlees.miedits.projects.keyMoments
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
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

private val RULER = 24.dp
private val LANE = 40.dp
/** A row of the Overlays lane, above the main track. */
private val OV_LANE = 52.dp // (a little under a clip's 64: the user, 2026-12-19, found 30 too thin)
/** How near the timeline's side a drag (a clip moved, a sound slid, a handle) starts it scrolling. */
private val EDGE_SCROLL = 56.dp
/** How far past the selected thing's first or last frame the finger goes, scrubbing, before the playhead leaves it. */
private val EDGE_HOLD = 24.dp
/** Lifting a finger slides it a little: the playhead's last [LIFT_MS] of movement, if under [LIFT_SLIP], is let go
 *  (it stays on the keyframe or edge it had caught, the user, 2026-12-16); and only a flick faster than [FLING_MIN]
 *  (per second) glides on after. */
private const val LIFT_MS = 150L
private val LIFT_SLIP = 12.dp
private val FLING_MIN = 300.dp
private val LANE_GAP = 6.dp
private val TRACK_GAP = 10.dp
/** A trimmed edge this near the playhead lands on it. */
private val TRIM_SNAP = 12.dp
/** Under a track whose clips or overlays have keyframes: their diamonds, outside the bars (a swipe along a clip never grabs one). */
private val KEY_STRIP = 16.dp
/**
 * The audio editor's main track in [room] (the timeline's whole area): room left for the ruler, a keyframe strip and two
 * layers whether or not there are any, so a first keyframe or layer never moves anything (the user, 2026-12-20: it was
 * as tall as it could be, centred, and shifted to make way; sized by its layers, a sound dragged onto a new lane moved
 * it under the finger and the drag let go, the audit 2026-12-20). More layers scroll. At most 200dp, at least a clip's 64.
 */
internal fun audioMainHeight(room: Dp): Dp =
    (room - RULER - KEY_STRIP - (TRACK_GAP + (LANE + LANE_GAP) * 2) - 8.dp).coerceIn(64.dp, 200.dp)
/**
 * Where the timeline's rows sit, top down: the ruler, [layers] overlay rows (each its lane and, while any overlay has
 * keyframes, their strip), the main track ([main] tall, with its strip while a clip has keyframes), then [lanes] sound
 * lanes. In dp, or px with [unit] the density ([main] given in the same). One place for the layout, the gestures and
 * the drawing, which each worked them out and had drifted before (the structure audit 2026-12-21). Pure.
 */
internal class TimelineRows(val main: Float, mainKeys: Boolean, val layers: Int, ovKeys: Boolean, val lanes: Int, unit: Float = 1f) {
    val ruler = RULER.value * unit
    val ovLane = OV_LANE.value * unit
    val ovKeys = if (ovKeys) KEY_STRIP.value * unit else 0f
    val mainKeys = if (mainKeys) KEY_STRIP.value * unit else 0f
    val lane = LANE.value * unit
    private val laneGap = LANE_GAP.value * unit
    private val gap = TRACK_GAP.value * unit
    /** One overlay row, its keyframes' strip and the gap under it. */
    val ovRow = ovLane + this.ovKeys + laneGap
    /** All the overlay rows, and the gap down to the main track. */
    val overlays = if (layers == 0) 0f else ovRow * layers + (gap - laneGap)
    val mainTop = ruler + overlays
    val laneTop = mainTop + main + this.mainKeys + gap
    /** From one sound lane's top to the next's. */
    val laneStep = lane + laneGap
    fun ovTop(i: Int) = ruler + i * ovRow
    fun laneY(j: Int) = laneTop + j * laneStep
    val height = mainTop + main + this.mainKeys + (if (lanes == 0) 0f else gap + laneStep * lanes)
}
/** The transition button's radius, and how near (dp) a finger has to be to press it. */
private val JOIN_BUTTON = 13.dp
/** An overlay's end bubble's radius (its row is thinner than a clip's). */
private val OV_BUBBLE = 12.dp
private const val JOIN_REACH = 24f
/**
 * How far (ms) a trimmed edge at [edge] moves for the finger's [ddx] px along the timeline: through [map], so it stays
 * under the finger across joins (a straight line drifted a gap at each), measured from the side of a cut's gap the edge
 * is drawn on ([end]: a sound's or overlay's end, on the near side). Pure.
 */
internal fun trimDelta(map: TimeMap, edge: Long, end: Boolean, ddx: Float): Float = map.t(map.x(edge.toFloat(), end) + ddx) - edge

/**
 * A trimmed edge at [edge] (ms, where it's drawn), dragged to [nowMs]: how far to move it to land on the [playhead] when
 * it's within [snapPx] of it at [pxPerMs], else null. In time, not on screen: a cut's gap draws one moment 22dp wide, so
 * measured on screen the snap sat a gap off on one side of it or the other (the audits, 2026-12-20). Pure.
 */
internal fun edgeSnap(nowMs: Float, edge: Long, playhead: Long, pxPerMs: Float, snapPx: Float): Long? =
    (playhead - edge).takeIf { abs(nowMs - playhead) * pxPerMs < snapPx }

/** How far (dp) or fast (dp/s) a selected clip has to be flicked off the track to delete it. */
private const val FLICK_DP = 72f
private const val FLICK_SPEED = 700f // (about what 1800 px/s was on a Pixel)

/**
 * Whether a selected clip flicked [dyPx] off the track, leaving at [vyPx] a second, is deleted: far enough, or fast and
 * half as far. The timeline sits in a scroll, so speed alone took an ordinary fling to scroll for a flick and deleted the
 * clip; its speed was in pixels too, a third as fast on a phone's screen (the audits, 2026-12-20). A video's only. Pure.
 */
internal fun flickDeletes(dyPx: Float, vyPx: Float, density: Float): Boolean =
    abs(dyPx) > FLICK_DP * density || (abs(dyPx) > FLICK_DP / 2 * density && abs(vyPx) > FLICK_SPEED * density)

private sealed interface Hit {
    data class Edge(val start: Boolean) : Hit
    data class OnClip(val i: Int) : Hit
    data class OnSound(val id: String) : Hit
    data class OnOverlay(val id: String) : Hit
    data class Join(val i: Int) : Hit
    /** The bubble at an end ([EndBubble]). */
    data class End(val id: String, val start: Boolean) : Hit
    /** A keyframe's diamond on what's selected ([id]), at [at] on the timeline. */
    data class Key(val id: String, val at: Long) : Hit
    data object Empty : Hit
}

/**
 * A transition bubble at an end (the user, 2026-12-19: "little transition bubbles on either side" of a clip, as between
 * two): the video's start and end, as far out from the first and last clip as a join is (always, as the joins'), and
 * an overlay's start and end on its row (always: none where another overlay on its row sits back to back). [icon]: its transition's (null: none). Where the drawing and the taps both find them. [aside]: how far (0..1) each clip's or overlay's own
 * bubbles have faded away, as they do while it's selected ([alpha]: what's left), leaving its trim handles clear.
 */
internal data class EndBubble(val id: String, val start: Boolean, val x: Float, val y: Float, val r: Float, val icon: String?, val alpha: Float = 1f)

internal fun endBubbles(p: Project, starts: List<Long>, xOf: (Long, Boolean) -> Float, mainCy: Float, rowCy: (Overlay) -> Float?, d: Float,
                        width: Float = Float.MAX_VALUE,
                        /** Each overlay row in time order (the drawing keeps them, made once per change). */
                        rows: Collection<List<Overlay>> = p.overlayRows().values,
                        aside: (String) -> Float = { 0f }): List<EndBubble> {
    if (p.kind == Kind.AUDIO) return emptyList()
    val out = ArrayList<EndBubble>()
    if (p.clips.isNotEmpty()) {
        val last = p.clips.lastIndex
        // (as far out as a join's from the clips either side of it: the middle of a gap's width; the user, 2026-12-19,
        // past the trim handles they floated too far away)
        val br = JOIN_BUTTON.value * d; val off = JOIN_GAP.value / 2 * d
        val (a0, b0) = p.ownSpan(0, starts); val a = clipEdges(xOf(a0, false), xOf(b0, true), d).first
        val (a1, b1) = p.ownSpan(last, starts); val b = clipEdges(xOf(a1, false), xOf(b1, true), d).second
        out += EndBubble(p.clips[0].id, true, a - off, mainCy, br, p.opening.kind.takeIf { it != TransitionKind.CUT }?.icon, 1f - aside(p.clips[0].id))
        out += EndBubble(p.clips[last].id, false, b + off, mainCy, br, p.closing.kind.takeIf { it != TransitionKind.CUT }?.icon, 1f - aside(p.clips[last].id))
    }
    val or = OV_BUBBLE.value * d; val ooff = JOIN_GAP.value / 2 * d
    // (an overlay's own icons: Rise is an arrow up, not one of the main track's)
    fun asKind(a: OverlayAnim) = if (a == OverlayAnim.NONE) null else a.icon
    // (each row's in time order: an overlay's bubble is checked against its neighbours alone, and one off screen is
    // skipped; against every overlay it grew with the square of them, every frame, the speed audit 2026-12-20)
    rows.forEach { row ->
        row.forEachIndexed { k, o ->
            val xi = xOf(o.startMs, false) - ooff; val xo = xOf(o.endMs, true) + ooff
            if (xo + or < 0f || xi - or > width) return@forEachIndexed
            val y = rowCy(o) ?: return@forEachIndexed
            // (always, as a clip's: shown only once set or selected, a new overlay had none to tap, and selected they fade)
            // (none where another overlay on its row sits: back to back, as captions are, a bubble covered its
            // neighbour's words and took its taps, the audit 2026-12-20)
            fun free(x: Float) = listOfNotNull(row.getOrNull(k - 1), row.getOrNull(k + 1)).none { xOf(it.startMs, false) - or < x && x < xOf(it.endMs, true) + or }
            if (free(xi)) out += EndBubble(o.id, true, xi, y, or, asKind(o.animIn), 1f - aside(o.id))
            if (free(xo)) out += EndBubble(o.id, false, xo, y, or, asKind(o.animOut), 1f - aside(o.id))
        }
    }
    return out
}

/**
 * Which of the timeline's pictures ([held], by their keys) [p] no longer uses: kept are each clip's file's frames, each
 * overlay's picture, each photo clip's own ([stillKeys]) and the one it shows meanwhile ([shown], by clip id; a clip
 * gone, its gone too). Pure.
 */
internal fun thumbsToDrop(held: Collection<String>, p: Project, stillKeys: Collection<String>, shown: Map<String, String>): Set<String> {
    val keep = (p.clips.map { it.uri } + p.overlays.filter { it.media }.map { it.uri } + stillKeys +
        shown.filterKeys { id -> p.clips.any { it.id == id } }.values).toSet()
    return held.filterTo(HashSet()) { it !in keep }
}

/** How far past a selected item's trim handle a finger still grabs it, and inside its edge. */
private val EDGE_REACH = 8.dp
private val EDGE_INSIDE = 16.dp

/** How much of a join's bubble shows ([aside]: each clip's 0..1 faded): none while a clip beside it is selected. */
internal fun joinAlpha(p: Project, i: Int, aside: (String) -> Float) = 1f - maxOf(aside(p.clips[i - 1].id), aside(p.clips[i].id))

/**
 * The selected clip's or overlay's transitions for screen readers (the bubbles are only tapped): its way in and out, a
 * clip's the joins beside it or the video's start and end.
 */
internal fun transitionActions(ed: EditorState): List<CustomAccessibilityAction> {
    val p = ed.project
    fun open(s: Selection) { ed.selection = s; ed.tool = Tool.TRANSITION }
    return when (val s = ed.selection) {
        is Selection.Overlay -> listOf(
            CustomAccessibilityAction("Transition in") { open(Selection.Edge(s.id, true)); true },
            CustomAccessibilityAction("Transition out") { open(Selection.Edge(s.id, false)); true })
        is Selection.Clip -> {
            val i = p.clips.indexOfFirst { it.id == s.id }
            if (i < 0 || ed.forSound) emptyList() else if (p.kind == Kind.AUDIO) listOfNotNull(
                // (an audio project's crossfades: its joins; its ends fade in and out in Sound)
                CustomAccessibilityAction("Crossfade before") { open(Selection.Join(p.clips[i - 1].id)); true }.takeIf { i > 0 },
                CustomAccessibilityAction("Crossfade after") { open(Selection.Join(s.id)); true }.takeIf { i < p.clips.lastIndex })
            else listOf(
                CustomAccessibilityAction("Transition in") { open(if (i == 0) Selection.Edge(s.id, true) else Selection.Join(p.clips[i - 1].id)); true },
                CustomAccessibilityAction("Transition out") { open(if (i == p.clips.lastIndex) Selection.Edge(s.id, false) else Selection.Join(s.id)); true })
        }
        else -> emptyList()
    }
}

/** The playhead [t] kept, or brought to the nearer edge of [from]..[to] when outside it (a frame inside the end). Pure. */
internal fun playheadInto(t: Long, from: Long, to: Long): Long = when {
    t < from -> from
    t >= to -> maxOf(from, to - 34)
    else -> t
}

private enum class Mode { PENDING, SCRUB, PINCH, TRIM, REORDER, REGION, MOVE_SOUND, MOVE_OVERLAY, FLICK, KEY }

@Composable
fun TimelineView(ed: EditorState, mainHeight: Dp, twoFingerUndo: Boolean, onTransition: (Int) -> Unit, modifier: Modifier = Modifier,
    /** In a scrolling area: an up-or-down drag that isn't flicking a clip away is left to it, to scroll. */
    scrollsVertically: Boolean = false,
    /** Where the main track is (its top and bottom, from the timeline's top): the scrolling area keeps it in view. */
    onMainTrack: (Dp, Dp) -> Unit = { _, _ -> },
    /** Where what's selected is (its row's top and bottom, from the timeline's top; the main track for a clip): a panel
     *  that keeps it in view moves the timeline up to show it. */
    onSelectedRow: (Dp, Dp) -> Unit = { _, _ -> },
    /** In a scrolling area: how far its top is down the timeline (px), where the ruler stays, over [rulerGround]. */
    pinnedTop: () -> Float = { 0f }, rulerGround: Color = Color.Transparent) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    // (enough laid-out labels kept for a frame's ruler, clip names and overlay words: 8 had them laid out again every frame)
    val measurer = rememberTextMeasurer(cacheSize = 64)
    // (the drawing's time map and clip starts, kept while the project and zoom stay the same)
    val drawMap = remember { arrayOfNulls<DrawMap>(1) }
    val drawStarts = remember { arrayOfNulls<Pair<Project, List<Long>>>(1) }
    val p = ed.project
    val audioProject = p.kind == Kind.AUDIO
    val lanes = remember(p.audio) { lanesOf(p) }
    val lanesNow by rememberUpdatedState(lanes) // the gesture below outlives this composition: it reads today's lanes
    val mainHeightNow by rememberUpdatedState(mainHeight)
    // the Overlays lane's rows, the top one first (drawn over the others in the picture)
    val layers = remember(p.overlays) { layersOf(p) }
    val layersNow by rememberUpdatedState(layers)
    // what the drawing below reads at every frame, worked out once per change (grouped, sorted and searched at every
    // frame of playback before, the speed audit 2026-12-21)
    val overlayRows = remember(p.overlays) { p.overlayRows() }
    val laneSounds = remember(p.audio) { p.audio.groupBy { it.lane } }
    val keyTimes = remember(p) { p.allKeyMoments() }
    // (a strip under the main track, and under each overlay row, while any of them has keyframes: the user, 2026-12-17)
    val mainKeys = if (p.clips.any { it.keys.isNotEmpty() }) KEY_STRIP else 0.dp
    val ovKeys = if (p.overlays.any { it.keys.isNotEmpty() }) KEY_STRIP else 0.dp
    val rows = TimelineRows(mainHeight.value, mainKeys > 0.dp, layers.size, ovKeys > 0.dp, lanes.size)
    val ovRowDp = rows.ovRow.dp
    val overlaysHeight = rows.overlays.dp
    val height = rows.height.dp
    val report by rememberUpdatedState(onMainTrack)
    // the gesture below outlives a composition: it calls today's callback, never the first one it saw
    val transitionNow by rememberUpdatedState(onTransition)
    // the selected clip's or overlay's bubbles fade away, leaving its trim handles clear, the one before's back (the
    // user, 2026-12-19: over the handles they were in the way; stepping aside or floating far out looked bad)
    val selItem = (ed.selection as? Selection.Clip)?.id ?: (ed.selection as? Selection.Overlay)?.id
    var asideId by remember { mutableStateOf<String?>(null) }; var wasId by remember { mutableStateOf<String?>(null) }
    val asideT = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(selItem) {
        if (selItem == asideId) return@LaunchedEffect
        wasId = asideId; asideId = selItem
        asideT.snapTo(0f); asideT.animateTo(1f, com.jlees.miedits.ui.common.Motion.enter(180))
    }
    val asideOf = { id: String -> when (id) { asideId -> asideT.value; wasId -> 1f - asideT.value; else -> 0f } }
    LaunchedEffect(overlaysHeight, mainHeight) { report(RULER + overlaysHeight, RULER + overlaysHeight + mainHeight) }
    val reportRow by rememberUpdatedState(onSelectedRow)
    val rowOf = when (val s = ed.selection) {
        is Selection.Sound -> p.audio.firstOrNull { it.id == s.id }?.let { a -> lanes.indexOf(a.lane).takeIf { it >= 0 } }?.let { j ->
            val t = rows.laneY(j).dp; t to t + LANE }
        is Selection.Overlay, is Selection.Edge -> p.overlays.firstOrNull { it.id == ((s as? Selection.Overlay)?.id ?: (s as Selection.Edge).id) }
            ?.let { o -> layers.indexOf(o.layer).takeIf { it >= 0 } }?.let { i -> val t = rows.ovTop(i).dp; t to t + OV_LANE + ovKeys }
        else -> null
    } ?: (rows.mainTop.dp to (rows.mainTop + rows.main + rows.mainKeys).dp)
    LaunchedEffect(rowOf) { reportRow(rowOf.first, rowOf.second) }

    // thumbnails along each video clip (per file, over all of it: a trim never decodes again), and waveforms for every
    // sound, loaded off the main thread as files come
    val thumbs = remember { mutableStateMapOf<String, List<Pair<Long, ImageBitmap>>>() }
    val missing = remember { mutableStateMapOf<String, Boolean>() }
    val files = remember(p.clips) { p.clips.distinctBy { it.uri }.map { Triple(it.uri, it.sourceMs, it.hasVideo) } }
    // photos: one picture each, drawn with its edits (so a look or crop shows on the timeline too)
    val stills = remember(p.clips) { p.clips.filter { it.still } }
    // each clip's picture key, worked out once per change rather than on every frame drawn
    val keys = remember(p.clips) { p.clips.associate { it.id to thumbKey(it) } }
    // the picture a photo clip showed last: kept up while its new one is drawn, so the tile never goes blank
    val shownStill = remember { mutableStateMapOf<String, String>() }
    val adjusting = ed.adjusting
    // from each file's preview copy once it's made (a whole picture every 10 frames, small: quick, and the colours the
    // preview shows), the file itself till then. A phone's 4K HDR file, read while the preview's player had the decoder,
    // gave nothing, and the emulator's decoder hangs on it: nothing kept then, so it's tried again from the copy (the
    // user, 2026-12-16: the timeline's pictures never came)
    val copies = files.map { com.jlees.miedits.media.Proxies.ready[it.first] }
    // (an overlay's file gone shows as a clip's does, Missing, with Relink in its More: the audit 2026-12-20)
    val overlayUris = remember(p.overlays) { p.overlays.filter { it.media }.map { it.uri }.distinct() }
    LaunchedEffect(overlayUris) { overlayUris.forEach { u -> if (u !in missing) missing[u] = !withContext(Dispatchers.IO) { MediaFiles.reachable(ctx, u) } } }
    LaunchedEffect(files, copies) {
        files.forEachIndexed { i, (uri, sourceMs, hasVideo) ->
            if (uri !in missing) missing[uri] = !withContext(Dispatchers.IO) { MediaFiles.reachable(ctx, uri) }
            if (hasVideo && !audioProject && uri !in thumbs && p.clips.none { it.still && it.uri == uri }) withContext(Dispatchers.IO) {
                MediaFiles.frames(ctx, copies[i] ?: com.jlees.miedits.media.Proxies.copyOf(ctx, uri) ?: uri, thumbTimes(sourceMs), 160)
            }.takeIf { it.isNotEmpty() }?.let { f -> thumbs[uri] = f.map { (at, b) -> at to b.asImageBitmap() } }
        }
    }
    // photos drawn with their edits: not on every slider tick (each is a full render and a file written), only once the
    // finger lifts
    LaunchedEffect(stills, adjusting) {
        if (adjusting) return@LaunchedEffect
        stills.forEach { c ->
            val key = thumbKey(c)
            if (key !in thumbs) withContext(Dispatchers.IO) {
                com.jlees.miedits.photo.PhotoRender.baked(ctx, c, maxEdge = 480)?.let { f -> android.graphics.BitmapFactory.decodeFile(f.path) }
            }?.let { thumbs[key] = listOf(0L to it.asImageBitmap()) }
            // the one it replaces goes (the map would otherwise keep a picture for every look the photo ever wore), but
            // only once the new one is there: a picture that failed to render leaves the old one showing
            if (key in thumbs) {
                shownStill[c.id]?.takeIf { it != key }?.let { thumbs.remove(it) }
                shownStill[c.id] = key
            }
        }
    }
    fun pictureOf(c: Clip) = thumbs[keys[c.id] ?: c.uri] ?: if (c.still) shownStill[c.id]?.let { thumbs[it] } else null
    // every sound the timeline draws: an audio project's clips, a video clip's own sound (until it's detached), the lanes
    val soundUris = remember(p) {
        (p.clips.filter { audioProject || (it.hasAudio && !it.audioDetached) }.map { it.uri } + p.audio.map { it.uri } +
            p.overlays.filter { it.kind == OverlayKind.VIDEO && it.hasAudio }.map { it.uri }).distinct()
    }
    // a picture for each photo and video over the video
    val overlayFiles = remember(p.overlays) { p.overlays.filter { it.media }.map { it.uri to (it.kind == OverlayKind.VIDEO) }.distinct() }
    LaunchedEffect(overlayFiles) {
        overlayFiles.forEach { (uri, isVideo) ->
            if (uri !in thumbs) withContext(Dispatchers.IO) {
                if (isVideo) MediaFiles.frame(ctx, uri, 0, 120) else com.jlees.miedits.photo.PhotoRender.decode(ctx, uri, 160)
            }?.let { thumbs[uri] = listOf(0L to it.asImageBitmap()) }
        }
    }
    val waves = rememberWaves(soundUris)
    // pictures of files no clip or overlay uses any more let go (kept, they held a deleted clip's frames, about 1.4 MB a
    // file, for as long as the editor was open; Undo brings them back from MediaFiles' own cache; the speed audit 2026-12-21)
    LaunchedEffect(files, overlayFiles, keys) {
        shownStill.keys.filter { id -> p.clips.none { it.id == id } }.forEach { shownStill.remove(it) }
        thumbsToDrop(thumbs.keys.toList(), p, keys.values, shownStill).forEach { thumbs.remove(it) }
    }

    // the item being dragged by its handle, held still where it was grabbed
    var fling by remember { mutableStateOf<Job?>(null) }
    // Play stops a fling still gliding: its every frame would be a seek, and nothing would play until it stopped
    LaunchedEffect(ed.playing) { if (ed.playing) fling?.cancel() }
    var reorder by remember { mutableStateOf<Pair<Int, Float>?>(null) } // clip index, finger x
    var flickDy by remember { mutableFloatStateOf(0f) }
    // ---- a clip being moved: the others slide, as the finger goes, to where they'd be with it dropped there
    // (each clip's offset from its own place, px; springing to its new one whenever the drop point changes)
    val slide = remember { mutableStateMapOf<String, androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>>() }
    val dropAt = reorder?.let { (from, fx) ->
        val z = ed.zoom * density.density; val map = TimeMap(p, z, with(density) { JOIN_GAP.toPx() })
        val w = ed.timelineWidthPx.toFloat(); val px0 = map.x(ed.playhead.toFloat()); val starts = p.clipStarts()
        dropIndex(p, from, fx) { t -> w / 2 + map.x(t.toFloat()) - px0 } to starts
    }?.first
    LaunchedEffect(dropAt, reorder?.first) {
        val from = reorder?.first
        if (from == null || dropAt == null) { slide.values.forEach { it.snapTo(0f) }; return@LaunchedEffect }
        val z = ed.zoom * density.density; val gap = with(density) { JOIN_GAP.toPx() }
        val now = TimeMap(p, z, gap); val moved = p.moveClip(from, dropAt); val then = TimeMap(moved, z, gap)
        val startsNow = p.clipStarts(); val startsThen = moved.clipStarts()
        p.clips.forEachIndexed { i, c ->
            if (i == from) return@forEachIndexed
            val j = moved.clips.indexOfFirst { it.id == c.id }
            val target = then.x(moved.ownSpan(j, startsThen).first.toFloat()) - now.x(p.ownSpan(i, startsNow).first.toFloat())
            val a = slide.getOrPut(c.id) { androidx.compose.animation.core.Animatable(0f) }
            launch { a.animateTo(target, com.jlees.miedits.ui.common.Motion.spatial()) }
        }
    }

    val colors = TimelineColors(
        track = ui.cs.surfaceContainerHighest, line = ui.cs.onSurface, primary = ui.cs.primary, onPrimary = ui.cs.onPrimary,
        text = ui.cs.onSurfaceVariant, music = ui.cs.tertiaryContainer, onMusic = ui.cs.onTertiaryContainer,
        voice = ui.cs.secondaryContainer, onVoice = ui.cs.onSecondaryContainer, detached = ui.cs.primaryContainer, onDetached = ui.cs.onPrimaryContainer,
        error = ui.cs.errorContainer, wave = ui.cs.onSurfaceVariant, surface = ui.cs.surface, button = ui.cs.surfaceContainerHigh,
    )
    // each join shows its own transition's icon (the one its panel shows); a cut is a plain line
    // (and an overlay's way in or out its own: by icon name)
    val joinIcons = (TransitionKind.entries.filter { it != TransitionKind.CUT }.map { it.icon } + OverlayAnim.entries.filter { it != OverlayAnim.NONE }.map { it.icon })
        .distinct().associateWith { name -> androidx.compose.ui.res.painterResource(com.jlees.miedits.ui.common.SymbolRes[name] ?: com.jlees.miedits.R.drawable.sym_swap_horiz) }
    val label = TextStyle(color = ui.cs.onSurfaceVariant, fontSize = 11.sp, fontFamily = ui.font, fontWeight = FontWeight.W600)

    Canvas(
        modifier.fillMaxWidth().height(height)
            .onSizeChanged { ed.timelineWidthPx = it.width }
            .semantics {
                // what it is, not where the playhead is (that changes every frame; the name bar shows it)
                contentDescription = "Timeline, ${if (p.clips.size == 1) "1 clip" else "${p.clips.size} clips"}, ${clock(p.duration())} long"
                // screen readers can't drag or tap a clip: step through the clips (selecting each) and the time instead
                customActions = listOf(
                    CustomAccessibilityAction("Next clip") { stepClip(ed, 1) },
                    CustomAccessibilityAction("Previous clip") { stepClip(ed, -1) },
                    // the sounds and the text, stickers and pictures over the video, which can't be tapped by ear either
                    CustomAccessibilityAction("Next sound or overlay") { stepLayer(ed, 1) },
                    CustomAccessibilityAction("Previous sound or overlay") { stepLayer(ed, -1) },
                    CustomAccessibilityAction("Forward 1 second") { ed.playhead = (ed.playhead + 1000).coerceAtMost(ed.project.duration()); true },
                    CustomAccessibilityAction("Back 1 second") { ed.playhead = (ed.playhead - 1000).coerceAtLeast(0); true },
                ) + transitionActions(ed) + moveActions(ed)
            }
            .pointerInput(ed, twoFingerUndo) {
                val d = density.density
                val rulerPx = RULER.toPx()
                val ovLanePx = OV_LANE.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downAt = System.currentTimeMillis()
                    val lanes = lanesNow
                    val layers = layersNow
                    val proj = ed.project
                    // (read live: a key, it restarted the gesture under a finger that was down, and the drag let go)
                    val mainPx = mainHeightNow.toPx()
                    // (the rows as the layout and the drawing have them, in px)
                    val rows = TimelineRows(mainPx, proj.clips.any { it.keys.isNotEmpty() }, layers.size, proj.overlays.any { it.keys.isNotEmpty() }, lanes.size, 1.dp.toPx())
                    val ovKeysPx = rows.ovKeys
                    val ovRowPx = rows.ovRow
                    val ovPx = rows.overlays
                    val mainTop = rows.mainTop
                    fling?.cancel()
                    val starts = proj.clipStarts()
                    val dur = proj.duration()
                    val w = size.width.toFloat()
                    val z0 = ed.zoom * d
                    val ph0 = ed.playhead
                    // (where each moment is: a transition's gap crossed in its time: TimeMap)
                    val map = TimeMap(proj, z0, JOIN_GAP.toPx())
                    val px0 = map.x(ph0.toFloat())
                    fun timeAt(x: Float) = map.t(x - w / 2 + px0).toLong()
                    fun xOf(t: Long, left: Boolean = false) = w / 2 + map.x(t.toFloat(), left) - px0
                    // (on the ruler, pinned where the area's top is: it's the ruler, nothing under it)
                    val pin = pinnedTop()
                    val y = down.position.y.let { if (pin > 0f && it >= pin && it < pin + rulerPx) -1f else it }; val x = down.position.x
                    val onMain = y >= mainTop && y < mainTop + mainPx
                    val layer = if (y >= rulerPx && y < rulerPx + ovPx) layers.getOrNull(((y - rulerPx) / ovRowPx).toInt()) else null
                    val laneIndex = if (y >= rows.laneTop) ((y - rows.laneTop) / rows.laneStep).toInt() else -1
                    val laneId = lanes.getOrNull(laneIndex)
                    val t = timeAt(x)
                    // what the finger came down on: a selected item's edge first, then a join, then what's under it
                    val sel = ed.selection
                    // the handles sit just outside what's selected: a finger on one, or just inside its edge, grabs it
                    val hw = HANDLE.toPx() + EDGE_REACH.toPx(); val inside = EDGE_INSIDE.toPx()
                    // (the selected thing's bubbles have faded out of the way of its handles)
                    val selItem = (sel as? Selection.Clip)?.id ?: (sel as? Selection.Overlay)?.id
                    val aside = { id: String -> if (id == selItem) 1f else 0f }
                    fun edgeAt(a: Float, b: Float): Hit? = when { x in (a - hw)..(a + inside) -> Hit.Edge(true); x in (b - inside)..(b + hw) -> Hit.Edge(false); else -> null }
                    val edge: Hit? = when (sel) {
                        is Selection.Clip -> proj.clips.indexOfFirst { it.id == sel.id }.takeIf { it >= 0 && onMain }?.let { i ->
                            val (s0, s1) = proj.ownSpan(i, starts)
                            val (a, b) = clipEdges(xOf(s0), xOf(s1, left = true), d)
                            edgeAt(a, b)
                        }
                        is Selection.Sound -> proj.audio.firstOrNull { it.id == sel.id }?.takeIf { it.lane == laneId }?.let { s -> edgeAt(xOf(s.startMs), xOf(s.endMs(), left = true)) }
                        is Selection.Overlay -> proj.overlays.firstOrNull { it.id == sel.id }?.takeIf { layer != null && it.layer == layer }?.let { o -> edgeAt(xOf(o.startMs), xOf(o.endMs, left = true)) }
                        is Selection.Region -> if (!onMain) null else edgeAt(xOf(minOf(sel.from, sel.to)), xOf(maxOf(sel.from, sel.to)))
                        is Selection.Join, is Selection.Edge -> null
                        null -> null
                    }
                    // the transition button in the gap between two clips
                    fun joinWithin(reach: Float) = if (!onMain || ed.forSound) null else (1 until proj.clips.size).firstOrNull { i ->
                        if (joinAlpha(proj, i, aside) < 0.5f) return@firstOrNull false
                        val bx = w / 2 + map.joinX(proj.ownSpan(i, starts).first) - px0; val by = mainTop + mainPx / 2
                        kotlin.math.hypot(x - bx, y - by) < reach * d
                    }?.let { Hit.Join(it - 1) }
                    // a keyframe's diamond, in its strip under the clip or overlay (never on the bar itself, so a swipe along a
                    // clip doesn't catch one; the user, 2026-12-17): held and dragged, it moves in time; the selected one's only
                    // (the others show, and can't be moved by accident)
                    val selId = (sel as? Selection.Clip)?.id ?: (sel as? Selection.Overlay)?.id
                    val keyHit: Hit? = run {
                        val ids: List<String> = when {
                            rows.mainKeys > 0f && y >= mainTop + mainPx - 2 * d && y < mainTop + mainPx + rows.mainKeys + 4 * d -> proj.clips.filter { it.id == selId && it.keys.isNotEmpty() }.map { it.id }
                            ovKeysPx > 0f && layer != null && (y - rulerPx - layers.indexOf(layer) * ovRowPx) >= ovLanePx - 2 * d ->
                                proj.overlays.filter { it.id == selId && it.layer == layer && it.keys.isNotEmpty() }.map { it.id }
                            else -> return@run null
                        }
                        ids.flatMap { id -> proj.keyMoments(id).map { id to it } }.minByOrNull { abs(xOf(it.second) - x) }
                            ?.takeIf { abs(xOf(it.second) - x) < 16 * d }?.let { (id, at) -> Hit.Key(id, at) }
                    }
                    // a bubble at an end: the video's start or end, or an overlay's
                    val endHit = endBubbles(proj, starts, ::xOf, mainTop + mainPx / 2, { o -> layers.indexOf(o.layer).takeIf { it >= 0 }?.let { rulerPx + it * ovRowPx + ovLanePx / 2 } }, d, aside = aside)
                        .firstOrNull { it.alpha > 0.5f && kotlin.math.hypot(x - it.x, y - it.y) < it.r + 4 * d }?.let { Hit.End(it.id, it.start) }
                    // (a selected thing's edge first: its bubbles stand clear of it)
                    // what's under the finger, the selected thing's edges and the bubbles aside
                    val under: Hit = when {
                        onMain -> proj.clipIndexAt(t).takeIf { it >= 0 }?.let { Hit.OnClip(it) } ?: Hit.Empty
                        laneId != null -> proj.audio.firstOrNull { it.lane == laneId && t in it.startMs..it.endMs() }?.let { Hit.OnSound(it.id) } ?: Hit.Empty
                        layer != null -> proj.overlays.firstOrNull { it.layer == layer && t in it.startMs..it.endMs }?.let { Hit.OnOverlay(it.id) } ?: Hit.Empty
                        else -> Hit.Empty
                    }
                    // (another overlay's own bar wins over a bubble at its edge)
                    val bubble = endHit?.takeUnless { b -> under is Hit.OnOverlay && (b as? Hit.End)?.id != under.id }
                    val hit: Hit = keyHit ?: edge ?: bubble ?: joinWithin(JOIN_BUTTON.value + 2f) ?: joinWithin(JOIN_REACH) ?: under
                    // what a trim or move started from
                    val selClip = (sel as? Selection.Clip)?.let { s -> proj.clips.firstOrNull { it.id == s.id } }
                    val selSound = (sel as? Selection.Sound)?.let { s -> proj.audio.firstOrNull { it.id == s.id } }
                    val heldSound = (hit as? Hit.OnSound)?.let { h -> proj.audio.firstOrNull { it.id == h.id } }
                    val selOverlay = (sel as? Selection.Overlay)?.let { s -> proj.overlays.firstOrNull { it.id == s.id } }
                    val heldOverlay = (hit as? Hit.OnOverlay)?.let { h -> proj.overlays.firstOrNull { it.id == h.id } }

                    var mode = Mode.PENDING
                    val vt = VelocityTracker()
                    var pointers = 1; var moved = false
                    val longPress = viewConfiguration.longPressTimeoutMillis
                    val slop = viewConfiguration.touchSlop
                    var regionAnchor = t
                    var keyAt = (hit as? Hit.Key)?.at ?: 0L // where the keyframe being moved is now
                    var trimSnapped = false // a trimmed edge on the playhead (its tick once)
                    var rowWant: Int? = null // the row a held overlay is being dragged to (null: its own)
                    vt.addPosition(down.uptimeMillis, down.position)
                    var heldStill = false // held on a trim handle or a transition: still theirs, waiting for the move
                    // two fingers: how far they've zoomed and slid all told (a slow pinch moves little each event)
                    var pinchZoom = 1f; var pinchPan = 0f
                    var ended = false
                    // dragging something to the timeline's edge scrolls it (the playhead moves on under the finger): how
                    // far it has, in px along the timeline from where it was when the finger came down
                    var scrollPx = 0f; var lastX = x; var lastDx = 0f; var lastDy = 0f
                    val trail = ArrayDeque<Pair<Long, Long>>() // (when, where) the playhead was put, scrubbing: LIFT_MS
                    val edgePx = EDGE_SCROLL.toPx()
                    fun dragging() = mode == Mode.TRIM || mode == Mode.REORDER || mode == Mode.MOVE_SOUND || mode == Mode.MOVE_OVERLAY || mode == Mode.REGION || mode == Mode.KEY
                    fun atEdge() = dragging() && (lastX < edgePx || lastX > w - edgePx)
                    // what a drag does with the finger at [cx] ([dx], [dy] from where it came down), the timeline scrolled
                    // [scrollPx] meanwhile: everything is worked out from where it was at the start, so it's added on
                    fun drag(cx: Float, dx: Float, dy: Float) {
                        val ddx = dx + scrollPx
                        when (mode) {
                            // (scrubbing pauses: the player chasing the finger frame by frame showed nothing until it stopped)
                            Mode.SCRUB -> {
                                ed.playing = false; ed.scrubbing = true
                                val t = timeAt(w / 2 - dx).coerceIn(0, dur)
                                // the selected thing's keyframes hold the playhead as it passes (a tick as it lands): easy to
                                // land on one to change it, rather than guessing (the user, 2026-12-15)
                                val id = (ed.selection as? Selection.Clip)?.id ?: (ed.selection as? Selection.Overlay)?.id
                                val k = id?.let { ed.project.keyMoments(it) }?.minByOrNull { abs(map.x(it.toFloat()) - map.x(t.toFloat())) }
                                val onKey = k != null && abs(map.x(k.toFloat()) - map.x(t.toFloat())) < 10.dp.toPx()
                                // and its first and last frames hold it a little way on, so it stops at its edge rather than
                                // running into the next clip (the user, 2026-12-16)
                                val span = selectedSpan(proj, sel)
                                val edge = if (onKey) null else span?.let { (a, b) -> map.heldAt(px0 - dx, a, b, EDGE_HOLD.toPx()) }?.coerceIn(0, dur)
                                val now = if (onKey) k!! else edge ?: t
                                if ((onKey || edge != null) && ed.playhead != now) haptics?.tick()
                                ed.playhead = now
                                trail.addLast(android.os.SystemClock.uptimeMillis() to now); while (trail.size > 24) trail.removeFirst()
                            }
                            Mode.KEY -> {
                                // the keyframe follows the finger, kept within what it's on and between its neighbours;
                                // the playhead with it, so the preview shows that moment
                                val k = hit as Hit.Key
                                keyOwner(ed.project, k.id).let { if (ed.selection != it) ed.selection = it }
                                val to = map.t(down.position.x + ddx - w / 2 + px0).toLong()
                                ed.project.moveKey(k.id, keyAt, to)?.let { (moved, landed) ->
                                    ed.live { moved }; keyAt = landed; ed.playhead = landed
                                }
                            }
                            Mode.TRIM -> {
                                val start = (hit as Hit.Edge).start
                                // the edge dragged near the playhead lands on it, with a tick (the user, 2026-12-17)
                                val edge0: Long? = (sel as? Selection.Region)?.let { r -> if (start) minOf(r.from, r.to) else maxOf(r.from, r.to) }
                                    ?: selectedSpan(proj, sel)?.let { (a, b) -> if (start) a else b }
                                // (a sound's or overlay's end is drawn and held on the near side of a cut's gap: measured
                                // from the far side, it jumped a gap ahead of the finger, the audit 2026-12-20)
                                val endSide = !start && (sel is Selection.Sound || sel is Selection.Overlay)
                                // (the snap from where the edge is drawn: a clip's own stretch, its end on a cut's near
                                // side; from the cut, its snap sat a gap off the playhead, the audit 2026-12-20)
                                val clipI = selClip?.let { proj.clips.indexOf(it) }?.takeIf { sel is Selection.Clip && it >= 0 }
                                val drawn = clipI?.let { i -> proj.ownSpan(i, starts).let { (a, b) -> if (start) a else b } } ?: edge0
                                // (a sound's, an overlay's or a region's edge through the time map: a straight line from it
                                // drifted off the finger by a join's gap at every join it crossed, the audit 2026-12-20; a
                                // clip's edge moves within its own stretch)
                                val mapped = edge0?.let { trimDelta(map, it, endSide, ddx) }
                                val nowMs = if (clipI != null) drawn?.let { it + ddx / z0 } else mapped?.let { edge0!! + it }
                                val snapTo = if (drawn != null && nowMs != null) edgeSnap(nowMs, drawn, ed.playhead, z0, TRIM_SNAP.toPx()) else null
                                val onPlayhead = snapTo != null
                                if (onPlayhead && !trimSnapped) haptics?.tick()
                                trimSnapped = onPlayhead
                                val dms = snapTo?.toFloat() ?: (ddx / z0)
                                val dmap = snapTo?.toFloat() ?: mapped ?: dms
                                when (val s0 = sel) {
                                    is Selection.Clip -> selClip?.let { c0 -> ed.live { if (start) trimStart(c0.id, c0.inMs + (dms * c0.speed).toLong()) else trimEnd(c0.id, c0.outMs + (dms * c0.speed).toLong()) } }
                                    is Selection.Sound -> selSound?.let { s -> ed.live { if (start) trimAudioStart(s.id, s.inMs + (dmap * s.speed).toLong()) else trimAudioEnd(s.id, s.outMs + (dmap * s.speed).toLong()) } }
                                    is Selection.Overlay -> selOverlay?.let { o -> ed.live { if (start) trimOverlayStart(o.id, o.startMs + dmap.toLong()) else trimOverlayEnd(o.id, o.endMs + dmap.toLong()) } }
                                    is Selection.Region -> {
                                        val a = minOf(s0.from, s0.to); val b = maxOf(s0.from, s0.to)
                                        ed.selection = if (start) Selection.Region((a + dmap.toLong()).coerceIn(0, b), b) else Selection.Region(a, (b + dmap.toLong()).coerceIn(a, dur))
                                    }
                                    is Selection.Join, is Selection.Edge, null -> {}
                                }
                            }
                            Mode.REORDER -> reorder = reorder?.copy(second = cx)
                            // along in time, and up or down a lane per lane's height moved (past the last, a new lane);
                            // worked out from where it was held, so a sound it passed over is never moved (the user, 2026-12-20)
                            Mode.MOVE_SOUND -> heldSound?.let { s ->
                                val lane = laneTarget(lanes, s.lane, Math.round(dy / rows.laneStep))
                                ed.liveFromStart { moveAudio(s.id, timeAt(xOf(s.startMs) + ddx), lane) }
                            }
                            // along in time, and up or down a row per row's height moved: in front of or behind what's
                            // on the others (the rows go top first; Forward and Backward were buttons, the user, 2026-12-19)
                            Mode.MOVE_OVERLAY -> heldOverlay?.let { o ->
                                // the rows as they were when it was held (top first): a row's height moved is one row on
                                // screen; past the top a new row above it, past the bottom one under them all; alone on its
                                // row, a new one beside it is no move at all
                                val want = overlayRowTarget(layers, o.layer, Math.round(dy / ovRowPx), alone = proj.overlays.count { it.layer == o.layer } == 1)
                                if (want != rowWant) { rowWant = want; haptics?.tick() }
                                val start = timeAt(xOf(o.startMs) + ddx)
                                ed.liveFromStart { if (want == null) moveOverlay(o.id, start) else placeOverlay(o.id, start, want) }
                            }
                            Mode.REGION -> ed.selection = Selection.Region(regionAnchor, timeAt(cx + scrollPx).coerceIn(0, dur))
                            Mode.FLICK -> {
                                val armed = abs(dy) > FLICK_DP * d
                                if (armed != (abs(flickDy) > FLICK_DP * d)) haptics?.tick()
                                flickDy = dy
                            }
                            else -> {}
                        }
                    }
                    try { while (true) {
                        val wait = when {
                            mode == Mode.PENDING && !heldStill -> (longPress - (System.currentTimeMillis() - downAt)).coerceAtLeast(1)
                            atEdge() -> 16L // held at the edge: it scrolls on a frame at a time, the finger still
                            else -> Long.MAX_VALUE
                        }
                        val e = withTimeoutOrNull(wait) { awaitPointerEvent() }
                        if (e == null && atEdge()) {
                            // faster the further into the edge, up to about two screen-widths a second
                            val depth = (if (lastX < edgePx) edgePx - lastX else lastX - (w - edgePx)) / edgePx
                            val step = (if (lastX < edgePx) -1f else 1f) * depth.coerceIn(0.15f, 1f) * w * 0.03f
                            val to = (px0 + scrollPx + step).coerceIn(map.x(0f), map.x(dur.toFloat()))
                            if (to != px0 + scrollPx) { scrollPx = to - px0; ed.playhead = map.t(to).toLong().coerceIn(0, dur); drag(lastX, lastDx, lastDy) }
                            continue
                        }
                        if (e == null) {
                            // held still: pick up a clip to move it, a sound to slide it, or start a region
                            when {
                                // a slow, careful trim starts with the finger still on the handle: it stays a trim
                                hit is Hit.Edge || hit is Hit.Join || hit is Hit.End || hit is Hit.Key -> heldStill = true
                                audioProject && onMain -> { mode = Mode.REGION; regionAnchor = t; ed.selection = Selection.Region(t, t); haptics?.longPress() }
                                hit is Hit.OnClip && !audioProject -> { mode = Mode.REORDER; reorder = hit.i to x; haptics?.longPress() }
                                heldSound != null -> { mode = Mode.MOVE_SOUND; ed.selection = Selection.Sound(heldSound.id); haptics?.longPress() }
                                heldOverlay != null -> { mode = Mode.MOVE_OVERLAY; ed.selection = Selection.Overlay(heldOverlay.id); haptics?.longPress() }
                                else -> mode = Mode.SCRUB
                            }
                            continue
                        }
                        val pressed = e.changes.filter { it.pressed }
                        pointers = maxOf(pointers, pressed.size)
                        if (pressed.size >= 2 && (mode == Mode.PENDING || mode == Mode.PINCH || mode == Mode.SCRUB)) {
                            // (a scrub turned pinch lets go of scrubbing: left on, the scrub picture stayed over the
                            // preview while it played, the audit 2026-12-20)
                            if (mode == Mode.SCRUB) ed.scrubbing = false
                            mode = Mode.PINCH
                            val zc = e.calculateZoom()
                            pinchZoom *= zc; pinchPan += e.calculatePan().getDistance()
                            if (abs(pinchZoom - 1f) > 0.03f || pinchPan > slop) moved = true
                            if (zc != 1f) ed.zoom = (ed.zoom * zc).coerceIn(MIN_ZOOM, MAX_ZOOM)
                            e.changes.forEach { it.consume() }
                            continue
                        }
                        if (pressed.isEmpty()) {
                            val v = vt.calculateVelocity()
                            ended = true
                            when {
                                // a two-finger tap: quick, and neither finger slid or pinched (a pan, a slow pinch or a
                                // resting palm undid the last edit); a hold or move that a second finger touched ends as itself
                                mode == Mode.PINCH && !moved && System.currentTimeMillis() - downAt < longPress -> if (twoFingerUndo && ed.canUndo) { ed.undo(); haptics?.tick() }
                                // (a tap on a selected thing's edge, not dragged, is a tap on what's there: its reach
                                // runs past the edge, over a neighbour)
                                mode == Mode.PENDING -> { e.changes.forEach { it.consume() }; when (val hit = if (hit is Hit.Edge) under else hit) {
                                    // (with a panel open a tap never lets go of what it's for: the timeline behind it stays
                                    // usable, the user, 2026-12-15; another thing tapped is picked, its panel following)
                                    is Hit.OnClip -> {
                                        ed.selection = if (sel == Selection.Clip(proj.clips[hit.i].id) && ed.tool == null) null else Selection.Clip(proj.clips[hit.i].id)
                                        // picked with the playhead outside it: the playhead to its nearer edge, so the preview
                                        // shows the clip being edited (framing it showed another clip's frame, the user, 2026-12-15)
                                        if (ed.selection != null) { val a = proj.clipStarts()[hit.i]; ed.playhead = playheadInto(ed.playhead, a, a + proj.clips[hit.i].length()) }
                                    }
                                    is Hit.OnSound -> ed.selection = if (sel == Selection.Sound(hit.id) && ed.tool == null) null else Selection.Sound(hit.id)
                                    is Hit.OnOverlay -> {
                                        ed.selection = if (sel == Selection.Overlay(hit.id) && ed.tool == null) null else Selection.Overlay(hit.id)
                                        if (ed.selection != null) proj.overlays.firstOrNull { it.id == hit.id }?.let { o -> ed.playhead = playheadInto(ed.playhead, o.startMs, o.endMs) }
                                    }
                                    is Hit.Join -> transitionNow(hit.i)
                                    // (its panel, as a join's: the kind and how long)
                                    is Hit.End -> { ed.selection = Selection.Edge(hit.id, hit.start); ed.tool = Tool.TRANSITION }
                                    is Hit.Key -> { ed.selection = keyOwner(ed.project, hit.id); ed.playhead = hit.at } // (tapped: its clip or overlay, the playhead to it)
                                    is Hit.Edge -> {}
                                    Hit.Empty -> if (ed.tool == null) ed.selection = null
                                } }
                                mode == Mode.SCRUB -> {
                                    // the slide of a lifting finger let go: back where it was resting a moment ago
                                    val before = trail.lastOrNull { it.first <= android.os.SystemClock.uptimeMillis() - LIFT_MS }?.second
                                    if (before != null && abs(map.x(before.toFloat()) - map.x(ed.playhead.toFloat())) < LIFT_SLIP.toPx()) ed.playhead = before
                                    // carries on at the finger's speed, slowing down, from a flick only: along the clips with the
                                    // gaps between them left out, so it glides straight on through cuts. In the gaps the time
                                    // stands still, and a run of jump cuts ate the flick's speed a gap at a time (the user,
                                    // 2026-12-17: only the finger catches, on edges and keyframes)
                                    if (abs(v.x) >= FLING_MIN.toPx()) fling = scope.launch {
                                        val flat = TimeMap(proj, z0, 0f)
                                        AnimationState(flat.x(ed.playhead.toFloat()), -v.x).animateDecay(exponentialDecay(frictionMultiplier = 1.4f)) {
                                            val to = flat.t(value).toLong().coerceIn(0, dur); ed.playhead = to
                                            if (to == 0L || to == dur) cancelAnimation()
                                        }
                                    }.also { it.invokeOnCompletion { ed.scrubbing = false } }
                                }
                                mode == Mode.TRIM || mode == Mode.MOVE_SOUND || mode == Mode.MOVE_OVERLAY || mode == Mode.KEY -> ed.endGesture()
                                mode == Mode.REORDER -> {
                                    val (from, fx) = reorder ?: (0 to 0f)
                                    val to = dropIndex(proj, from, fx + scrollPx) { xOf(it) }
                                    // (the others are already where they'll be: their slide drops as the move lands, same frame)
                                    reorder = null
                                    if (to != from) ed.edit { moveClip(from, to) }
                                }
                                mode == Mode.FLICK -> {
                                    val c = selClip
                                    if (c != null && flickDeletes(flickDy, v.y, d)) {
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
                        lastX = c.position.x; lastDx = dx; lastDy = dy
                        if (mode == Mode.PENDING && (abs(dx) > slop || abs(dy) > slop)) {
                            val vertical = abs(dy) > abs(dx)
                            mode = when {
                                hit is Hit.Key -> Mode.KEY
                                hit is Hit.Edge -> Mode.TRIM
                                // (not the audio editor's: its tall track sits in a scroll, and any drag up or down on the selected
                                // clip, to scroll, deleted it; More's Delete there, the audit 2026-12-20)
                                hit is Hit.OnClip && selClip?.id == proj.clips[hit.i].id && vertical && !audioProject -> Mode.FLICK
                                // up or down in a scrolling area: the area scrolls (nothing here was consumed, so it can)
                                vertical && scrollsVertically -> break
                                else -> Mode.SCRUB
                            }
                            moved = true
                        }
                        drag(c.position.x, dx, dy)
                        if (mode != Mode.PENDING) c.consume()
                    } } finally {
                        // cut short (the gesture taken away, the timeline rebuilt): nothing is left lifted, red or mid-change
                        // (a scrub is over once its glide is: one left going ends it itself)
                        if (mode == Mode.SCRUB && fling?.isActive != true) ed.scrubbing = false
                        if (!ended) {
                            reorder = null; flickDy = 0f
                            if (mode == Mode.TRIM || mode == Mode.MOVE_SOUND || mode == Mode.MOVE_OVERLAY || mode == Mode.KEY) ed.endGesture()
                        }
                    }
                }
            },
    ) {
        val ph = ed.playhead
        val w = size.width
        val zz = ed.zoom * density.density // px per timeline ms
        // where each moment is (a transition's gap crossed in its time): built again only when the project or zoom changes
        // (every frame before, while playing; the speed audit, 2026-12-20)
        val gapPx = JOIN_GAP.toPx()
        val map = drawMap[0]?.takeIf { it.p === p && it.zz == zz && it.gap == gapPx }?.map
            ?: TimeMap(p, zz, gapPx).also { drawMap[0] = DrawMap(p, zz, gapPx, it) }
        val px0 = map.x(ph.toFloat())
        fun xOf(t: Long, left: Boolean = false) = w / 2 + map.x(t.toFloat(), left) - px0
        fun timeAt(x: Float) = map.t(x - w / 2 + px0)
        val rulerPx = RULER.toPx(); val mainPx = mainHeight.toPx()
        val ovRow = ovRowDp.toPx()
        val starts = drawStarts[0]?.takeIf { it.first === p }?.second ?: p.clipStarts().also { drawStarts[0] = p to it }
        val r = 8.dp.toPx()

        // what's selected goes square-cornered, so its trim handles join it flush, as parts of it
        val sel = ed.selection
        fun cornerOf(selected: Boolean) = if (selected) 0f else r

        // ---- the Overlays lane: a row per layer, the top one first
        layers.forEachIndexed { li, layer ->
            val y0 = rulerPx + li * ovRow
            overlayRows[layer].orEmpty().forEach { o ->
                val x0 = xOf(o.startMs); val x1 = xOf(o.endMs, left = true)
                if (x1 < 0 || x0 > w) return@forEach
                drawOverlayItem(o, Rect(x0 + 1.dp.toPx(), y0, x1 - 1.dp.toPx(), y0 + OV_LANE.toPx()), cornerOf(sel == Selection.Overlay(o.id)), thumbs[o.uri]?.firstOrNull()?.second, colors, measurer, label,
                    waves[o.uri], { x -> timeAt(x) - o.startMs }, missing = o.media && missing[o.uri] == true)
            }
        }

        // ---- the main track
        val top = rulerPx + overlaysHeight.toPx()
        p.clips.forEachIndexed { i, c ->
            val (s0, s1) = p.ownSpan(i, starts)
            val dx = if (reorder != null) slide[c.id]?.value ?: 0f else 0f
            val x0 = xOf(s0) + dx; val x1 = xOf(s1, left = true) + dx
            if (x1 < 0 || x0 > w) return@forEachIndexed
            val lifted = reorder?.first == i
            val fy = if ((ed.selection as? Selection.Clip)?.id == c.id) flickDy else 0f
            val (a, b) = clipEdges(x0, x1, density.density)
            val rect = Rect(a, top + fy, b, top + mainPx + fy)
            if (lifted) return@forEachIndexed // drawn last, under the finger
            val cr = cornerOf(sel == Selection.Clip(c.id))
            // (its pictures and sound from where it's drawn: past the half of a transition before it it gave up)
            val shown = if (s0 == starts[i]) c else c.copy(inMs = c.inMs + ((s0 - starts[i]) * c.speed).toLong())
            drawClip(shown, rect, cr, pictureOf(c), waves[c.uri], audioProject, missing[c.uri] == true, zz, colors, measurer, label)
            if (fy != 0f) drawRoundRect(colors.error.copy(alpha = (abs(fy) / (FLICK_DP * density.density)).coerceIn(0f, 0.8f)), rect.topLeft, rect.size, CornerRadius(cr))
        }
        // ---- sound lanes
        // ---- keyframes: always shown, in their strips under the clips and overlays they belong to (the selected one's
        // in the accent, the rest quieter)
        if (mainKeys > 0.dp) p.clips.forEach { c -> if (c.keys.isNotEmpty()) drawKeys(keyTimes[c.id].orEmpty().map { xOf(it) }, top + mainPx + mainKeys.toPx() / 2, colors, sel == Selection.Clip(c.id)) }
        if (ovKeys > 0.dp) p.overlays.forEach { o -> if (o.keys.isNotEmpty()) layers.indexOf(o.layer).takeIf { it >= 0 }?.let { li ->
            drawKeys(keyTimes[o.id].orEmpty().map { xOf(it) }, rulerPx + li * ovRow + OV_LANE.toPx() + ovKeys.toPx() / 2, colors, sel == Selection.Overlay(o.id)) } }
        val laneTop = rows.laneTop.dp.toPx(); val laneStep = rows.laneStep.dp.toPx()
        lanes.forEachIndexed { li, lane ->
            val y0 = laneTop + li * laneStep
            laneSounds[lane].orEmpty().forEach { s ->
                val x0 = xOf(s.startMs); val x1 = xOf(s.endMs(), left = true)
                if (x1 < 0 || x0 > w) return@forEach
                drawSound(s, Rect(x0 + 1.dp.toPx(), y0, x1 - 1.dp.toPx(), y0 + LANE.toPx()), cornerOf(sel == Selection.Sound(s.id)), waves[s.uri], { x -> timeAt(x) - s.startMs }, colors, measurer, label)
            }
        }

        // ---- what's selected: an accent outline with trim handles at its edges
        when (val sel = ed.selection) {
            is Selection.Clip -> p.clips.indexOfFirst { it.id == sel.id }.takeIf { it >= 0 && reorder == null }?.let { i ->
                val (s0, s1) = p.ownSpan(i, starts)
                val (a, b) = clipEdges(xOf(s0), xOf(s1, left = true), density.density)
                drawSelection(Rect(a, top + flickDy, b, top + mainPx + flickDy), 0f, colors)
            }
            is Selection.Sound -> p.audio.firstOrNull { it.id == sel.id }?.let { s ->
                val y0 = laneTop + lanes.indexOf(s.lane) * laneStep
                drawSelection(Rect(xOf(s.startMs) + 1.dp.toPx(), y0, xOf(s.endMs(), left = true) - 1.dp.toPx(), y0 + LANE.toPx()), 0f, colors)
            }
            is Selection.Overlay -> p.overlays.firstOrNull { it.id == sel.id }?.let { o ->
                val y0 = rulerPx + layers.indexOf(o.layer) * ovRow
                drawSelection(Rect(xOf(o.startMs) + 1.dp.toPx(), y0, xOf(o.endMs, left = true) - 1.dp.toPx(), y0 + OV_LANE.toPx()), 0f, colors)
            }
            is Selection.Region -> {
                val a = xOf(minOf(sel.from, sel.to)); val b = xOf(maxOf(sel.from, sel.to))
                drawRect(colors.primary.copy(alpha = 0.22f), Offset(a, top), Size(b - a, mainPx))
                drawSelection(Rect(a, top, b, top + mainPx), 0f, colors)
            }
            is Selection.Join, is Selection.Edge, null -> {} // (a join or an end shows as its button, below)
        }

        // joins: a round transition button in the gap between clips (filled once a transition is set); drawn over the
        // selection, whose handle can reach into the gap
        // (one bubble: a ring round it while its panel's open, filled once a transition is set, its kind's icon)
        fun bubble(x: Float, cy: Float, br: Float, kind: String?, chosen: Boolean, alpha: Float = 1f) {
            if (alpha <= 0.01f) return
            val on = kind != null; val ic = br * 9f / 13f
            if (chosen) drawCircle(colors.primary, br + 4.dp.toPx(), Offset(x, cy), alpha = alpha, style = Stroke(2.dp.toPx()))
            drawCircle(if (chosen) colors.primary else if (on) colors.line else colors.button, br, Offset(x, cy), alpha = alpha)
            if (!on && !chosen) drawCircle(colors.text.copy(alpha = 0.5f * alpha), br, Offset(x, cy), style = Stroke(1.dp.toPx()))
            val iconTint = when { chosen -> colors.onPrimary; on -> colors.surface; else -> colors.line }
            val icon = kind?.let { joinIcons[it] }
            if (!on || icon == null) drawLine(iconTint, Offset(x, cy - ic * 0.8f), Offset(x, cy + ic * 0.8f), 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, alpha = alpha)
            else translate(x - ic, cy - ic) { with(icon) { draw(Size(2 * ic, 2 * ic), alpha = alpha, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(iconTint)) } }
        }
        // (an audio project's joins too: crossfades, the user 2026-12-20)
        if (reorder == null && !ed.forSound) for (i in 1 until p.clips.size) {
            val x = w / 2 + map.joinX(p.ownSpan(i, starts).first) - px0
            if (x < -40 || x > w + 40) continue
            // the one the Transition panel is changing: in the accent, a ring round it, so you can see which it is
            bubble(x, top + mainPx / 2, JOIN_BUTTON.toPx(), p.clips[i - 1].transition.kind.takeIf { it != TransitionKind.CUT }?.icon, sel == Selection.Join(p.clips[i - 1].id), joinAlpha(p, i, asideOf))
        }
        // the ends: the video's start and end, and every overlay's
        if (reorder == null) endBubbles(p, starts, { t, left -> xOf(t, left) }, top + mainPx / 2, { o -> layers.indexOf(o.layer).takeIf { it >= 0 }?.let { rulerPx + it * ovRow + OV_LANE.toPx() / 2 } }, density.density, width = w, aside = asideOf, rows = overlayRows.values)
            .forEach { e -> if (e.x > -40 && e.x < w + 40) bubble(e.x, e.y, e.r, e.icon, sel == Selection.Edge(e.id, e.start), e.alpha) }

        // ---- a clip being moved: lifted under the finger, with where it would land marked
        reorder?.let { (i, fx) ->
            val c = p.clips.getOrNull(i) ?: return@let
            val len = (c.length() * zz).coerceIn(56.dp.toPx(), 160.dp.toPx())
            val rect = Rect(fx - len / 2, top - 6.dp.toPx(), fx + len / 2, top + mainPx - 6.dp.toPx())
            // where it'll land: its place among the others as they've slid, outlined
            val to = dropIndex(p, i, fx) { xOf(it) }
            val moved = p.moveClip(i, to); val then = TimeMap(moved, zz, JOIN_GAP.toPx())
            val (m0, m1) = moved.ownSpan(to, moved.clipStarts())
            val l = w / 2 + then.x(m0.toFloat()) - px0; val rr = w / 2 + then.x(m1.toFloat(), left = true) - px0
            drawRoundRect(colors.primary.copy(alpha = 0.18f), Offset(l, top), Size(rr - l, mainPx), CornerRadius(r))
            drawRoundRect(colors.primary, Offset(l, top), Size(rr - l, mainPx), CornerRadius(r), style = Stroke(2.dp.toPx()))
            drawClip(c, rect, r, pictureOf(c), waves[c.uri], audioProject, false, zz, colors, measurer, label)
            drawRoundRect(colors.primary, rect.topLeft, rect.size, CornerRadius(r), style = Stroke(2.dp.toPx()))
        }

        // ---- the ruler, pinned to the top of what's in view however far down it's scrolled (the user, 2026-12-17), over
        // the ground so what scrolls under it doesn't show through
        val pin = pinnedTop().coerceIn(0f, (size.height - rulerPx).coerceAtLeast(0f))
        translate(top = pin) {
            // (from a little past the 4dp over it: those rounded to whole pixels left a line of what's under showing)
            if (pin > 0f) drawRect(rulerGround, Offset(0f, -6.dp.toPx()), Size(w, rulerPx + 6.dp.toPx()))
            drawRuler({ xOf(it) }, { timeAt(it).toLong() }, zz, rulerPx, label, measurer, colors)
        }
        // ---- the playhead, fixed in the middle
        drawLine(colors.line, Offset(w / 2, pin + rulerPx - 4.dp.toPx()), Offset(w / 2, size.height), 2.dp.toPx())
        drawCircle(colors.line, 4.dp.toPx(), Offset(w / 2, pin + rulerPx - 4.dp.toPx()))
    }
}


/**
 * Where clip [from], held at finger x [fx], would go: past every other clip whose middle is left of the finger. [xOf]:
 * where a moment is on screen. Pure, for its test.
 */
internal fun dropIndex(p: Project, from: Int, fx: Float, xOf: (Long) -> Float): Int {
    val starts = p.clipStarts()
    return p.clips.indices.count { k -> k != from && xOf(starts[k] + p.clips[k].length() / 2) < fx }
}

/** The next ([d] 1) or previous sound or overlay by where it starts, selected, the playhead at its start. */
private fun stepLayer(ed: EditorState, d: Int): Boolean {
    val p = ed.project
    val items = (p.audio.map { Triple(it.startMs, it.id, true) } + p.overlays.map { Triple(it.startMs, it.id, false) }).sortedWith(compareBy({ it.first }, { it.second }))
    if (items.isEmpty()) return false
    val at = items.indexOfFirst { (_, id, sound) -> ed.selection == (if (sound) Selection.Sound(id) else Selection.Overlay(id)) }
    val next = items[if (at < 0) (if (d > 0) 0 else items.lastIndex) else (at + d).coerceIn(0, items.lastIndex)]
    ed.selection = if (next.third) Selection.Sound(next.second) else Selection.Overlay(next.second)
    ed.playhead = next.first
    return true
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

/** Where a clip's timeline pictures are kept: by file, or for a photo by the photo and its edits. */
private fun thumbKey(c: Clip) = if (c.still) "${c.id}#${(c.picture + c.look + c.crop + c.masks).hashCode()}" else c.uri

/** What a keyframe [id] belongs to, as a selection: a clip, or an overlay. */
private fun keyOwner(p: com.jlees.miedits.projects.Project, id: String): Selection =
    if (p.clips.any { it.id == id }) Selection.Clip(id) else Selection.Overlay(id)

/**
 * The selected sound's or overlay's drags, for a screen reader (the audit, 2026-12-20: none could be moved but by a
 * finger): to the playhead, and a row or lane up or down (an overlay's row is its stacking).
 */
/** The sound lanes in use, top first, as the timeline shows them. */
private fun lanesOf(p: Project) = p.audio.map { it.lane }.distinct().sorted()

/** The overlay rows in use, top first, as the timeline shows them. */
private fun layersOf(p: Project) = p.overlays.map { it.layer }.distinct().sortedDescending()

/** A screen reader's Forward (-1) or Back (1) for overlay [o]: where a drag of one row takes it; false when it can't go. */
private fun rowMove(ed: EditorState, o: Overlay, steps: Int): Boolean {
    val p = ed.project
    val to = overlayRowTarget(layersOf(p), o.layer, steps, alone = p.overlays.count { it.layer == o.layer } == 1) ?: return false
    ed.edit { placeOverlay(o.id, o.startMs, to) }; return true
}

/**
 * The row a held overlay on [from] goes to, moved [steps] rows down the screen ([layers]: the rows shown, top first):
 * the row there, past the top a new one above them all, past the bottom one under them all (-1: [placeOverlay]); alone
 * on its row, a new one beside it is no move (null). The drag and the screen reader's Forward and Back alike. Pure.
 */
internal fun overlayRowTarget(layers: List<Int>, from: Int, steps: Int, alone: Boolean): Int? {
    val i0 = layers.indexOf(from); val i = i0 + steps
    return when {
        i0 < 0 || i == i0 -> null
        i < 0 -> if (alone && i0 == 0) null else layers.first() + 1
        i > layers.lastIndex -> if (alone && i0 == layers.lastIndex) null else -1
        else -> layers[i]
    }
}

/** The lane a held sound on [from] goes to, moved [steps] lanes down ([lanes]: those in use, top first): the lane there, past the last a new one, above the first where it is. Pure. */
internal fun laneTarget(lanes: List<Int>, from: Int, steps: Int): Int {
    val li = lanes.indexOf(from) + steps
    return if (li < 0) from else lanes.getOrNull(li) ?: ((lanes.maxOrNull() ?: -1) + 1)
}

private fun moveActions(ed: EditorState): List<CustomAccessibilityAction> {
    val p = ed.project
    (ed.selection as? Selection.Sound)?.let { s -> p.audio.firstOrNull { it.id == s.id } }?.let { a ->
        return listOf(
            CustomAccessibilityAction("Move to playhead") { ed.edit { moveAudio(a.id, ed.playhead) }; true },
            // (the drag's rules: the lane shown above or below, a new one past the last; it said layer ± 1, the structure audit 2026-12-21)
            CustomAccessibilityAction("Up a lane") { ed.edit { moveAudio(a.id, a.startMs, laneTarget(lanesOf(p), a.lane, -1)) }; true },
            CustomAccessibilityAction("Down a lane") { ed.edit { moveAudio(a.id, a.startMs, laneTarget(lanesOf(p), a.lane, 1)) }; true },
        )
    }
    (ed.selection as? Selection.Overlay)?.let { s -> p.overlays.firstOrNull { it.id == s.id } }?.let { o ->
        return listOf(
            CustomAccessibilityAction("Move to playhead") { ed.edit { moveOverlay(o.id, ed.playhead) }; true },
            CustomAccessibilityAction("Forward a row") { rowMove(ed, o, -1) },
            CustomAccessibilityAction("Back a row") { rowMove(ed, o, 1) },
        )
    }
    return emptyList()
}

/** The drawing's time map, and what it was made from. */
private class DrawMap(val p: Project, val zz: Float, val gap: Float, val map: TimeMap)
