// A photo or video from the Gallery, full screen, before anything is made from it: the photo (pinch or double-tap to
// zoom) or the video with a player, swiping to the next and previous ones. Its Info shows what there is to know about
// it; the pencil makes it a project to edit (edits are always a project: nothing goes back to the gallery unless you
// export it), New Video starts a video with it as the first clip, and Delete deletes it from the phone (Android asks).
package com.jlees.miedits.gallery

import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.animation.core.VectorConverter
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.jlees.miedits.projects.clock
import com.jlees.miedits.editor.EditorPill
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [items] from [start], over everything, grown out of its tile (App's GalleryViewerLayer). Its Pill (as the editors'):
 * Info (a panel in the Pill), Edit (a project of it), New Video (a video starting with it), Delete (off the phone); a
 * swipe up on it shrinks it back into its tile with the finger ([onShrink], then [onShrinkRelease] or closed), a swipe
 * down puts Info away. A tap on the picture hides the bars and the Pill, to see it whole.
 */
@Composable
fun GalleryViewer(vm: com.jlees.miedits.EditsViewModel, items: List<GalleryItem>, start: Int, navDp: Float,
                  /** How open it is (0..1) with the Pill swiped up so far ([viewerOpennessFor]); let go and not closed. */
                  onShrink: (Float) -> Unit, onShrinkRelease: () -> Unit,
                  /** The tile it grows out of and lands in (window px, the page's own: it fills the window). */
                  tile: () -> androidx.compose.ui.geometry.Rect) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val pager = rememberPagerState(start) { items.size }
    var info by remember { mutableStateOf(false) }
    var chrome by remember { mutableStateOf(true) } // the bars (a tap on the picture hides them, to see it whole)
    BackHandler { if (info) info = false else vm.gallery.close() }
    // light system icons over the black, whatever the theme (dark on black in Light, they couldn't be seen); put back after
    val window = androidx.activity.compose.LocalActivity.current?.window
    DisposableEffect(window) {
        val ctl = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView) }
        val was = ctl?.let { it.isAppearanceLightStatusBars to it.isAppearanceLightNavigationBars }
        ctl?.isAppearanceLightStatusBars = false; ctl?.isAppearanceLightNavigationBars = false
        onDispose { if (ctl != null && was != null) { ctl.isAppearanceLightStatusBars = was.first; ctl.isAppearanceLightNavigationBars = was.second } }
    }
    val item = items.getOrNull(pager.currentPage) ?: return
    // (swiped to another: it's that one's tile it goes back into)
    LaunchedEffect(item.uri) { vm.gallery.viewingUri = item.uri.toString() }
    // only the picture flies to and from its tile (the user, 2026-12-21: the whole screen did, its name bar and all): the
    // black behind it and the bars fade, the picture moves and is cut to its tile's square
    val open = { vm.gallery.open() }
    val atRest by remember { derivedStateOf { vm.gallery.open() >= 0.999f } }
    var aspect by remember { mutableFloatStateOf(1f) } // the one showing's own shape
    var pagePx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    // (said as it opens, and what's showing as it pages: focus was left on a tile gone see-through; the usability audit 2026-12-21)
    Box(Modifier.fillMaxSize().onSizeChanged { pagePx = it }.blockTouches().semantics { paneTitle = item.name }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = open().coerceIn(0f, 1f) }.background(Color.Black))
        // (held still while a finger is on a video's seek bar: the pager took its drags and changed video instead)
        var seeking by remember { mutableStateOf(false) }
        HorizontalPager(pager, Modifier.fillMaxSize().landing(open, { aspect }, tile), key = { items[it].uri.toString() }, userScrollEnabled = !seeking) { page ->
            val it = items[page]
            val shape: (Float) -> Unit = { a -> if (page == pager.currentPage) aspect = a }
            // (landing, only the one showing: the page beside it, laid out ready off to the side, came into view as the
            // picture shrank, its video's surface uncut by the tile's shape)
            if (!atRest && page != pager.currentPage) Box(Modifier.fillMaxSize())
            else if (it.video) VideoPage(it, active = page == pager.currentPage, controls = atRest && videoControlsShown(chrome, info), onAspect = shape, onSeeking = { seeking = it }) { chrome = !chrome }
            else PhotoPage(it, active = page == pager.currentPage, onAspect = shape) { chrome = !chrome }
        }
        // the top bar: back, and what it is (fading as the picture goes)
        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = barsIn(open()) }, enter = fadeIn(Motion.enter(200)), exit = fadeOut(Motion.exit(150))) {
            // (dark enough behind white words over a white photo, fading to nothing below: a 45% scrim and a 75% date read
            // at under 3:1; the usability audit 2026-12-21)
            Row(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Black.copy(alpha = 0.6f), Color.Transparent))).statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.IconButton(onClick = { vm.gallery.close() }) { Sym("arrow_back", 24f, Color.White, label = "Back to the gallery") }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Txt(item.name, 15f, Color.White, ui.bold, Modifier.asHeading(), maxLines = 1)
                    Txt(com.jlees.miedits.projects.shortDate(item.takenAt), 12f, Color.White, ui.regular, maxLines = 1)
                }
            }
        }
        // what to do with it, in the Pill (as the editors': Info a panel growing out of it)
        val tools = viewerTools(info, onInfo = { info = !info },
            onEdit = { vm.gallery.close(now = true); vm.quickEdit(item, vm.gallery.bounds(item.uri.toString())) },
            onNewVideo = { vm.gallery.close(now = true); vm.newVideoWith(item, vm.gallery.bounds(item.uri.toString())) },
            onDelete = { vm.gallery.delete(listOf(item)) })
        SideEffect { vm.gallery.pill.tools = tools }
        AnimatedVisibility(chrome, Modifier.fillMaxSize(), enter = fadeIn(Motion.enter(200)), exit = fadeOut(Motion.exit(150))) {
            Box(Modifier.fillMaxSize()) {
                val rows by produceState(listOf("Name" to item.name), item.uri) { value = withContext(Dispatchers.IO) { Gallery.details(ctx, item) } }
                EditorPill(tools, navDp, null,
                    onClose = { dy -> onShrink(viewerOpennessFor(dy * density, pagePx.width.toFloat(), pagePx.height.toFloat(), aspect, tile())) }, onCloseRelease = { close -> if (close) vm.gallery.close() else onShrinkRelease() },
                    hidden = { vm.gallery.open() < 0.999f }, backTo = "Back to the gallery",
                    onPlaced = { c -> vm.gallery.pill.at = { com.jlees.miedits.editor.pillIn(vm.gallery.pill.page, c) } },
                    panel = if (info) ({ com.jlees.miedits.editor.PillPanel(onClose = { info = false }) {
                        com.jlees.miedits.editor.PanelHeader("Info")
                        rows.forEach { (k, v) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                // (at least its room, wider with the text: "Length" broke mid-word at the largest sizes)
                                Txt(k, 13f, ui.cs.onSurfaceVariant, ui.semibold, Modifier.widthIn(min = 72.dp).padding(end = 12.dp))
                                Txt(v, 14f, ui.cs.onSurface, ui.regular, Modifier.weight(1f))
                            }
                        }
                    } }) else null,
                    panelKey = if (info) "info" else null, onSwipeDown = { info = false })
            }
        }
    }
}

/**
 * Whether a video's play button and seek bar show: with the bars (a tap hides them all, to see it whole: they stayed,
 * the user, 2026-12-21), and not under Info's panel, which covers where the seek bar is.
 */
internal fun videoControlsShown(chrome: Boolean, info: Boolean) = chrome && !info

/** The viewer's Pill: Info (its panel open: [info]), Edit, New Video, Delete. */
internal fun viewerTools(info: Boolean, onInfo: () -> Unit, onEdit: () -> Unit, onNewVideo: () -> Unit, onDelete: () -> Unit) = listOf(
    com.jlees.miedits.editor.PillTool("info", "Info", on = info, onClick = onInfo),
    com.jlees.miedits.editor.PillTool("edit", "Edit", onClick = onEdit),
    com.jlees.miedits.editor.PillTool("movie_edit", "New Video", onClick = onNewVideo),
    com.jlees.miedits.editor.PillTool("delete", "Delete", onClick = onDelete),
)

/** A photo, fitted to the screen: pinch or double-tap to zoom in, a tap shows or hides the bars. */
@Composable
private fun PhotoPage(item: GalleryItem, active: Boolean, onAspect: (Float) -> Unit, onTap: () -> Unit) {
    val ctx = LocalContext.current
    // its thumbnail at once (as the grid showed it), then the photo itself at the screen's size
    // (one that can't be read, nothing to show for it, says so: it was a black page; the usability audit 2026-12-21)
    var failed by remember(item.uri) { mutableStateOf(false) }
    val pic by produceState<ImageBitmap?>(Gallery.cached(item)?.asImageBitmap(), item.uri) {
        withContext(Dispatchers.IO) { com.jlees.miedits.photo.PhotoRender.decode(ctx, item.uri.toString(), 2048, cache = false) }?.let { value = it.asImageBitmap() }
            ?: run { if (value == null) failed = true }
    }
    val scope = rememberCoroutineScope()
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var anim by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // how far it may move at a zoom: until its edges reach the screen's (none at its own size)
    val aspect by rememberUpdatedState(pic?.let { it.width.toFloat() / it.height } ?: 1f)
    LaunchedEffect(aspect, active) { if (active) onAspect(aspect) }
    fun androidx.compose.ui.input.pointer.PointerInputScope.clamp(p: androidx.compose.ui.geometry.Offset, z: Float): androidx.compose.ui.geometry.Offset {
        val w = size.width.toFloat(); val h = size.height.toFloat()
        val fw = minOf(w, h * aspect); val fh = fw / aspect
        val mx = maxOf(0f, (fw * z - w) / 2); val my = maxOf(0f, (fh * z - h) / 2)
        return androidx.compose.ui.geometry.Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my))
    }
    Box(Modifier.fillMaxSize().semantics { onClick(SHOW_HIDE) { onTap(); true } }
        .pointerInput(Unit) {
            detectTapGestures(onTap = { onTap() }, onDoubleTap = { o ->
                // in to where it was tapped, or back out, smoothly
                anim?.cancel()
                val z0 = zoom; val p0 = pan; val z1 = if (zoom > 1.05f) 1f else 2.5f
                val rel = o - androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                val p1 = if (z1 == 1f) androidx.compose.ui.geometry.Offset.Zero else clamp(rel - (rel - p0) * (z1 / z0), z1)
                anim = scope.launch { androidx.compose.animation.core.animate(0f, 1f, animationSpec = Motion.spatial()) { t, _ -> zoom = z0 + (z1 - z0) * t; pan = p0 + (p1 - p0) * t } }
            })
        }
        .pointerInput(Unit) {
            // pinching, or one finger while zoomed in (at its own size a one-finger swipe goes to the next photo)
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                anim?.cancel()
                val vt = androidx.compose.ui.input.pointer.util.VelocityTracker()
                var moved = false
                var drift = 0f // one finger's travel before it counts as a pan (a tap's wobble stays a tap)
                var tracked: androidx.compose.ui.input.pointer.PointerId? = null
                while (true) {
                    val e = awaitPointerEvent()
                    val pressed = e.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size < 2 && zoom <= 1.001f) continue
                    val pc = e.calculatePan()
                    if (pressed.size < 2 && !moved) { drift += pc.getDistance(); if (drift < viewConfiguration.touchSlop) continue }
                    val rel = e.calculateCentroid(useCurrent = true) - androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                    val z0 = zoom; val z1 = (z0 * e.calculateZoom()).coerceIn(1f, 6f)
                    // the point between the fingers stays under them, then follows them 1:1
                    pan = clamp(rel - (rel - pan) * (z1 / z0) + pc, z1)
                    zoom = z1
                    moved = true
                    e.changes.forEach { it.consume() }
                    // one finger's path for the fling, started again when another finger takes over
                    pressed.first().let { if (it.id != tracked) { vt.resetTracking(); tracked = it.id }; vt.addPosition(it.uptimeMillis, it.position) }
                }
                if (zoom < 1.05f) {
                    val z0 = zoom; val p0 = pan
                    anim = scope.launch { androidx.compose.animation.core.animate(0f, 1f, animationSpec = Motion.spatial()) { t, _ -> zoom = z0 + (1f - z0) * t; pan = p0 * (1f - t) } }
                } else if (moved) {
                    val v = vt.calculateVelocity()
                    anim = scope.launch {
                        androidx.compose.animation.core.Animatable(pan, androidx.compose.ui.geometry.Offset.VectorConverter)
                            .animateDecay(androidx.compose.ui.geometry.Offset(v.x, v.y), androidx.compose.animation.core.exponentialDecay()) { pan = clamp(value, zoom) }
                    }
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        pic?.let { Image(it, item.name, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y }, contentScale = ContentScale.Fit) }
        if (failed) CantShow()
    }
}

/** A video with a player: play and pause in the middle, where it is along the bottom (drag to move through it); [controls]: they show. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoPage(item: GalleryItem, active: Boolean, controls: Boolean, onAspect: (Float) -> Unit, onSeeking: (Boolean) -> Unit, onTap: () -> Unit) {
    val ctx = LocalContext.current
    val ui = LocalUi.current
    // (it takes the audio focus as any player should: your music pauses rather than playing over it)
    val player = remember(item.uri) {
        ExoPlayer.Builder(ctx).setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA)
            .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).build() // headphones unplugged: it pauses, never carrying on out loud
            .apply { setMediaItem(MediaItem.fromUri(item.uri)); repeatMode = Player.REPEAT_MODE_ONE; prepare() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    var playing by remember { mutableStateOf(false) }
    var at by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(item.durationMs) } // the player's own once known (MediaStore's can be 0)
    var dragging by remember { mutableStateOf<Float?>(null) }
    var failed by remember { mutableStateOf(false) } // (one that can't play says so; its play button did nothing)
    var aspect by remember { mutableFloatStateOf(9f / 16f) } // the video's own shape, once it's known
    LaunchedEffect(aspect, active) { if (active) onAspect(aspect) }
    // only the page showing plays; one swiped away pauses
    LaunchedEffect(active) { if (!active) { player.playWhenReady = false; playing = false } }
    LaunchedEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) { if (v.width > 0 && v.height > 0) aspect = v.width * v.pixelWidthHeightRatio / v.height }
            override fun onPlaybackStateChanged(state: Int) { if (player.duration > 0) length = player.duration; at = player.currentPosition }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = true }
        })
    }
    // where it is: ten times a second while it plays, not on every frame (and not at all while it's paused)
    LaunchedEffect(player, playing) { while (playing) { at = player.currentPosition; kotlinx.coroutines.delay(100) }; at = player.currentPosition }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { player.playWhenReady = false }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }.semantics { onClick(SHOW_HIDE) { onTap(); true } }, contentAlignment = Alignment.Center) {
        AndroidView({ c -> TextureView(c).also { player.setVideoTextureView(it) } }, Modifier.fillMaxSize().wrapContentSize().aspectRatio(aspect))
        if (failed) CantShow()
        // play / pause, one fading into the other
        AnimatedVisibility(controls && !failed, enter = fadeIn(Motion.enter(200)), exit = fadeOut(Motion.exit(150))) {
        Box(Modifier.size(68.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).touchable { player.playWhenReady = !player.playWhenReady },
            contentAlignment = Alignment.Center) {
            androidx.compose.animation.Crossfade(playing, animationSpec = Motion.enter(150), label = "play") { p -> Sym(if (p) "pause" else "play_arrow", 36f, Color.White, label = if (p) "Pause" else "Play") }
        }
        }
        val seekNow by rememberUpdatedState(onSeeking)
        AnimatedVisibility(controls && !failed, Modifier.align(Alignment.BottomCenter), enter = fadeIn(Motion.enter(200)), exit = fadeOut(Motion.exit(150))) {
        // (on a dark capsule: its white times sat on the video itself, unreadable over a bright scene)
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 96.dp)
            .clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 14.dp)
            // a finger down here is seeking, from its first touch (seen before the slider or the pager decide)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    seekNow(true)
                    try { do { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial) } while (e.changes.any { it.pressed }) } finally { seekNow(false) }
                }
            },
            verticalAlignment = Alignment.CenterVertically) {
            // dragged, the thumb follows the finger and the video goes there on letting go (seeking on every move fought it)
            Txt(clock(dragging?.toLong() ?: at), 12f, Color.White, ui.semibold, scaled = false)
            // (the round thumb and rail every slider has: SettingsKit's SliderThumb, SliderTrack)
            val seekBar = remember(length) { androidx.compose.material3.SliderState(at.toFloat(), 0, 0f..maxOf(1f, length.toFloat())) }
            seekBar.value = dragging ?: at.toFloat()
            Slider(seekBar, onValueChange = { dragging = it }, modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                    .semantics { contentDescription = "Position in video"; stateDescription = "${clock(dragging?.toLong() ?: at)} of ${clock(length)}" },
                onValueChangeFinished = { dragging?.let { player.seekTo(it.toLong()); at = it.toLong() }; dragging = null },
                thumb = { com.jlees.miedits.ui.settings.SliderThumb() }, track = { com.jlees.miedits.ui.settings.SliderTrack(it) })
            Txt(clock(length), 12f, Color.White, ui.semibold, scaled = false)
        }
        }
    }
}

/** The bars over the picture as it lands ([g] 0 in its tile, 1 full screen): gone for the first half of the way. */
internal fun barsIn(g: Float) = ((g - 0.55f) / 0.45f).coerceIn(0f, 1f)

/**
 * Where the picture's drawn on the way to or from its tile: scaled by [scale] from the page's top-left, moved by [x],
 * [y], cut to [clip] (page px, before the move) with corners [radius]; [bottom] where its visible bottom edge is on screen.
 */
internal class Landing(val scale: Float, val x: Float, val y: Float, val clip: androidx.compose.ui.geometry.Rect, val radius: Float, val bottom: Float)

/**
 * The picture (shape [aspect], fitted in a [w]×[h] page) [g] of the way from [tile] (0: covering it, cut to it, as the
 * tile shows it) to the whole page (1). Pure.
 */
internal fun landingAt(w: Float, h: Float, aspect: Float, tile: androidx.compose.ui.geometry.Rect, g: Float, tileRadius: Float): Landing {
    fun lerp(a: Float, b: Float) = a + (b - a) * g
    // (a shape not known yet, or a tile not laid out: never a division by nothing)
    val a = aspect.takeIf { it > 0f && it.isFinite() } ?: 1f
    val pw = minOf(w, h * a); val ph = pw / a
    val s0 = maxOf(tile.width / pw, tile.height / ph).coerceAtLeast(0.01f)
    val x0 = tile.center.x - w / 2 * s0; val y0 = tile.center.y - h / 2 * s0
    // the tile, in the page's own coordinates (where the scale and move put it on the tile)
    val t = androidx.compose.ui.geometry.Rect((tile.left - x0) / s0, (tile.top - y0) / s0, (tile.right - x0) / s0, (tile.bottom - y0) / s0)
    val sc = lerp(s0, 1f)
    val clip = androidx.compose.ui.geometry.Rect(lerp(t.left, 0f), lerp(t.top, 0f), lerp(t.right, w), lerp(t.bottom, h))
    return Landing(sc, lerp(x0, 0f), lerp(y0, 0f), clip, lerp(tileRadius, 0f) / sc, lerp(y0, 0f) + sc * minOf(clip.bottom, (h + ph) / 2))
}

/**
 * How open the viewer must be for its picture's bottom edge to be [dy] px (up: negative) from where it rests, as
 * [landingAt] flies it to [tile], so a swipe up on the Pill moves the picture with the finger (worked out as the editors'
 * page was, it went a third as far, the audit 2026-12-21). A tile the picture hardly rises to (or one below it) goes by
 * the finger over a tenth of the screen instead (a quarter left most tiles out, the emulator 2026-12-21). Found by halving: the bottom only rises as it closes there.
 */
internal fun viewerOpennessFor(dy: Float, w: Float, h: Float, aspect: Float, tile: androidx.compose.ui.geometry.Rect): Float {
    if (w <= 0f || h <= 0f) return 1f
    fun bottomAt(g: Float) = landingAt(w, h, aspect, tile, g, 0f).bottom
    val rest = bottomAt(1f); val least = h / 10
    if (rest - bottomAt(0f) < least) return (1f + dy / least).coerceIn(0f, 1f)
    var lo = 0f; var hi = 1f
    repeat(24) { val mid = (lo + hi) / 2; if (bottomAt(mid) > rest + dy) hi = mid else lo = mid }
    return ((lo + hi) / 2).coerceIn(0f, 1f)
}

/** [landingAt], drawn: the picture [open] of the way from [tile] to the screen. */
private fun Modifier.landing(open: () -> Float, aspect: () -> Float, tile: () -> androidx.compose.ui.geometry.Rect) = graphicsLayer {
    val g = open().coerceIn(0f, 1f)
    if (g >= 1f) return@graphicsLayer
    val l = landingAt(size.width, size.height, aspect(), tile(), g, 6.dp.toPx())
    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
    scaleX = l.scale; scaleY = l.scale; translationX = l.x; translationY = l.y
    shape = object : androidx.compose.ui.graphics.Shape {
        override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
            androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(l.clip, androidx.compose.ui.geometry.CornerRadius(l.radius)))
    }
    clip = true
}

/** What a screen reader calls a tap on the picture: it shows or hides the bars, the Pill and a video's controls. */
private const val SHOW_HIDE = "Show or hide the controls"

/** A photo or video this phone can't show (still downloading, damaged, or a kind it can't read), said over the black. */
@Composable
private fun CantShow() {
    val ui = LocalUi.current
    Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Sym("error", 40f, Color.White)
        Txt("Can't Show This", 16f, Color.White, ui.bold, Modifier.padding(top = 10.dp))
        Txt("It may still be downloading, or this phone can't read it.", 13f, Color.White, ui.regular, Modifier.padding(top = 4.dp), align = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/**
 * The Gallery's viewer and what goes with it (the view model holds one, as it does the Converter's state): what's being
 * viewed (the list it's in, and where it opened), the one showing now, each tile's place, how far open it is, its Pill,
 * the Photos or Videos choice, and deleting from the phone (set by the Gallery).
 */
class ViewerState {
    var viewing by androidx.compose.runtime.mutableStateOf<Pair<List<GalleryItem>, Int>?>(null)
    /** The one showing now (swiped to): it lands back in its own tile, hidden meanwhile. */
    var viewingUri by androidx.compose.runtime.mutableStateOf<String?>(null)
    /** Where each tile is: [bounds] works it out when wanted (measured at every frame of a scroll before). */
    val places = HashMap<String, androidx.compose.ui.layout.LayoutCoordinates>()
    fun bounds(uri: String) = places[uri].windowBounds()
    /** How far open it is (0 its tile, 1 the screen), read each frame. */
    var open: () -> Float = { 0f }
    val pill = com.jlees.miedits.editor.PillPlace()
    /** Close at once, not shrinking into its tile (an editor is opening from it instead). */
    var closeNow = false
    fun close(now: Boolean = false) { closeNow = now; viewing = null }
    /** After a delete: on the next one, closed only when none are left (it snapped shut every time). */
    fun afterDelete(gone: List<String>) {
        val (list, opened) = viewing ?: return
        // (from the one showing, swiped to: from where it opened, it went back there; the changes audit 2026-12-22)
        val at = list.indexOfFirst { it.uri.toString() == viewingUri }.takeIf { it >= 0 } ?: opened
        viewedAfterDelete(list, at, gone)?.let { viewing = it } ?: close(now = true)
    }
    /** Deleting from the phone (Android asks), as the Gallery does: set by it. */
    var delete: (List<GalleryItem>) -> Unit = {}
    /** Photos only (false), videos only (true), or both (null). */
    var videos by androidx.compose.runtime.mutableStateOf<Boolean?>(null)
}
