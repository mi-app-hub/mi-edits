// A video over the video (picture-in-picture) in the preview: a player of its own, drawn in a see-through view, kept in
// step with the playhead (playing along while the edit plays, showing the playhead's frame while it doesn't), with its
// look and green screen as effects on it. The export lays it on with ffmpeg (export/ExportPlan.kt), the same way.
package com.jlees.miedits.overlay

import android.content.Context
import android.net.Uri
import android.opengl.GLES20
import android.view.TextureView
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.exoplayer.ExoPlayer
import com.jlees.miedits.editor.EditorState
import com.jlees.miedits.editor.lookEffects
import com.jlees.miedits.projects.Overlay
import com.jlees.miedits.projects.OverlayShape
import com.jlees.miedits.projects.keyDistance
import kotlin.math.abs
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoOverlay(o: Overlay, ed: EditorState, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val now by rememberUpdatedState(o)
    // its sound, look and green screen as they are when a slider is let go: changed with every tick of the drag, the
    // player was rebuilt (sound) or started over (look, key) each time, and the overlay stuttered and flashed black
    var fx by remember { mutableStateOf(o.fx) }
    var look by remember { mutableStateOf(o.look) }
    var key by remember { mutableStateOf(o.key to o.keyStrength) }
    // (a volume past 100% is a gain in its sound, as the export's: the player's own volume stops at 1, the audit 2026-12-20)
    // (keyframed, the loudest it gets: the player's own volume follows the curve under that, never rebuilt as it plays)
    val loudest = (o.keys.mapNotNull { it.values[com.jlees.miedits.projects.Prop.VOLUME] }.maxOrNull() ?: o.volume).coerceAtLeast(1f)
    var boost by remember { mutableStateOf(loudest) }
    LaunchedEffect(o.fx, o.look, o.key, o.keyStrength, loudest, ed.adjusting) { if (!ed.adjusting) { fx = o.fx; look = o.look; key = o.key to o.keyStrength; boost = loudest } }
    // its sound through the same effects as everywhere else (a player's processors are fixed: new effects, new player)
    val player = remember(fx, boost) {
        ExoPlayer.Builder(ctx, object : androidx.media3.exoplayer.DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean) =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setAudioProcessors((com.jlees.miedits.editor.soundProcessors(fx) + com.jlees.miedits.editor.volume(boost)).toTypedArray()).build()
        }).build()
    }
    // (a file it can't play says so, once, and isn't tried again every frame till something about it changes: the
    // audit 2026-12-20)
    DisposableEffect(player) {
        val l = object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { com.jlees.miedits.ui.common.Notices.show("A video over the video can't play here", long = true) }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    // the whole file, sought to the part shown: trimming an edge (which changes the cut every frame of the drag) never
    // makes the player start over. Played from its preview copy once that's made (a whole picture every 10 frames: a
    // phone's own file, a whole picture every second or two, couldn't keep up with the playhead dragged, and the overlay
    // stayed on one frame till it stopped, the user, 2026-12-20); its file till then
    val src = com.jlees.miedits.media.Proxies.ready[o.uri] ?: o.uri
    // (effects only when it has some: an empty list still sent every frame through Media3's effects, for nothing)
    val hadEffects = remember(player) { booleanArrayOf(false) }
    LaunchedEffect(player, src, look, key) {
        player.stop()
        val effects = lookEffects(look) + listOfNotNull(key.first?.let { GreenScreen(it, key.second) })
        if (effects.isNotEmpty() || hadEffects[0]) { player.setVideoEffects(effects); hadEffects[0] = effects.isNotEmpty() }
        player.setMediaItem(MediaItem.fromUri(Uri.parse(src)))
        player.prepare()
        player.seekTo(o.sourceAt(ed.playhead))
    }
    LaunchedEffect(player, o.volume, o.hasAudio, o.audioDetached, boost) { player.volume = if (o.hasAudio && !o.audioDetached) (o.volume / boost).coerceIn(0f, 1f) else 0f }
    // its speed, as a clip's (the pitch kept, as the export's atempo)
    LaunchedEffect(player, o.speed) { player.setPlaybackSpeed(o.speed) }
    // the playhead dragged: Media3's scrubbing mode, each frame along the way shown as it's reached (as the main
    // preview's scrubbing player), not each seek dropped for the next
    LaunchedEffect(player, ed.scrubbing) { player.setScrubbingModeEnabled(ed.scrubbing) }
    // in step with the edit: along with it while it plays, on the playhead's frame while it doesn't (frame by frame only
    // while the edit plays: paused, it follows the playhead's changes and nothing else, so an idle editor isn't woken)
    // Playing (the user, 2026-12-20: it didn't always play, lagged behind and slowed the editor): it starts once the
    // edit's playhead is moving (not while the preview leads in, the playhead waiting), a little ahead of it (a start
    // takes a moment); a small drift is made up by playing a few percent faster or slower, never a seek; only one well
    // out is sought again, and then given a second to settle. Seeking at every 0.3 s of drift, it never caught up: each
    // seek's start let the playhead get away again, and the decoder was kept seeking.
    LaunchedEffect(player) {
        fun source() = now.sourceAt(ed.playhead)
        snapshotFlow { ed.playing }.collectLatest { playing ->
            if (playing) {
                var last = ed.playhead; var settleUntil = 0L; var rate = 1f
                while (true) {
                    withFrameMillis { }
                    val ov = now; val t = ed.playhead; val moving = t != last; last = t
                    val clock = System.currentTimeMillis()
                    if (!ov.on(t)) { if (player.playWhenReady) player.playWhenReady = false; continue }
                    if (player.playbackState == androidx.media3.common.Player.STATE_IDLE && player.playerError == null) player.prepare()
                    if (!player.playWhenReady) {
                        if (!moving) continue
                        player.seekTo(source() + (SYNC_LEAD_MS * ov.speed).toLong()); player.playWhenReady = true
                        settleUntil = clock + SYNC_SETTLE_MS; continue
                    }
                    if (clock < settleUntil || player.playbackState != androidx.media3.common.Player.STATE_READY) continue
                    val drift = player.currentPosition - source() // ahead +, behind -
                    val want = when {
                        abs(drift) > SYNC_SEEK_MS -> {
                            player.seekTo(source() + (SYNC_LEAD_MS * ov.speed).toLong()); settleUntil = clock + SYNC_SETTLE_MS; 1f
                        }
                        drift < -SYNC_OK_MS -> 1.08f
                        drift > SYNC_OK_MS -> 0.92f
                        else -> 1f
                    }
                    if (want != rate) { rate = want; player.setPlaybackSpeed(ov.speed * want) }
                }
            } else {
                player.playWhenReady = false
                player.setPlaybackSpeed(now.speed)
                snapshotFlow { source() }.collect { player.seekTo(it) }
            }
        }
    }
    val shape = when (o.shape) {
        OverlayShape.NONE -> null
        OverlayShape.CIRCLE -> androidx.compose.foundation.shape.CircleShape
        OverlayShape.ROUNDED -> androidx.compose.foundation.shape.RoundedCornerShape(12)
    }
    // the whole picture in a view of one fixed size (the screen's width, its own shape), scaled to the overlay's size and
    // moved so only its crop's kept part shows: never resized. A pinch, the corner handle or a crop slider resized the
    // view every frame, and a paused player with effects drew its frames again each time: the video ran through and
    // stopped on the wrong frame (the user, 2026-12-19)
    val c = o.crop
    // (the whole picture's shape when the file's size isn't known: worked out once, never again as a crop slider moves)
    val ownOnce = remember(o.uri) { FloatArray(1) }
    val base = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat().let { androidx.compose.ui.unit.Dp(it) }.roundToPx() }.coerceAtLeast(2)
    key(player) {
        Box(modifier.then(if (shape != null) Modifier.clip(shape) else Modifier).clipToBounds()) {
            AndroidView({ cx -> TextureView(cx).apply { isOpaque = false; player.setVideoTextureView(this) } },
                Modifier.layout { m, cons ->
                    val kw = (c.right - c.left).coerceAtLeast(0.05f); val kh = (c.bottom - c.top).coerceAtLeast(0.05f)
                    // the whole picture's shape: its file's, else as the overlay's box and crop say
                    val own = if (o.width > 0 && o.height > 0) o.width.toFloat() / o.height
                        else ownOnce[0].takeIf { it > 0f } ?: ((cons.maxWidth / kw) / (cons.maxHeight / kh).coerceAtLeast(1f)).also { ownOnce[0] = it }
                    val bw = base; val bh = (base / own).toInt().coerceAtLeast(2)
                    val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(bw, bh))
                    val k = cons.maxWidth / kw / bw
                    layout(cons.maxWidth, cons.maxHeight) {
                        p.placeWithLayer(0, 0) {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                            scaleX = k; scaleY = k
                            translationX = -c.left * bw * k; translationY = -c.top * bh * k
                        }
                    }
                })
        }
    }
}

/** How far ahead of the playhead an overlay's video is started or sought (a start takes a moment), ms. */
private const val SYNC_LEAD_MS = 120L
/** After a start or a seek, how long before its drift is looked at again. */
private const val SYNC_SETTLE_MS = 1000L
/** Drift made up by playing a little faster or slower; past [SYNC_SEEK_MS], sought. */
private const val SYNC_OK_MS = 40L
private const val SYNC_SEEK_MS = 600L

/** The green screen in the preview: colours near [key] (RGB) made see-through, as OverlayRender.keyed does for photos. */
@UnstableApi
private class GreenScreen(private val key: Long, private val strength: Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean) = Program(key, strength, useHdr)

    class Program(private val key: Long, private val strength: Float, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
        private val program = GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
        override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)
        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform("uKey", floatArrayOf((key shr 16 and 0xFF) / 255f, (key shr 8 and 0xFF) / 255f, (key and 0xFF) / 255f))
            program.setFloatUniform("uNear", keyDistance(strength))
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
        // the same distance as OverlayRender.chromaDistance: the colours' difference with their brightness left out
        const val FRAGMENT = """
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec3 uKey; uniform float uNear;
varying vec2 vTexSamplingCoord;
vec2 chroma(vec3 c) { return vec2(-0.169 * c.r - 0.331 * c.g + 0.5 * c.b, 0.5 * c.r - 0.419 * c.g - 0.081 * c.b); }
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float d = distance(chroma(c.rgb), chroma(uKey));
  float a = clamp((d - uNear) / (uNear * 0.5), 0.0, 1.0);
  gl_FragColor = vec4(c.rgb * a, c.a * a);
}
"""
    }
}
