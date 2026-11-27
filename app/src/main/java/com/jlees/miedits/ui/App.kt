// The one screen: the home page, the editor over it, and the sheets, dialogs and notices.
package com.jlees.miedits.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.Sheet
import com.jlees.miedits.data.PanArea
import com.jlees.miedits.data.ThemeMode
import com.jlees.miedits.data.pans
import com.jlees.miedits.editor.EditorScreen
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
        LaunchedEffect(s.showStatusBar, ui.isDark, s.rotateScreen, darkIcons) {
            val ctl = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            ctl.isAppearanceLightStatusBars = darkIcons
            ctl.isAppearanceLightNavigationBars = !ui.isDark
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (s.showStatusBar) ctl.show(WindowInsetsCompat.Type.statusBars()) else ctl.hide(WindowInsetsCompat.Type.statusBars())
            activity.requestedOrientation = if (s.rotateScreen) ActivityInfo.SCREEN_ORIENTATION_FULL_USER else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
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
            // the editor, shown from the moment it starts opening until it has closed
            val editorShown = remember { MutableTransitionState(false) }
            editorShown.targetState = vm.editor != null
            // one Pill on screen: the home bar's hides while the editor's is out of it (opening, open, closing)
            val pillHidden = editorShown.currentState || editorShown.targetState
            CompositionLocalProvider(LocalPan provides s.pans(PanArea.PROJECTS)) { HomeScreen(vm, statusDp, navDp, imeDp, pillHidden, dragSheet, releaseSheet) }

            // the editor opens over the home page, growing out of what opened it (the project's card, or the bar's + for a
            // new one; the middle for a file from another app), and shrinks back as it closes. Its Pill doesn't grow with
            // it: it comes out of the home bar's Pill (EditorPill), so the AnimatedVisibility itself only keeps it shown
            var shownEditor by remember { mutableStateOf(vm.editor) }
            if (vm.editor != null) shownEditor = vm.editor
            val win = LocalWindowInfo.current.containerSize
            val from = vm.openFrom?.takeIf { win.width > 0 && win.height > 0 }
            val origin = from?.let { TransformOrigin(it.center.x / win.width, it.center.y / win.height) } ?: TransformOrigin.Center
            val startScale = from?.let { (it.width / win.width).coerceIn(0.2f, 0.92f) } ?: 0.92f
            val grow = fadeIn(Motion.enter(200)) + scaleIn(Motion.enter(300), initialScale = startScale, transformOrigin = origin)
            val shrink = fadeOut(Motion.exit(150)) + scaleOut(Motion.exit(180), targetScale = maxOf(startScale, 0.6f), transformOrigin = origin)
            AnimatedVisibility(editorShown, Modifier.zIndex(50f), enter = EnterTransition.None, exit = ExitTransition.None) {
                shownEditor?.let { EditorScreen(vm, it, statusDp, navDp, grow, shrink) }
            }

            if (sheetShown != Sheet.NONE) Box(Modifier.fillMaxSize().zIndex(160f)) { CompositionLocalProvider(LocalPan provides s.pans(PanArea.SETTINGS)) {
                OverlaySheet(
                    sheetX, statusDp, imeDp, { closeSheet() },
                    backTowardEnd = sideOf(sheetShown) > 0,
                    onBackDrag = { p -> scope.launch { sheetX.snapTo(sideOf(sheetShown) * p) } },
                    onBackRelease = { close, speed -> if (close) closeSheet(speed) else scope.launch { sheetX.animateTo(0f, Motion.switcher) } },
                    // its search Pill grows out of the home bar's Pill as it slides in, and back into it as it slides out
                    morphFrom = { vm.barPill },
                    morphContent = { MainBarButtons({}, {}, {}) },
                    header = { Txt(if (sheetShown == Sheet.DELETED) "Recently Deleted" else "Settings", 28f, ui.cs.onSurface, ui.extrabold, maxLines = 1) },
                ) {
                    when (sheetShown) {
                        Sheet.SETTINGS -> SettingsView(vm)
                        Sheet.DELETED -> CompositionLocalProvider(LocalListPan provides s.pans(PanArea.DELETED)) { RecentlyDeletedView(vm) }
                        Sheet.NONE -> {}
                    }
                }
            } }

            // the walkthrough, once: the Pill's swipes (each page it opens closes again by itself), then +
            val touring = !s.walkthroughSeen && vm.editor == null
            LaunchedEffect(touring, vm.sheet) { if (touring && vm.sheet != Sheet.NONE) { kotlinx.coroutines.delay(900); vm.sheet = Sheet.NONE } }
            com.jlees.miedits.onboarding.Walkthrough(
                show = touring && (vm.ask == null || vm.ask == com.jlees.miedits.Ask.NewEdit), title = "Welcome to mi. Edits",
                steps = listOf(
                    com.jlees.miedits.onboarding.TourStep("Swipe the Pill right for Recently Deleted", com.jlees.miedits.onboarding.Move.RIGHT, { vm.barPill }) { vm.sheet == Sheet.DELETED },
                    com.jlees.miedits.onboarding.TourStep("Swipe it left for Settings", com.jlees.miedits.onboarding.Move.LEFT, { vm.barPill }) { vm.sheet == Sheet.SETTINGS },
                    com.jlees.miedits.onboarding.TourStep("Tap + to start an edit", com.jlees.miedits.onboarding.Move.TAP, { vm.barPill }) { vm.ask == com.jlees.miedits.Ask.NewEdit },
                ),
                statusDp = statusDp,
            ) { vm.updateSettings { copy(walkthroughSeen = true) } }

            CompositionLocalProvider(LocalPan provides s.pans(PanArea.SETTINGS)) {
                Dialogs(vm)
                com.jlees.miedits.update.WhatsNewDialog(vm)
                UndoBar(Notices.current, onTimeout = { Notices.current = null }, Modifier.align(Alignment.BottomCenter).zIndex(400f).padding(bottom = (maxOf(navDp, 0f) + 92).dp).imePadding())
            }
        }
    }
    }
}

/** The side a sheet comes in from (and leaves by): -1 the left, 1 the right, matching its button on the main bar. */
private fun sideOf(sheet: Sheet) = if (sheet == Sheet.DELETED) -1f else 1f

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
