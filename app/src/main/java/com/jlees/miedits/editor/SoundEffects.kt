// A sound's effects in the live preview (effects/Sound.kt): the EQ, the voice filter, muffling, pitch, the robot voice,
// wobble, the compressor, stereo width and the boost or cut, played as Media3 audio processors so what you hear while
// editing is close to the export (in its order). Noise reduction and reverb are heard in the export (the panel says
// so): done well they need more than a phone's preview can spare.
package com.jlees.miedits.editor

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.jlees.miedits.effects.EqBand
import com.jlees.miedits.effects.ROBOT_HZ
import com.jlees.miedits.effects.SoundFx
import com.jlees.miedits.effects.wobbleRate
import com.jlees.miedits.effects.muffleHz
import com.jlees.miedits.effects.wobbleDepth
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** The preview's processors for [fx] (none when it changes nothing the preview plays). */
/** A pitch shift in [semitones] (speed kept) by Sonic, as the export's asetrate does it: a clip's own and its sound effect's alike. */
@UnstableApi
internal fun pitch(semitones: Float): List<AudioProcessor> {
    val r = 2.0.pow(semitones / 12.0).toFloat()
    return if (r == 1f) emptyList() else listOf(androidx.media3.common.audio.SonicAudioProcessor().apply { setPitch(r) })
}

@UnstableApi
fun soundProcessors(fx: SoundFx): List<AudioProcessor> {
    val f = fx.resolved()
    // pitch by Sonic (the speed kept), as the clips' own pitch is
    val rest = f.copy(pitch = 0f, denoise = 0f, reverb = 0f, preset = null)
    return pitch(f.pitch) + if (rest.eq.all { it == 0f } && rest.copy(eq = emptyList(), wobbleHz = 0f).isNone) emptyList() else listOf(SoundFxProcessor(rest))
}

/** One biquad filter (RBJ cookbook), per channel. */
private class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double, channels: Int) {
    private val x1 = DoubleArray(channels); private val x2 = DoubleArray(channels); private val y1 = DoubleArray(channels); private val y2 = DoubleArray(channels)
    fun run(c: Int, x: Double): Double {
        val y = b0 * x + b1 * x1[c] + b2 * x2[c] - a1 * y1[c] - a2 * y2[c]
        x2[c] = x1[c]; x1[c] = x; y2[c] = y1[c]; y1[c] = y
        return y
    }
    companion object {
        fun peaking(rate: Int, hz: Double, q: Double, gainDb: Double, ch: Int): Biquad {
            val a = 10.0.pow(gainDb / 40); val w = 2 * PI * hz / rate; val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha / a
            return Biquad((1 + alpha * a) / a0, (-2 * cos(w)) / a0, (1 - alpha * a) / a0, (-2 * cos(w)) / a0, (1 - alpha / a) / a0, ch)
        }
        fun lowpass(rate: Int, hz: Double, ch: Int): Biquad {
            val w = 2 * PI * minOf(hz, rate * 0.45) / rate; val alpha = sin(w) / (2 * 0.707); val a0 = 1 + alpha
            return Biquad((1 - cos(w)) / 2 / a0, (1 - cos(w)) / a0, (1 - cos(w)) / 2 / a0, (-2 * cos(w)) / a0, (1 - alpha) / a0, ch)
        }
        fun highpass(rate: Int, hz: Double, ch: Int): Biquad {
            val w = 2 * PI * hz / rate; val alpha = sin(w) / (2 * 0.707); val a0 = 1 + alpha
            return Biquad((1 + cos(w)) / 2 / a0, -(1 + cos(w)) / a0, (1 + cos(w)) / 2 / a0, (-2 * cos(w)) / a0, (1 - alpha) / a0, ch)
        }
    }
}

@UnstableApi
private class SoundFxProcessor(private val fx: SoundFx) : BaseAudioProcessor() {
    private var filters: List<Biquad> = emptyList()
    private var env = 0.0
    private var rate = 48000; private var channels = 2; private var float = false
    // the robot's tone, and wobble's delay line (per channel) and where it is in its swing
    private var robotPhase = 0.0
    private var delay: Array<DoubleArray> = emptyArray(); private var delayAt = 0; private var wobblePhase = 0.0

    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (input.encoding != C.ENCODING_PCM_16BIT && input.encoding != C.ENCODING_PCM_FLOAT) throw AudioProcessor.UnhandledAudioFormatException(input)
        rate = input.sampleRate; channels = input.channelCount; float = input.encoding == C.ENCODING_PCM_FLOAT
        build()
        return input
    }

    /** The filters fresh (a seek starts them again with nothing left over from before it). */
    private fun build() {
        filters = buildList {
            if (fx.voice) { add(Biquad.highpass(rate, 90.0, channels)); add(Biquad.peaking(rate, 3000.0, 1.0, 3.0, channels)) }
            EqBand.entries.forEach { b -> val g = fx.band(b); if (g != 0f && b.hz < rate / 2) add(Biquad.peaking(rate, b.hz.toDouble(), 1.0, g * com.jlees.miedits.effects.DB_REACH, channels)) }
            if (fx.muffle > 0f) add(Biquad.lowpass(rate, muffleHz(fx.muffle), channels))
        }
        env = 0.0; robotPhase = 0.0; wobblePhase = 0.0; delayAt = 0
        delay = if (fx.wobble > 0f) Array(channels) { DoubleArray((rate * 0.012).toInt() + 2) } else emptyArray()
    }

    override fun queueInput(input: ByteBuffer) {
        val bytes = input.remaining()
        val out = replaceOutputBuffer(bytes)
        val bps = if (float) 4 else 2
        val frames = bytes / (bps * channels)
        val src = input.order(ByteOrder.nativeOrder())
        val threshold = 10.0.pow((-6.0 - fx.compress * 24.0) / 20.0); val ratio = 1.5 + fx.compress * 6.5; val makeup = 10.0.pow((fx.compress * 4.0) / 20.0)
        val attack = exp(-1.0 / (0.010 * rate)); val release = exp(-1.0 / (0.150 * rate))
        val frame = DoubleArray(channels)
        val robotStep = 2 * PI * ROBOT_HZ / rate; val wobbleStep = 2 * PI * fx.wobbleRate() / rate
        val depth = wobbleDepth(fx.wobble) * rate
        val gain = 10.0.pow(fx.gain * com.jlees.miedits.effects.DB_REACH / 20.0)
        repeat(frames) {
            val ring = if (fx.robot > 0f) (1.0 - fx.robot) + fx.robot * sin(robotPhase) else 1.0
            robotPhase = (robotPhase + robotStep) % (2 * PI)
            // wobble: read the delay line a swinging distance back (between samples, linearly)
            val back = if (delay.isNotEmpty()) depth * (1 + sin(wobblePhase)) / 2 + 1 else 0.0
            wobblePhase = (wobblePhase + wobbleStep) % (2 * PI)
            for (c in 0 until channels) {
                var v = if (float) src.float.toDouble() else src.short / 32768.0
                for (f in filters) v = f.run(c, v)
                v *= ring
                if (delay.isNotEmpty()) {
                    val line = delay[c]; val n = line.size
                    line[delayAt] = v
                    val pos = delayAt - back; val i0 = Math.floorMod(kotlin.math.floor(pos).toInt(), n); val frac = pos - kotlin.math.floor(pos)
                    v = line[i0] * (1 - frac) + line[(i0 + 1) % n] * frac
                }
                frame[c] = v
            }
            if (delay.isNotEmpty()) delayAt = (delayAt + 1) % delay[0].size
            if (fx.width != 0f && channels == 2) {
                // mid and side: the side made louder (wider) or quieter (narrower; none at -1)
                val mid = (frame[0] + frame[1]) / 2; val side = (frame[0] - frame[1]) / 2 * (1.0 + fx.width)
                frame[0] = mid + side; frame[1] = mid - side
            }
            if (fx.compress > 0f) {
                val level = frame.maxOf { abs(it) }
                env = if (level > env) attack * env + (1 - attack) * level else release * env + (1 - release) * level
                val gain = if (env > threshold) (threshold * (env / threshold).pow(1.0 / ratio)) / env else 1.0
                for (c in 0 until channels) frame[c] *= gain * makeup
            }
            for (c in 0 until channels) {
                // the boost or cut; a boost's peaks rounded off softly rather than clipped (as the export's limiter)
                val g = frame[c] * gain
                val v = (if (gain > 1.0 && abs(g) > 0.9) kotlin.math.sign(g) * (0.9 + 0.1 * kotlin.math.tanh((abs(g) - 0.9) / 0.1)) else g).coerceIn(-1.0, 1.0)
                if (float) out.putFloat(v.toFloat()) else out.putShort((v * 32767).toInt().toShort())
            }
        }
        input.position(input.limit())
        out.flip()
    }

    override fun onFlush() = build()
}
