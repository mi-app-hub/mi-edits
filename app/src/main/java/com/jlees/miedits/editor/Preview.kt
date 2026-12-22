// The editors' live preview: the project played as a Media3 composition, so what you see and hear while editing is the
// edit (each clip's cut, speed, colour and volume, fitted into the project's frame, with the audio lanes mixed under
// it). Exporting is ffmpeg's (export/); this only plays.
// Transitions overlap clips in the export; the preview plays one clip after another, so each clip gives up half of
// each transition at its ends (keeping the playhead in step with the timeline) and draws its half of it there, against
// black (TransitionEffect.kt). Sound fades are heard only in the export (the Fades panel says so): Media3's audio processors aren't told
// where a seek lands, so a fade can't be placed after one.
package com.jlees.miedits.editor

import com.jlees.miedits.projects.withoutFraming
import com.jlees.miedits.projects.varies
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import com.jlees.miedits.ui.common.touchable
import com.jlees.miedits.media.quickKey
import com.jlees.miedits.media.quickStretches
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import com.jlees.miedits.projects.changeClip
import com.jlees.miedits.projects.edgeIn
import com.jlees.miedits.projects.clipKeyTime
import com.jlees.miedits.projects.clipPlaceAt
import com.jlees.miedits.projects.placeClipAt
import com.jlees.miedits.projects.volumeAt
import com.jlees.miedits.projects.framed
import com.jlees.miedits.projects.keyTime
import com.jlees.miedits.projects.placeAt
import com.jlees.miedits.projects.framingKeys
import com.jlees.miedits.projects.placedAt
import com.jlees.miedits.projects.clipIndexAt
import com.jlees.miedits.projects.clipStarts
import com.jlees.miedits.projects.handles
import com.jlees.miedits.projects.transitionAfter
import com.jlees.miedits.effects.withPresetDetail
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import com.jlees.miedits.effects.toLook
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.pow

/** A constant speed, as Media3 asks for one. */
@UnstableApi
private class Constant(private val speed: Float) : SpeedProvider {
    override fun getSpeed(timeUs: Long) = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
}


/** A volume that changes over a piece ([gainAt]: its gain at a moment, µs from the piece's start), as a gain on its sound. */
@UnstableApi
internal class Envelope(private val gainAt: (Long) -> Float) : androidx.media3.common.audio.GainProcessor.GainProvider {
    // (worked out once each 10 ms, not for every sample: asked 48,000 times a second, the speed audit 2026-12-20)
    private var block = -1L; private var gain = 1f
    override fun getGainFactorAtSamplePosition(samplePosition: Long, sampleRate: Int): Float {
        val b = samplePosition * 100 / sampleRate
        if (b != block) { block = b; gain = gainAt(b * 10_000L) }
        return gain
    }
    // (never "1 from here on": the curve can change at any moment)
    override fun isUnityUntil(samplePosition: Long, sampleRate: Int) = samplePosition
}

/** A volume past 1 (to 2) as a gain on the sound itself: a player's own volume stops at 1. */
@UnstableApi
internal fun volume(v: Float): List<AudioProcessor> {
    if (v == 1f) return emptyList()
    return listOf(ChannelMixingAudioProcessor().apply {
        putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(1, 1).scaleBy(v))
        putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(2, 2).scaleBy(v))
    })
}

/**
 * A clip brought down to the preview's size before its look is drawn (its colour table, clarity, sharpening, grain): on
 * a phone's 4K video they ran at 4K for every frame, and playback stalled, its sound skipping, until Media3 gave up on
 * the clip (2026-12-15). The frame's own fit comes after, as before.
 */
@UnstableApi
private const val PREVIEW_LOOK_EDGE = 1280

// (never from exactly its file's start: Media3 plays a piece cut from 0 unclipped at its start, and one under about half a
// second there, first in the edit, never started, the playhead held at 0:00 while it said it was playing (the user's
// project, 2026-12-16: a 0.36 s first clip). A microsecond in, it's clipped like any other.)
/**
 * The open project's clips' looks as the preview draws them ([lookAtOf]), each worked out once and kept while a clip has
 * it: worked out off the main thread before each rebuild ([warm]), so the rebuild and scrubbing only read them. With
 * more looks than the colour tables' own cache held, every one was worked out again on the main thread at every edit,
 * a second or more of a 30-clip project frozen (the speed audit, 2026-12-20).
 */
internal object LookCache {
    private val kept = java.util.concurrent.ConcurrentHashMap<Any, LookAt>()
    // (with Looks.version: a saved look deleted, its tables go, as lutFor's)
    private fun keyOf(c: Clip): Any = listOf(c.look, c.crop.flipH, c.still || !c.hasVideo, com.jlees.miedits.effects.Looks.version)
    fun of(c: Clip): LookAt = kept.getOrPut(keyOf(c)) { lookAtOf(c) }
    /** [clips]' looks worked out (call off the main thread), and only theirs kept. */
    fun warm(clips: List<Clip>) { val keys = clips.map { keyOf(it).also { k -> if (!kept.containsKey(k)) kept[k] = lookAtOf(it) } }.toSet(); kept.keys.retainAll(keys) }
}

/** A clip's look as the preview's effects draw it: its colour table (worked out now, cached), mirroring and detail. */
internal fun lookAtOf(c: Clip): LookAt =
    if (c.still || !c.hasVideo) LookAt(null, null, false, com.jlees.miedits.effects.Look())
    else c.look.let { l -> LookAt(l, if (l.changesColour) lutFor(l) else null, c.crop.flipH, l.withPresetDetail(com.jlees.miedits.effects.Looks)) }

/**
 * Scrubbing's own player: ExoPlayer in its scrubbing mode (Media3 1.8+: each seek shows the nearest picture it can at
 * once, the next one let in before the last has finished), silent, over the preview while the playhead is dragged or
 * glides (the user, 2026-12-16: moving about a busy project was slow). It plays the clip under the playhead from its
 * preview copy with the same look, mirroring and framing (its keyframes at that moment) the preview gives it; a
 * transition's blend shows once the preview has landed. The preview's own player waits meanwhile: it isn't sent after
 * every move, so the two don't fight over the decoder.
 */
@UnstableApi
internal class ScrubPlayer(ctx: android.content.Context) {
    val exo: androidx.media3.exoplayer.ExoPlayer = androidx.media3.exoplayer.ExoPlayer.Builder(ctx).build().apply { setScrubbingModeEnabled(true); volume = 0f }
    @Volatile private var look = LookAt(null, null, false, com.jlees.miedits.effects.Look())
    @Volatile private var place = com.jlees.miedits.projects.Placement()
    private var uri: String? = null
    private var frame: Any? = null
    /** Shows [c] (in [p]) at [sourceMs] into its file, played from [file] (its preview copy). */
    fun show(p: Project, c: Clip, file: String, sourceMs: Long) {
        look = LookCache.of(c); place = c.placeAt(sourceMs)
        val (w, h) = frameSize(p, Quality.SMALL)
        if (frame != Triple(p.backdrop, w, h)) {
            frame = Triple(p.backdrop, w, h)
            exo.setVideoEffects(timelineLook({ look }, true) + BackdropEffect(p.backdrop, w, h) { place })
        }
        if (file != uri) { uri = file; exo.setMediaItem(MediaItem.fromUri(file)); exo.prepare() }
        exo.seekTo(sourceMs)
    }
    fun release() = exo.release()
}

/** Less than this left of a piece where playback starts, and Media3 may never start (below). */
internal const val LEAD_NEED_MS = 700L
/** The furthest back a lead-in starts; past this, playback starts where it's asked to. */
internal const val LEAD_MAX_MS = 4000L
/**
 * A piece's sound faded in over its first [inMs] and out over its last [outMs], on its own clock ([lenUs] as it plays),
 * equal-loudness as the export's afade; none: nothing (the user, 2026-12-17: a clip's fades heard in the preview too).
 */
@UnstableApi
private fun fades(inMs: Long, outMs: Long, lenUs: Long): List<androidx.media3.common.audio.AudioProcessor> =
    if (inMs <= 0 && outMs <= 0) emptyList() else listOf(androidx.media3.common.audio.GainProcessor(fadeGains(inMs, outMs, lenUs)))

/** A fade in over [inMs] and out over [outMs] of a piece [lenUs] long, equal-power, on the piece's own clock. */
@UnstableApi
private fun fadeGains(inMs: Long, outMs: Long, lenUs: Long) = androidx.media3.common.audio.DefaultGainProvider.Builder(1f).apply {
    if (inMs > 0) addFadeAt(0, inMs * 1000, androidx.media3.common.audio.DefaultGainProvider.FADE_IN_EQUAL_POWER)
    if (outMs > 0) addFadeAt((lenUs - outMs * 1000).coerceAtLeast(0), outMs * 1000, androidx.media3.common.audio.DefaultGainProvider.FADE_OUT_EQUAL_POWER)
}.build()

/** Whether [p]'s picture is fitted by [BackdropEffect] (where a clip's framing is read at every frame), not Media3's own fit. */
internal fun fitsByBackdrop(p: Project) = p.kind == Kind.VIDEO && !(p.backdrop.kind == com.jlees.miedits.projects.BackdropKind.BLACK && p.clips.none { it.framed })

/**
 * A clip's framing as two fingers move it, read by the preview's fit at every frame, so the picture shows exactly what
 * it'll be (cut by the framing as the export cuts it, and what the framing had cut off as it zooms back out) with no
 * rebuild: [clip] as it is now, its keyframes as it's framed ([framingKeys]). Let go of at the next rebuild.
 * (The user, 2026-12-17: a still of the picture moved about in Compose instead showed the clip uncut while panning.)
 */
class LiveFraming { @Volatile var clip: Clip? = null }

/** The player playing with its picture still this long: stalled ([PreviewPlayer.unstall]). */
private const val STALL_MS = 700L
/** Playing, no new frame on the preview's view for this long: its picture stalled though its position runs on. */
private const val PICTURE_STALL_MS = 1200L

/**
 * Where to start playing for [t] (ms): [t] itself, or the latest moment before it from which every track ([bounds]: each
 * one's pieces' end times, as composition gives them) has at least [need] ms of its piece left. Media3 1.11 starts no
 * piece with less than about half a second left (androidx/media #3453, #3452; a run of jump cuts, the user, 2026-12-16):
 * the player says it's playing, the picture never moves, and the sound's tracks run on past the end. Played into, short
 * pieces are fine, so the player starts from here, muted and hidden, and shows itself at [t]. A track's last piece has
 * nothing after it to wait for. Nowhere like that within [back] (a long run of jump cuts not yet rendered as one,
 * QuickCuts): the start of the piece [t] is in, the latest on any track, which starts however short it is (the emulator,
 * 2026-12-16: from inside a 280 ms piece it froze 1 time in 3; from a piece's start, never). Pure, for its test.
 */
internal fun safeStart(bounds: List<List<Long>>, t: Long, need: Long = LEAD_NEED_MS, back: Long = LEAD_MAX_MS): Long {
    // (a view, not a copy: copied for each track at every 10 ms step, Play waited on it with Loop's laps)
    fun ok(at: Long) = bounds.all { ends -> (if (ends.isEmpty()) ends else ends.subList(0, ends.size - 1)).firstOrNull { it > at }.let { next -> next == null || next - at >= need } }
    var at = t
    while (at >= maxOf(0, t - back)) { if (ok(at)) return at; at -= 10 }
    return bounds.flatMap { it.dropLast(1) }.filter { it <= t }.maxOrNull() ?: 0
}

/** The next piece's start on any track after [t] ([bounds] as [safeStart]'s), if there is one. Pure, for its test. */
internal fun nextPieceStart(bounds: List<List<Long>>, t: Long): Long? = bounds.mapNotNull { ends -> ends.dropLast(1).firstOrNull { it > t } }.minOrNull()

@UnstableApi
private fun item(uri: String, inMs: Long, outMs: Long) = MediaItem.Builder().setUri(Uri.parse(uri))
    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionUs(maxOf(inMs * 1000, 1)).setEndPositionMs(outMs).build()).build()

/**
 * Whether clips [a] and [b] (next to each other, a cut between) are one stretch of one file, played the same way: the
 * preview plays them as one piece, so a split with no transition plays exactly as before it (two pieces of the same file
 * had the player stop and find its place again at the cut). Pure, for its test.
 */
internal fun continuous(a: Clip, b: Clip): Boolean =
    // (their framing may differ: the fit reads each one's at its own time, BackdropEffect)
    a.uri == b.uri && a.outMs == b.inMs && !a.still && !b.still && a.speed == b.speed && a.volume == b.volume && a.pitch == b.pitch && a.warp == b.warp &&
        a.look == b.look && a.adjust == b.adjust && a.crop == b.crop && a.fx == b.fx && a.audioDetached == b.audioDetached &&
        a.hasVideo == b.hasVideo && a.hasAudio == b.hasAudio && a.fadeOutMs == 0L && b.fadeInMs == 0L &&
        // (one's volume curve heard on the other's piece otherwise, the review 2026-12-20)
        a.keys.filter { com.jlees.miedits.projects.Prop.VOLUME in it.values } == b.keys.filter { com.jlees.miedits.projects.Prop.VOLUME in it.values }

/**
 * The main track's pieces as the preview plays them: runs of clip indices, each run continuous clips with cuts between
 * ([continuous]): one item each. Pure, for its test.
 */
internal fun Project.previewRuns(apart: String? = null): List<List<Int>> {
    val runs = ArrayList<MutableList<Int>>()
    clips.indices.forEach { i ->
        val last = runs.lastOrNull()
        if (last != null && continuous(clips[i - 1], clips[i]) && clips[i].id != apart && clips[i - 1].id != apart) last += i
        else runs += mutableListOf(i)
    }
    return runs
}

/**
 * One piece of the main track's sound in the preview: a clip's file from [fromMs] to [toMs] (its own time; [clip] the
 * first of its piece), heard on the timeline from [atMs], faded in over its first [fadeInMs] and out over its last
 * [fadeOutMs] (equal-loudness curves, as the export's). [file]: a rendered stretch of quick cuts' (media/QuickCuts.kt),
 * in its own time, its sound already as it should be.
 */
internal data class SoundPiece(val clip: Int, val fromMs: Long, val toMs: Long, val atMs: Long, val fadeInMs: Long, val fadeOutMs: Long, val file: String? = null,
                                /** Its clips' own fades (Sound's Fade In and Out): how long, and where the clips start and end in it (ms
                                 *  from its start). Played on this path they were left out, wherever a project had a transition. */
                                val ownInMs: Long = 0, val ownOutMs: Long = 0, val ownFromMs: Long = 0, val ownToMs: Long = 0)

/** How long a switch from one sound to the other takes when a transition doesn't blend them (the export's too). */
internal const val SOUND_SWITCH_MS = 20L

/**
 * The main track's sound as the preview plays it when it has transitions ([runs]: its pieces): each piece run on past
 * its ends into its own file (as far as the file goes) and faded across each transition as its sound says: Blend (into
 * and out of the other clip's), Keep First (the first clip's to the end, the next's from there), Next Right Away (the
 * next clip's from its start). Laid on two tracks taking turns, so the two sounds of a transition play together. Pure.
 */
internal fun Project.soundPieces(runs: List<List<Int>>): List<SoundPiece> {
    val starts = clipStarts()
    return runs.mapNotNull { run ->
        val f = run.first(); val l = run.last(); val c = clips[f]; val e = clips[l]
        if (c.still || !c.hasAudio || c.audioDetached) return@mapNotNull null
        var from = c.inMs; var to = e.outMs; var at = starts[f]; var fadeIn = 0L; var fadeOut = 0L
        val before = transitionAfter(f - 1)
        if (f > 0 && before.kind != TransitionKind.CUT) {
            val half = before.ms / 2; val reach = handles(f).first
            when (before.sound) {
                com.jlees.miedits.projects.TransitionSound.BLEND -> { from -= (reach * c.speed).toLong(); at -= reach; fadeIn = reach + half }
                com.jlees.miedits.projects.TransitionSound.FIRST -> { from += (half * c.speed).toLong(); at += half; fadeIn = SOUND_SWITCH_MS }
                com.jlees.miedits.projects.TransitionSound.NEXT -> { from -= (reach * c.speed).toLong(); at -= reach; fadeIn = SOUND_SWITCH_MS }
            }
        }
        val after = transitionAfter(l)
        if (l < clips.lastIndex && after.kind != TransitionKind.CUT) {
            val half = after.ms / 2; val reach = handles(l).second
            when (after.sound) {
                com.jlees.miedits.projects.TransitionSound.BLEND -> { to += (reach * e.speed).toLong(); fadeOut = reach + half }
                com.jlees.miedits.projects.TransitionSound.FIRST -> { to += (reach * e.speed).toLong(); fadeOut = SOUND_SWITCH_MS }
                com.jlees.miedits.projects.TransitionSound.NEXT -> { to -= (half * e.speed).toLong(); fadeOut = SOUND_SWITCH_MS }
            }
        }
        if (to <= from) return@mapNotNull null
        val ownIn = c.fadeInMs; val ownOut = e.fadeOutMs
        if (ownIn <= 0 && ownOut <= 0) SoundPiece(f, from, to, at, fadeIn, fadeOut)
        else SoundPiece(f, from, to, at, fadeIn, fadeOut, ownInMs = ownIn, ownOutMs = ownOut, ownFromMs = starts[f] - at, ownToMs = starts[l] + e.length() - at)
    }
}

/**
 * [p] as a Media3 composition: the main track, then one audio sequence per lane (gaps where the lane is quiet).
 * [stills]: each photo clip's picture drawn with its edits (PhotoRender.baked), by clip id; a photo not drawn yet keeps
 * the composition from being built (null) until it is. [frames]: the other clip's frames for a half of a transition
 * (TransitionFrames: the clip, from and to in its file); null leaves transitions out (a plain cut).
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.ExperimentalApi::class])
@UnstableApi
fun composition(p: Project, stills: Map<String, String> = emptyMap(), frames: ((Clip, Long, Long) -> OtherFrames?)? = null, hdr: Boolean = false,
                live: Pair<String, LiveLook>? = null, playable: (String) -> String = { it }, laps: Int = 1,
                bounds: MutableList<List<Long>>? = null, quick: Map<IntRange, String> = emptyMap(), framingLive: LiveFraming? = null): Composition? {
    if (p.clips.isEmpty() && p.audio.isEmpty()) return null
    val video = p.kind == Kind.VIDEO
    val (w, h) = frameSize(p, Quality.SMALL)
    val starts = p.clipStarts()
    // ---- the picture's effects: one list, the same for every piece of the main track. Media3 rebuilds its effects at a
    // change of piece whenever the next one's differ (a stall that dropped the frames after it: a transition's second half
    // never showed, the user, 2026-12-15) and keeps them when they're the same; so each effect works out, from a frame's
    // time, which clip it belongs to (its look, mirroring, framing; its transition)
    fun clipAt(ms: Long) = starts.indices.lastOrNull { starts[it] <= ms } ?: 0
    // Loop: the edit laid end to end [laps] times, played straight through (Media3's repeat seeks back to the start and
    // stops a moment, the user, 2026-12-15); every effect reads its time within one lap
    val lapMs = p.duration().coerceAtLeast(1)
    fun msOf(us: Long) = if (laps > 1) (us / 1000) % lapMs else us / 1000
    // each clip's look: its colour table (worked out now, cached), mirroring and detail; a photo's is drawn into it already.
    // The clip Adjust is open on reads its live one ([LiveLook]: a change drawn at once)
    val looks = p.clips.map { LookCache.of(it) }
    // each clip's keyframes as it's framed: a smooth join's run on from its neighbour (framingKeys)
    val framing = p.clips.indices.map { p.framingKeys(it) }
    val lookAt = { us: Long ->
        val i = clipAt(msOf(us)); val c = p.clips[i]
        if (live != null && live.first == c.id) live.second.let { LookAt("live${it.version}", it.lut, c.crop.flipH && !c.still, it.detail) } else looks[i]
    }
    val anyLook = live != null || looks.any { it.lut != null || it.flip || !it.detail.spatialNone }
    val anyDetail = live != null || looks.any { !it.detail.spatialNone }
    // fitted into the frame: black around it (Media3's own), or the video's background, or where its framing (keyframed:
    // at that moment) puts it
    // (two fingers framing one: that clip as they have it now, read at every frame, [framingLive])
    val fit: androidx.media3.common.Effect = if (!fitsByBackdrop(p)) Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)
        else BackdropEffect(p.backdrop, w, h) { us ->
            val ms = msOf(us); val i = clipAt(ms); val lc = framingLive?.clip
            val c = if (lc != null && lc.id == p.clips[i].id) lc else p.clips[i]
            c.placeAt(c.keyTime(ms - starts[i]), if (c === lc) lc.keys else framing[i])
        }
    // every transition: over the half before its cut the picture blends with the clip after's frames from before its start,
    // over the half after with the clip before's run on past its end (Timeline.handles), each drawn with its look and its
    // framing then; a fade through a colour needs none. Until they've loaded, the other clip's picture is its own: at the
    // middle the picture is the next clip's (the user, 2026-12-15)
    val joins = (0 until p.clips.lastIndex).mapNotNull { k ->
        val tr = p.transitionAfter(k); val half = tr.ms / 2
        if (tr.kind == com.jlees.miedits.projects.TransitionKind.CUT || half <= 0) return@mapNotNull null
        val a = p.clips[k]; val b = p.clips[k + 1]
        TransitionJoin(starts[k + 1] * 1000, half * 1000, tr.kind,
            next = frames?.invoke(b.copy(keys = framing[k + 1]), b.inMs - (half * b.speed).toLong(), b.inMs), prev = frames?.invoke(a.copy(keys = framing[k]), a.outMs, a.outMs + (half * a.speed).toLong()))
    }
    // the video's opening and closing, with black (the user, 2026-12-19)
    val edges = listOfNotNull(
        p.edgeIn(opening = true)?.let { TransitionEdge(0, it.ms * 1000, it.kind, opening = true) },
        p.edgeIn(opening = false)?.let { t -> val end = starts.last() + p.clips.last().length(); TransitionEdge((end - t.ms) * 1000, end * 1000, t.kind, opening = false) },
    )
    // a phone's 4K brought down before its look (at 4K the looks ran per frame at 4K and playback stalled); the fit after
    // takes it to the frame
    val big = anyLook && p.clips.any { !it.still && maxOf(it.width, it.height) > PREVIEW_LOOK_EDGE }
    // colour first and the frame's size after (a colour matrix last is merged into Media3's final step, which then has no
    // size, "width -1"); the transition after the fit, so a wipe or circle covers the whole frame, letterbox and all
    // (a photo given its size first when it has a look to draw: its picture has none till then, and a colour table first
    // failed, "width -1", so photos' looks could only be baked in, not drawn live as a video's are, 2026-12-20)
    fun pictureList(still: Boolean = false): List<androidx.media3.common.Effect> = if (!video) emptyList() else
        (if (big || (still && anyLook)) listOf(Presentation.createForHeight(if (still) h else PREVIEW_LOOK_EDGE)) else emptyList()) +
            (if (anyLook) timelineLook(lookAt, anyDetail) else emptyList()) + fit +
            (if (joins.isNotEmpty() || edges.isNotEmpty()) listOf(TransitionSide(joins, if (laps > 1) lapMs * 1000 else 0, edges)) else emptyList())
    // shared only by pieces of the same size: kept across a change to a picture of another size, Media3 hung there
    // (30 short clips from two files, 2026-12-15); those it sets up again (each effect is the timeline's either way)
    val pictures = HashMap<Any, List<androidx.media3.common.Effect>>()
    fun picture(c: Clip): List<androidx.media3.common.Effect> = pictures.getOrPut(if (c.still) c.id else Triple(c.width, c.height, playable(c.uri) != c.uri)) { pictureList(c.still) }
    // the pieces: clips that are one stretch of one file played as one, and each rendered stretch of quick cuts as one
    // (media/QuickCuts.kt: played from its file, its speed and sound baked in), by its first clip
    val stretchOf = quick.entries.associate { (r, file) -> r.first to (r to file) }
    val runs = ArrayList<List<Int>>().apply {
        var skipTo = -1
        for (run in p.previewRuns(apart = live?.first)) {
            if (run.first() <= skipTo) continue
            val st = stretchOf[run.first()]
            if (st != null) { add(st.first.toList()); skipTo = st.first.last } else add(run)
        }
    }
    // with transitions, the main track's sound plays from two tracks of its own (soundPieces), so the two sounds of a
    // transition overlap and fade as the export's do; the pictures play silent
    // (an audio project's crossfades too: its whole sound from those two tracks, the main track left out; the user, 2026-12-20)
    // (and an audio project with a clip that has no sound, a file relinked or repaired to one: its items would take out
    // both picture and sound, which Media3 refuses, and the editor crashed at every opening; the sound tracks leave it
    // out, a gap, the audit 2026-12-20)
    val rolled = (video || p.kind == Kind.AUDIO) && (0 until p.clips.lastIndex).any { p.transitionAfter(it).kind != com.jlees.miedits.projects.TransitionKind.CUT } ||
        p.kind == Kind.AUDIO && p.clips.any { !it.hasAudio }
    // (none for an audio project's crossfades: its sound is all on those two tracks, and an item with neither a picture
    // nor a sound is refused)
    val main = if (!video && rolled) emptyList() else runs.map { run ->
        // every clip whole, in its place (a transition is centred on the cut, so nothing is shortened for it)
        val first = run.first(); val last = run.last()
        val c = p.clips[first]
        val lengthMs = run.sumOf { p.clips[it].length() }
        stretchOf[first]?.let { (_, file) ->
            return@map EditedMediaItem.Builder(item(file, 0, lengthMs)).setDurationUs(lengthMs * 1000).setRemoveAudio(rolled)
                .setEffects(Effects(emptyList(), picture(c))).build()
        }
        if (c.still) {
            // a photo: its drawn picture (edits already in it) held for its length, silent
            val file = stills[c.id] ?: return null
            return@map EditedMediaItem.Builder(
                MediaItem.Builder().setUri(Uri.fromFile(java.io.File(file))).setMimeType(androidx.media3.common.MimeTypes.IMAGE_JPEG).setImageDurationMs(lengthMs.coerceAtLeast(100)).build(),
            ).setDurationUs(lengthMs.coerceAtLeast(100) * 1000).setFrameRate(30).setRemoveAudio(true)
                .setEffects(Effects(emptyList(), picture(c))).build()
        }
        // (its preview copy once it's made: Proxies)
        EditedMediaItem.Builder(item(playable(c.uri), c.inMs, p.clips[last].outMs))
            .setDurationUs(c.sourceMs * 1000) // the whole file's length, which the player needs before it reads the file
            .setRemoveVideo(!video || !c.hasVideo)
            .setRemoveAudio(rolled || c.audioDetached || !c.hasAudio)
            // the pitch kept, as in the export; Warp Audio: the sound resampled to the speed in one step, as a tape (and the
            // export's asetrate): stretched to the speed and then pitched back up by it, it went through two passes of
            // Sonic and sounded processed (the user, 2026-12-15)
            .setSpeed(SpeedParameters(Constant(c.speed), !c.warp))
            // (keyframed volume: the curve, on the piece's own clock, the clip under each moment's; the user, 2026-12-20)
            .setEffects(Effects(soundProcessors(c.fx) + pitch(c.pitch.toFloat()) +
                (if (run.none { p.clips[it].keys.varies(com.jlees.miedits.projects.Prop.VOLUME) }) volume(c.volumeAt(c.inMs))
                else listOf(androidx.media3.common.audio.GainProcessor(Envelope { us ->
                    val tl = starts[first] + us / 1000; val j = run.lastOrNull { starts[it] <= tl } ?: first
                    p.clips[j].volumeAt(p.clips[j].keyTime(tl - starts[j]))
                }))) + fades(c.fadeInMs, p.clips[last].fadeOutMs, lengthMs * 1000),
                if (video && c.hasVideo) picture(c) else emptyList()))
            .build()
    }
    val sequences = ArrayList<EditedMediaItemSequence>()
    // photos have no sound: the main track then makes silence for them, so the sound keeps in step
    // (Media3 only forces a sound track on a sequence that works out its own track types: built from its items)
    val mainLen = if (p.clips.isEmpty()) 0L else starts.last() + p.clips.last().length()
    if (main.isNotEmpty()) sequences += (if (p.clips.any { it.still }) EditedMediaItemSequence.Builder(main).experimentalSetForceAudioTrack(true) else EditedMediaItemSequence.Builder(main)).apply {
        // (each lap after the first, after the sound past the last clip: black there, drawn over it)
        repeat(laps - 1) { if (lapMs > mainLen) addGap((lapMs - mainLen) * 1000); addItems(main) }
        // (and after the last: past the clips it plays on, black, while what's over the video or a sound goes on; ended
        // with the clips, the player stopped there, the playhead with it, the user, 2026-12-20)
        if (lapMs > mainLen) addGap((lapMs - mainLen) * 1000)
    }.build().also {
        bounds?.add(buildList {
            for (lap in 0 until laps) {
                val at = lap * lapMs
                runs.forEach { run -> val c = p.clips[run.first()]; add(at + starts[run.first()] + run.sumOf { p.clips[it].length() }.let { if (c.still) it.coerceAtLeast(100) else it }) }
                if (lapMs > mainLen) add(at + lapMs)
            }
        })
    }
    if (rolled) {
        val pieces = (p.soundPieces(runs.filter { it.first() !in stretchOf }) + stretchOf.map { (f, st) ->
            val len = st.first.sumOf { p.clips[it].length() }
            SoundPiece(f, 0, len, starts[f], 0, 0, st.second)
        }).sortedBy { it.atMs }
        for (roll in 0..1) {
            val mine = pieces.filterIndexed { i, _ -> i % 2 == roll }
            if (mine.isEmpty()) continue
            val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            var at = 0L; val ends = ArrayList<Long>()
            for (lap in 0 until laps) for (sp in mine) {
                val c = p.clips[sp.clip]; val atMs = sp.atMs + lap * lapMs
                if (atMs > at) { b.addGap((atMs - at) * 1000); ends += atMs }
                val lenUs = if (sp.file != null) (sp.toMs - sp.fromMs) * 1000 else ((sp.toMs - sp.fromMs) / c.speed * 1000).toLong()
                // its fades on its own clock (the gain processor counts from the piece's start)
                val gains = fadeGains(sp.fadeInMs, sp.fadeOutMs, lenUs)
                // (its clips' own fades too, silent before the first's start and after the last's end, as the export's afade)
                val own = if (sp.ownInMs <= 0 && sp.ownOutMs <= 0) emptyList() else listOf(androidx.media3.common.audio.GainProcessor(androidx.media3.common.audio.DefaultGainProvider.Builder(1f).apply {
                    val silent = androidx.media3.common.audio.DefaultGainProvider.FadeProvider { _, _ -> 0f }
                    if (sp.ownInMs > 0) { if (sp.ownFromMs > 0) addFadeAt(0, sp.ownFromMs * 1000, silent); addFadeAt(sp.ownFromMs.coerceAtLeast(0) * 1000, sp.ownInMs * 1000, androidx.media3.common.audio.DefaultGainProvider.FADE_IN_EQUAL_POWER) }
                    if (sp.ownOutMs > 0) { addFadeAt((sp.ownToMs - sp.ownOutMs).coerceAtLeast(0) * 1000, sp.ownOutMs * 1000, androidx.media3.common.audio.DefaultGainProvider.FADE_OUT_EQUAL_POWER); addFadeAt(sp.ownToMs * 1000, 3_600_000_000L, silent) }
                }.build()))
                b.addItem(if (sp.file != null) EditedMediaItem.Builder(item(sp.file, sp.fromMs, sp.toMs)).setDurationUs(sp.toMs * 1000).setRemoveVideo(true)
                        .setEffects(Effects(listOf(androidx.media3.common.audio.GainProcessor(gains)), emptyList())).build()
                    else EditedMediaItem.Builder(item(playable(c.uri), sp.fromMs, sp.toMs)).setDurationUs(c.sourceMs * 1000).setRemoveVideo(true)
                        .setSpeed(SpeedParameters(Constant(c.speed), !c.warp))
                        .setEffects(Effects(soundProcessors(c.fx) + pitch(c.pitch.toFloat()) +
                            (if (!c.keys.varies(com.jlees.miedits.projects.Prop.VOLUME)) volume(c.volumeAt(c.inMs))
                            else listOf(androidx.media3.common.audio.GainProcessor(Envelope { us -> c.volumeAt(sp.fromMs + (us / 1000 * c.speed).toLong()) }))) +
                            androidx.media3.common.audio.GainProcessor(gains) + own, emptyList())).build())
                at = atMs + lenUs / 1000; ends += at
            }
            // (an audio project's first: its whole length, a layer going on past the clips included, as the main track's is)
            if (main.isEmpty() && roll == 0 && at < laps * lapMs) { b.addGap((laps * lapMs - at) * 1000); ends += laps * lapMs }
            sequences += b.build(); bounds?.add(ends)
        }
        // (an audio project whose clips have no sound at all, a file repaired to none: no piece, so one silent track as
        // long as the edit, or Play stood still, or stopped at the end of a shorter layer, the audit 2026-12-20)
        if (main.isEmpty() && pieces.isEmpty()) {
            sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addGap(laps * lapMs * 1000).build()
            bounds?.add(listOf(laps * lapMs))
        }
    }
    p.audio.groupBy { it.lane }.toSortedMap().values.forEach { lane ->
        val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
        var at = 0L; val ends = ArrayList<Long>()
        for (lap in 0 until laps) lane.sortedBy { it.startMs }.forEach { s: AudioClip ->
            val start = s.startMs + lap * lapMs
            if (start > at) { b.addGap((start - at) * 1000); ends += start }
            b.addItem(EditedMediaItem.Builder(item(s.uri, s.inMs, s.outMs)).setDurationUs(s.sourceMs * 1000).setRemoveVideo(true)
                .setSpeed(SpeedParameters(Constant(s.speed), !s.warp)).setEffects(Effects(soundProcessors(s.fx) + pitch(s.pitch.toFloat()) + volume(s.volume) + fades(s.fadeInMs, s.fadeOutMs, s.length() * 1000), emptyList())).build())
            at = maxOf(at, start) + s.length(); ends += at
        }
        sequences += b.build(); bounds?.add(ends)
    }
    if (sequences.isEmpty()) return null
    // the whole sound's effects (an audio project's master), on the mix
    return Composition.Builder(sequences).apply {
        // a phone's HDR video (a Pixel records HLG 10-bit) made normal before its effects: Media3's colour table refuses
        // HDR ("HDR is currently not supported"), so every Adjust on one said the clip couldn't play (2026-12-15); the
        // export is SDR too
        // (OpenGL's tone mapping needs GL_EXT_YUV_target, as any effect on HDR video does: a phone without it, the
        // emulator, plays no HDR video in the preview either way. Only asked for with HDR in it [hdr]: asked for always,
        // the black after the last clip failed on that too)
        if (hdr) setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
        if (!p.fx.isNone) setEffects(Effects(soundProcessors(p.fx), emptyList()))
    }.build()
}


/**
 * The player behind one open editor; [ed]'s playhead follows it while playing, and it follows the playhead otherwise.
 * A player that failed (Media3 times out releasing its old one when a slow phone swaps compositions) is replaced by a
 * fresh one, with the picture's surface handed over, at the next sync.
 */
/**
 * What the preview's player is built from: the project as played, the clip Adjust shows live, the videos' copies, the
 * laps of a whole-edit loop, the quick cuts made, and the videos still waiting for their copy (one given up on is built
 * again, its transitions reading their frames from its file). The player is built again exactly when this changes.
 */
internal data class PreviewKey(val p: Project, val live: String?, val copies: Map<String, String>, val laps: Int, val quick: Map<IntRange, String>, val waiting: Set<String>)

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.ExperimentalApi::class])
@UnstableApi
class PreviewPlayer(private val ctx: Context, private val ed: EditorState) {
    var player: CompositionPlayer = create(); private set
    private var built: Project? = null
    /** All that what's built was built from: one value, compared and set in one place (six fields kept by hand were set in two places, differently; the structure audit 2026-12-21). */
    private var builtKey: PreviewKey? = null
    private var builtLaps = 1
    private fun markBuilt(k: PreviewKey) { builtKey = k; built = k.p; builtLaps = k.laps }
    private var lapMs = 1L
    /** The project state the player last failed on (see onPlayerError). */
    private var failedOn: Project? = null
    /** Fresh players started in a row for timeouts (not the project's fault): a few, then it's taken as a real failure. */
    private var timeouts = 0
    private var surface: android.view.Surface? = null
    private var surfaceSize = androidx.media3.common.util.Size(0, 0)
    /** Bumped when the player fails, so the preview syncs again (with a new player). */
    var failures by mutableIntStateOf(0); private set

    /**
     * Looping the whole edit: the player repeats it itself, its start ready before the end (a seek back at the end
     * paused a moment each time round: a loop has to be seen as it'll play). A selection's loop still seeks.
     */
    var loopAll = false
        set(on) { field = on; player.repeatMode = if (on) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF }

    // (a replayable cache: the paused frame can be drawn again through effects that changed, a LiveLook's)
    private fun create() = CompositionPlayer.Builder(ctx).experimentalSetEnableReplayableCache(true).build().apply {
        repeatMode = if (loopAll) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                landed = state == Player.STATE_READY || state == Player.STATE_ENDED
                if (state == Player.STATE_ENDED) ed.playing = false
                if (state == Player.STATE_READY) { failedOn = null; timeouts = 0 } // it plays: a later timeout on this state gets its fresh player too
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (com.jlees.miedits.BuildConfig.DEBUG) android.util.Log.w("mi-edits", "preview failed; starting a new player", error)
                // one fresh player per project state (a slow phone timing out on the old one recovers); a second
                // failure of the same state is the project itself (a missing file, a codec this phone can't play):
                // retrying would loop, rebuilding forever, so it waits for the next change instead
                val f = built; built = null; builtKey = null
                // the player timing out letting go of the last one (Media3's own, on a busy phone, as an edit rebuilds the
                // preview) says nothing about the clips: a fresh player, quietly, never "can't play a clip" (which every
                // second timeout on the same edit used to say, 2026-12-15)
                if (timedOut(error) && timeouts < 3) { timeouts++; failedOn = f; failures++; return }
                // (a bug to report, its error with it; a clip whose file is gone needs Relink, said with it)
                if (f != null && f == failedOn) com.jlees.miedits.logic.Problems.show("The preview can't play a clip here",
                    "Playing the preview (if a clip's file is gone, Relink or remove it)", error)
                else { failedOn = f; failures++ }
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

    /** Rebuilds the composition when the project changed (keeping the playhead where it is); [stills] as composition's. */
    fun sync(p: Project, stills: Map<String, String> = emptyMap(), hdr: Boolean = false, live: Pair<String, LiveLook>? = null,
             copies: Map<String, String> = emptyMap(), quick: Map<IntRange, String> = emptyMap(),
             /** Videos still waiting for their copy: one given up on is built again, its transitions read from its file. */
             waiting: Set<String> = emptySet()) {
        // looping the whole edit: laid end to end, enough laps for a good while, but not thousands of pieces
        val laps = if (loopAll && p.kind == Kind.VIDEO) (600 / p.clips.size.coerceAtLeast(1)).coerceIn(2, 20) else 1
        val key = PreviewKey(p, live?.first, copies, laps, quick, waiting)
        if (key == builtKey) return
        if (player.playerError != null) { player.release(); player = create() }
        // the other clip's frames each transition blends with, loaded in the background (each half a plain cut till then)
        val (fw, fh) = frameSize(p, Quality.SMALL)
        TransitionFrames.newBuild()
        // (none while a clip's preview copy is still being made: read from the 4K original meanwhile, then again from the
        // copy, the first loads fought the copy and the preview for the decoder; a plain cut till then, the speed audit 2026-12-20)
        val frames = { clip: Clip, from: Long, to: Long -> if (!clip.still && clip.uri in com.jlees.miedits.media.Proxies.pending) null else TransitionFrames.of(ctx, clip.copy(uri = copies[clip.uri] ?: clip.uri), from, to, fw, fh, stills[clip.id]) }
        val ends = ArrayList<List<Long>>()
        val c = composition(p, stills, frames, hdr, live, { copies[it] ?: it }, laps, ends, quick, framingLive) ?: run { if (p.clips.none { it.still && it.id !in stills }) { markBuilt(key); player.stop() }; return }
        markBuilt(key); lapMs = p.duration().coerceAtLeast(1); bounds = ends; fitsLive = fitsByBackdrop(p)
        trackEndMs = if (p.kind != Kind.VIDEO || p.clips.none { it.hasVideo }) 0L else p.clipStarts().last() + p.clips.last().length()
        endLead()
        landed = false
        player.setComposition(c, ed.playhead)
        frameAt = System.currentTimeMillis() // (a rebuild's first frame is given its time before a frame not coming counts)
        framingLive.clip = null // (built with the framing as it now is)
        player.prepare()
        player.playWhenReady = ed.playing
    }

    fun seek(ms: Long) { if (built != null) { endLead(); landed = false; frameAt = System.currentTimeMillis(); player.seekTo(ms) } }
    /** Two fingers framing a clip, drawn live ([LiveFraming]); [fitsLive]: what's built can (its fit is [BackdropEffect]). */
    val framingLive = LiveFraming()
    var fitsLive = false; private set
    /** Ready where it was last sent (a seek lands as ready again; a rebuild too). */
    var landed by androidx.compose.runtime.mutableStateOf(false)
        private set

    // ---- the lead-in (safeStart): playing from a moment Media3 can't start at, it starts a little before, muted and
    // hidden, and the playhead waits at [leadTo] until it gets there
    private var bounds: List<List<Long>> = emptyList()
    private var leadTo = -1L
    /** Playing from here: a lead-in from earlier ([leading] while it plays) when [t] is somewhere it can't start. */
    var leading by androidx.compose.runtime.mutableStateOf(false)
        private set
    /** Playback starting, or moved while playing, at [t]: from there, or from its lead-in. */
    /** Whether playing from [t] starts in a lead-in (somewhere Media3 can't start). */
    fun needsLead(t: Long) = built != null && safeStart(bounds, t) < t
    fun playFrom(t: Long, seek: Boolean) {
        if (built == null) return
        // (a move while playing gives its first frame its time too: an old one made the stall check skip a piece, the audit 2026-12-20)
        frameAt = System.currentTimeMillis()
        val from = safeStart(bounds, t)
        if (from < t) { leadTo = t; leading = true; player.volume = 0f; player.seekTo(from) }
        else { endLead(); if (seek) player.seekTo(t) }
    }
    private fun endLead() { if (leadTo >= 0) { leadTo = -1; leading = false; player.volume = 1f } }
    // the stall watchdog ([unstall]): where the player was, and since when
    private var stallAt = -1L
    private var stallSince = 0L
    /**
     * Called each frame while playing: the player saying it plays with its picture still for [STALL_MS] (Media3's
     * short-piece stall, above, wherever a lead-in couldn't avoid it) is moved on to the next piece's start, where it
     * starts. Pausing and playing again, or seeking to the same place, never got it going (the emulator, 2026-12-16).
     */
    fun unstall(now: Long) {
        val at = player.currentPosition
        // the picture stuck while the sound runs the position on: no new frame on the view for a while, within the clips
        // (a very short first clip with an opening and a transition, on a Pixel: the playhead moved over a frozen black
        // picture, the user, 2026-12-20; the position moving, the check below never saw it)
        val inTrack = (if (builtLaps > 1) at % lapMs else at) < trackEndMs
        if (player.playbackState == Player.STATE_READY && inTrack && frameAt > 0 && now - frameAt > PICTURE_STALL_MS) {
            frameAt = now; stallAt = -1L
            player.seekTo(nextPieceStart(bounds, at) ?: at)
            return
        }
        if (at != stallAt || player.playbackState != Player.STATE_READY) { stallAt = at; stallSince = now; return }
        if (now - stallSince < STALL_MS) return
        stallSince = now
        nextPieceStart(bounds, at)?.let { player.seekTo(it) }
    }
    /** When the preview's view last got a new frame ([frameShown]): playing with none for [PICTURE_STALL_MS] is a stall too. */
    @Volatile private var frameAt = 0L
    /** Where the main track's clips end (ms): past them a gap holds its frame, and that's no stall. */
    private var trackEndMs = 0L
    fun frameShown() { frameAt = System.currentTimeMillis() }

    /** The paused frame drawn again through the effects as they are now (a [LiveLook] changed). */
    fun redraw() { if (built != null && !player.playWhenReady) runCatching { player.experimentalRedrawLastFrame() } }


    /** Waits (at most [ms]) for a seek to land: the player buffering, then ready with the frame drawn. */
    suspend fun settle(ms: Long = 400) {
        withTimeoutOrNull(ms) {
            withFrameMillis { } // the seek's state change is posted: give it a frame
            while (player.playbackState == Player.STATE_BUFFERING) withFrameMillis { }
        }
    }
    fun setPlaying(on: Boolean) {
        // paused in a lead-in: back where the playhead waits
        if (!on && leadTo >= 0) { val t = leadTo; endLead(); player.seekTo(t) }
        player.playWhenReady = on
        // (starting: the first frame is given its time before a frame not coming counts)
        if (on) frameAt = System.currentTimeMillis()
    }
    /** Where the edit is (within one lap, while the loop's laps play); in a lead-in, where it's leading to. */
    fun position(): Long {
        if (leadTo >= 0) { if (player.currentPosition < leadTo) return leadTo; endLead() }
        return if (builtLaps > 1) player.currentPosition % lapMs else player.currentPosition
    }
    fun release() { player.release(); TransitionFrames.clear() }
}

/**
 * The preview: the player's picture in the project's frame shape, centred in the space given. While playing, the
 * playhead follows the player each frame; while not, the player follows the playhead (scrubbing, edits).
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PreviewView(ed: EditorState, modifier: Modifier = Modifier, onEditText: (String) -> Unit = {}, onBackground: () -> Unit = {}) {
    val ctx = LocalContext.current
    val preview = remember(ed) { PreviewPlayer(ctx, ed) }
    DisposableEffect(preview) { onDispose { preview.release() } }
    val p = ed.project
    // rebuild a moment after edits stop coming (a slider moving), not on every one; photos are drawn with their edits
    // first (a file each, kept in the cache), and the preview waits for them
    // (overlays are drawn over the player, not by it: changing one never rebuilds the composition)
    // (and what it can't hear or see: names and Even Out Loudness change nothing it plays, so they don't rebuild it)
    // the clip Adjust is open on: its look live on the GPU ([LiveLook]: a change drawn at once, never a rebuild, as
    // LibreCuts' colour; the user, 2026-12-15: the photo editor's instant feedback), so its look isn't what's played
    val liveId = (ed.selection as? Selection.Clip)?.id?.takeIf { id -> ed.tool == Tool.FILTER && p.kind == Kind.VIDEO && p.clips.any { it.id == id && (it.still || it.hasVideo) } }
    val liveLook = remember(liveId) { liveId?.let { LiveLook() } }
    val unshown = remember { HashSet<String>() } // photos already said to be unshowable
    // (its overlays left out, so editing one never rebuilds it; but how far they reach kept, one stand-in for the last of
    // them: past the clips, the preview plays on over black till they end, as the export does)
    // (only when they outlast the clips and sounds: kept always, an overlay's end moved inside the clips rebuilt it, the audit 2026-12-20)
    val played = remember(p, liveId) { p.copy(overlays = listOfNotNull(p.overlays.maxByOrNull { it.endMs }?.takeIf { it.endMs > p.copy(overlays = emptyList()).duration() }?.let { com.jlees.miedits.projects.Overlay("end", com.jlees.miedits.projects.OverlayKind.TEXT, 0, it.endMs) }), name = "", editedAt = 0, normalize = false,
        clips = p.clips.map { c -> c.copy(name = "").let { if (it.id == liveId) it.copy(look = com.jlees.miedits.effects.Look()) else it } }, audio = p.audio.map { it.copy(name = "") }) }
    LaunchedEffect(liveLook) {
        val l = liveLook ?: return@LaunchedEffect
        val looks = snapshotFlow { ed.project.clips.firstOrNull { it.id == liveId }?.look }
        // each change at once with the quick table (the latest one, never a queue of them), the full table once it rests
        launch { looks.conflate().collect { look -> if (look != null) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { l.set(look, quick = true) }; preview.redraw() } } }
        looks.collectLatest { look -> if (look != null) { delay(180); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { l.set(look) }; preview.redraw() } }
    }
    // while a slider or handle is held the player isn't rebuilt (a rebuild takes a while, and each would cancel the
    // last): the frame at the playhead is drawn below with the new look instead, and the player catches up on letting go
    val adjusting = ed.adjusting
    // each video's preview copy, made in the background and played once it's ready (media/Proxies.kt)
    // (a video over the video's too: it scrubs from its copy, as a clip does, the user, 2026-12-20)
    val overlayVideos = p.overlays.filter { it.kind == com.jlees.miedits.projects.OverlayKind.VIDEO }.map { it.uri }.distinct()
    val videos = remember(played.clips, overlayVideos) { (played.clips.filter { it.hasVideo && !it.still }.map { it.uri } + overlayVideos).distinct() }
    // (a video's only: the audio editor opened over it has its own preview, with no videos, and asking for none dropped the
    // video's copies and quick cuts still waiting; the review, 2026-12-20)
    val video = p.kind == Kind.VIDEO
    // (off the main thread: each looks at its files, the folder and their sizes; the speed audit 2026-12-21)
    LaunchedEffect(videos) { if (video) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.jlees.miedits.media.Proxies.ensure(ctx, videos, open = true) } }
    val copies = videos.mapNotNull { u -> com.jlees.miedits.media.Proxies.ready[u]?.let { u to it } }.toMap()
    // each stretch of quick cuts rendered as one piece once its clips' copies are ready (media/QuickCuts.kt)
    val stretches = remember(played) { played.quickStretches().map { it to played.quickKey(it) } }
    LaunchedEffect(stretches, copies) { if (video) { delay(300); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.jlees.miedits.media.QuickCuts.ensure(ctx, played, copies) } } }
    // (videos still waiting for their copy: when one's given up on, the preview is built again, so its transitions get
    // their frames from the file; the review, 2026-12-20)
    // (read through derivedStateOf: each copy's progress, twice a second, otherwise recomposed the whole preview; the
    // audit 2026-12-20)
    val waiting by remember(videos) { derivedStateOf { videos.filter { it in com.jlees.miedits.media.Proxies.pending }.toSet() } }
    val quick = stretches.mapNotNull { (r, key) -> com.jlees.miedits.media.QuickCuts.ready[key]?.let { r to it } }.toMap()
    LaunchedEffect(played, preview.failures, adjusting, copies, quick, waiting, ed.loop && ed.selection !is Selection.Region) {
        if (adjusting) return@LaunchedEffect
        delay(40)
        // (a photo that can't be drawn, its file gone or storage full, plays black and says so: it held the whole preview
        // back, silently, for good, the audit 2026-12-20)
        val stills = played.clips.filter { it.still }.associate { c ->
            c.id to (com.jlees.miedits.photo.PhotoRender.baked(ctx, c)?.path ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { blackStill(ctx) }.also {
                if (unshown.add(c.uri)) com.jlees.miedits.ui.common.Notices.show("A photo can't be shown. Relink or remove it", long = true)
            })
        }
        val hdr = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { played.clips.any { !it.still && it.hasVideo && com.jlees.miedits.media.MediaFiles.isHdr(ctx, copies[it.uri] ?: it.uri) } }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { LookCache.warm(played.clips) }
        preview.sync(played, stills, hdr, liveId?.let { id -> liveLook?.let { id to it } }, copies, quick, waiting)
    }
    var liveClip by remember { mutableStateOf<String?>(null) } // whose picture two fingers are framing ([shot])
    var framingGpu by remember { mutableStateOf(false) } // that framing drawn by the preview itself (LiveFraming), not [shot]
    /** Clip [id] as it now is handed to the preview's fit (LiveFraming). */
    fun liveFramingNow(id: String) { val pr = ed.project; val i = pr.clips.indexOfFirst { it.id == id }; if (i >= 0) preview.framingLive.clip = pr.clips[i].copy(keys = pr.framingKeys(i)) }
    val texture = remember { arrayOfNulls<android.view.TextureView>(1) }
    // scrubbing: its own player shows the clip under the playhead (ScrubPlayer) while [scrubFeeding]; it stays on screen
    // ([scrubShown]) a moment after, till the preview has landed where it stopped
    val scrub = remember(preview) { ScrubPlayer(ctx) }
    DisposableEffect(scrub) { onDispose { scrub.release() } }
    var scrubFeeding by remember { mutableStateOf(false) }
    var scrubShown by remember { mutableStateOf(false) }
    LaunchedEffect(ed.scrubbing, copies) {
        if (!ed.scrubbing || p.kind != Kind.VIDEO) {
            scrubFeeding = false
            if (scrubShown) { delay(500); scrubShown = false }
            return@LaunchedEffect
        }
        snapshotFlow { ed.playhead }.collect { t ->
            val pr = ed.project
            val i = pr.clipIndexAt(t)
            val c = pr.clips.getOrNull(i)?.takeIf { !it.still && it.hasVideo }?.copy(keys = pr.framingKeys(i))
            val file = c?.let { copies[it.uri] }
            if (c != null && file != null) {
                scrub.show(pr, c, file, c.keyTime(t - pr.clipStarts()[i]).coerceIn(c.inMs, c.outMs))
                scrubFeeding = true; scrubShown = true
            } else { scrubFeeding = false; scrubShown = false }
        }
    }
    // the picture as it was when a lead-in began (the TextureView's own copy), shown over it till the lead-in's done
    var leadCover by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(preview) { snapshotFlow { preview.leading }.collect { if (!it) leadCover = null } }
    // (the picture taken before the player moves back: after, it could already be the lead-in's)
    fun playFrom(t: Long, seek: Boolean) {
        // (the picture copied only when it'll be covered by a lead-in: every Play copied the screen, the speed audit 2026-12-20)
        val pic = if (!preview.needsLead(t)) null else texture[0]?.let { tv -> runCatching { tv.bitmap }.getOrNull() }?.asImageBitmap()
        preview.playFrom(t, seek)
        if (preview.leading) leadCover = pic
    }
    // leaving the app (Home, the screen locking, another app on top) pauses: nothing plays where it can't be seen
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { ed.playing = false }
    // where the playhead last was while playing (see the scrub loop below)
    val stoppedAt = remember { longArrayOf(ed.playhead) } // (opening: the player starts there, no seek needed)
    val loopAll = ed.loop && ed.selection !is Selection.Region
    LaunchedEffect(preview, loopAll) { preview.loopAll = loopAll }
    val loopNow by androidx.compose.runtime.rememberUpdatedState(loopAll)
    LaunchedEffect(ed.playing) {
        if (ed.playing && ed.playhead >= p.duration() - 50) { ed.playhead = 0; preview.seek(0) }
        if (ed.playing) playFrom(ed.playhead, seek = false)
        preview.setPlaying(ed.playing)
        var wrote = ed.playhead
        while (ed.playing) {
            stoppedAt[0] = wrote
            withFrameMillis { }
            // moved from outside while playing (To Start, ±5 s, a tap on the timeline): the player goes there, rather
            // than putting the playhead back where it was
            if (ed.playhead != wrote) { playFrom(ed.playhead, seek = true); wrote = ed.playhead; continue }
            preview.unstall(System.currentTimeMillis())
            ed.playhead = preview.position(); wrote = ed.playhead; stoppedAt[0] = wrote
            // the end: it stops there (a track that ran on never takes the playhead past it)
            if (!loopNow && ed.playhead >= ed.project.duration()) { ed.playhead = ed.project.duration(); wrote = ed.playhead; stoppedAt[0] = wrote; ed.playing = false }
            // looping: back to the selection's start (or the edit's) on reaching its end
            if (ed.loop) {
                val r = ed.selection as? Selection.Region
                val (a, b) = if (r != null) minOf(r.from, r.to) to maxOf(r.from, r.to) else 0L to ed.project.duration()
                if (r != null && b - a > 200 && ed.playhead >= b - 30) { playFrom(a, seek = true); ed.playhead = a; wrote = a }
            }
        }
    }
    // a transition's other frames just loaded: a paused picture in one is drawn again with them (it was drawn before they
    // came, the clip alone: paused or scrubbed inside a transition, it never showed the blend)
    LaunchedEffect(preview) {
        // (drawn again in place, not sought: a seek at every load flushed the player, the speed audit 2026-12-20)
        TransitionFrames.loaded.collect { if (!ed.playing) preview.redraw() }
    }
    // scrubbing: the preview follows the playhead live. Each seek is let land (its frame drawn) before the next, to
    // wherever the playhead is by then: seeking on every move instead cancelled each seek with the next, and nothing
    // showed until the finger stopped
    var sentTo by remember { mutableLongStateOf(ed.playhead) } // where the preview was last sent (or stopped)
    // the finger resting a moment while the scrubbing player shows it: the preview goes there meanwhile, so letting go
    // there finds it ready to play (the user, 2026-12-16: Play took a while after a pan)
    var resting by remember { mutableStateOf(false) }
    // (the playhead read in the flow, not as a key: as a key, every frame while playing restarted it, the speed audit 2026-12-20)
    LaunchedEffect(scrubFeeding) {
        if (!scrubFeeding) { resting = false; return@LaunchedEffect }
        snapshotFlow { ed.playhead }.collectLatest { resting = false; delay(150); resting = true }
    }
    LaunchedEffect(preview) {
        var last = -1L
        while (true) {
            // (not while the scrubbing player shows it moving: when it rests, or once it's done, the preview goes there)
            val to = snapshotFlow { Triple(ed.playhead, ed.playing, !scrubFeeding || resting) }.first { (t, playing, free) -> !playing && free && t != last }.first
            last = to; sentTo = to
            // where playback just stopped: the player is already there, and a seek would only flush it (the next Play
            // waited for it to buffer again). Any other move, however small (a frame's nudge), seeks
            if (to == stoppedAt[0]) { stoppedAt[0] = -1; continue }
            preview.seek(to)
            preview.settle()
        }
    }
    // Play waits till the preview has landed where the playhead is (the user, 2026-12-16: a quick pan and Play played
    // from before it had caught up); never for good: a preview still not there after 3 s lets Play try anyway
    val landedHere = ed.playing || (preview.landed && sentTo == ed.playhead)
    LaunchedEffect(landedHere) {
        ed.previewReady = landedHere
        if (!landedHere) { delay(3000); ed.previewReady = true }
    }
    DisposableEffect(ed) { onDispose { ed.previewReady = true } }
    val (w, h) = frameSize(p, Quality.SMALL)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // the picture, and its overlays over it (text, stickers, pictures-in-picture), the same size
        val haptics = com.jlees.miedits.ui.common.LocalHaptics.current
        val framingNow = remember { mutableStateOf(false) } // two fingers on the picture: its middle lines show when it's centred
        // framing live: the picture on screen as the fingers came down (the TextureView's own copy: instant, where a frame
        // decoded from a phone's 4K video came after the gesture had ended), moved as they move, until the player has
        // caught up after they lift
        var shot by remember { mutableStateOf<Pair<androidx.compose.ui.graphics.ImageBitmap, com.jlees.miedits.projects.Placement>?>(null) }
        var shotWhole by remember { mutableStateOf(false) } // [shot] is the clip's whole picture (fitted), not the screen's
        // a framed clip at the playhead: its whole picture, nothing cut off, ready before two fingers land (the screen's
        // picture holds only what the framing kept: zoomed back out, the rest was missing till the player caught up)
        var whole by remember { mutableStateOf<Triple<String, Long, androidx.compose.ui.graphics.ImageBitmap>?>(null) }
        val framed = if (p.kind == Kind.VIDEO && !ed.playing) p.clips.getOrNull(p.clipIndexAt(ed.playhead))?.takeIf { it.hasVideo && it.framed } else null
        LaunchedEffect(framed?.id, framed?.look, framed?.crop?.flipH, if (framed != null) ed.playhead else -1L) {
            val c = framed ?: return@LaunchedEffect
            delay(150)
            if (ed.project.clips.none { it.id == c.id }) return@LaunchedEffect
            val at = ed.project.clipKeyTime(c.id, ed.playhead)
            val frame = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                // (from its preview copy when it's made: a whole picture every 10 frames, so the very frame comes at once,
                // where a phone's 4K file took longer than a quick pinch, and the cut-off view stayed, the user, 2026-12-16)
                if (c.still) com.jlees.miedits.photo.PhotoRender.decode(ctx, c.picture, 720)
                else com.jlees.miedits.media.Proxies.ready[c.uri]?.let { com.jlees.miedits.media.MediaFiles.frame(ctx, it, at, 720, exact = true) }
                    ?: com.jlees.miedits.media.MediaFiles.frame(ctx, c.uri, at, 720, exact = true)
            }?.copy(android.graphics.Bitmap.Config.ARGB_8888, false) ?: return@LaunchedEffect
            val look = c.look
            val drawn = if (c.still) c.copy(look = look, place = com.jlees.miedits.projects.Placement()) else c.copy(look = look, crop = com.jlees.miedits.effects.Crop(flipH = c.crop.flipH), masks = emptyList(), place = com.jlees.miedits.projects.Placement())
            whole = Triple(c.id, ed.playhead, com.jlees.miedits.photo.PhotoRender.render(frame, drawn, draft = true).asImageBitmap())
        }
        LaunchedEffect(framingNow.value) { if (!framingNow.value && shot != null) { delay(900); if (!framingNow.value) shot = null } }
        // framing drawn live: each change to the clip handed to the preview's fit and the paused frame drawn again
        LaunchedEffect(framingNow.value, framingGpu) {
            if (!framingNow.value || !framingGpu) return@LaunchedEffect
            snapshotFlow { ed.project }.conflate().collect { liveClip?.let(::liveFramingNow); preview.redraw() }
        }
        // the Framing sliders moving (Adjust): drawn live the same way, when what's built can; else on letting go
        LaunchedEffect(ed.adjusting, ed.clipFraming) {
            if (!ed.adjusting || !ed.clipFraming || !preview.fitsLive) return@LaunchedEffect
            snapshotFlow { ed.project }.conflate().collect { (ed.selection as? Selection.Clip)?.id?.let(::liveFramingNow); preview.redraw() }
        }
        // the whole picture come while two fingers are already down: shown from then on, so zooming out shows what the
        // framing cut off without lifting first
        LaunchedEffect(whole) {
            val w0 = whole ?: return@LaunchedEffect
            if (framingNow.value && shot != null && !shotWhole && w0.first == liveClip && w0.second == ed.playhead) {
                shot = w0.third to com.jlees.miedits.projects.Placement(); shotWhole = true
            }
        }
        if (p.kind == Kind.VIDEO) Box(Modifier.aspectRatio(w.toFloat() / h).pointerInput(ed) {
            framing(ed, { haptics?.tick() }, framingNow) { id, base ->
                liveClip = id
                // drawn by the preview itself as the fingers move, when what's built can (framingLive): exactly as it'll be
                framingGpu = preview.fitsLive
                if (framingGpu) { liveFramingNow(id); shot = null; shotWhole = false; return@framing }
                val w0 = whole
                // (its whole picture only when it's of this very frame: one from before the playhead moved showed the
                // wrong frame till the fingers lifted, the user, 2026-12-15)
                shotWhole = !base.isNone && w0 != null && w0.first == id && w0.second == ed.playhead
                shot = if (shotWhole) w0!!.third to com.jlees.miedits.projects.Placement()
                    else texture[0]?.let { tv -> runCatching { tv.bitmap }.getOrNull() }?.asImageBitmap()?.let { it to base }
            }
        }) {
            // the picture in a TextureView: drawn with the rest of the screen, so it's always exactly in its place. Its
            // buffer stays the frame's size and is scaled to the view, so resizing the preview (the divider dragged while
            // playing, a panel opening) never hands the player a new surface, which stalled playback on every frame.
            // (A SurfaceView with a fixed buffer, 2026-12-14, is a layer of its own under the window: squeezed small by a
            // tall panel on a Pixel, it showed the video behind the whole editor.)
            AndroidView(
                factory = { c ->
                    val held = HeldSurface(w, h)
                    HeldTextureView(c) { tv -> tv.surfaceTexture?.setDefaultBufferSize(held.w, held.h); preview.redraw() }.also { texture[0] = it }.apply {
                        tag = held
                        surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, width: Int, height: Int) {
                                st.setDefaultBufferSize(held.w, held.h)
                                val surface = android.view.Surface(st).also { held.surface = it }
                                preview.attach(surface, androidx.media3.common.util.Size(held.w, held.h))
                            }
                            // (the view resized: TextureView sets its buffer to the view's size; back to the frame's, nothing handed over)
                            override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, width: Int, height: Int) = st.setDefaultBufferSize(held.w, held.h)
                            override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                                preview.detach(); held.surface?.release(); held.surface = null; return true
                            }
                            // (each frame: whatever reset it since, HeldTextureView, the next is the frame's size again)
                            // (and when: a stall is the player playing with none coming, PreviewPlayer.unstall)
                            override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) { st.setDefaultBufferSize(held.w, held.h); preview.frameShown() }
                        }
                    }
                },
                // a new shape (Fit) or quality: the buffer resized and the player told, once
                update = { tv ->
                    val held = tv.tag as HeldSurface
                    if (held.w != w || held.h != h) {
                        held.w = w; held.h = h
                        tv.surfaceTexture?.setDefaultBufferSize(w, h)
                        held.surface?.let { preview.attach(it, androidx.media3.common.util.Size(w, h)) }
                    }
                },
                modifier = Modifier.fillMaxSize().background(Color.Black),
            )
            // the scrubbing player's picture, over the preview's while it's shown
            AndroidView(
                factory = { c -> android.view.TextureView(c).also { scrub.exo.setVideoTextureView(it) } },
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (scrubShown) 1f else 0f },
            )
            // no picture under the playhead (sound going on past the last clip, or a clip of sound alone): black, as the
            // export has it (the player held the last frame there, which looked like a clip, the user, 2026-12-15)
            val blank by remember(ed) { derivedStateOf {
                val pr = ed.project; val t = ed.playhead
                val st = pr.clipStarts(); val end = if (pr.clips.isEmpty()) 0L else st.last() + pr.clips.last().length()
                val i = pr.clips.indices.lastOrNull { t >= st[it] && t < st[it] + pr.clips[it].length() }
                // (at the very end of a video that ends with its last clip, that clip's last frame stays)
                pr.kind == Kind.VIDEO && pr.clips.isNotEmpty() && (if (i == null) t >= end && pr.duration() > end else !pr.clips[i].hasVideo)
            } }
            if (blank) Box(Modifier.fillMaxSize().background(Color.Black))
            // a lead-in playing (safeStart): the picture held as it was at the playhead until playback gets there
            leadCover?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize()) }
            // two fingers framing it: the picture as it was, moved from where it was ([base]) to where it is now, about the
            // frame's middle as BackdropEffect draws it (zoomed and turned by the difference, moved by what's left over)
            shot?.let { (img, base) ->
                val bd = p.backdrop
                Box(Modifier.fillMaxSize().clipToBounds().background(if (bd.kind == com.jlees.miedits.projects.BackdropKind.COLOR) Color(bd.color.toInt()) else Color.Black)) {
                    androidx.compose.foundation.Image(img, null, Modifier.fillMaxSize().graphicsLayer {
                        val now = liveClip?.let { ed.project.clipPlaceAt(it, ed.playhead) } ?: base
                        val ds = now.scale / base.scale; val dr = now.rotation - base.rotation
                        val a = Math.toRadians(dr.toDouble()); val cos = kotlin.math.cos(a).toFloat(); val sin = kotlin.math.sin(a).toFloat()
                        val bx = base.x * size.width; val by = base.y * size.height
                        scaleX = ds; scaleY = ds; rotationZ = dr
                        translationX = now.x * size.width - ds * (cos * bx - sin * by)
                        translationY = now.y * size.height - ds * (sin * bx + cos * by)
                    }, contentScale = if (shotWhole) androidx.compose.ui.layout.ContentScale.Fit else androidx.compose.ui.layout.ContentScale.FillBounds)
                }
            }
            // the middle lines while two fingers hold it centred (across, down): where it'll settle
            if (framingNow.value) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val pl = liveClip?.let { ed.project.clipPlaceAt(it, ed.playhead) } ?: return@Canvas
                val line = Color.White.copy(alpha = 0.7f); val sw = 1.dp.toPx()
                if (pl.x == 0f) drawLine(line, androidx.compose.ui.geometry.Offset(size.width / 2, 0f), androidx.compose.ui.geometry.Offset(size.width / 2, size.height), sw)
                if (pl.y == 0f) drawLine(line, androidx.compose.ui.geometry.Offset(0f, size.height / 2), androidx.compose.ui.geometry.Offset(size.width, size.height / 2), sw)
            }
            com.jlees.miedits.overlay.OverlayLayer(ed, onEditText)
            // a framed clip: putting it back, and what shows round it, right where it's seen (the Background lives in the
            // project's menu, which nobody found from here)
            // (and Background over any clip that doesn't fill the frame, a photo of another shape: the user, 2026-12-17)
            val atPlayhead = if (p.kind == Kind.VIDEO && !ed.playing) p.clips.getOrNull(p.clipIndexAt(ed.playhead))?.takeIf { it.hasVideo } else null
            val unfilled = atPlayhead != null && atPlayhead.width > 0 && atPlayhead.height > 0 &&
                kotlin.math.abs(atPlayhead.width.toFloat() / atPlayhead.height - w.toFloat() / h) > 0.01f
            if ((framed != null || unfilled) && shot == null && !framingNow.value && ed.tool == null) Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // (icons alone, the user, 2026-12-15: a paint bucket for what fills round it, a picture turning back for
                // putting it back as it was; their names for screen readers)
                for ((icon, label, act) in listOfNotNull(Triple("format_color_fill", "Background", onBackground),
                    framed?.let { f -> Triple("reset_image", "Reset framing") { ed.edit { changeClip(f.id) { copy(place = com.jlees.miedits.projects.Placement(), keys = keys.withoutFraming()) } } } })) {
                    Box(Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.Black.copy(alpha = 0.55f))
                        .touchable { act() }.semantics { contentDescription = label; role = androidx.compose.ui.semantics.Role.Button },
                        contentAlignment = Alignment.Center) {
                        com.jlees.miedits.ui.common.Sym(icon, 22f, Color.White)
                    }
                }
            }
        }
    }
}

/** A player error that's Media3 timing out (letting go of a player, a surface), not a file it can't play. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun timedOut(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(8).any {
    it is androidx.media3.exoplayer.ExoTimeoutException || it.message?.contains("timed out", ignoreCase = true) == true || it.message?.contains("timeout", ignoreCase = true) == true
}

/** The preview's surface and the frame size its buffer is kept at. */
private class HeldSurface(var w: Int, var h: Int) { var surface: android.view.Surface? = null }

/**
 * The preview's TextureView, its buffer kept at the frame's size ([HeldSurface]). Android sets a TextureView's buffer to
 * the view's size whenever it makes its layer again, as it does each time the window is shown after the app was away
 * (ViewRootImpl lets go of its graphics when hidden), and tells no listener: the player drew the frame's size into a
 * smaller buffer, the picture cut down and zoomed till the project was opened again (a Pixel, 2026-12-16). Shown again,
 * once the layer's made (a frame on), [onShown] sets it back and draws the paused frame again.
 */
private class HeldTextureView(ctx: Context, val onShown: (android.view.TextureView) -> Unit) : android.view.TextureView(ctx) {
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) postOnAnimation { post { onShown(this) } }
    }
}

/**
 * Two fingers on the picture: the clip (the one selected, else the one at the playhead) zoomed, moved and turned in the
 * frame, live, one undo. Not while a text, sticker or picture over the video is selected: two fingers are its.
 * (Its own running value, snapped only as it's kept: Placement.snapped.)
 */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.framing(ed: EditorState, tick: () -> Unit, active: MutableState<Boolean>,
    onStart: (String, com.jlees.miedits.projects.Placement) -> Unit) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    var id: String? = null
    var raw = com.jlees.miedits.projects.Placement()
    var settled = raw.settled
    while (true) {
        val e = awaitPointerEvent()
        val pressed = e.changes.filter { it.pressed }
        if (pressed.isEmpty()) break
        if (pressed.size < 2 || e.changes.any { it.isConsumed }) continue
        if (id == null) {
            if (ed.selection is Selection.Overlay) break
            val p = ed.project
            // the clip whose frame is on screen (the one under the playhead): one picked elsewhere would be framed over
            // another clip's picture
            val c = p.clips.getOrNull(p.clipIndexAt(ed.playhead))
            if (c == null || !c.hasVideo) break
            // (keyframed: from where it is at the playhead, into the keyframe there)
            id = c.id; raw = p.clipPlaceAt(c.id, ed.playhead) ?: c.place; ed.playing = false; settled = raw.settled
            onStart(c.id, raw); active.value = true
            ed.selection = Selection.Clip(c.id)
        }
        val pan = e.calculatePan()
        raw = raw.moved(e.calculateZoom(), pan.x / size.width, pan.y / size.height, e.calculateRotation())
        val kept = raw.snapped()
        // a tick each time it lands on straight, its own size or the middle
        kept.settled.let { now -> if (now.indices.any { now[it] && !settled[it] }) tick(); settled = now }
        ed.live { placeClipAt(id!!, ed.playhead) { kept } }
        e.changes.forEach { it.consume() }
    }
    active.value = false
    if (id != null) ed.endGesture()
}

/** A black picture for a photo that can't be drawn ([PhotoRender.baked] gave none): the preview plays on round it. */
private fun blackStill(ctx: android.content.Context): String {
    val f = java.io.File(java.io.File(ctx.cacheDir, "stills").apply { mkdirs() }, "unshown.jpg")
    if (!f.exists()) runCatching {
        val b = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }
        f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
    }
    return f.path
}
