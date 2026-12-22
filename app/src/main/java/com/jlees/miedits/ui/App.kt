// The one screen: the home page, the editor over it, and the sheets, dialogs and notices.
package com.jlees.miedits.ui

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.util.lerp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.Sheet
import com.jlees.miedits.data.PanArea
import com.jlees.miedits.data.ThemeMode
import com.jlees.miedits.data.pans
import com.jlees.miedits.editor.EditorScreen
import com.jlees.miedits.photo.PhotoEditorScreen
import com.jlees.miedits.home.HomeScreen
import com.jlees.miedits.home.MainBarButtons
import com.jlees.miedits.logic.DYNAMIC_ACCENT
import com.jlees.miedits.logic.GRAY_ACCENT
import com.jlees.miedits.logic.hexColor
import com.jlees.miedits.deleted.RecentlyDeletedView
import com.jlees.miedits.ui.common.*
import com.jlees.miedits.ui.settings.SettingsView
import com.materialkolor.PaletteStyle
import com.materialkolor.rememberDynamicColorScheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun App(vm: EditsViewModel, activity: Activity) {
    val s = vm.settings
    val dark = when (s.themeMode) { ThemeMode.LIGHT -> false; ThemeMode.DARK -> true; ThemeMode.SYSTEM -> isSystemInDarkTheme() }
    val ctx = LocalContext.current
    val baseScheme = if (s.accentColor == DYNAMIC_ACCENT && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else rememberDynamicColorScheme(
        seedColor = Color(hexColor(s.accentColor)), isDark = dark,
        style = if (s.accentColor == GRAY_ACCENT) PaletteStyle.Monochrome else PaletteStyle.Vibrant,
    )
    val scheme = if (dark && s.pureBlack) remember(baseScheme) { pureBlack(baseScheme) } else baseScheme
    val ui = UiConfig(scheme, dark, s.cornerRadius, s.fontScale, s.uiPadding, appFont(s.font), pureBlack = dark && s.pureBlack, listStyle = s.listStyle,
        vivid = if (s.accentColor == DYNAMIC_ACCENT && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) null else Color(hexColor(s.accentColor)))
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = appTypography(s.font)) {
    CompositionLocalProvider(LocalUi provides ui) {
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
        val d = density.density
        val imeInsets = WindowInsets.ime
        val imeDp = { imeInsets.getBottom(density) / d }
        val statusDp = maxOf(WindowInsets.statusBars.getTop(density), WindowInsets.displayCutout.getTop(density)) / d
        val navDp = WindowInsets.navigationBars.getBottom(density) / d

        // the status bar takes the colour of what fills the top of the screen; its icons dark on light, light on dark
        val topColor = if (vm.sheet != Sheet.NONE) ui.cs.surfaceContainerLow else ui.homeBackground
        val darkIcons = topColor.luminance() > 0.5f
        LaunchedEffect(s.showStatusBar, ui.isDark, darkIcons) {
            val ctl = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            ctl.isAppearanceLightStatusBars = darkIcons
            ctl.isAppearanceLightNavigationBars = !ui.isDark
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (s.showStatusBar) ctl.show(WindowInsetsCompat.Type.statusBars()) else ctl.hide(WindowInsetsCompat.Type.statusBars())
        }

        // ---- sheets slide in from their side, as their buttons and the Pill's swipes sit: Recently Deleted from the left,
        // Settings from the right. sheetX is the offset in screen widths (-1 left, 0 shown, 1 right).
        val sheetX = remember { Animatable(1f) }
        var sheetShown by remember { mutableStateOf(Sheet.NONE) }
        LaunchedEffect(vm.sheet) {
            if (vm.sheet != Sheet.NONE && sheetShown != vm.sheet) { sheetShown = vm.sheet; sheetX.snapTo(sideOf(vm.sheet)); sheetX.animateTo(0f, Motion.switcher) }
        }
        fun closeSheet(speed: Float? = null) = scope.launch {
            val side = sideOf(sheetShown)
            if (speed == null) sheetX.animateTo(side, Motion.exit(200)) else sheetX.animateTo(side, Motion.switcher, initialVelocity = side * speed)
            vm.sheet = Sheet.NONE; sheetShown = Sheet.NONE; vm.settingsSearch = ""
        }
        LaunchedEffect(vm.sheet) { if (vm.sheet == Sheet.NONE && sheetShown != Sheet.NONE) closeSheet() }
        // a swipe on the home Pill pulls a sheet in with the finger ([p]: 0..1 open), then settles it open or shut
        val dragSheet: (Sheet, Float) -> Unit = { view, p ->
            if (sheetShown != view) { sheetShown = view; vm.sheet = view }
            scope.launch { sheetX.snapTo(sideOf(view) * (1f - p)) }
        }
        val releaseSheet: (Boolean) -> Unit = { open -> if (open) scope.launch { sheetX.animateTo(0f, Motion.switcher) } else closeSheet(0f) }

        // Back closes the top layer first: a dialog (its own handler), a sheet, then the editor (its own handler)
        BackHandler(vm.sheet != Sheet.NONE) { closeSheet() }

        Box(Modifier.fillMaxSize()) {
            Box(Modifier.size(1.dp).focusable()) // focus sink: keeps Compose from handing focus to the search field
            // (not drawn while the editor covers it all: drawn under it, the projects grid went to the screen at every frame
            // of playback; still laid out, so its cards are where the editor shrinks back to; the speed audit, 2026-12-20)
            // (nothing on it moves meanwhile either: long names panning there asked for a frame at every vsync, unseen,
            // for as long as the editor or viewer was open; the speed audit 2026-12-21)
            val homeHidden by remember { derivedStateOf { homeCovered(vm.editor != null, vm.editorOpen(), vm.gallery.viewing != null, vm.gallery.open()) } }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (homeHidden) 0f else 1f }) {
                CompositionLocalProvider(LocalPan provides (s.pans(PanArea.PROJECTS) && !homeHidden),
                    com.jlees.miedits.home.LocalCoverHold provides { id -> vm.shownProject == id && vm.editorOpen() >= 0.999f }) { HomeScreen(vm, statusDp, navDp, imeDp, dragSheet, releaseSheet) }
            }

            // the editor grows out of its project's card (or row; the bar's + for a new one) and shrinks back into it, as a
            // note does in mi. Notes: one value, [grow], 0 (in the card) to 1 (the screen), which a swipe up on its Pill
            // drives with the finger. Its Pill stays put: while it moves, a copy morphs between the editor's Pill and the
            // home bar's (MorphingPill), both real ones hidden
            val grow = remember { Animatable(0f) }
            vm.editorOpen = { grow.value }
            var shownEditor by remember { mutableStateOf<com.jlees.miedits.editor.EditorState?>(null) }
            LaunchedEffect(vm.editor) {
                val e = vm.editor
                if (e != null) { shownEditor = e; vm.shownProject = e.project.id; grow.snapTo(0f); grow.animateTo(1f, Motion.switcher) }
                else if (shownEditor != null) { grow.animateTo(0f, Motion.exit(220)); shownEditor = null; vm.shownProject = null }
            }
            shownEditor?.let { e -> key(e) {
                DisposableEffect(Unit) { onDispose { vm.editorPill.forget() } }
                val id = e.project.id
                /** Its card as it is now (window px; it moves up the list once edited), else what opened it. */
                fun origin(w: Float, h: Float) = vm.cardBounds(id) ?: vm.openFrom ?: androidx.compose.ui.geometry.Rect(w * 0.3f, h * 0.75f, w * 0.7f, h * 0.85f)
                val grid = s.layout == com.jlees.miedits.data.ProjectsLayout.GRID
                /** What the editor shrinks into: in the grid its card's picture (the square at its top), not the name under it. */
                fun into(w: Float, h: Float) = origin(w, h).let { o -> if (grid && vm.cardBounds(id) != null) o.copy(bottom = o.top + o.width) else o }
                val radius = with(density) { ui.radius.coerceAtMost(20).dp.toPx() } // the card's own corners
                // what it becomes as it lands: its card's ground (a table's row is the page itself)
                val landing = if (grid || !ui.tableLists) ui.cs.surfaceContainerHighest else ui.homeBackground
                var pagePx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
                Box(Modifier.fillMaxSize().zIndex(50f).onSizeChanged { pagePx = it }.grownFrom({ grow.value }, { w, h -> into(w, h) }, radius)
                    .onGloballyPositioned { vm.editorPill.page = it }) {
                    // swiping its Pill up shrinks it back toward its card with the finger, its bottom edge under the finger;
                    // letting go closes it or grows it back
                    // (only while it's meant to be open: a drag as it closed stopped the close and left it up, the audit 2026-12-21)
                    val shrinkTo: (Float) -> Unit = { dy -> if (vm.editor != null) scope.launch { grow.snapTo(opennessFor(pagePx.height + dy * density.density, into(pagePx.width.toFloat(), pagePx.height.toFloat()), pagePx)) } }
                    val growBack: () -> Unit = { if (vm.editor != null) scope.launch { grow.animateTo(1f, Motion.switcher) } }
                    // (an AnimatedVisibility only for the scope the editors are written in: the growing is this layer's)
                    AnimatedVisibility(true, enter = EnterTransition.None, exit = ExitTransition.None) {
                        if (e.project.kind == com.jlees.miedits.projects.Kind.PHOTO) PhotoEditorScreen(vm, e, statusDp, navDp, EnterTransition.None, ExitTransition.None, onShrink = shrinkTo, onShrinkRelease = growBack)
                        else EditorScreen(vm, e, statusDp, navDp, EnterTransition.None, ExitTransition.None, onShrink = shrinkTo, onShrinkRelease = growBack)
                    }
                    // as it shrinks, the editor gives way to its card's plain ground (and comes back as it grows)
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((0.7f - grow.value) / 0.4f).coerceIn(0f, 1f) }.background(landing))
                }
                // and, as it lands, a copy of its card (or row) comes in on top, where the shrinking editor's corner is: when
                // the editor goes, the card under it looks the same, so it settles into its spot rather than fading out
                LandingCopy({ grow.value }, 51f, {
                    val o = origin(pagePx.width.toFloat(), pagePx.height.toFloat())
                    androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset(lerp(o.left, 0f, grow.value), lerp(o.top, 0f, grow.value)), o.size)
                }) {
                    vm.projects[id]?.let { p -> if (grid) com.jlees.miedits.home.ProjectCard(p, {}, {}) else com.jlees.miedits.home.ProjectRow(p, rowHeight(s.uiPadding, s.fontScale) + 8f, {}, {}) }
                }
                // the editor's Pill turns into the home bar's as it shrinks (and back as it grows)
                PillMorph(vm.editorPill, { vm.barPill }, { grow.value }, 55f)
            } }
            GalleryViewerLayer(vm, navDp)
            // a project's menu, from a held card or the editor's ⋮: over both
            ProjectMenu(vm)

            if (sheetShown != Sheet.NONE) Box(Modifier.fillMaxSize().zIndex(160f)) { CompositionLocalProvider(LocalPan provides s.pans(PanArea.SETTINGS)) {
                OverlaySheet(
                    sheetX, statusDp, imeDp, { closeSheet() },
                    backTowardEnd = sideOf(sheetShown) > 0,
                    onBackDrag = { p -> scope.launch { sheetX.snapTo(sideOf(sheetShown) * p) } },
                    onBackRelease = { close, speed -> if (close) closeSheet(speed) else scope.launch { sheetX.animateTo(0f, Motion.switcher) } },
                    // its search Pill grows out of the home bar's Pill as it slides in, and back into it as it slides out
                    morphFrom = { vm.barPill },
                    morphContent = { MainBarButtons({}, {}, {}) },
                    header = { Txt(when (sheetShown) { Sheet.DELETED -> "Recently Deleted"; Sheet.CONVERT -> "Converter"; else -> "Settings" }, 28f, ui.cs.onSurface, ui.extrabold, Modifier.asHeading(), maxLines = 1) },
                ) {
                    when (sheetShown) {
                        Sheet.SETTINGS -> SettingsView(vm)
                        Sheet.DELETED -> CompositionLocalProvider(LocalListPan provides s.pans(PanArea.DELETED)) { RecentlyDeletedView(vm) }
                        Sheet.CONVERT -> com.jlees.miedits.convert.ConverterView(vm)
                        Sheet.NONE -> {}
                    }
                }
            } }

            // the walkthrough, once, over a practice copy (nothing real is touched)
            com.jlees.miedits.onboarding.Walkthrough(vm)

            CompositionLocalProvider(LocalPan provides s.pans(PanArea.SETTINGS)) {
                Dialogs(vm)
                // anything that went wrong, to report (logic/Problems.kt)
                ProblemDialog()
                com.jlees.miedits.update.WhatsNewDialog(vm)
                UndoBar(Notices.current, onTimeout = { Notices.current = null }, Modifier.align(Alignment.BottomCenter).zIndex(400f).padding(bottom = (maxOf(navDp, 0f) + 92).dp).imePadding())
            }
        }
    }
    }
}

/** The side a sheet comes in from (and leaves by): -1 the left, 1 the right, matching its button on the main bar. */
private fun sideOf(sheet: Sheet) = if (sheet == Sheet.DELETED || sheet == Sheet.CONVERT) -1f else 1f

/**
 * The OLED variant of a dark scheme: everything that fills the screen is true black; cards, menus, dialogs and the
 * Pill stay a step above it, with a hint of the accent, so they still read as surfaces.
 */
private fun pureBlack(cs: androidx.compose.material3.ColorScheme): androidx.compose.material3.ColorScheme {
    fun step(v: Int) = androidx.compose.ui.graphics.lerp(Color(0xFF000000.toInt() or (v shl 16) or (v shl 8) or v), cs.primary, 0.04f)
    return cs.copy(
        background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color.Black, surfaceContainer = step(0x12), surfaceContainerHigh = step(0x1C),
        surfaceContainerHighest = step(0x26), surfaceBright = step(0x2E), inverseOnSurface = Color.Black,
    )
}

/**
 * A Pill between two others ([from] to [to], window px), [m] of the way, as mi. Notes': its shape, colour and contents
 * cross over as it goes ([outgoing] fades out over the first half, the home bar's buttons in over the second). It shows
 * only while it moves and only once both Pills are measured: at either end the real Pill is there.
 */
@Composable
internal fun MorphingPill(from: () -> androidx.compose.ui.geometry.Rect?, to: () -> androidx.compose.ui.geometry.Rect?, m: () -> Float, z: Float, outgoing: @Composable () -> Unit) {
    val ui = LocalUi.current
    val density = LocalDensity.current
    val fromRadius = with(density) { (if (ui.radius >= 20) 35 else ui.radius * 2).dp.toPx() }
    val bar = ui.pillBar; val high = ui.cs.surfaceContainerHigh
    // there only while it moves: at rest the real Pill is there, and a hidden copy over it would take its touches.
    // Recomposes only when this flips, not every frame
    val progress by rememberUpdatedState(m)
    val moving by remember { derivedStateOf { progress().let { it > 0.001f && it < 0.999f } } }
    if (!moving) return
    // where it is now; null while either isn't measured. [m] read first, always: it changes every frame, so whatever
    // reads this is redone every frame and picks up a Pill measured partway through
    fun now(): androidx.compose.ui.geometry.Rect? {
        val t = m(); val a = from() ?: return null; val b = to() ?: return null
        return androidx.compose.ui.geometry.Rect(lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t))
    }
    Box(
        Modifier.zIndex(z)
            .offset { now()?.let { androidx.compose.ui.unit.IntOffset(it.left.toInt(), it.top.toInt()) } ?: androidx.compose.ui.unit.IntOffset.Zero }
            .layout { measurable, _ ->
                val r = now()
                val w = (r?.width ?: 0f).toInt().coerceAtLeast(0); val h = (r?.height ?: 0f).toInt().coerceAtLeast(0)
                val p = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
                layout(w, h) { p.place(0, 0) }
            }
            .graphicsLayer {
                val t = m().coerceIn(0f, 1f) // a spring can carry it a little past either end
                alpha = if (now() != null) 1f else 0f
                shape = androidx.compose.foundation.shape.RoundedCornerShape(lerp(minOf(fromRadius, size.height / 2), size.height / 2, t).coerceAtLeast(0f)); clip = true
                shadowElevation = lerp(10f, 6f, t).dp.toPx()
            }
            .drawBehind { drawRect(androidx.compose.ui.graphics.lerp(bar, high, m().coerceIn(0f, 1f))) },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.wrapContentSize(unbounded = true).graphicsLayer { alpha = (1f - m() * 2f).coerceIn(0f, 1f) }) { outgoing() }
        Box(Modifier.wrapContentSize(unbounded = true).graphicsLayer { alpha = (m() * 2f - 1f).coerceIn(0f, 1f) }) { MainBarButtons({}, {}, {}) }
    }
}

/** Whether the home page is wholly covered: an editor or the Gallery's viewer fully open over it. Pure. */
internal fun homeCovered(editor: Boolean, editorOpen: Float, viewer: Boolean, viewerOpen: Float) = (editor && editorOpen >= 0.999f) || (viewer && viewerOpen >= 0.999f)

/**
 * Where a page grown out of a spot [o] (window px) is [g] of the way (0 the spot, 1 the whole [w]×[h] page): scaled by
 * [Grown.scale] from its top-left, moved to [Grown.x], [Grown.y], [Grown.clipH] of it shown, corners [Grown.radius]. One
 * rule for drawing it ([grownFrom]) and following the finger ([opennessFor]): written twice, they could drift (the
 * structure audit 2026-12-21). A spring carries it a little past 1: nothing here goes negative. Pure.
 */
internal class Grown(val scale: Float, val x: Float, val y: Float, val clipH: Float, val radius: Float) { val bottom get() = y + clipH * scale }
internal fun grownAt(w: Float, h: Float, o: androidx.compose.ui.geometry.Rect, g: Float, radius: Float = 0f): Grown {
    val s0 = (o.width / w).coerceIn(0.05f, 1f)
    return Grown(lerp(s0, 1f, g), lerp(o.left, 0f, g), lerp(o.top, 0f, g), lerp(o.height / s0, h, g).coerceAtLeast(0f), lerp(radius / s0, 0f, g).coerceAtLeast(0f))
}

/**
 * How open the editor must be ([0..1]) for its bottom edge to sit at [bottom] (px), shrinking toward its card [origin] on
 * a page of [page] px, as the layer above lays it out. Found by halving: the bottom edge only rises as it closes.
 */
internal fun opennessFor(bottom: Float, origin: androidx.compose.ui.geometry.Rect, page: androidx.compose.ui.unit.IntSize): Float {
    val w = page.width.toFloat(); val h = page.height.toFloat()
    if (w <= 0f || h <= 0f) return 1f
    fun bottomAt(g: Float) = grownAt(w, h, origin, g).bottom
    var lo = 0f; var hi = 1f
    repeat(24) { val mid = (lo + hi) / 2; if (bottomAt(mid) > bottom) hi = mid else lo = mid }
    return ((lo + hi) / 2).coerceIn(0f, 1f)
}

/**
 * A screen grown out of a spot ([into], window px, from the page's width and height) [p] of the way (0 the spot, 1 the
 * whole page): scaled from its top-left, the part shown and its corners shrinking to the spot's, lifted while it moves:
 * a project's editor out of its card (the Gallery's viewer flies only its picture, GalleryViewer's `landingAt`).
 */
private fun Modifier.grownFrom(p: () -> Float, into: (Float, Float) -> androidx.compose.ui.geometry.Rect, radius: Float) = graphicsLayer {
    val g = p()
    val at = grownAt(size.width, size.height, into(size.width, size.height), g, radius)
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = at.scale; scaleY = at.scale
    translationX = at.x; translationY = at.y
    val clipH = at.clipH; val r = at.radius
    shape = object : androidx.compose.ui.graphics.Shape {
        override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
            androidx.compose.ui.graphics.Outline.Generic(androidx.compose.ui.graphics.Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, clipH, androidx.compose.ui.geometry.CornerRadius(r)))
            })
    }
    clip = true
    // a lifted panel while it moves, flat as it lands
    shadowElevation = 8.dp.toPx() * (g * 5f).coerceIn(0f, 1f) * (if (g >= 1f) 0f else 1f)
}

/**
 * The Gallery's viewer, grown out of the tile it was opened from and shrunk back into the tile of the one showing
 * (swiped to another, it lands in that one's), its Pill turning into the home bar's on the way, as a project's editor
 * does (the user, 2026-12-21). A swipe up on its Pill shrinks it with the finger.
 */
@Composable
private fun GalleryViewerLayer(vm: EditsViewModel, navDp: Float) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val grow = remember { Animatable(0f) }
    vm.gallery.open = { grow.value }
    var shown by remember { mutableStateOf<Pair<List<com.jlees.miedits.gallery.GalleryItem>, Int>?>(null) }
    LaunchedEffect(vm.gallery.viewing) {
        val v = vm.gallery.viewing
        if (v != null) {
            // (already open, as after a delete: what it shows changes, nothing grows again)
            val open = shown != null && grow.value >= 0.999f
            shown = v; vm.gallery.viewingUri = v.first.getOrNull(v.second)?.uri?.toString()
            if (!open) { grow.snapTo(0f); grow.animateTo(1f, Motion.switcher) }
        }
        else if (shown != null) {
            if (vm.gallery.closeNow) grow.snapTo(0f) else grow.animateTo(0f, Motion.exit(220))
            vm.gallery.closeNow = false; shown = null; vm.gallery.viewingUri = null
        }
    }
    val v = shown ?: return
    key(v) {
        DisposableEffect(Unit) { onDispose { vm.gallery.pill.forget() } }
        /** Its tile as it is now (window px), else the middle of the screen (scrolled away, or deleted). */
        fun tile(w: Float, h: Float) = vm.gallery.viewingUri?.let { vm.gallery.bounds(it) }?.takeIf { it.width > 1f && it.height > 1f } ?: androidx.compose.ui.geometry.Rect(w * 0.3f, h * 0.4f, w * 0.7f, h * 0.6f)
        var pagePx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        // (not grown as a whole, as an editor is: only the picture flies to its tile, GalleryViewer's `landing`)
        Box(Modifier.fillMaxSize().zIndex(45f).onSizeChanged { pagePx = it }.onGloballyPositioned { vm.gallery.pill.page = it }) {
            // (the picture with the finger, GalleryViewer's viewerOpennessFor; only while it's meant to be open, as the editor's)
            val shrinkTo: (Float) -> Unit = { g -> if (vm.gallery.viewing != null) scope.launch { grow.snapTo(g) } }
            val growBack: () -> Unit = { if (vm.gallery.viewing != null) scope.launch { grow.animateTo(1f, Motion.switcher) } }
            com.jlees.miedits.gallery.GalleryViewer(vm, v.first, v.second, navDp, onShrink = shrinkTo, onShrinkRelease = growBack,
                tile = { tile(pagePx.width.toFloat(), pagePx.height.toFloat()) })
        }
        // as it lands, its tile comes in on top where the real one is (the picture lands there too), so it settles into its spot
        LandingCopy({ grow.value }, 46f, { tile(pagePx.width.toFloat(), pagePx.height.toFloat()) }, androidx.compose.foundation.shape.RoundedCornerShape(6.dp)) {
            v.first.firstOrNull { it.uri.toString() == vm.gallery.viewingUri }?.let { com.jlees.miedits.gallery.Gallery.cached(it) }?.let { b ->
                val img = remember(b) { b.asImageBitmap() }
                androidx.compose.foundation.Image(img, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            }
        }
        // its Pill turns into the home bar's as it shrinks (and back as it grows)
        PillMorph(vm.gallery.pill, { vm.barPill }, { grow.value }, 47f)
    }
}

/**
 * As a layer lands ([grow] under 0.45), a copy of what it lands in, at [at] (window px), coming in on top so it settles
 * into its spot; composed only then (left at rest, see-through, it took taps). The editor's and the viewer's alike (two
 * pasted copies before; the structure audit 2026-12-21).
 */
@Composable
private fun LandingCopy(grow: () -> Float, z: Float, at: () -> androidx.compose.ui.geometry.Rect, shape: androidx.compose.ui.graphics.Shape? = null, content: @Composable () -> Unit) {
    val landingNow by remember { derivedStateOf { grow().let { it > 0.001f && it < 0.45f } } }
    if (!landingNow) return
    Box(Modifier.zIndex(z).layout { m, _ ->
        val o = at()
        val pl = m.measure(androidx.compose.ui.unit.Constraints.fixed(o.width.toInt().coerceAtLeast(1), o.height.toInt().coerceAtLeast(1)))
        layout(pl.width, pl.height) { pl.place(o.left.toInt(), o.top.toInt()) }
    }.graphicsLayer { alpha = ((0.45f - grow()) / 0.3f).coerceIn(0f, 1f); if (shape != null) { this.shape = shape; clip = true } }) { content() }
}

/** An editor's or the viewer's Pill ([place]) turning into the home bar's as it closes, and back as it opens, every frame. */
@Composable
private fun PillMorph(place: com.jlees.miedits.editor.PillPlace, to: () -> androidx.compose.ui.geometry.Rect?, grow: () -> Float, z: Float) {
    val density = LocalDensity.current
    MorphingPill(from = { place.at() }, to = to, m = { 1f - grow() }, z = z) {
        // (laid out as the Pill lays them, from its middle: spread evenly, they jumped at the handover)
        Box(Modifier.width(with(density) { (place.at()?.width ?: 0f).toDp() }).height(70.dp)) { com.jlees.miedits.editor.ToolRowAtRest(place.tools) }
    }
}
