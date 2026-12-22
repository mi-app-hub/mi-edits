// A video clip's look in the live preview: its colour table as Media3's SingleColorLut (the same table the photo
// renderer and the export's lut3d use, so a look matches everywhere), then its clarity, texture, sharpening, vignette and
// grain in one small shader that follows the photo renderer's maths (photo/PhotoRender.kt) as closely as one pass can.
package com.jlees.miedits.editor

import android.content.Context
import android.opengl.GLES20
import android.util.LruCache
import androidx.media3.common.Effect
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.SingleColorLut
import com.jlees.miedits.effects.Look
import com.jlees.miedits.effects.Looks
import com.jlees.miedits.effects.Lut
import com.jlees.miedits.effects.withPresetDetail

private val tables = object : LruCache<Pair<Look, Int>, Lut>(16) {} // (with Looks.version: a deleted look's tables go)

/** [look]'s colour table (cached: a slider moving rebuilds the preview many times). */
// keyed by the colour alone: grain, vignette or clarity don't change the table, and each made its own copy of it
internal fun lutFor(look: Look): Lut = look.colourPart().let { key -> synchronized(tables) { tables.get(key to Looks.version) } ?: Lut.of(key, Looks).also { synchronized(tables) { tables.put(key to Looks.version, it) } } }

/** A table as Media3 wants it: cube[red][green][blue] of ARGB colours (its shader reads red as the plane). */
private fun Lut.toMedia3(): Array<Array<IntArray>> = Array(size) { r -> Array(size) { g -> IntArray(size) { b ->
    val i = ((b * size + g) * size + r) * 3
    fun q(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    (0xFF shl 24) or (q(data[i]) shl 16) or (q(data[i + 1]) shl 8) or q(data[i + 2])
} } }

/** The preview's effects for [look], in order: colour, then the spatial ones. */
@UnstableApi
fun lookEffects(look: Look): List<Effect> {
    if (look.isNone) return emptyList()
    val out = ArrayList<Effect>()
    if (look.changesColour) out += SingleColorLut.createFromCube(lutFor(look).toMedia3())
    // the detail with the preset's own (Dramatic's clarity and vignette, Film's grain): its table has only its colour
    val detail = look.withPresetDetail(Looks)
    if (!detail.spatialNone) out += LookDetail({ _ -> detail })
    return out
}

/**
 * A clip's look while Adjust is open on it, read at every frame: a slider moving or a look tapped changes it here and the
 * paused frame is drawn again through it at once (CompositionPlayer.experimentalRedrawLastFrame), nothing rebuilt, as
 * LibreCuts puts its colour on the player's view rather than re-render (here on the GPU, with the whole look: its
 * table and its detail, exactly as the preview has it after). [set] works the table out, off the main thread.
 */
@UnstableApi
class LiveLook {
    @Volatile var lut: Lut? = null; private set
    @Volatile var detail: Look = Look(); private set
    @Volatile var version = 0; private set
    /** [look] in; [quick]: a smaller table (17 points a side, eight times quicker to work out, interpolated alike) while a
     *  slider moves, the full one once it rests. */
    fun set(look: Look, quick: Boolean = false) {
        lut = if (!look.changesColour) null else if (quick) Lut.of(look.colourPart(), Looks, QUICK_SIZE) else lutFor(look)
        detail = look.withPresetDetail(Looks); version++
    }
    private companion object { const val QUICK_SIZE = 17 }
}

/** What a frame gets at a moment of the timeline: a colour table ([key] tells when it's another), mirrored or not, detail. */
class LookAt(val key: Any?, val lut: Lut?, val flip: Boolean, val detail: Look)

/**
 * Every clip's look on the main track as one pair of effects the whole track shares ([at]: what the frame at a moment
 * gets): Media3 rebuilds its effects whenever the next item's differ (a stall at each change of clip, which dropped a
 * transition's second half, the user, 2026-12-15) and keeps them when they're the same list. [detail]: any clip has some.
 */
@UnstableApi
fun timelineLook(at: (Long) -> LookAt, detail: Boolean): List<Effect> =
    listOfNotNull(TimelineLut(at), if (detail) LookDetail({ t -> at(t).detail }, fixed = false) else null)

/** The colour table (and mirroring) of the clip a frame belongs to, uploaded again only when it's another table. */
@UnstableApi
private class TimelineLut(private val at: (Long) -> LookAt) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean) = TimelineLutProgram(at, useHdr)
}

@UnstableApi
private class TimelineLutProgram(private val at: (Long) -> LookAt, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(LookDetailProgram.VERTEX, LUT_FRAGMENT).apply {
        setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private val tex = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
    private var uploaded: Any? = Unit; private var size = 0

    override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)

    private fun upload(lut: Lut) {
        val n = lut.size
        val buf = java.nio.ByteBuffer.allocateDirect(n * n * n * 4)
        // rows of red, one per (blue, green): the table's own order
        for (i in 0 until n * n * n) {
            buf.put((lut.data[i * 3] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            buf.put((lut.data[i * 3 + 1] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            buf.put((lut.data[i * 3 + 2] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
            buf.put(0xFF.toByte())
        }
        buf.position(0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, n, n * n, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        size = n
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val a = at(presentationTimeUs); val lut = a.lut
        if (a.key != uploaded) { if (lut != null) upload(lut); uploaded = a.key }
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        program.setSamplerTexIdUniform("uLut", tex, 1)
        program.setFloatUniform("uN", size.toFloat())
        program.setFloatUniform("uOn", if (lut != null && size > 0) 1f else 0f)
        program.setFloatUniform("uFlip", if (a.flip) 1f else 0f)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun release() { super.release(); runCatching { program.delete() }; runCatching { GLES20.glDeleteTextures(1, intArrayOf(tex), 0) } }

    companion object {
        // the table read as Media3's SingleColorLut reads it: red and green filtered within a blue slice, the two slices
        // either side mixed (highp: 1089 rows of texture need it); a mirrored clip read from the other side
        const val LUT_FRAGMENT = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTexSampler;
uniform sampler2D uLut;
uniform float uN;
uniform float uOn;
uniform float uFlip;
varying vec2 vTexSamplingCoord;
vec3 slice(float s, float x, float gy) { return texture2D(uLut, vec2(x, (s * uN + gy) / (uN * uN))).rgb; }
void main() {
  vec2 uv = vTexSamplingCoord;
  if (uFlip > 0.5) uv.x = 1.0 - uv.x;
  vec4 c = texture2D(uTexSampler, uv);
  if (uOn < 0.5) { gl_FragColor = c; return; }
  vec3 k = clamp(c.rgb, 0.0, 1.0) * (uN - 1.0);
  float s0 = floor(k.b); float s1 = min(s0 + 1.0, uN - 1.0);
  float x = (k.r + 0.5) / uN; float gy = k.g + 0.5;
  gl_FragColor = vec4(mix(slice(s0, x, gy), slice(s1, x, gy), k.b - s0), c.a);
}
"""
    }
}

/** Clarity, texture, sharpening, vignette and grain as one shader pass ([lookAt]: read at each frame's time; [fixed]: never
 *  changes, so none of it skips the pass). */
@UnstableApi
private class LookDetail(private val lookAt: (Long) -> Look, private val fixed: Boolean = true) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean) = LookDetailProgram(lookAt, useHdr)
    override fun isNoOp(inputWidth: Int, inputHeight: Int) = fixed && lookAt(0).spatialNone
}

@UnstableApi
private class LookDetailProgram(private val lookAt: (Long) -> Look, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(VERTEX, FRAGMENT).apply {
        setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private var w = 1; private var h = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size { w = inputWidth; h = inputHeight; return Size(inputWidth, inputHeight) }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val look = lookAt(presentationTimeUs)
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        program.setFloatsUniform("uTexel", floatArrayOf(1f / w, 1f / h))
        program.setFloatsUniform("uSize", floatArrayOf(w.toFloat(), h.toFloat()))
        // (each at its reach: as strong as the photo renderer's and the export's)
        program.setFloatUniform("uClarity", look.clarity * com.jlees.miedits.effects.DETAIL_REACH)
        program.setFloatUniform("uTexture", look.texture * com.jlees.miedits.effects.DETAIL_REACH)
        program.setFloatUniform("uSharpen", look.sharpen * com.jlees.miedits.effects.DETAIL_REACH)
        program.setFloatUniform("uVignette", look.vignette)
        program.setFloatUniform("uGrain", look.grain * com.jlees.miedits.effects.DETAIL_REACH)
        program.setFloatUniform("uBlur", look.blur * com.jlees.miedits.photo.BLUR_MAX)
        // grain that moves with the picture, as film's does (a new pattern every frame)
        program.setFloatUniform("uSeed", ((presentationTimeUs / 33_333) % 997).toFloat())
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun release() { super.release(); runCatching { program.delete() } }

    companion object {
        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() { gl_Position = aFramePosition; vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5; }
"""
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uTexel; uniform vec2 uSize;
uniform float uClarity; uniform float uTexture; uniform float uSharpen; uniform float uVignette; uniform float uGrain; uniform float uSeed; uniform float uBlur;
varying vec2 vTexSamplingCoord;
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
float around(vec2 uv, float r) {
  vec2 d = uTexel * r; float s = 0.0;
  s += luma(texture2D(uTexSampler, uv + vec2(d.x, 0.0)).rgb); s += luma(texture2D(uTexSampler, uv - vec2(d.x, 0.0)).rgb);
  s += luma(texture2D(uTexSampler, uv + vec2(0.0, d.y)).rgb); s += luma(texture2D(uTexSampler, uv - vec2(0.0, d.y)).rgb);
  s += luma(texture2D(uTexSampler, uv + d * 0.707).rgb); s += luma(texture2D(uTexSampler, uv - d * 0.707).rgb);
  s += luma(texture2D(uTexSampler, uv + vec2(d.x, -d.y) * 0.707).rgb); s += luma(texture2D(uTexSampler, uv + vec2(-d.x, d.y) * 0.707).rgb);
  return s / 8.0;
}
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233)) + uSeed) * 43758.5453) * 2.0 - 1.0; }
void main() {
  vec2 uv = vTexSamplingCoord;
  vec4 c = texture2D(uTexSampler, uv);
  vec3 rgb = c.rgb;
  if (uBlur > 0.0) {
    // the blur: a disc of samples (golden-angle spiral), weighted towards the middle as a gaussian is
    float shortSide0 = min(uSize.x, uSize.y);
    vec2 rad = vec2(uBlur * shortSide0) * uTexel;
    vec3 sum = rgb; float wsum = 1.0;
    for (int i = 1; i < 32; i++) {
      float f = sqrt(float(i) / 32.0); float a = float(i) * 2.39996;
      float w = exp(-2.0 * f * f);
      sum += texture2D(uTexSampler, uv + vec2(cos(a), sin(a)) * rad * f).rgb * w; wsum += w;
    }
    rgb = sum / wsum;
  }
  float l = luma(rgb);
  float shortSide = min(uSize.x, uSize.y);
  float d = 0.0;
  if (uClarity != 0.0) d += uClarity * 0.7 * (l - around(uv, shortSide * 0.02)) * max(0.0, 1.0 - abs(l - 0.5) * 1.6);
  if (uTexture != 0.0) d += uTexture * 0.9 * (l - around(uv, shortSide * 0.005));
  if (uSharpen != 0.0) d += uSharpen * 1.6 * (l - around(uv, 1.0));
  rgb += d;
  if (uVignette != 0.0) {
    vec2 p = uv * 2.0 - 1.0;
    float k = smoothstep(0.35, 1.0, length(p) / 1.4142) * uVignette * 0.95;
    rgb = k < 0.0 ? rgb * (1.0 + k) : rgb + (1.0 - rgb) * k;
  }
  if (uGrain > 0.0) {
    float cell = max(1.0, max(uSize.x, uSize.y) / 1600.0);
    float n = hash(floor(uv * uSize / cell)) * uGrain * 0.16;
    rgb += n * (1.0 - abs(luma(rgb) - 0.5) * 1.2);
  }
  gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), c.a);
}
"""
    }
}
