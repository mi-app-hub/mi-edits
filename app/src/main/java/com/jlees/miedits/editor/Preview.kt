// The editors' live preview: the project played as a Media3 composition, so what you see and hear while editing is the
// edit (each clip's cut, speed, colour and volume, fitted into the project's frame, with the audio lanes mixed under
// it). Exporting is ffmpeg's (export/); this only plays.
// Transitions overlap clips in the export; the preview plays one clip after another, so each clip gives up half of
// each transition at its ends (keeping the playhead in step with the timeline) and dips through black (white for Fade to
// White) there.
// ponytail: a dissolve previews as a dip rather than a cross-dissolve; a second, overlapping video sequence would show
// it exactly. Sound fades are heard only in the export (the Fades panel says so): Media3's audio processors aren't told
// where a seek lands, so a fade can't be placed after one.
package com.jlees.miedits.editor

import android.content.Context
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SpeedParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.jlees.miedits.export.Quality
import com.jlees.miedits.export.frameSize
import com.jlees.miedits.projects.Adjust
import com.jlees.miedits.projects.AudioClip
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.TransitionKind
import com.jlees.miedits.projects.duration
import com.jlees.miedits.projects.length
import com.jlees.miedits.projects.transitionAfter
import com.jlees.miedits.projects.clipStarts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.pow

/** A constant speed, as Media3 asks for one. */
@UnstableApi
private class Constant(private val speed: Float) : SpeedProvider {
    override fun getSpeed(timeUs: Long) = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
}

/** A pitch shift in semitones (speed kept), as the export's asetrate does it. */
@UnstableApi
private fun pitch(semitones: Int): List<AudioProcessor> =
    if (semitones == 0) emptyList() else listOf(androidx.media3.common.audio.SonicAudioProcessor().apply { setPitch(2.0.pow(semitones / 12.0).toFloat()) })

@UnstableApi
private fun volume(v: Float): List<AudioProcessor> {
    if (v == 1f) return emptyList()
    return listOf(ChannelMixingAudioProcessor().apply {
        putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(1, 1).scaleBy(v))
        putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(2, 2).scaleBy(v))
    })
}

/** A clip's colour sliders as Media3 effects (the same scale as the export's ffmpeg filters: ExportPlan.adjustFilters). */
@UnstableApi
private fun colour(a: Adjust): List<androidx.media3.common.Effect> {
    if (a.isNone) return emptyList()
    val out = ArrayList<androidx.media3.common.Effect>()
    if (a.brightness != 0f) out += Brightness((a.brightness * 0.25f).coerceIn(-1f, 1f))
    if (a.contrast != 0f) out += Contrast((a.contrast * 0.5f).coerceIn(-1f, 1f))
    if (a.saturation != 0f) out += HslAdjustment.Builder().adjustSaturation(a.saturation * 100f).build()
    if (a.warmth != 0f || a.tint != 0f) out += RgbAdjustment.Builder()
        .setRedScale(1f + a.warmth * 0.12f).setGreenScale(1f - a.tint * 0.12f).setBlueScale(1f - a.warmth * 0.12f).build()
    return out
}

/**
 * A clip's picture dimming to black (or white: [inWhite], [outWhite]) over its first [inUs] and last [outUs] (of
 * [lengthUs], as it plays): the preview's stand-in for the transitions on either side of it. Media3 hands effects the
 * whole preview's time, so the clip's own start in it ([startUs]) comes off first.
 */
@UnstableApi
private class Dip(
    private val startUs: Long, private val inUs: Long, private val outUs: Long, private val lengthUs: Long,
    private val inWhite: Boolean, private val outWhite: Boolean,
) : androidx.media3.effect.RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        val t = presentationTimeUs - startUs
        val (k, white) = when {
            inUs > 0 && t < inUs -> t.toFloat() / inUs to inWhite
            outUs > 0 && t > lengthUs - outUs -> (lengthUs - t).toFloat() / outUs to outWhite
            else -> 1f to false
        }
        val s = k.coerceIn(0f, 1f)
        // column-major, on RGBA with alpha 1: the last column adds white as the picture fades
        val o = if (white) 1f - s else 0f
        return floatArrayOf(s, 0f, 0f, 0f, 0f, s, 0f, 0f, 0f, 0f, s, 0f, o, o, o, 1f)
    }
}

private fun item(uri: String, inMs: Long, outMs: Long) = MediaItem.Builder().setUri(Uri.parse(uri))
    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(inMs).setEndPositionMs(outMs).build()).build()

/** [p] as a Media3 composition: the main track, then one audio sequence per lane (gaps where the lane is quiet). */
@UnstableApi
fun composition(p: Project): Composition? {
    if (p.clips.isEmpty() && p.audio.isEmpty()) return null
    val video = p.kind == Kind.VIDEO
    val (w, h) = frameSize(p, Quality.SMALL)
    val starts = p.clipStarts()
    val main = p.clips.mapIndexed { i, c: Clip ->
        // half of each transition comes off this clip's end (and the next one's start), so the preview runs as long as
        // the timeline, with a dip where the transition is
        val before = p.transitionAfter(i - 1); val after = p.transitionAfter(i)
        val head = before.ms / 2; val tail = after.ms / 2
        val inMs = c.inMs + (head * c.speed).toLong(); val outMs = c.outMs - (tail * c.speed).toLong()
        // colour effects first and the frame's size last: a colour matrix at the end of the chain is merged into
        // Media3's final step, which then has no size ("width -1") and the preview fails
        // where it starts in the preview: its place on the timeline, plus the half transition it gave up
        val startUs = (starts[i] + head) * 1000
        val dip = if (head > 0 || tail > 0) listOf<androidx.media3.common.Effect>(Dip(startUs, head * 1000, tail * 1000, ((outMs - inMs) / c.speed * 1000).toLong(), before.kind == TransitionKind.FADE_WHITE, after.kind == TransitionKind.FADE_WHITE)) else emptyList()
        EditedMediaItem.Builder(item(c.uri, inMs, outMs))
            .setDurationUs(c.sourceMs * 1000) // the whole file's length, which the player needs before it reads the file
            .setRemoveVideo(!video || !c.hasVideo)
            .setRemoveAudio(c.audioDetached || !c.hasAudio)
            .setSpeed(SpeedParameters(Constant(c.speed), true)) // the pitch kept, as in the export
            .setEffects(Effects(pitch(c.pitch) + volume(c.volume), if (video && c.hasVideo) colour(c.adjust) + dip + Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT) else emptyList()))
            .build()
    }
    val sequences = ArrayList<EditedMediaItemSequence>()
    if (main.isNotEmpty()) sequences += EditedMediaItemSequence.Builder(main).build()
    p.audio.groupBy { it.lane }.toSortedMap().values.forEach { lane ->
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var at = 0L
        lane.sortedBy { it.startMs }.forEach { s: AudioClip ->
            if (s.startMs > at) b.addGap((s.startMs - at) * 1000)
            b.addItem(EditedMediaItem.Builder(item(s.uri, s.inMs, s.outMs)).setDurationUs(s.sourceMs * 1000).setRemoveVideo(true)
                .setSpeed(SpeedParameters(Constant(s.speed), true)).setEffects(Effects(pitch(s.pitch) + volume(s.volume), emptyList())).build())
            at = maxOf(at, s.startMs) + s.length()
        }
        sequences += b.build()
    }
    if (sequences.isEmpty()) return null
    return Composition.Builder(sequences).build()
}

/**
 * The player behind one open editor; [ed]'s playhead follows it while playing, and it follows the playhead otherwise.
 * A player that failed (Media3 times out releasing its old one when a slow phone swaps compositions) is replaced by a
 * fresh one, with the picture's surface handed over, at the next sync.
 */
@UnstableApi
class PreviewPlayer(private val ctx: Context, private val ed: EditorState) {
    var player: CompositionPlayer = create(); private set
    private var built: Project? = null
    private var surface: android.view.Surface? = null
    private var surfaceSize = androidx.media3.common.util.Size(0, 0)
    /** Bumped when the player fails, so the preview syncs again (with a new player). */
    var failures by mutableIntStateOf(0); private set

    private fun create() = CompositionPlayer.Builder(ctx).build().apply {
        addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ed.playing = false }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (com.jlees.miedits.BuildConfig.DEBUG) android.util.Log.w("mi-edits", "preview failed; starting a new player", error)
                built = null; failures++
            }
        })
        surface?.let { setVideoSurface(it, surfaceSize) }
    }

    /** The picture's surface, new or resized (a lane added makes the preview smaller): handed over again, as the player
     *  keeps drawing at the old size into a surface it already has. */
    fun attach(s: android.view.Surface, size: androidx.media3.common.util.Size) {
        // the player only lets go of the exact surface it has (clearing with none throws)
        surface?.let { old -> runCatching { player.clearVideoSurface(old) } }
        surface = s; surfaceSize = size
        player.setVideoSurface(s, size)
    }
    fun detach() { surface?.let { old -> runCatching { player.clearVideoSurface(old) } }; surface = null }

    /** Rebuilds the composition when the project changed (keeping the playhead where it is). */
    fun sync(p: Project) {
        if (p == built) return
        if (player.playerError != null) { player.release(); player = create() }
        built = p
        val c = composition(p) ?: run { player.stop(); return }
        player.setComposition(c, ed.playhead)
        player.prepare()
        player.playWhenReady = ed.playing
    }

    fun seek(ms: Long) { if (built != null) player.seekTo(ms) }

    /** Waits (at most [ms]) for a seek to land: the player buffering, then ready with the frame drawn. */
    suspend fun settle(ms: Long = 400) {
        withTimeoutOrNull(ms) {
            withFrameMillis { } // the seek's state change is posted: give it a frame
            while (player.playbackState == Player.STATE_BUFFERING) withFrameMillis { }
        }
    }
    fun setPlaying(on: Boolean) { player.playWhenReady = on }
    fun position() = player.currentPosition
    fun release() = player.release()
}

/**
 * The preview: the player's picture in the project's frame shape, centred in the space given. While playing, the
 * playhead follows the player each frame; while not, the player follows the playhead (scrubbing, edits).
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PreviewView(ed: EditorState, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val preview = remember(ed) { PreviewPlayer(ctx, ed) }
    DisposableEffect(preview) { onDispose { preview.release() } }
    val p = ed.project
    // rebuild a moment after edits stop coming (a slider moving), not on every one
    LaunchedEffect(p, preview.failures) { delay(120); preview.sync(p) }
    // leaving the app (Home, the screen locking, another app on top) pauses: nothing plays where it can't be seen
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { ed.playing = false }
    LaunchedEffect(ed.playing) {
        if (ed.playing && ed.playhead >= p.duration() - 50) { ed.playhead = 0; preview.seek(0) }
        preview.setPlaying(ed.playing)
        while (ed.playing) { withFrameMillis { }; ed.playhead = preview.position() }
    }
    // scrubbing: the preview follows the playhead live. Each seek is let land (its frame drawn) before the next, to
    // wherever the playhead is by then: seeking on every move instead cancelled each seek with the next, and nothing
    // showed until the finger stopped
    LaunchedEffect(preview) {
        var last = -1L
        while (true) {
            val to = snapshotFlow { ed.playhead to ed.playing }.first { (t, playing) -> !playing && t != last }.first
            last = to
            preview.seek(to)
            preview.settle()
        }
    }
    val (w, h) = frameSize(p, Quality.SMALL)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (p.kind == Kind.VIDEO) AndroidView(
            factory = { c ->
                SurfaceView(c).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {}
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            preview.attach(holder.surface, androidx.media3.common.util.Size(width, height))
                        }
                        override fun surfaceDestroyed(holder: SurfaceHolder) { preview.detach() }
                    })
                }
            },
            modifier = Modifier.aspectRatio(w.toFloat() / h).background(Color.Black),
        )
    }
}
