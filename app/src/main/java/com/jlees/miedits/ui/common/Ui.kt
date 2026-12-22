// Shared UI primitives: Material 3 Expressive theme glue (color roles, Google Sans Flex, Material Symbols, motion).
package com.jlees.miedits.ui.common

import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.runtime.CompositionLocalProvider

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background

import androidx.compose.ui.Alignment

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.draw.drawBehind

import androidx.compose.foundation.layout.padding


import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput

import com.jlees.miedits.data.Spacing

import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.ripple
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jlees.miedits.R
import com.jlees.miedits.data.AppFont

/**
 * Google Sans Flex (M3 Expressive typeface). The heaviest weight uses the rounded (ROND) axis for display text. Android 8
 * (API 26–27) doesn't apply a variable font's axes as set (bold text came out loosely spaced), so there each weight is
 * its own file, cut from the same font (`res/font/gsf_*.ttf`, as mi. Weather's); Android 9 and up use the variable file.
 */
private fun gsf(w: Int, rond: Float = 0f) = if (android.os.Build.VERSION.SDK_INT < 28) Font(bakedWeight(w, rond > 0f), FontWeight(w)) else Font(
    R.font.google_sans_flex, FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("ROND", rond)),
)

private fun bakedWeight(w: Int, round: Boolean) = when (w) {
    400 -> if (round) R.font.gsf_400_round else R.font.gsf_400
    500 -> if (round) R.font.gsf_500_round else R.font.gsf_500
    600 -> if (round) R.font.gsf_600_round else R.font.gsf_600
    700 -> if (round) R.font.gsf_700_round else R.font.gsf_700
    else -> R.font.gsf_800_round // (800 is only ever rounded)
}

private val SansFlexStandard = FontFamily(gsf(400), gsf(500), gsf(600), gsf(700), gsf(800, 100f))
private val SansFlexRounded = FontFamily(gsf(400, 100f), gsf(500, 100f), gsf(600, 100f), gsf(700, 100f), gsf(800, 100f))

/** The family for the user's Font setting: SYSTEM is the phone's own font. */
fun appFont(font: AppFont) = when (font) {
    AppFont.STANDARD -> SansFlexStandard
    AppFont.ROUNDED -> SansFlexRounded
    AppFont.SYSTEM -> FontFamily.Default
}

private val typographyCache = HashMap<AppFont, androidx.compose.material3.Typography>()

/** The M3 type scale set in the user's font. */
fun appTypography(font: AppFont) = typographyCache.getOrPut(font) { androidx.compose.material3.Typography().run {
    val family = appFont(font)
    fun TextStyle.f() = copy(fontFamily = family)
    copy(
        displayLarge.f(), displayMedium.f(), displaySmall.f(), headlineLarge.f(), headlineMedium.f(), headlineSmall.f(),
        titleLarge.f(), titleMedium.f(), titleSmall.f(), bodyLarge.f(), bodyMedium.f(), bodySmall.f(),
        labelLarge.f(), labelMedium.f(), labelSmall.f(),
    )
} }

/** Material 3 Expressive motion scheme springs (MotionScheme.expressive()). */
/**
 * The widest the Pill, pages and panels get (dp): on a tablet, a foldable opened up, or a phone turned sideways they keep
 * a comfortable width, centred, instead of stretching edge to edge.
 */
const val COMFORTABLE_WIDTH = 720

object Motion {
    /** Sheets sliding in and out: quick and settles fast (no long spring tail). */
    val switcher = spring(dampingRatio = 0.9f, stiffness = 900f, visibilityThreshold = 0.001f)

    fun <T> fastSpatial(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.6f, stiffness = 800f) // pill swap, sheet open
    fun <T> spatial(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.8f, stiffness = 380f)     // settles, resets
    fun <T> noBounce(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = 600f)      // settles without overshoot (the Pill growing, the switcher's search)
    fun <T> springBack(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.45f, stiffness = 500f) // the Pill settling after a drag

    /** Something arriving (a panel, a dialog): fast at first, settling gently into place (Material's emphasized decelerate). */
    fun <T> enter(ms: Int = 250, delay: Int = 0): FiniteAnimationSpec<T> = androidx.compose.animation.core.tween(ms, delay, easing = ENTER)
    /** Something leaving: it gathers speed on its way out, and goes quicker than it came (Material's emphasized accelerate). */
    fun <T> exit(ms: Int = 150, delay: Int = 0): FiniteAnimationSpec<T> = androidx.compose.animation.core.tween(ms, delay, easing = EXIT)
    private val ENTER = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    private val EXIT = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
}

/** App-wide styling inputs: the M3 color scheme plus the user's shape/size/density/weight settings. */
@Immutable
data class UiConfig(
    val cs: ColorScheme = darkColorScheme(),
    val isDark: Boolean = true,
    val radius: Int = 28,
    val fontScale: Float = 1f,
    val padding: Spacing = Spacing.NORMAL,
    val font: FontFamily = appFont(AppFont.STANDARD),
    /** Pure Black is on and showing: backgrounds that fill the screen are true black. */
    val pureBlack: Boolean = false,
    val listStyle: com.jlees.miedits.data.ListStyle = com.jlees.miedits.data.ListStyle.CARDS,
    /** The accent exactly as picked (mi. Edits' magenta by default); null for wallpaper colours. */
    val vivid: Color? = null,
) {
    // Type weights
    val regular get() = FontWeight.W400
    val semibold get() = FontWeight.W500
    val bold get() = FontWeight.W600
    val extrabold get() = FontWeight.W800
}

val LocalUi = staticCompositionLocalOf { UiConfig() }

/**
 * Whether one-line text that doesn't fit pans here ([panIfLong]) or ends in "…". Each place that may pan (Settings, the
 * project list, Recently Deleted) provides it from Look & Feel › Pan Overflowed Text.
 */
val LocalPan = compositionLocalOf { false }

/**
 * Android's "Remove animations" (Accessibility; the animator scale at 0), read each time the app comes back to the
 * front: then nothing of mi. Edits' own moves on its own (panning text, looping hints), as mi-brand asks.
 */
object ReducedMotion {
    var on by mutableStateOf(false); private set
    fun read(ctx: android.content.Context) {
        on = runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/**
 * Whether a list's rows pan (each list has its own switch under Pan Overflowed Text). The page around a list (its
 * menus, pop-ups) pans as Settings does ([LocalPan]); only its rows ([ListRowPan]) use this.
 */
val LocalListPan = compositionLocalOf { false }

/** A list row's text pans as its list's switch says ([LocalListPan]), not as the page around it. */
@Composable
fun ListRowPan(content: @Composable () -> Unit) = CompositionLocalProvider(LocalPan provides LocalListPan.current, content = content)

/**
 * One-line text that doesn't fit pans to show the rest instead of ending in "…": it waits at the start, slides slowly to
 * the end, carries on round to the start, and waits again. Text that fits stays still (nothing runs).
 */
fun Modifier.panIfLong(): Modifier = basicMarquee(
    iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 2000,
    spacing = MarqueeSpacing.fractionOfContainer(1f / 4f), velocity = 30.dp,
)

/** Text in mi's font and sizes; with [maxLines] 1, text too long for its line pans where that's on ([LocalPan]), else ends in "…". */
@Composable
fun Txt(
    text: String,
    size: Float,
    color: Color,
    weight: FontWeight,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    scaled: Boolean = true,
    lineHeight: Float? = null,
    align: androidx.compose.ui.text.style.TextAlign? = null,
    /** One line shrunk to fit, down to this size, rather than cut off (a card's headline at the largest text sizes). */
    shrinkTo: Float? = null,
) {
    val fs = if (scaled) size * LocalUi.current.fontScale else size
    val oneLine = maxLines == 1 && LocalPan.current && !ReducedMotion.on
    BasicText(
        text = text,
        modifier = if (oneLine) modifier.panIfLong() else modifier,
        maxLines = maxLines,
        autoSize = shrinkTo?.let { androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = it.sp, maxFontSize = fs.sp) },
        softWrap = !oneLine,
        overflow = if (oneLine) TextOverflow.Clip else TextOverflow.Ellipsis,
        style = TextStyle(
            color = color, fontSize = fs.sp, fontFamily = LocalUi.current.font, fontWeight = weight,
            lineHeight = lineHeight?.sp ?: TextUnit.Unspecified,
            textAlign = align ?: androidx.compose.ui.text.style.TextAlign.Unspecified,
        ),
    )
}

/** Material Symbols Rounded icon, sized in dp. */
@Composable
fun Sym(name: String, size: Float, color: Color, modifier: Modifier = Modifier, label: String? = null) {
    val res = SymbolRes[name] ?: return
    // [label]: what a screen reader says for an icon-only control; icons beside their own text stay silent
    Icon(painterResource(res), label, modifier.size(size.dp), tint = color)
}

/** Clickable with the Material ripple. Clip the modifier first for a shaped ripple. */
fun Modifier.touchable(enabled: Boolean = true, source: androidx.compose.foundation.interaction.MutableInteractionSource? = null, onClick: () -> Unit): Modifier =
    clickable(interactionSource = source, indication = ripple(), enabled = enabled, onClick = onClick)

/**
 * A row that turns something on and off ([MiSwitch] beside it): a switch to screen readers, which say whether it's
 * on (a plain click said nothing of it), with the ripple.
 */
fun Modifier.switchable(on: Boolean, onChange: (Boolean) -> Unit): Modifier =
    toggleable(value = on, interactionSource = null, indication = ripple(), role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)

/** M3 switch with the expressive check thumb icon; shown only: the row around it takes the tap. */
@Composable
fun MiSwitch(checked: Boolean) {
    Switch(
        checked = checked, onCheckedChange = null,
        thumbContent = if (checked) { { Sym("check", 16f, MaterialTheme.colorScheme.onPrimaryContainer) } } else null,
        colors = SwitchDefaults.colors(),
    )
}

/** List Spacing's row height and gap, shared by the lists. */
fun rowHeight(padding: Spacing, fontScale: Float): Float = fontScale * when (padding) { Spacing.COMPACT -> 48f; Spacing.AIRY -> 72f; Spacing.NORMAL -> 58f }

/** Look & Feel › List Style is Table: the project list and Recently Deleted show as a table of rows, not separate cards. */
val UiConfig.tableLists get() = listStyle == com.jlees.miedits.data.ListStyle.TABLE

/**
 * A row of the project list or Recently Deleted: its own rounded card (List Style: Cards), or (Table) flat on the page, edge to
 * edge, with a thin line under it, flush with the rows around it. Swiping a table row reddens the whole row, rounded by
 * the Corners setting like the cards.
 */
@Composable
fun Modifier.listRow(): Modifier {
    val ui = LocalUi.current
    if (!ui.tableLists) return clip(androidx.compose.foundation.shape.RoundedCornerShape(ui.radius.dp)).background(ui.cs.surfaceContainerHighest)
    val line = ui.cs.outlineVariant.copy(alpha = 0.6f)
    // edge to edge, the line too; the row's content comes in a little more, in line with the date headers
    return drawBehind { drawLine(line, androidx.compose.ui.geometry.Offset(0f, size.height - 0.5f), androidx.compose.ui.geometry.Offset(size.width, size.height - 0.5f), 1f) }
        .padding(horizontal = 5.dp)
}

/** The space between those rows: List Spacing's in Cards, none in Table (they meet at their lines). */
@Composable
fun listGap(): Float = LocalUi.current.let {
    if (it.tableLists) 0f else when (it.padding) { Spacing.COMPACT -> 8f; Spacing.AIRY -> 25f; Spacing.NORMAL -> 15f }
}

/** The space either side of those lists: the cards sit in from the edges; a table runs edge to edge. */
@Composable
fun listSides() = if (LocalUi.current.tableLists) 0.dp else 20.dp

/** What else is in those lists (date headers, a choice, notes) keeps the cards' margin in a table, off the screen's edges. */
@Composable
fun Modifier.listInset(): Modifier = if (LocalUi.current.tableLists) padding(horizontal = 20.dp) else this

/**
 * The main action's fill (the home bar's +): the accent itself, as vivid as the app icon's, in light and dark. The
 * scheme's primary is a pastel of it in dark mode, too soft for the one thing that should stand out. Wallpaper colours
 * have no single accent, so they use primary.
 */
val UiConfig.mainAction: Color get() = vivid ?: cs.primary
/** What sits on [mainAction]: white, or black on a light accent (yellow). */
val UiConfig.onMainAction: Color get() = if (vivid == null) cs.onPrimary else if (vivid.luminance() > 0.6f) Color.Black else Color.White

/** The home page's background (and an open project's). Light mode mixes in a little accent, so it doesn't read as colourless. */
val UiConfig.homeBackground: Color get() = if (isDark) cs.surface else androidx.compose.ui.graphics.lerp(cs.surface, cs.primaryContainer, 0.15f)

/** The Pill's outer bar (and every Pill-shaped bar copying it: the sheets' search Pill, the guide's). */
val UiConfig.pillBar: Color get() = if (isDark) cs.surfaceContainerHigh else androidx.compose.ui.graphics.lerp(cs.surfaceContainerHighest, cs.primaryContainer, 0.45f)
/** The lighter field inside the Pill's bar (the search field, the find field). */
val UiConfig.pillField: Color get() = if (isDark) cs.surfaceContainerHighest else androidx.compose.ui.graphics.lerp(cs.surfaceDim, cs.primaryContainer, 0.4f)

/** A row tile's fill: a step darker than the row, but not Pure Black's black (a hole in a grey row). */
@androidx.compose.runtime.Composable
fun rowTileColor() = LocalUi.current.let { if (it.pureBlack) it.cs.surfaceContainer else it.cs.surfaceContainerLow }

/** A list row's leading tile: a 44dp circle holding an icon or a cover. */
@androidx.compose.runtime.Composable
fun RowIconTile(content: @androidx.compose.runtime.Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) = androidx.compose.foundation.layout.Box(
    Modifier.padding(end = 15.dp).size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(rowTileColor()),
    contentAlignment = Alignment.Center, content = content,
)

// ---- animation without recomposition: these read their value during layout only, so an animating value re-lays-out
// the element each frame instead of recomposing (re-running) everything inside it.

/** Padding in dp from animated values. */
fun Modifier.paddingDp(start: () -> Float = { 0f }, top: () -> Float = { 0f }, end: () -> Float = { 0f }, bottom: () -> Float = { 0f }) = layout { m, c ->
    val s = start().dp.roundToPx(); val t = top().dp.roundToPx(); val e = end().dp.roundToPx(); val b = bottom().dp.roundToPx()
    val p = m.measure(c.offset(-(s + e), -(t + b)))
    layout(c.constrainWidth(p.width + s + e), c.constrainHeight(p.height + t + b)) { p.place(s, t) }
}

/**
 * Swallows the touches its content leaves (a panel's, a sheet's, a scrim's), so nothing under it gets them. Content
 * only: no click semantics, so a screen reader still reads what's inside one item at a time (a `clickable` here merged
 * a whole sheet into one silent button). [onTap]: a scrim's tap (it closes what's over it), labelled for screen readers.
 */
fun Modifier.blockTouches(onTap: (() -> Unit)? = null): Modifier =
    if (onTap != null) this.clickable(interactionSource = null, indication = null, onClickLabel = "Close", onClick = onTap)
    else this.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false).consume()
            // only the lift, so nothing behind takes it for a tap. Never the moves: drag detection (a slider, a list's
            // scroll, a row scrolling sideways) gives up when a parent has consumed a move, and every drag inside died
            do { val e = awaitPointerEvent(); e.changes.forEach { if (!it.pressed && it.previousPressed) it.consume() } } while (e.changes.any { it.pressed })
        }
    }

/** An action row in a choice list: at least 48 tall, 12dp corners, a 22dp symbol, the label. */
@Composable
fun MenuRow(icon: String, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val ui = LocalUi.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).touchable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sym(icon, 22f, if (danger) ui.cs.error else ui.cs.onSurfaceVariant, Modifier.padding(end = 16.dp))
        Txt(label, 15f, if (danger) ui.cs.error else ui.cs.onSurface, ui.semibold, maxLines = 1)
    }
}

/** A title TalkBack can jump to (its headings: page, section, panel and dialog titles; none were, the usability audit 2026-12-21). */
fun Modifier.asHeading(): Modifier = semantics { heading() }

/** Where this is on screen (window px) while it's still laid out, else null (a card or tile scrolled away). */
fun androidx.compose.ui.layout.LayoutCoordinates?.windowBounds(): androidx.compose.ui.geometry.Rect? =
    this?.takeIf { it.isAttached }?.boundsInWindow()

/**
 * Where this card or tile is, kept in [places] under [key] while it's laid out (forgotten once it's scrolled away: an old
 * place sent what lands into another), and see-through while [hidden] (what came out of it is out). Cards and tiles
 * alike (two ways before; the structure audit 2026-12-21).
 */
@androidx.compose.runtime.Composable
fun Modifier.placedIn(places: MutableMap<String, androidx.compose.ui.layout.LayoutCoordinates>, key: String, hidden: () -> Boolean): Modifier {
    androidx.compose.runtime.DisposableEffect(places, key) { onDispose { places.remove(key) } }
    return onGloballyPositioned { places[key] = it }.graphicsLayer { alpha = if (hidden()) 0f else 1f }
}
