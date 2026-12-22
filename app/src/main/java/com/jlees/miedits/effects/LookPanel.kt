// The Adjust panel's contents, shared by the photo editor and a video clip's Adjust: section chips (Light, Color,
// Curve, Mix, Grading, Effects, Detail) over that section's controls. It only reports changes ([onChange] while a
// finger moves, [onDone] when it lifts, so a whole drag undoes in one go): each editor decides where the look lives.
// The curve and the grading wheels follow LightCraft's CurveTool and GradingWheel (MIT), drawn the mi. way.
package com.jlees.miedits.effects

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.jlees.miedits.ui.common.*
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** The Adjust panel's sections. */
enum class LookSection(val label: String) {
    LIGHT("Light"), COLOR("Color"), CURVE("Curve"), MIX("Mix"), GRADING("Grading"), EFFECTS("Effects"), DETAIL("Detail"),
    /** A spot edit's own detail: clarity, texture, sharpening and blur, just where it is. */
    SPOT_DETAIL("Detail"),
}

/** The sections a whole picture's Adjust shows (a spot edit's own Detail is for spot edits). */
val LOOK_SECTIONS = LookSection.entries - LookSection.SPOT_DETAIL

/** A video's Adjust: the basics (the user, 2026-12-15: a video editor doesn't need a photo editor's every control). */
val VIDEO_SECTIONS = listOf(LookSection.LIGHT, LookSection.COLOR, LookSection.EFFECTS, LookSection.DETAIL)

/** The sections a mask's adjustments can use: light, colour, and its detail (blur and sharpening too, the user 2026-12-09). */
val MASK_SECTIONS = listOf(LookSection.LIGHT, LookSection.COLOR, LookSection.SPOT_DETAIL)

/** One setting of a look, for the Adjust panel's row of settings: its value, range and how to set it. */
private class Param(val label: String, val icon: String, val value: Float, val range: ClosedFloatingPointRange<Float> = -1f..1f,
    val stops: Boolean = false, val track: TrackColours? = null, val set: (Float) -> Look)

@Composable
fun LookPanel(
    look: Look, onChange: (Look) -> Unit, onDone: () -> Unit,
    sections: List<LookSection> = LOOK_SECTIONS, modifier: Modifier = Modifier,
    /** A video's: each section's few main settings (VIDEO_SECTIONS), not a photo's every one. */
    basic: Boolean = false,
) {
    var section by rememberSaveable { mutableStateOf(sections.first()) }
    if (section !in sections) section = sections.first()
    // a section of sliders is a row of its settings (each with its value) and one slider, for the setting picked: far
    // shorter than all of them stacked, so the photo or video stays big above the panel
    val params: List<Param>? = when (section) {
        LookSection.LIGHT -> listOf(
            Param("Exposure", "exposure", look.exposure, -4f..4f, stops = true) { look.copy(exposure = it) },
            Param("Contrast", "contrast", look.contrast) { look.copy(contrast = it) },
            Param("Highlights", "lightbulb", look.highlights) { look.copy(highlights = it) },
            Param("Shadows", "tonality", look.shadows) { look.copy(shadows = it) },
        ) + if (basic) emptyList() else listOf(
            Param("Whites", "brightness_6", look.whites) { look.copy(whites = it) },
            Param("Blacks", "contrast_square", look.blacks) { look.copy(blacks = it) },
        )
        LookSection.COLOR -> listOfNotNull(
            Param("Temp", "ac_unit", look.temp, track = TrackColours.TEMP) { look.copy(temp = it) },
            Param("Tint", "colors", look.tint, track = TrackColours.TINT) { look.copy(tint = it) },
            if (basic) null else Param("Vibrance", "auto_awesome", look.vibrance) { look.copy(vibrance = it) },
            Param("Saturation", "invert_colors", look.saturation) { look.copy(saturation = it) },
        )
        LookSection.EFFECTS -> if (basic) listOf(
            Param("Vignette", "vignette", look.vignette) { look.copy(vignette = it) },
            Param("Grain", "grain", look.grain, 0f..1f) { look.copy(grain = it) },
            Param("Fade", "filter_vintage", look.fade, 0f..1f) { look.copy(fade = it) },
        ) else listOf(
            Param("Clarity", "auto_fix_high", look.clarity) { look.copy(clarity = it) },
            Param("Texture", "density_medium", look.texture) { look.copy(texture = it) },
            Param("Dehaze", "filter_hdr", look.dehaze) { look.copy(dehaze = it) },
            Param("Blur", "blur_on", look.blur, 0f..1f) { look.copy(blur = it) },
            Param("Vignette", "vignette", look.vignette) { look.copy(vignette = it) },
            Param("Grain", "grain", look.grain, 0f..1f) { look.copy(grain = it) },
            Param("Fade", "filter_vintage", look.fade, 0f..1f) { look.copy(fade = it) },
        )
        LookSection.DETAIL -> (if (basic) listOf(Param("Clarity", "auto_fix_high", look.clarity) { look.copy(clarity = it) }) else emptyList()) +
            listOf(Param("Sharpening", "deblur", look.sharpen, 0f..1f) { look.copy(sharpen = it) })
        LookSection.SPOT_DETAIL -> listOf(
            Param("Clarity", "auto_fix_high", look.clarity) { look.copy(clarity = it) },
            Param("Texture", "density_medium", look.texture) { look.copy(texture = it) },
            Param("Sharpening", "deblur", look.sharpen, 0f..1f) { look.copy(sharpen = it) },
            Param("Blur", "blur_on", look.blur, 0f..1f) { look.copy(blur = it) },
        )
        else -> null
    }
    var picked by rememberSaveable(section) { mutableIntStateOf(0) }
    Column(modifier.fillMaxWidth()) {
        if (sections.size > 1) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chips(sections.map { it.label }, sections.indexOf(section), Modifier.weight(1f)) { section = sections[it] }
        }
        if (params != null) {
            if (params.size > 1) ParamRow(params, picked.coerceIn(params.indices)) { picked = it }
            val p = params[picked.coerceIn(params.indices)]
            LookSlider(p.label, p.value, p.range, stops = p.stops, track = p.track, onDone = onDone) { onChange(p.set(it)) }
        } else when (section) {
            LookSection.CURVE -> CurveEditor(look.curves, { onChange(look.copy(curves = it)) }, onDone)
            LookSection.MIX -> MixControls(look, onChange, onDone)
            LookSection.GRADING -> GradingControls(look.grading, { onChange(look.copy(grading = it)) }, onDone)
            else -> {}
        }
    }
}

/**
 * Auto: light and colour set from the picture in one tap, each still on its own slider to tune after; [on] (the accent)
 * while it is, and tapped again it puts back what was there before.
 */
@Composable
fun AutoChip(on: Boolean, onClick: () -> Unit) {
    val ui = LocalUi.current
    val bg by animateColorAsState(if (on) ui.cs.primary else ui.cs.secondaryContainer, label = "auto")
    val fg = if (on) ui.cs.onPrimary else ui.cs.onSecondaryContainer
    Row(
        Modifier.minimumInteractiveComponentSize().height(40.dp).clip(RoundedCornerShape(20.dp)).background(bg).touchable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = if (on) "Auto is on: tap to take it off" else "Auto: set light and colour from the picture"; selected = on }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sym("auto_fix_high", 18f, fg, Modifier.padding(end = 6.dp)); Txt("Auto", 14f, fg, ui.semibold)
    }
}

/**
 * A chip with an icon, pinned at the start of a row of [Chips] (set apart by a [NoneDivider]), as Auto was: a page of
 * its own kind (a video over the video's Overlay page in Adjust). The chosen one in the accent's container, as a chip's.
 */
@Composable
fun PinnedChip(label: String, icon: String, on: Boolean, onClick: () -> Unit) {
    val ui = LocalUi.current
    val bg by animateColorAsState(if (on) ui.cs.primaryContainer else ui.cs.secondaryContainer, label = "pinned")
    val fg = if (on) ui.cs.onPrimaryContainer else ui.cs.onSecondaryContainer
    Row(
        Modifier.minimumInteractiveComponentSize().height(40.dp).clip(RoundedCornerShape(20.dp)).background(bg).touchable(onClick = onClick)
            .semantics(mergeDescendants = true) { selected = on }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { Sym(icon, 18f, fg, Modifier.padding(end = 6.dp)); Txt(label, 14f, fg, ui.semibold, maxLines = 1) }
}

/** A section's settings side by side, each an [IconChoice] (a changed one ringed). */
@Composable
private fun ParamRow(params: List<Param>, picked: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        params.forEachIndexed { i, p -> IconChoice(p.label, p.icon, i == picked, marked = p.value != 0f) { onPick(i) } }
    }
}

/**
 * One of a row of choices (Adjust's settings, Sound's effects): an icon in a circle, the picked one in the accent's
 * container, a [marked] one (changed from its default) ringed, over its name.
 */
@Composable
fun IconChoice(label: String, icon: String, on: Boolean, marked: Boolean = false, onClick: () -> Unit) {
    val ui = LocalUi.current
    val bg by animateColorAsState(if (on) ui.cs.primaryContainer else ui.cs.surfaceContainerHighest, label = "choice")
    Column(
        Modifier.width(64.dp).clip(RoundedCornerShape(14.dp)).touchable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label + if (on) ", chosen" else "" }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(bg)
            .border(if (marked && !on) 2.dp else 0.dp, if (marked && !on) ui.cs.primary else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
            Sym(icon, 20f, if (on) ui.cs.onPrimaryContainer else ui.cs.onSurfaceVariant)
        }
        Txt(label, 11f, if (on) ui.cs.primary else ui.cs.onSurfaceVariant, ui.semibold, Modifier.padding(top = 3.dp), maxLines = 2, align = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 13f)
    }
}

/** A row of choice chips (the mi. folder chips): the chosen one in the accent's container. Scrolls sideways when it's wide. */
@Composable
fun Chips(labels: List<String>, chosen: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label ->
            Chip(label, i == chosen) { onPick(i) }
            if (i == 0 && labels.size > 1 && isNoneLabel(label)) NoneDivider(Modifier.height(40.dp))
        }
    }
}

/** A row of colour swatches (sideways, like every row in a panel), the chosen one ringed. [label]: each one's name for screen readers. */
@Composable
fun Swatches(colors: List<Long>, chosen: Long, modifier: Modifier = Modifier, label: String = "Color", onPick: (Long) -> Unit) {
    val ui = LocalUi.current
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        colors.forEach { c ->
            val on = (c and 0xFFFFFF) == (chosen and 0xFFFFFF)
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Color(c.toInt()).copy(alpha = 1f))
                    .border(if (on) 3.dp else 1.dp, if (on) ui.cs.primary else ui.cs.outlineVariant, CircleShape)
                    .touchable { onPick(c) }.semantics { contentDescription = "$label: ${com.jlees.miedits.logic.colorName(c)}" + if (on) ", chosen" else "" },
            )
        }
    }
}

/** One choice chip: the chosen one in the accent's container. */
@Composable
fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val ui = LocalUi.current
    val bg by animateColorAsState(if (on) ui.cs.primaryContainer else ui.cs.surfaceContainerHighest, label = "chip")
    // 40dp to look at, 48dp to tap (the touch area every control has)
    Box(Modifier.minimumInteractiveComponentSize().height(40.dp).clip(CircleShape).background(bg).touchable(onClick = onClick).semantics { if (on) stateDescription = "Chosen" }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Txt(label, 14f, if (on) ui.cs.onPrimaryContainer else ui.cs.onSurfaceVariant, ui.semibold, maxLines = 1)
    }
}

/** A choice meaning "nothing" (None, Off), which leads its row and is set apart from the real choices by [NoneDivider]. */
fun isNoneLabel(label: String) = label == "None" || label == "Off"

/** The thin upright line between a row's "nothing" choice and the rest, so turning an effect off never reads as one of them. */
@Composable
fun NoneDivider(modifier: Modifier = Modifier) {
    Box(modifier.padding(vertical = 8.dp).width(1.dp).background(LocalUi.current.cs.outlineVariant))
}

/** Colours a slider's track can show (temperature from blue to amber, tint from green to magenta). */
enum class TrackColours(val from: Color, val to: Color) { TEMP(Color(0xFF4A90E2), Color(0xFFF5A623)), TINT(Color(0xFF4CAF50), Color(0xFFD94BD0)) }

/**
 * One adjustment: its name and value over a track that fills from zero (or from the start, for a 0..1 one) to the
 * thumb. Drag anywhere on it to move the value (it follows the finger), double-tap to put it back. A tick as it
 * passes zero. [stops]: shown as "+0.3" (exposure), else -100..100.
 */
/** A slider's name and value widths: the same on every slider, so their tracks line up and match on a page. */
private val SLIDER_LABEL = 96.dp
private val SLIDER_VALUE = 56.dp

@Composable
fun LookSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float> = -1f..1f, stops: Boolean = false,
    track: TrackColours? = null, format: ((Float) -> String)? = null, onDone: () -> Unit = {},
    /** Where it snaps to (with a tick) as it passes, and goes back to on a double tap: zero (or the start) unless said. */
    default: Float? = null,
    /** What may be typed in, when more than the track reaches (an overlay's turn: any number of whole turns). */
    typed: ClosedFloatingPointRange<Float> = range,
    /** The track alone, no name or value (Straighten's bar in the Pill, the user, 2026-12-20; a screen reader still hears both). */
    bare: Boolean = false,
    onChange: (Float) -> Unit,
) {
    // gestures outlive a composition: they call today's callbacks (and values), never the first ones they saw
    @Suppress("NAME_SHADOWING") val onChange by rememberUpdatedState(onChange)
    @Suppress("NAME_SHADOWING") val onDone by rememberUpdatedState(onDone)
    val ui = LocalUi.current
    val haptics = LocalHaptics.current
    val centre = default ?: if (range.start < 0f) 0f else range.start
    var typing by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(value)
    // (read live by a drag: a track that moves with its value, an overlay's turn, carries on round, never restarts)
    val reach by rememberUpdatedState(range)
    val bounds by rememberUpdatedState(typed)
    val centreNow by rememberUpdatedState(centre)
    val text = if (format != null) format(value) else if (stops) (if (value > 0) "+" else "") + "%.1f".format(java.util.Locale.US, value)
        else Math.round(value * 100).let { if (it > 0 && range.start < 0f) "+$it" else "$it" }
    // one line, the name, the track and the value (panels stay short: the photo or the video above gets the room)
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)
        .semantics {
            contentDescription = label; stateDescription = text
            progressBarRangeInfo = ProgressBarRangeInfo(value, range)
            setProgress { v -> onChange(v.coerceIn(range.start, range.endInclusive)); onDone(); true }
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // (its name and its value each one width, so every slider on a page has the same track: the user, 2026-12-20)
        // (two lines at the largest text, never cut to "Hi…": the usability audit 2026-12-21)
        // (its width grows with the text's size, alike on every slider so the tracks still line up)
        val textScale = (androidx.compose.ui.platform.LocalDensity.current.fontScale * ui.fontScale).coerceIn(1f, 1.8f)
        if (!bare) Txt(label, 13f, ui.cs.onSurface, ui.semibold, Modifier.width(SLIDER_LABEL * textScale).padding(end = 12.dp), maxLines = 2, lineHeight = 16f)
        val fill = ui.cs.primary; val rail = ui.cs.surfaceContainerHighest; val thumb = ui.cs.primary; val zeroMark = ui.cs.outline
        Canvas(
            Modifier.weight(1f).height(40.dp)
                .pointerInput(range, centre) { detectTapGestures(onDoubleTap = { onChange(centre); onDone() }) }
                .pointerInput(Unit) {
                    var v = 0f
                    detectDragGestures(
                        onDragStart = { v = current.coerceIn(bounds.start, bounds.endInclusive) },
                        onDragEnd = { onDone() }, onDragCancel = { onDone() },
                    ) { ch, drag ->
                        ch.consume()
                        val before = v; val range = reach; val centre = centreNow
                        // (past the track only when more may be typed: a turn goes on round)
                        v = (v + drag.x / size.width * (range.endInclusive - range.start)).coerceIn(bounds.start, bounds.endInclusive)
                        // its default holds it a moment as it passes (a tick as it lands): easy to put back exactly
                        val snap = (range.endInclusive - range.start) * 0.025f
                        val at = kotlin.math.abs(v - centre) < snap
                        if (at && kotlin.math.abs(before - centre) >= snap) haptics?.tick()
                        onChange(if (at) centre else Math.round(v * 100) / 100f)
                    }
                },
        ) {
            val h = 6.dp.toPx(); val y = size.height / 2
            val span = range.endInclusive - range.start
            fun xOf(t: Float) = (t - range.start) / span * size.width
            if (track != null) drawRoundRect(Brush.horizontalGradient(listOf(track.from, track.to)), Offset(0f, y - h / 2), Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(h / 2), alpha = 0.6f)
            else drawRoundRect(rail, Offset(0f, y - h / 2), Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            // (held at the track's ends: a value past them, zoomed or turned further by hand, shows in its number, the user, 2026-12-20)
            val a = xOf(centre.coerceIn(range.start, range.endInclusive)); val b = xOf(value.coerceIn(range.start, range.endInclusive))
            if (track == null && a != b) drawRoundRect(fill, Offset(minOf(a, b), y - h / 2), Size(kotlin.math.abs(b - a), h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            if (range.start < 0f) drawLine(zeroMark, Offset(a, y - 9.dp.toPx()), Offset(a, y + 9.dp.toPx()), 2.dp.toPx())
            drawCircle(thumb, 9.dp.toPx(), Offset(b, y))
        }
        // its value: tapped, typed in exactly (a speed, a volume, a length)
        if (!bare) Txt(text, 13f, if (value != centre) ui.cs.primary else ui.cs.onSurfaceVariant, ui.bold,
            Modifier.padding(start = 4.dp).clip(RoundedCornerShape(8.dp)).touchable { typing = true }.padding(horizontal = 8.dp, vertical = 10.dp).widthIn(min = SLIDER_VALUE),
            scaled = false, align = androidx.compose.ui.text.style.TextAlign.End)
    }
    if (typing) ValueEntry(label, value, typed, { format?.invoke(it) ?: if (stops) "%.1f".format(java.util.Locale.US, it) else "${Math.round(it * 100)}" },
        close = { typing = false }) { onChange(it); onDone() }
}

/** The number in a slider's shown value ("+12", "120%", "1.5×", "0.4 s"), or null when there's none. Pure. */
internal fun numberIn(text: String): Double? = Regex("[-+]?\\d+(?:\\.\\d+)?").find(text.replace('−', '-'))?.value?.toDoubleOrNull()

/**
 * The value in [range] that shows as [typed] (the number the slider shows, however it shows it: a share as a percentage,
 * a speed with ×), found by halving, as what's shown only grows with the value; null when it can't show that. Pure.
 */
internal fun valueFor(typed: Double, range: ClosedFloatingPointRange<Float>, shown: (Float) -> String): Float? {
    val lo0 = numberIn(shown(range.start)) ?: return null; val hi0 = numberIn(shown(range.endInclusive)) ?: return null
    if (hi0 <= lo0) return null
    if (typed <= lo0) return range.start
    if (typed >= hi0) return range.endInclusive
    // the number itself when that's what it shows (a turn of 720°: halving landed on 719.5, half a degree off level)
    typed.toFloat().let { if (it in range && numberIn(shown(it)) == typed) return it }
    var lo = range.start; var hi = range.endInclusive
    repeat(40) { val mid = (lo + hi) / 2; if ((numberIn(shown(mid)) ?: return null) < typed) lo = mid else hi = mid }
    return Math.round(hi * 1000) / 1000f
}

/** A slider's value typed in: its number, kept to what the slider reaches. */
@Composable
private fun ValueEntry(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: (Float) -> String, close: () -> Unit, onSet: (Float) -> Unit) {
    var text by remember { mutableStateOf(numberIn(shown(value))?.let { if (it % 1.0 == 0.0) "${it.toLong()}" else "$it" } ?: "") }
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    val ui = LocalUi.current
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(250); runCatching { fr.requestFocus() } }
    fun save() { text.trim().replace(',', '.').toDoubleOrNull()?.let { valueFor(it, range, shown) }?.let(onSet); close() }
    com.jlees.miedits.ui.common.WindowModal(close) {
        com.jlees.miedits.ui.common.DialogCard(label, actions = {
            com.jlees.miedits.ui.common.DialogAction("Cancel") { close() }
            com.jlees.miedits.ui.common.DialogAction("Set", main = true) { save() }
        }) {
            androidx.compose.foundation.text.BasicTextField(text, { text = it.filter { c -> c.isDigit() || c in ".,-+" }.take(8) },
                Modifier.fillMaxWidth().height(56.dp).background(ui.cs.surfaceContainerHighest, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 16.dp)
                    .focusRequester(fr),
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = ui.cs.onSurface, fontFamily = ui.font, fontWeight = androidx.compose.ui.text.font.FontWeight.W600, fontSize = 18.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(ui.cs.primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }))
            Txt("${shown(range.start)} to ${shown(range.endInclusive)}", 13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(start = 4.dp, top = 8.dp))
        }
    }
}

/** The point curve: a channel at a time over a grid. Tap to add a point, drag one to move it, double-tap it to remove it. */
@Composable
private fun CurveEditor(curves: Curves, onChange: (Curves) -> Unit, onDone: () -> Unit) {
    // gestures outlive a composition: they call today's callbacks (and values), never the first ones they saw
    @Suppress("NAME_SHADOWING") val curves by rememberUpdatedState(curves)
    @Suppress("NAME_SHADOWING") val onChange by rememberUpdatedState(onChange)
    @Suppress("NAME_SHADOWING") val onDone by rememberUpdatedState(onDone)
    val ui = LocalUi.current
    var ch by rememberSaveable { mutableIntStateOf(0) }
    val pts = when (ch) { 1 -> curves.r; 2 -> curves.g; 3 -> curves.b; else -> curves.rgb }
    fun set(p: CurvePoints) = onChange(when (ch) { 1 -> curves.copy(r = p); 2 -> curves.copy(g = p); 3 -> curves.copy(b = p); else -> curves.copy(rgb = p) })
    val lineColour = when (ch) { 1 -> Color(0xFFE5484D); 2 -> Color(0xFF46A758); 3 -> Color(0xFF3E63DD); else -> ui.cs.onSurface }
    val current by rememberUpdatedState(pts)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Chips(listOf("All", "Red", "Green", "Blue"), ch, Modifier.weight(1f)) { ch = it }
        if (!pts.isStraight) com.jlees.miedits.ui.common.SoftButton(onClick = { set(CurvePoints()); onDone() }) { Txt("Reset", 14f, ui.cs.primary, ui.semibold) }
    }
    val grid = ui.cs.outlineVariant
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, 200.dp) // small enough to fit the panel without scrolling
        var dragging by remember { mutableIntStateOf(-1) }
        Canvas(
            Modifier.size(side).clip(RoundedCornerShape(12.dp)).background(ui.cs.surfaceContainerHighest)
                .semantics {
                    contentDescription = "Tone curve: tap to add a point, drag to move one, double-tap one to remove it"
                    // the same changes without dragging, for screen readers and switch access
                    customActions = listOf(
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Brighten midtones") { set(midtones(pts, 0.05f)); onDone(); true },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Darken midtones") { set(midtones(pts, -0.05f)); onDone(); true },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Reset curve") { set(CurvePoints()); onDone(); true },
                    )
                }
                .pointerInput(ch) {
                    detectTapGestures(
                        onTap = { o ->
                            val x = (o.x / size.width).coerceIn(0f, 1f); val y = (1f - o.y / size.height).coerceIn(0f, 1f)
                            val p = current
                            if (p.x.none { kotlin.math.abs(it - x) < 0.04f }) {
                                val list = (p.x.zip(p.y) + (x to y)).sortedBy { it.first }
                                set(CurvePoints(list.map { it.first }, list.map { it.second })); onDone()
                            }
                        },
                        onDoubleTap = { o ->
                            val p = current
                            val i = p.x.indices.minByOrNull { hypot(p.x[it] * size.width - o.x, (1f - p.y[it]) * size.height - o.y) } ?: return@detectTapGestures
                            if (hypot(p.x[i] * size.width - o.x, (1f - p.y[i]) * size.height - o.y) < 48.dp.toPx()) {
                                set(CurvePoints(p.x.filterIndexed { k, _ -> k != i }, p.y.filterIndexed { k, _ -> k != i })); onDone()
                            }
                        },
                    )
                }
                .pointerInput(ch) {
                    // the curve as this drag has it (the first move comes before the screen has redrawn: read from
                    // [current] it was the curve without the point just started, and moved its neighbour instead)
                    var work = current
                    detectDragGestures(
                        onDragStart = { o ->
                            val p = current; work = p
                            dragging = p.x.indices.minByOrNull { hypot(p.x[it] * size.width - o.x, (1f - p.y[it]) * size.height - o.y) }
                                ?.takeIf { hypot(p.x[it] * size.width - o.x, (1f - p.y[it]) * size.height - o.y) < 48.dp.toPx() } ?: run {
                                // dragging where there's no point starts one there
                                val x = (o.x / size.width).coerceIn(0.01f, 0.99f); val y = (1f - o.y / size.height).coerceIn(0f, 1f)
                                val list = (p.x.zip(p.y) + (x to y)).sortedBy { it.first }
                                work = CurvePoints(list.map { it.first }, list.map { it.second }); set(work)
                                list.indexOfFirst { it.first == x }
                            }
                        },
                        onDragEnd = { dragging = -1; onDone() }, onDragCancel = { dragging = -1; onDone() },
                    ) { change, _ ->
                        change.consume()
                        val i = dragging; val p = work
                        if (i !in p.x.indices) return@detectDragGestures
                        // a point stays between its neighbours
                        val lo = if (i > 0) p.x[i - 1] + 0.02f else 0f; val hi = if (i < p.x.lastIndex) p.x[i + 1] - 0.02f else 1f
                        val x = (change.position.x / size.width).coerceIn(lo, hi); val y = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                        work = CurvePoints(p.x.mapIndexed { k, v -> if (k == i) x else v }, p.y.mapIndexed { k, v -> if (k == i) y else v }); set(work)
                    }
                },
        ) {
            val w = size.width; val h = size.height
            for (k in 1..3) { drawLine(grid, Offset(w * k / 4, 0f), Offset(w * k / 4, h), 1.dp.toPx()); drawLine(grid, Offset(0f, h * k / 4), Offset(w, h * k / 4), 1.dp.toPx()) }
            drawLine(grid, Offset(0f, h), Offset(w, 0f), 1.dp.toPx())
            val table = curveTable(pts)
            val path = Path().apply { for (k in 0..100) { val x = k / 100f; val y = table.at(x); if (k == 0) moveTo(0f, h * (1 - y)) else lineTo(w * x, h * (1 - y)) } }
            drawPath(path, lineColour, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            pts.x.indices.forEach { i -> drawCircle(lineColour, 7.dp.toPx(), Offset(pts.x[i] * w, (1 - pts.y[i]) * h)); drawCircle(Color.Black.copy(alpha = 0.35f), 7.dp.toPx(), Offset(pts.x[i] * w, (1 - pts.y[i]) * h), style = Stroke(1.dp.toPx())) }
        }
    }
}

/** The colour mix: a swatch per band, then the chosen band's hue, saturation and luminance. */
@Composable
private fun MixControls(look: Look, onChange: (Look) -> Unit, onDone: () -> Unit) {
    val ui = LocalUi.current
    var band by rememberSaveable { mutableStateOf(Band.RED) }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Band.entries.forEach { b ->
            val c = FloatArray(3).also { hueRgb(b.hue, it) }
            val on = b == band
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Color(c[0], c[1], c[2]))
                    .border(if (on) 3.dp else 0.dp, if (on) ui.cs.onSurface else Color.Transparent, CircleShape)
                    .touchable { band = b }.semantics { contentDescription = b.label + if (on) ", chosen" else "" },
            ) { if (!look.band(b).isNone) Box(Modifier.align(Alignment.Center).size(8.dp).clip(CircleShape).background(Color.White)) }
        }
    }
    val m = look.band(band)
    LookSlider("${band.label} Hue", m.hue, onDone = onDone) { onChange(look.withBand(band, m.copy(hue = it))) }
    LookSlider("${band.label} Saturation", m.sat, onDone = onDone) { onChange(look.withBand(band, m.copy(sat = it))) }
    LookSlider("${band.label} Luminance", m.lum, onDone = onDone) { onChange(look.withBand(band, m.copy(lum = it))) }
}

/** Colour grading: a wheel each for the shadows, midtones and highlights (the dot: which colour, and how much), then the balance. */
@Composable
private fun GradingControls(g: Grading, onChange: (Grading) -> Unit, onDone: () -> Unit) {
    var which by rememberSaveable { mutableIntStateOf(0) }
    Chips(listOf("Shadows", "Midtones", "Highlights"), which, Modifier.padding(bottom = 8.dp)) { which = it }
    val tone = when (which) { 1 -> g.midtones; 2 -> g.highlights; else -> g.shadows }
    fun set(t: Tone) = onChange(when (which) { 1 -> g.copy(midtones = t); 2 -> g.copy(highlights = t); else -> g.copy(shadows = t) })
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ColourWheel(tone, ::set, onDone) }
    LookSlider("Balance", g.balance, onDone = onDone) { onChange(g.copy(balance = it)) }
}

/** A hue ring fading to grey in the middle: drag the dot round for the colour, out for more of it. */
@Composable
private fun ColourWheel(tone: Tone, onChange: (Tone) -> Unit, onDone: () -> Unit) {
    // gestures outlive a composition: they call today's callbacks (and values), never the first ones they saw
    @Suppress("NAME_SHADOWING") val onChange by rememberUpdatedState(onChange)
    @Suppress("NAME_SHADOWING") val onDone by rememberUpdatedState(onDone)
    val ui = LocalUi.current
    val hues = remember { (0..12).map { FloatArray(3).also { c -> hueRgb(it * 30f, c) }.let { c -> Color(c[0], c[1], c[2]) } } }
    fun at(o: Offset, w: Float): Tone {
        val dx = o.x - w / 2; val dy = o.y - w / 2
        val amount = (hypot(dx, dy) / (w / 2)).coerceIn(0f, 1f)
        val hue = ((Math.toDegrees(atan2(-dy, dx).toDouble()).toFloat() + 360f) % 360f)
        return Tone((hue / 1f).roundToInt().toFloat(), Math.round(amount * 100) / 100f)
    }
    Canvas(
        Modifier.size(200.dp).semantics {
            contentDescription = "Color wheel: ${tone.hue.roundToInt()}°, ${(tone.amount * 100).roundToInt()}%"
            // turning it and adding colour without dragging, for screen readers and switch access
            fun act(label: String, t: Tone) = androidx.compose.ui.semantics.CustomAccessibilityAction(label) { onChange(t); onDone(); true }
            customActions = listOf(
                act("Turn hue forward", tone.copy(hue = (tone.hue + 15f) % 360f)),
                act("Turn hue back", tone.copy(hue = (tone.hue + 345f) % 360f)),
                act("More color", tone.copy(amount = (tone.amount + 0.1f).coerceAtMost(1f))),
                act("Less color", tone.copy(amount = (tone.amount - 0.1f).coerceAtLeast(0f))),
                act("Reset", Tone()),
            )
        }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onChange(Tone()); onDone() }, onTap = { onChange(at(it, size.width.toFloat())); onDone() }) }
            .pointerInput(Unit) { detectDragGestures(onDragEnd = { onDone() }, onDragCancel = { onDone() }) { c, _ -> c.consume(); onChange(at(c.position, size.width.toFloat())) } },
    ) {
        val r = size.width / 2
        // counter-clockwise from red at the right, as the angle is read
        drawCircle(Brush.sweepGradient(hues.reversed()), r)
        drawCircle(Brush.radialGradient(listOf(Color.Gray, Color.Gray.copy(alpha = 0f)), radius = r), r)
        val a = Math.toRadians(tone.hue.toDouble())
        val p = Offset(r + (cos(a) * tone.amount * r).toFloat(), r - (sin(a) * tone.amount * r).toFloat())
        drawCircle(Color.White, 10.dp.toPx(), p); drawCircle(ui.cs.onSurface, 10.dp.toPx(), p, style = Stroke(2.dp.toPx()))
    }
}

/** [p] with its midtones lifted (or lowered, [d] < 0): the point nearest the middle moved, or one put there. */
internal fun midtones(p: CurvePoints, d: Float): CurvePoints {
    val i = p.x.indices.minByOrNull { kotlin.math.abs(p.x[it] - 0.5f) }?.takeIf { kotlin.math.abs(p.x[it] - 0.5f) < 0.15f }
    if (i != null) return p.copy(y = p.y.mapIndexed { k, v -> if (k == i) (v + d).coerceIn(0f, 1f) else v })
    val pts = (p.x.zip(p.y) + (0.5f to (0.5f + d).coerceIn(0f, 1f))).sortedBy { it.first }
    return CurvePoints(pts.map { it.first }, pts.map { it.second })
}
