// A look: everything about how a picture's colour and light are changed, shared by photos and video clips. The same
// Look gives the same colour everywhere, because its colour part becomes one colour table (Lut.kt) that the photo
// renderer, the video preview and the export all apply; its spatial part (clarity, texture, sharpening, vignette, grain)
// is applied by each with matching maths (photo/PhotoRender.kt, export/ExportPlan.kt, editor/LookEffects.kt).
// Modelled on LightCraft's develop settings (github.com/bearcraft-studios/lightcraft-android, MIT), simplified.
// Part of the saved project format: change it only by adding fields with defaults.
package com.jlees.miedits.effects

import kotlinx.serialization.Serializable

/** A tone curve's points (0..1 in and out, sorted by x); empty is a straight line. */
@Serializable data class CurvePoints(val x: List<Float> = emptyList(), val y: List<Float> = emptyList()) {
    val isStraight get() = x.isEmpty()
}

/** Curves for all channels at once ([rgb]) and each on its own. */
@Serializable data class Curves(
    val rgb: CurvePoints = CurvePoints(), val r: CurvePoints = CurvePoints(), val g: CurvePoints = CurvePoints(), val b: CurvePoints = CurvePoints(),
) { val isNone get() = rgb.isStraight && r.isStraight && g.isStraight && b.isStraight }

/** One colour band of the mix: its hue shifted ([hue], -1..1 of ±60°), [sat]urated and [lum]inance, each -1..1. */
@Serializable data class MixBand(val hue: Float = 0f, val sat: Float = 0f, val lum: Float = 0f) { val isNone get() = this == MixBand() }

/** The eight bands the mix works on, by centre hue (degrees). */
enum class Band(val label: String, val hue: Float) {
    RED("Red", 0f), ORANGE("Orange", 30f), YELLOW("Yellow", 60f), GREEN("Green", 120f),
    AQUA("Aqua", 180f), BLUE("Blue", 225f), PURPLE("Purple", 275f), MAGENTA("Magenta", 320f),
}

/** A colour pushed into part of the tones: [hue] in degrees, [amount] 0..1. */
@Serializable data class Tone(val hue: Float = 0f, val amount: Float = 0f)

/** The light and colour Auto sets, as they were before it: put back when Auto is tapped off. */
@Serializable data class AutoBase(
    val exposure: Float = 0f, val contrast: Float = 0f, val highlights: Float = 0f, val shadows: Float = 0f,
    val whites: Float = 0f, val blacks: Float = 0f, val temp: Float = 0f, val tint: Float = 0f, val vibrance: Float = 0f,
) {
    companion object {
        fun of(l: Look) = AutoBase(l.exposure, l.contrast, l.highlights, l.shadows, l.whites, l.blacks, l.temp, l.tint, l.vibrance)
    }
}

/** Colour grading: a colour each for the shadows, midtones and highlights, and which way the split leans ([balance]). */
@Serializable data class Grading(
    val shadows: Tone = Tone(), val midtones: Tone = Tone(), val highlights: Tone = Tone(), val balance: Float = 0f,
) { val isNone get() = shadows.amount == 0f && midtones.amount == 0f && highlights.amount == 0f }

@Serializable data class Look(
    // ---- Light: exposure in stops (-4..4); the rest -1..1
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    // ---- Color, -1..1
    val temp: Float = 0f,
    val tint: Float = 0f,
    val vibrance: Float = 0f,
    val saturation: Float = 0f,
    val curves: Curves = Curves(),
    /** One per [Band], in its order; shorter lists leave the rest unchanged. */
    val mix: List<MixBand> = emptyList(),
    val grading: Grading = Grading(),
    // ---- Effects: clarity, texture, dehaze, vignette -1..1; grain and fade 0..1
    val clarity: Float = 0f,
    val texture: Float = 0f,
    val dehaze: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val fade: Float = 0f,
    // ---- Detail, 0..1
    val sharpen: Float = 0f,
    /** A ready-made look under the adjustments (a built-in one, one of yours, or an imported .cube): its id. */
    val preset: String? = null,
    /** How much of [preset] shows, 0..1. */
    val presetAmount: Float = 1f,
    /** 0..1: the whole picture blurred (soft focus to fully out of focus). */
    val blur: Float = 0f,
    /** Auto is on: the light and colour from before it, put back when it's tapped off (AutoLook). */
    val autoBase: AutoBase? = null,
) {
    val isNone get() = this == Look()
    /** Auto is on (AutoLook.applied). */
    val auto get() = autoBase != null
    /** Nothing that a colour table can't do: no clarity, texture, sharpening, vignette or grain. */
    val spatialNone get() = clarity == 0f && texture == 0f && sharpen == 0f && vignette == 0f && grain == 0f && blur == 0f
    fun band(b: Band): MixBand = mix.getOrNull(b.ordinal) ?: MixBand()
    fun withBand(b: Band, m: MixBand): Look {
        val list = (0 until Band.entries.size).map { mix.getOrNull(it) ?: MixBand() }.toMutableList()
        list[b.ordinal] = m
        return copy(mix = if (list.all { it.isNone }) emptyList() else list)
    }
    /** The part a colour table does (everything but clarity, texture, sharpening, vignette and grain). */
    fun colourPart() = copy(clarity = 0f, texture = 0f, sharpen = 0f, vignette = 0f, grain = 0f, blur = 0f, autoBase = null)
    /** It changes colour or light at all (a colour table is needed). */
    val changesColour get() = !colourPart().copy(presetAmount = 1f).isNone
    /** Only the colour and light, for a mask (masks don't sharpen, blur, vignette or grain, and have no preset). */
    /** Has a spot edit's own detail: clarity, texture, sharpening or blur (done by PhotoRender.spotDetail). */
    val spotDetail get() = clarity != 0f || texture != 0f || sharpen != 0f || blur > 0f
    fun colourOnly() = copy(clarity = 0f, texture = 0f, sharpen = 0f, vignette = 0f, grain = 0f, blur = 0f, preset = null, autoBase = null)
}

/**
 * How far clarity, texture, sharpening and grain reach at ±100%: twice their first strength (the user, 2026-12-09:
 * strong at the ends, the gentler settings further in). Every renderer scales by it: the photo renderer, the preview's
 * shader and the export.
 */
const val DETAIL_REACH = 2f

/**
 * This look's clarity, texture, sharpening, vignette and grain with its preset's added in (at [Look.presetAmount]): a
 * ready-made look is more than colour (Dramatic's clarity and vignette, Film's grain), and its colour table carries only
 * the colour. Every renderer (photo, preview, export) takes its detail from here.
 */
fun Look.withPresetDetail(presets: Presets, depth: Int = 0): Look {
    // (a saved look that wears a preset, as Save as Look on Dramatic makes: followed down, as the colour is, two deep)
    val p = preset?.takeIf { depth < 2 }?.let { (presets.find(it) as? Preset.OfLook)?.look }?.withPresetDetail(presets, depth + 1) ?: return this
    val a = presetAmount.coerceIn(0f, 1f)
    if (p.spatialNone || a == 0f) return this
    return copy(clarity = clarity + p.clarity * a, texture = texture + p.texture * a, sharpen = sharpen + p.sharpen * a,
        vignette = (vignette + p.vignette * a).coerceIn(-1f, 1f), grain = grain + p.grain * a, blur = blur + p.blur * a)
}

/** Old clips' colour sliders (projects saved before Looks) in Look terms, so they keep their colour when next edited. */
fun com.jlees.miedits.projects.Adjust.toLook() = Look(
    exposure = brightness * 0.8f, contrast = contrast * 0.6f, saturation = saturation, temp = warmth, tint = tint,
)
