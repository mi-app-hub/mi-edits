// A video's background in the preview, in place of Media3's Presentation (which pads with black): the clip fitted into
// the frame, with a colour or the clip itself filling the frame blurred around it, as the export's (ExportPlan.fitted).
// The clip where its framing puts it (Clip.place: zoomed, moved, turned within the frame), the background round it.
package com.jlees.miedits.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import com.jlees.miedits.projects.Backdrop
import com.jlees.miedits.projects.BackdropKind
import com.jlees.miedits.projects.Placement

@UnstableApi
class BackdropEffect(private val b: Backdrop, private val w: Int, private val h: Int, private val placeAt: (Long) -> Placement) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean) = Program(b, w, h, placeAt, useHdr)

    /** [placeAt]: the framing at a frame's time (the preview's, µs): keyframed, it changes as it plays. */
    class Program(private val b: Backdrop, private val w: Int, private val h: Int, private val placeAt: (Long) -> Placement, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
        private val program = GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
        private var inW = 1; private var inH = 1
        override fun configure(inputWidth: Int, inputHeight: Int): Size { inW = inputWidth; inH = inputHeight; return Size(w, h) }
        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform("uIn", floatArrayOf(inW.toFloat(), inH.toFloat()))
            program.setFloatsUniform("uOut", floatArrayOf(w.toFloat(), h.toFloat()))
            program.setFloatUniform("uBlur", if (b.kind == BackdropKind.BLUR) 1f else 0f)
            program.setFloatsUniform("uColor", fillOf(b))
            val place = placeAt(presentationTimeUs)
            program.setFloatsUniform("uPlace", floatArrayOf(place.scale, place.x, place.y, Math.toRadians(place.rotation.toDouble()).toFloat()))
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        }
        override fun release() { super.release(); runCatching { program.delete() } }
    }

    private companion object {
        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() { gl_Position = aFramePosition; vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5; }
"""
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uIn; uniform vec2 uOut; uniform float uBlur; uniform vec3 uColor;
uniform vec4 uPlace; // scale, x, y (shares of the frame, down positive), turn (radians, clockwise on screen)
varying vec2 vTexSamplingCoord;
void main() {
  vec2 p = vTexSamplingCoord * uOut;
  float fit = min(uOut.x / uIn.x, uOut.y / uIn.y);
  vec2 size = uIn * fit * uPlace.x;
  // back from the frame to the clip: off its (moved) middle, turned back, at its size (y is up here, down on screen)
  vec2 d = p - (uOut * 0.5 + vec2(uPlace.y * uOut.x, -uPlace.z * uOut.y));
  float rc = cos(uPlace.w); float rs = sin(uPlace.w);
  d = vec2(rc * d.x - rs * d.y, rs * d.x + rc * d.y);
  vec2 uv = d / size + 0.5;
  if (uv.x >= 0.0 && uv.x <= 1.0 && uv.y >= 0.0 && uv.y <= 1.0) { gl_FragColor = texture2D(uTexSampler, uv); return; }
  if (uBlur < 0.5) { gl_FragColor = vec4(uColor, 1.0); return; }
  // the clip filling the frame, blurred: a disc of samples (golden-angle spiral) weighted towards the middle, as a
  // gaussian is, so it reads as soft focus rather than a smear
  float cover = max(uOut.x / uIn.x, uOut.y / uIn.y);
  vec2 cs = uIn * cover; vec2 c = (p - (uOut - cs) * 0.5) / cs;
  vec3 sum = vec3(0.0); float wsum = 0.0;
  for (int i = 0; i < 48; i++) {
    float f = sqrt((float(i) + 0.5) / 48.0); float a = float(i) * 2.39996;
    float w = exp(-2.0 * f * f);
    sum += texture2D(uTexSampler, clamp(c + vec2(cos(a), sin(a)) * 0.07 * f, 0.0, 1.0)).rgb * w; wsum += w;
  }
  gl_FragColor = vec4(sum / wsum * 0.85, 1.0);
}
"""
    }
}

/**
 * The colour round a clip ([b]'s): its colour only when it's Color, else black (Black's stored colour is the white a
 * Color background starts at, and the preview drew that round every framed clip, the user, 2026-12-16). Pure, for its test.
 */
internal fun fillOf(b: com.jlees.miedits.projects.Backdrop): FloatArray =
    if (b.kind != BackdropKind.COLOR) floatArrayOf(0f, 0f, 0f)
    else floatArrayOf((b.color shr 16 and 0xFF) / 255f, (b.color shr 8 and 0xFF) / 255f, (b.color and 0xFF) / 255f)
