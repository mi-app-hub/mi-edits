// A sound's effects, shared by everything that edits sound (the audio editor's clips and its whole sound, a video clip's
// own sound, the sounds on a video's lanes, a video over the video), so the same effect sounds the same everywhere: a
// five-band EQ, a compressor, noise reduction, reverb, stereo width, a voice-clarity filter, pitch, wobble, a robot voice,
// muffling and a boost or cut in level, plus built-in presets (as photos have built-in looks). The export applies them
// as ffmpeg filters (soundFilters); the preview plays all but noise reduction and reverb live (editor/SoundEffects.kt).
// Part of the saved project format: change it only by adding fields with defaults.
package com.jlees.miedits.effects

import kotlinx.serialization.Serializable
import com.jlees.miedits.export.n

/** The EQ's bands: centre frequency (Hz) and name. */
enum class EqBand(val hz: Int, val label: String) { LOW(80, "Low"), LOW_MID(300, "Low Mid"), MID(1000, "Mid"), HIGH_MID(3500, "High Mid"), HIGH(10000, "High") }

@Serializable data class SoundFx(
    /** One gain per [EqBand], -1..1 = ±18 dB (DB_REACH); shorter lists leave the rest flat. */
    val eq: List<Float> = emptyList(),
    /** 0..1: how much loud and quiet are evened out. */
    val compress: Float = 0f,
    /** 0..1: how much steady background noise (hiss, hum, wind) is taken out. */
    val denoise: Float = 0f,
    /** 0..1: how much room is added. */
    val reverb: Float = 0f,
    /** -1..1: narrower (mono at -1) to wider. */
    val width: Float = 0f,
    /** Speech brought forward: the rumble under it cut, the presence over it lifted. */
    val voice: Boolean = false,
    /** A ready-made set, by key (see SOUND_PRESETS), mixed under the rest. */
    val preset: String? = null,
    /** Higher or lower, in semitones (-12..12), its speed kept. */
    val pitch: Float = 0f,
    /** 0..1: a wavering pitch, as a warped tape's. */
    val wobble: Float = 0f,
    /** 0..1: a metallic, robot voice. */
    val robot: Float = 0f,
    /** 0..1: the highs taken away, as through a wall or under water. */
    val muffle: Float = 0f,
    /** -1..1: quieter or louder, ±18 dB (DB_REACH; a limiter keeps a boost from distorting). */
    val gain: Float = 0f,
    /** 0..1: how much of [preset] is heard (the Sound panel's Amount). */
    val amount: Float = 1f,
    /** Wobble's rate, Hz (0: [WOBBLE_HZ]). */
    val wobbleHz: Float = 0f,
    /** The effects on (SOUND_PRESETS' keys, those without sliders of their own) and how much of each, 0..1, all at once. */
    val mix: Map<String, Float> = emptyMap(),
) {
    val isNone get() = this == SoundFx()
    fun band(b: EqBand) = eq.getOrNull(b.ordinal) ?: 0f
    fun withBand(b: EqBand, v: Float): SoundFx {
        val list = (0 until EqBand.entries.size).map { eq.getOrNull(it) ?: 0f }.toMutableList()
        list[b.ordinal] = v
        return copy(eq = if (list.all { it == 0f }) emptyList() else list)
    }
    /**
     * What's heard: these settings with [preset]'s under them at its [amount] (a setting of its own wins over the
     * preset's: older projects), then each effect in [mix] at its amount on top (levels and EQ added, the rest the most
     * any asks for).
     */
    fun resolved(): SoundFx {
        if (mix.isNotEmpty()) return mix.entries.fold(copy(mix = emptyMap()).resolved()) { out, (k, a) ->
            val e = (SOUND_PRESETS + RETIRED_PRESETS).firstOrNull { it.key == k && it.controls.isEmpty() } ?: return@fold out
            out.plus(e.fx, a.coerceIn(0f, 1f))
        }
        val effect = (SOUND_PRESETS + RETIRED_PRESETS).firstOrNull { it.key == preset } ?: return this
        // (an effect with its own sliders: they set its settings themselves)
        if (effect.controls.isNotEmpty()) return copy(preset = null, amount = 1f)
        val p = effect.fx
        val a = amount.coerceIn(0f, 1f)
        fun pick(own: Float, theirs: Float) = if (own != 0f) own else theirs * a
        return SoundFx(
            eq = EqBand.entries.map { band(it).takeIf { v -> v != 0f } ?: (p.band(it) * a) },
            compress = pick(compress, p.compress), denoise = pick(denoise, p.denoise), reverb = pick(reverb, p.reverb),
            width = pick(width, p.width), voice = voice || (p.voice && a > 0f), pitch = pick(pitch, p.pitch), wobble = pick(wobble, p.wobble),
            robot = pick(robot, p.robot), muffle = pick(muffle, p.muffle), gain = pick(gain, p.gain),
            wobbleHz = if (wobbleHz > 0f) wobbleHz else p.wobbleHz,
        )
    }

    /** [p]'s settings at [a] on top of these (an effect added to others). */
    private fun plus(p: SoundFx, a: Float): SoundFx = SoundFx(
        eq = EqBand.entries.map { (band(it) + p.band(it) * a).coerceIn(-1f, 1f) }.let { e -> if (e.all { it == 0f }) emptyList() else e },
        compress = maxOf(compress, p.compress * a), denoise = maxOf(denoise, p.denoise * a), reverb = maxOf(reverb, p.reverb * a),
        width = (width + p.width * a).coerceIn(-1f, 1f), voice = voice || (p.voice && a > 0f), pitch = (pitch + p.pitch * a).coerceIn(-12f, 12f),
        wobble = maxOf(wobble, p.wobble * a), robot = maxOf(robot, p.robot * a), muffle = maxOf(muffle, p.muffle * a),
        gain = (gain + p.gain * a).coerceIn(-1f, 1f), wobbleHz = if (wobbleHz > 0f) wobbleHz else p.wobbleHz,
    )
}

// ---- several effects at once (the user, 2026-12-17: pick one, set it, pick another, as the photo editor's settings):
// one without sliders of its own is in [SoundFx.mix] with its amount; one with them (Pitch, Wobble, Bass, Treble) is its
// settings themselves

/** How much of [p] is on (0: off); one with its own sliders: 1 while they're off their rest, else 0. */
fun SoundFx.amountOf(p: SoundPreset): Float =
    if (p.controls.isNotEmpty()) (if (p.controls.first().let { c -> c.get(this) != c.rest }) 1f else 0f)
    else mix[p.key] ?: (if (preset == p.key) amount else 0f)

/** Whether [p] is on. */
fun SoundFx.isOn(p: SoundPreset) = amountOf(p) > 0f

/** [p] at [a] (0: off), the others as they are. */
fun SoundFx.withAmount(p: SoundPreset, a: Float): SoundFx =
    if (p.controls.isNotEmpty()) p.controls.fold(this) { f, c -> c.set(f, if (a > 0f) c.get(p.fx) else c.rest) }
    else copy(mix = if (a <= 0f) mix - p.key else mix + (p.key to a.coerceIn(0f, 1f)))

/** [p] turned on, from where it starts (all of it; its sliders where they start), the others as they are. */
fun SoundFx.turnedOn(p: SoundPreset): SoundFx = withAmount(p, 1f)

/** The preset groups, in the panel's order. */
enum class SoundGroup(val label: String) { CLEAN("Clean Up"), VOICES("Voices"), BOOST("Boost & Cut") }

/**
 * An effect: its settings ([fx]), heard at the panel's Amount; or, with [controls], its own sliders instead, which set
 * its settings (Pitch, Wobble, Bass, Treble: the user, 2026-12-16), [fx] where they start.
 */
class SoundPreset(val key: String, val name: String, val icon: String, val fx: SoundFx, val group: SoundGroup = SoundGroup.CLEAN,
                  val controls: List<SoundControl> = emptyList())

/** One of an effect's own sliders: what it shows ([get]) and sets ([set]); [default] where it rests (the middle, or its start). */
class SoundControl(val label: String, val range: ClosedFloatingPointRange<Float>, val get: (SoundFx) -> Float, val set: (SoundFx, Float) -> SoundFx,
                   val stops: Boolean = false, val default: Float? = null, val format: ((Float) -> String)? = null) {
    /** Where it rests: off. */
    val rest get() = default ?: if (range.start < 0f) 0f else range.start
}

/** Wobble's rate, as it's heard. */
fun SoundFx.wobbleRate(): Double = if (wobbleHz > 0f) wobbleHz.toDouble() else WOBBLE_HZ

// Bass and Treble move two EQ bands each (the old Bass Boost's and Treble Boost's shape), -1..1
private const val BASS_LOW = 0.7f; private const val BASS_LOW_MID = 0.25f
private const val TREBLE_HIGH_MID = 0.3f; private const val TREBLE_HIGH = 0.7f
fun SoundFx.bass() = band(EqBand.LOW) / BASS_LOW
fun SoundFx.withBass(v: Float) = withBand(EqBand.LOW, v * BASS_LOW).withBand(EqBand.LOW_MID, v * BASS_LOW_MID)
fun SoundFx.treble() = band(EqBand.HIGH) / TREBLE_HIGH
fun SoundFx.withTreble(v: Float) = withBand(EqBand.HIGH_MID, v * TREBLE_HIGH_MID).withBand(EqBand.HIGH, v * TREBLE_HIGH)

private fun signed(v: Float) = Math.round(v * 100).let { if (it > 0) "+$it" else "$it" }

private fun eq(vararg v: Float) = v.toList()

val SOUND_PRESETS = listOf(
    SoundPreset("voice", "Voice", "mic", SoundFx(eq = eq(-0.3f, -0.1f, 0.1f, 0.3f, 0.1f), compress = 0.4f, denoise = 0.3f, voice = true)),
    SoundPreset("podcast", "Podcast", "hearing", SoundFx(eq = eq(0.1f, -0.15f, 0.05f, 0.25f, 0.15f), compress = 0.6f, denoise = 0.4f, voice = true)),
    SoundPreset("radio", "Radio", "surround_sound", SoundFx(eq = eq(0.2f, 0f, 0.15f, 0.3f, 0.2f), compress = 0.8f)),
    SoundPreset("warm", "Warm", "wb_sunny", SoundFx(eq = eq(0.3f, 0.2f, 0f, -0.15f, -0.25f))),
    SoundPreset("bright", "Bright", "lightbulb", SoundFx(eq = eq(-0.1f, 0f, 0.05f, 0.25f, 0.4f))),
    SoundPreset("music", "Music", "music_note", SoundFx(eq = eq(0.25f, 0f, -0.05f, 0.1f, 0.25f), compress = 0.2f, width = 0.25f)),
    // ---- voices: for fun
    SoundPreset("pitch", "Pitch", "swap_vert", SoundFx(), SoundGroup.VOICES, listOf(
        SoundControl("Pitch", -12f..12f, { it.pitch }, { f, v -> f.copy(pitch = Math.round(v).toFloat()) }, stops = true,
            format = { Math.round(it).let { s -> if (s > 0) "+$s" else "$s" } }))),
    SoundPreset("robot", "Robot", "smart_toy", SoundFx(robot = 0.85f, eq = eq(-0.3f, 0f, 0.2f, 0.2f, 0f), compress = 0.4f), SoundGroup.VOICES),
    SoundPreset("wobble2", "Wobble", "waves", SoundFx(wobble = 0.6f), SoundGroup.VOICES, listOf(
        SoundControl("Amount", 0f..1f, { it.wobble }, { f, v -> f.copy(wobble = v) }),
        SoundControl("Frequency", 1f..12f, { it.wobbleRate().toFloat() }, { f, v -> f.copy(wobbleHz = Math.round(v * 10) / 10f) },
            default = WOBBLE_HZ.toFloat(), format = { String.format(java.util.Locale.US, "%.1f Hz", it) }))),
    SoundPreset("underwater", "Underwater", "water_drop", SoundFx(muffle = 0.85f, wobble = 0.25f, reverb = 0.3f), SoundGroup.VOICES),
    SoundPreset("megaphone", "Megaphone", "campaign", SoundFx(eq = eq(-1f, -0.3f, 0.6f, 0.5f, -0.8f), compress = 0.9f, gain = 0.2f, width = -1f), SoundGroup.VOICES),
    SoundPreset("phone", "Phone", "call_split", SoundFx(eq = eq(-1f, -0.4f, 0.5f, 0.3f, -1f), compress = 0.5f, width = -1f), SoundGroup.VOICES),
    SoundPreset("lofi", "Lo-Fi", "radio", SoundFx(muffle = 0.5f, eq = eq(0.2f, 0.1f, 0f, -0.2f, 0f), compress = 0.5f, width = -0.6f, wobble = 0.1f), SoundGroup.VOICES),
    SoundPreset("hall", "Hall", "spatial_audio", SoundFx(reverb = 0.6f, width = 0.3f), SoundGroup.VOICES),
    SoundPreset("cave", "Cave", "filter_hdr", SoundFx(reverb = 1f, eq = eq(0.2f, 0.1f, 0f, -0.1f, -0.2f)), SoundGroup.VOICES),
    // ---- more or less of something: a slider from the middle each (louder and quieter are the volume's)
    SoundPreset("bass", "Bass", "speaker", SoundFx(), SoundGroup.BOOST, listOf(
        SoundControl("Bass", -1f..1f, { it.bass() }, { f, v -> f.withBass(v) }, format = ::signed))),
    SoundPreset("treble", "Treble", "graphic_eq", SoundFx(), SoundGroup.BOOST, listOf(
        SoundControl("Treble", -1f..1f, { it.treble() }, { f, v -> f.withTreble(v) }, format = ::signed))),
)

/** Each retired effect folded into one of today's with its own sliders ([upgraded]). */
private val UPGRADES = mapOf("wobble" to "wobble2", "high" to "pitch", "deep" to "pitch", "bass_boost" to "bass", "less_bass" to "bass", "treble_boost" to "treble")

/**
 * [this] as today's Sound panel shows it: an effect since folded into one with its own sliders (the one-tap Wobble, High,
 * Deep, Bass Boost, Less Bass, Treble Boost) as that one, set to sound exactly as it did, so it shows as chosen (the
 * user, 2026-12-16: a wobble applied before an update showed as nothing). An older project's own copy of one's settings
 * too. Anything else as it is. Pure, for its test.
 */
fun SoundFx.upgraded(): SoundFx {
    // today's one effect (a key and its amount, or an older project's own copy of its settings): into the mix
    SOUND_PRESETS.firstOrNull { it.controls.isEmpty() && (it.key == preset || (preset == null && mix.isEmpty() && this == it.fx)) }?.let { p ->
        val a = if (preset == p.key) amount else 1f
        return (if (preset == p.key) copy(preset = null, amount = 1f) else SoundFx()).copy(mix = mix + (p.key to a))
    }
    // one with sliders of its own, from before they were saved as its settings alone
    if (preset != null && SOUND_PRESETS.any { it.key == preset && it.controls.isNotEmpty() }) return copy(preset = null, amount = 1f)
    val old = RETIRED_PRESETS.firstOrNull { it.key == preset } ?: RETIRED_PRESETS.firstOrNull { preset == null && mix.isEmpty() && this == it.fx } ?: return this
    if (UPGRADES[old.key] == null) return this
    val r = (if (preset == null) copy(preset = old.key) else this).resolved()
    return r.copy(eq = if (r.eq.all { it == 0f }) emptyList() else r.eq, preset = null, amount = 1f)
}

/** Settings of its own that no effect in the panel shows (an older project's, or a retired effect): heard, and said. */
fun SoundFx.fromBefore(): Boolean = preset != null || compress != 0f || denoise != 0f || reverb != 0f || width != 0f || voice ||
    robot != 0f || muffle != 0f || gain != 0f || band(EqBand.MID) != 0f || mix.keys.any { k -> SOUND_PRESETS.none { it.key == k } }

/** Effects no longer offered, kept so a project that has one plays as it did (and the panel says it's from before). */
val RETIRED_PRESETS = listOf(
    SoundPreset("high", "High", "arrow_upward", SoundFx(pitch = 7f), SoundGroup.VOICES),
    SoundPreset("deep", "Deep", "arrow_downward", SoundFx(pitch = -5f, eq = eq(0.2f, 0f, 0f, 0f, 0f)), SoundGroup.VOICES),
    SoundPreset("wobble", "Wobble", "waves", SoundFx(wobble = 0.6f), SoundGroup.VOICES),
    SoundPreset("bass_boost", "Bass Boost", "speaker", SoundFx(eq = eq(0.6f, 0.2f, 0f, 0f, 0f), gain = -0.1f), SoundGroup.BOOST),
    SoundPreset("less_bass", "Less Bass", "trending_down", SoundFx(eq = eq(-0.7f, -0.25f, 0f, 0f, 0f)), SoundGroup.BOOST),
    SoundPreset("treble_boost", "Treble Boost", "graphic_eq", SoundFx(eq = eq(0f, 0f, 0f, 0.3f, 0.6f)), SoundGroup.BOOST),
    SoundPreset("muffled", "Less Treble", "blur_on", SoundFx(muffle = 0.45f), SoundGroup.BOOST),
    SoundPreset("louder", "Louder", "volume_up", SoundFx(gain = 0.5f, compress = 0.3f), SoundGroup.BOOST),
    SoundPreset("quieter", "Quieter", "volume_down", SoundFx(gain = -0.5f), SoundGroup.BOOST),
)

/** How far down the highs are cut at a muffle of [m] (0..1): from 16 kHz (just past hearing's top) to 500 Hz. */
fun muffleHz(m: Float): Double = 500.0 + 15_500.0 * (1.0 - m) * (1.0 - m)
/** A robot voice's buzz: the sound multiplied by a 50 Hz tone (ring modulation). */
const val ROBOT_HZ = 50.0
/** Wobble: a vibrato at this rate, its depth (seconds of delay swing) growing with the amount. */
const val WOBBLE_HZ = 5.0
fun wobbleDepth(w: Float): Double = 0.0005 + 0.0045 * w

/**
 * [fx] as ffmpeg filters (LGPL ones only), in the order a studio would: noise out first, the rumble cut and presence
 * lifted for a voice, the EQ, muffling, pitch, the robot and the wobble, the compressor, width, the room, then the level. Matching the preview's (editor/SoundEffects.kt)
 * where it plays them live.
 */
/** How far the EQ bands and Boost reach at ±100%, in dB (the export's filters, the preview's and the panel's labels). */
const val DB_REACH = 18.0

fun soundFilters(fx: SoundFx): List<String> {
    val f = fx.resolved()
    if (f.isNone) return emptyList()
    val out = ArrayList<String>()
    if (f.denoise > 0f) out += "afftdn=nr=${n(6.0 + f.denoise * 30.0)}:nf=-${n(40.0 + f.denoise * 20.0)}"
    if (f.voice) { out += "highpass=f=90"; out += "equalizer=f=3000:t=q:w=1:g=3" }
    EqBand.entries.forEach { b -> val g = f.band(b); if (g != 0f) out += "equalizer=f=${b.hz}:t=q:w=1:g=${n(g * DB_REACH)}" }
    if (f.muffle > 0f) out += "lowpass=f=${n(muffleHz(f.muffle))}"
    if (f.pitch != 0f) {
        // a different rate (pitch and speed together), then the speed put back: the sound arrives at 48 kHz (soundChain)
        val r = Math.pow(2.0, f.pitch / 12.0)
        out += listOf("asetrate=${n(48_000 * r)}", "aresample=48000") + com.jlees.miedits.export.atempo(1.0 / r)
    }
    if (f.robot > 0f) out += "aeval='val(ch)*(${n(1.0 - f.robot)}+${n(f.robot.toDouble())}*sin(2*PI*${n(ROBOT_HZ)}*t))':c=same"
    if (f.wobble > 0f) out += "vibrato=f=${n(f.wobbleRate())}:d=${n((wobbleDepth(f.wobble) / 0.005).coerceIn(0.0, 1.0))}"
    if (f.compress > 0f) out += "acompressor=threshold=${n(-6.0 - f.compress * 24.0)}dB:ratio=${n(1.5 + f.compress * 6.5)}:attack=10:release=150:makeup=${n(1.0 + f.compress * 4.0)}"
    if (f.width != 0f) out += if (f.width < 0f) {
        // narrower: each side takes in some of the other (at -1 both are the same: mono)
        val keep = 1.0 + f.width * 0.5; val take = -f.width * 0.5
        "pan=stereo|c0=${n(keep)}*c0+${n(take)}*c1|c1=${n(take)}*c0+${n(keep)}*c1"
    } else "extrastereo=m=${n(1.0 + f.width * 1.5)}"
    if (f.reverb > 0f) out += "aecho=0.8:${n(0.5 + f.reverb * 0.4)}:${(40 + f.reverb * 80).toInt()}|${(70 + f.reverb * 160).toInt()}:${n(0.25 + f.reverb * 0.5)}|${n(0.15 + f.reverb * 0.45)}"
    if (f.gain != 0f) {
        out += "volume=${n(f.gain * DB_REACH)}dB"
        if (f.gain > 0f) out += "alimiter=limit=0.95:level=0"
    }
    // (the echoes add up to nearly 2× at Room 100%: loud sound clipped)
    if (f.reverb > 0f && f.gain <= 0f) out += "alimiter=limit=0.95:level=0"
    return out
}
