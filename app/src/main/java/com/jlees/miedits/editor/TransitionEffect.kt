// Transitions in the preview. The preview plays the main track as one sequence, each clip whole and in its place (a
// transition is centred on the cut: Timeline.kt), so the two clips of a transition never play at once. Each clip draws
// the transition itself instead, over its half: the clip playing blended with the other clip's frames for that half
// (the same footage the export reads: past the outgoing clip's end, before the incoming one's start, its edge frame
// held where the file has no more), loaded in the background and shown with the other clip's look. Fades, dissolves,
// wipes, slides, circles, zooms and pixelation all show as they export; only Fade to Black and Fade to White go through
// black or white. Until the other clip's frames are loaded (a moment), the half shows the clip alone: a plain cut, never
// black. The sound switches at the cut (the export crossfades it): a split clip's sound runs on unbroken.
package com.jlees.miedits.editor

import kotlinx.coroutines.isActive
import com.jlees.miedits.projects.placeAt
import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.LruCache
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.projects.TransitionKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where a moment is in a transition ([joinAt]): which, whether the picture there is the outgoing clip's (its own picture
 * is "a"), how far through the whole transition (0..1), and how far through this half (0..1).
 */
internal data class TransitionNow(val kind: TransitionKind, val outgoing: Boolean, val progress: Float, val half: Float)

/** The other clip's frames over one half of a transition, for the preview's blend, filled in the background. */
class OtherFrames(val count: Int, internal val bytes: Int) {
    val frames = AtomicReferenceArray<Bitmap?>(count)
    internal var job: kotlinx.coroutines.Job? = null
    /** Its load, started only once the playhead nears its transition ([want]): every transition's frames loaded at
     *  once held them all (29 of them, 100 to 190 MB; the speed audit, 2026-12-20). */
    @Volatile internal var start: (() -> Unit)? = null
    @Volatile private var started = false
    /** Wanted now (its transition near): loaded if it isn't, and kept over those wanted longest ago. */
    fun want() {
        if (!started) { started = true; start?.invoke() }
        TransitionFrames.touched(this)
    }
    /** Let go (far from the playhead, over the budget): loaded again when next wanted. */
    internal fun release() {
        job?.cancel(); job = null; started = false
        for (i in 0 until count) frames.set(i, null)
    }
    /** The frame [half] (0..1) of the way through, or the nearest loaded one; null while none is. */
    fun at(half: Float): Bitmap? {
        val i = (half * (count - 1)).roundToInt().coerceIn(0, count - 1)
        for (d in 0 until count) { frames.getOrNull(i - d)?.let { return it }; frames.getOrNull(i + d)?.let { return it } }
        return null
    }
    private fun AtomicReferenceArray<Bitmap?>.getOrNull(i: Int) = if (i in 0 until length()) get(i) else null
}

/** Loads (and keeps some of) the other clips' frames the preview's transitions blend with. */
internal object TransitionFrames {
    /** About 12 frames a second of the other clip, at most [MAX_FRAMES] a half: smooth enough for a blend, quick to read. */
    private const val STEP_MS = 83L
    private const val MAX_FRAMES = 10
    /** The frames' short side: the shader scales them up, and only part of the blend is ever this clip. */
    private const val SHORT_SIDE = 360
    /** Kept by size (16-bit frames: a 360×640 one is 0.45 MB), so many transitions never hold hundreds of MB. */
    private val kept = object : LruCache<String, OtherFrames>(32 shl 20) {
        override fun sizeOf(key: String, value: OtherFrames) = value.bytes
        // no longer kept: its load (if still running) stops, for the loads the preview wants now; never one the preview
        // being built or played uses (the audit, 2026-12-20: a project with many transitions put each build's later ones
        // in over its first, whose loads stopped before a frame, and those played as plain cuts)
        override fun entryRemoved(evicted: Boolean, key: String, old: OtherFrames, new: OtherFrames?) { if (key !in inBuild && key !in lastBuild) old.job?.cancel() }
    }
    /** The frames the composition being built uses, and the one before it (still playing till the new one's set). */
    private var inBuild = HashMap<String, OtherFrames>()
    private var lastBuild = HashMap<String, OtherFrames>()
    /** A composition is about to be built: what it asks for ([of]) is held for it whatever the cache lets go. */
    fun newBuild() = synchronized(kept) { lastBuild = inBuild; inBuild = HashMap() }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))

    /** Frames loaded, those wanted latest last: past [BUDGET] bytes the longest unwanted are let go. */
    private val live = LinkedHashMap<OtherFrames, Unit>(16, 0.75f, true)
    private var liveBytes = 0L
    private const val BUDGET = 48L shl 20
    internal fun touched(f: OtherFrames) = synchronized(live) {
        if (live.put(f, Unit) == null) liveBytes += f.bytes
        val it = live.keys.iterator()
        while (liveBytes > BUDGET && it.hasNext()) {
            val old = it.next()
            if (old === f) break
            old.release(); liveBytes -= old.bytes; it.remove()
        }
    }

    /** Bumped each time a transition's frames have all loaded: a paused preview draws its frame again (Preview.kt). */
    val loaded = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** The editor closed: its frames go. */
    fun clear() = synchronized(kept) {
        (inBuild.values + lastBuild.values).forEach { it.job?.cancel() }
        inBuild.clear(); lastBuild.clear(); kept.evictAll()
        synchronized(live) { live.keys.forEach { it.release() }; live.clear(); liveBytes = 0 }
    }

    /**
     * [c]'s frames from [fromMs] to [toMs] of its file (clamped to the file: its edge frame held past its ends), with its
     * look, fitted into the shape of [w]×[h] (black round it, as the preview's frame). [still]: a photo clip's picture, drawn already.
     */
    fun of(ctx: Context, c: Clip, fromMs: Long, toMs: Long, w: Int, h: Int, still: String?): OtherFrames {
        val k = min(1f, SHORT_SIDE.toFloat() / min(w, h))
        val fw = (w * k / 2).roundToInt() * 2; val fh = (h * k / 2).roundToInt() * 2 // even: 16-bit rows stay 4-byte aligned for GL
        val count = ((abs(toMs - fromMs) / c.speed) / STEP_MS).toInt().plus(1).coerceIn(2, MAX_FRAMES)
        val key = listOf(c.uri, c.picture, c.look, c.crop.flipH, c.place, c.keys, still, fromMs, toMs, fw, fh, count).hashCode().toString()
        synchronized(kept) { (kept.get(key) ?: inBuild[key] ?: lastBuild[key])?.let { inBuild[key] = it; return it } }
        val out = OtherFrames(count, if (c.still) fw * fh * 2 else count * fw * fh * 2)
        synchronized(kept) { inBuild[key] = out; kept.put(key, out) }
        val app = ctx.applicationContext
        out.start = { out.job = scope.launch {
            val ok = runCatching {
                if (c.still) {
                    val b = still?.let { small(it, fw, fh) } ?: return@runCatching false
                    val fitted = fit(b, fw, fh, c.placeAt(fromMs))
                    if (isActive) for (j in 0 until count) out.frames.set(j, fitted)
                    return@runCatching true
                }
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(app, android.net.Uri.parse(c.uri))
                    var any = false
                    for (j in 0 until count) {
                        kotlinx.coroutines.yield() // (stops here once evicted)
                        val ms = (fromMs + (toMs - fromMs) * j / (count - 1)).coerceIn(0, max(0, c.sourceMs - 34))
                        val raw = (if (android.os.Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST, fw, fh)
                            else r.getFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST)) ?: continue
                        // its look (the colour the preview gives it), and mirrored when it's flipped
                        var b = if (c.look.isNone) raw else com.jlees.miedits.photo.PhotoRender.render(raw.copy(Bitmap.Config.ARGB_8888, false), Clip(c.id, c.uri, c.name, c.sourceMs, look = c.look))
                        if (c.crop.flipH) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { setScale(-1f, 1f) }, true)
                        // (not once let go: a frame decoded as it was released sat outside the budget, the review 2026-12-20)
                        if (!isActive) break
                        out.frames.set(j, fit(b, fw, fh, c.placeAt(ms))); any = true // (keyframed: as it's framed then)
                    }
                    any
                } finally { r.release() }
            }.getOrDefault(false)
            // nothing read (the file not reachable yet): not kept, so the next build tries again
            // (held for no build either: one kept for this build or the last was found again by every build, never retried)
            // (let go of on purpose, it's kept to be loaded again when next wanted: only a real failure is forgotten)
            if (!ok && isActive) synchronized(kept) { if (kept.get(key) === out) kept.remove(key); inBuild.remove(key, out); lastBuild.remove(key, out) } else if (ok) loaded.update { it + 1 }
        } }
        return out
    }

    /** A photo's picture decoded only as big as the frames need. */
    private fun small(path: String, w: Int, h: Int): Bitmap? {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2
        return android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /**
     * [b] fitted into [w]×[h] where its framing [place] puts it (zoomed, moved, turned), black round it (as the preview's
     * frame), 16-bit (the shader sets alpha itself).
     */
    private fun fit(b: Bitmap, w: Int, h: Int, place: com.jlees.miedits.projects.Placement): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        val k = min(w.toFloat() / b.width, h.toFloat() / b.height)
        val dw = b.width * k; val dh = b.height * k
        android.graphics.Canvas(out).apply {
            drawColor(android.graphics.Color.BLACK)
            translate(w / 2f + place.x * w, h / 2f + place.y * h); rotate(place.rotation); scale(place.scale, place.scale)
            drawBitmap(b, null, android.graphics.RectF(-dw / 2, -dh / 2, dw / 2, dh / 2), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG))
        }
        return out
    }
}

/**
 * One cut with a transition, on the preview's clock: [cutUs], half the transition either side ([halfUs]); over the half
 * before it the picture blends with [next] (the clip after's frames from before its start), over the half after it with
 * [prev] (the clip before's, run on past its end). A cut may be at a piece's edge or inside one (a split clip played as one
 * item through its own transition).
 */
internal class TransitionJoin(val cutUs: Long, val halfUs: Long, val kind: TransitionKind, val next: OtherFrames?, val prev: OtherFrames?)

/** Where [tUs] is in one of [joins]' transitions, and the other clip's frames for it; null outside them all. Pure. */
internal fun joinAt(tUs: Long, joins: List<TransitionJoin>): Pair<TransitionNow, OtherFrames?>? {
    for (j in joins) {
        if (j.halfUs <= 0) continue
        if (tUs >= j.cutUs - j.halfUs && tUs < j.cutUs) { val q = ((tUs - (j.cutUs - j.halfUs)).toFloat() / j.halfUs).coerceIn(0f, 1f); return TransitionNow(j.kind, true, 0.5f * q, q) to j.next }
        if (tUs >= j.cutUs && tUs < j.cutUs + j.halfUs) { val q = ((tUs - j.cutUs).toFloat() / j.halfUs).coerceIn(0f, 1f); return TransitionNow(j.kind, false, 0.5f + 0.5f * q, q) to j.prev }
    }
    return null
}

/** The video's opening ([fromUs]..[toUs], from black into its first clip) or closing (its last clip to black). */
internal class TransitionEdge(val fromUs: Long, val toUs: Long, val kind: TransitionKind, val opening: Boolean)

/** Where [tUs] is in one of [edges]: black is the other side (outgoing for an opening). Pure. */
internal fun edgeAt(tUs: Long, edges: List<TransitionEdge>): TransitionNow? = edges.firstOrNull { tUs >= it.fromUs && tUs < it.toUs }?.let { e ->
    val q = ((tUs - e.fromUs).toFloat() / (e.toUs - e.fromUs).coerceAtLeast(1)).coerceIn(0f, 1f)
    TransitionNow(e.kind, !e.opening, q, q)
}

/**
 * The main track's transitions in the preview ([joins], on its clock), each half blended with the other clip's frames,
 * and the video's opening and closing ([edges]) with black.
 */
@UnstableApi
internal class TransitionSide(private val joins: List<TransitionJoin>, private val periodUs: Long = 0, private val edges: List<TransitionEdge> = emptyList()) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean) = TransitionProgram(this, useHdr)
    override fun isNoOp(inputWidth: Int, inputHeight: Int) = joins.none { it.halfUs > 0 } && edges.isEmpty()
    // ([periodUs]: the loop's laps, each the edit again: a moment read within one)
    private fun lap(us: Long) = if (periodUs > 0) us % periodUs else us
    fun at(presentationUs: Long) = joinAt(lap(presentationUs), joins)
    /** The frames of the transitions the picture is in or within [AHEAD_US] of, wanted (loaded if they aren't). */
    fun prefetch(presentationUs: Long) {
        val t = lap(presentationUs)
        for (j in joins) if (j.halfUs > 0 && t >= j.cutUs - j.halfUs - AHEAD_US && t < j.cutUs + j.halfUs) { j.next?.want(); j.prev?.want() }
    }
    private companion object { const val AHEAD_US = 3_000_000L }
    fun edge(presentationUs: Long) = edgeAt(lap(presentationUs), edges)
}

@UnstableApi
internal class TransitionProgram(private val side: TransitionSide, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
    private val program = GlProgram(VERTEX, FRAGMENT).apply {
        setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private var w = 1; private var h = 1
    /** The other clip's frame, as a texture (uploaded when it changes). */
    private var otherTex = 0
    private var uploaded: Bitmap? = null

    override fun configure(inputWidth: Int, inputHeight: Int): Size { w = inputWidth; h = inputHeight; return Size(inputWidth, inputHeight) }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        side.prefetch(presentationTimeUs)
        val at = side.at(presentationTimeUs)
        // (the opening or closing: black the other side)
        val edge = if (at == null) side.edge(presentationTimeUs) else null
        val now = at?.first ?: edge

        // the other clip's frame for this moment: none yet, and this half is the clip alone (a cut, never black); a fade
        // through a colour needs none (the colour stands in for it)
        val other = at?.second?.at(now!!.half)
        if (other != null && other !== uploaded) {
            if (otherTex == 0) otherTex = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, otherTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, other, 0)
            uploaded = other
        }
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        program.setSamplerTexIdUniform("uOther", if (other != null) otherTex else inputTexId, 1)
        program.setFloatsUniform("uSize", floatArrayOf(w.toFloat(), h.toFloat()))
        val colourFade = now != null && (now.kind == TransitionKind.FADE_BLACK || now.kind == TransitionKind.FADE_WHITE)
        program.setFloatUniform("uKind", if (now != null && (other != null || colourFade || edge != null)) KINDS.indexOf(now.kind).toFloat() else -1f)
        program.setFloatUniform("uBlack", if (edge != null) 1f else 0f)
        program.setFloatUniform("uOwnIsA", if (now?.outgoing == true) 1f else 0f)
        program.setFloatUniform("uP", now?.progress ?: 0f)
        program.setFloatUniform("uHasOther", if (other != null) 1f else 0f)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun release() {
        super.release()
        runCatching { program.delete() }
        if (otherTex != 0) runCatching { GLES20.glDeleteTextures(1, intArrayOf(otherTex), 0) }
    }

    companion object {
        /** The shader's numbers for each kind (its uKind); a cut never gets here. */
        val KINDS = listOf(
            TransitionKind.FADE, TransitionKind.DISSOLVE, TransitionKind.FADE_BLACK, TransitionKind.FADE_WHITE, TransitionKind.WIPE,
            TransitionKind.SLIDE, TransitionKind.CIRCLE, TransitionKind.ZOOM, TransitionKind.PIXELIZE,
        )
        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() { gl_Position = aFramePosition; vUv = aFramePosition.xy * 0.5 + 0.5; }
"""
        // kinds: 0 fade, 1 dissolve, 2 through black, 3 through white, 4 wipe, 5 slide, 6 circle, 7 zoom, 8 pixelize.
        // "a" is the outgoing clip, "b" the incoming; this clip is one and uOther the other (an uploaded picture: its
        // rows the other way up). uP: how far through the whole transition, 0..1. Each as the export's xfade draws it.
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uOther;
uniform vec2 uSize;
uniform float uKind; uniform float uOwnIsA; uniform float uP; uniform float uHasOther; uniform float uBlack;
varying vec2 vUv;
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
vec3 own(vec2 uv) { return texture2D(uTexSampler, uv).rgb; }
// (the other clip's frames are pictures, stored top row first: read flipped. None loaded yet (a fade through a colour
// goes on without them): the clip's own picture, the right way up; it was read flipped, upside down, 2026-12-15)
vec3 oth(vec2 uv) { return uBlack > 0.5 ? vec3(0.0) : uHasOther > 0.5 ? texture2D(uOther, vec2(uv.x, 1.0 - uv.y)).rgb : own(uv); }
vec3 A(vec2 uv) { return uOwnIsA > 0.5 ? own(uv) : oth(uv); }
vec3 B(vec2 uv) { return uOwnIsA > 0.5 ? oth(uv) : own(uv); }
void main() {
  vec2 uv = vUv;
  if (uKind < -0.5) { gl_FragColor = vec4(own(uv), 1.0); return; }
  int k = int(floor(uKind + 0.5));
  float p = clamp(uP, 0.0, 1.0);
  vec3 c;
  if (k == 0) c = mix(A(uv), B(uv), p);
  else if (k == 1) c = hash(floor(uv * uSize)) < p ? B(uv) : A(uv);
  else if (k == 2 || k == 3) {
    vec3 to = k == 3 ? vec3(1.0) : vec3(0.0);
    c = p < 0.5 ? mix(A(uv), to, p * 2.0) : mix(to, B(uv), p * 2.0 - 1.0);
  }
  else if (k == 4) c = uv.x > 1.0 - p ? B(uv) : A(uv);
  else if (k == 5) { float x = uv.x + p; c = x < 1.0 ? A(vec2(x, uv.y)) : B(vec2(x - 1.0, uv.y)); }
  else if (k == 6) {
    vec2 d = (uv - 0.5) * vec2(uSize.x / max(uSize.y, 1.0), 1.0);
    float r = p * length(vec2(uSize.x / max(uSize.y, 1.0), 1.0)) * 0.5;
    c = mix(A(uv), B(uv), 1.0 - smoothstep(r - 0.006, r + 0.006, length(d)));
  }
  else if (k == 7) c = mix(A(0.5 + (uv - 0.5) / (1.0 + p * 0.6)), B(uv), p);
  else {
    float b = (1.0 - abs(p * 2.0 - 1.0)) * 0.06 * max(uSize.x, uSize.y);
    vec2 q = uv;
    if (b > 1.0) { vec2 cell = vec2(b) / uSize; q = (floor(uv / cell) + 0.5) * cell; }
    c = mix(A(q), B(q), p);
  }
  gl_FragColor = vec4(c, 1.0);
}
"""
    }
}
