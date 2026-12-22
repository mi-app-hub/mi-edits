package com.jlees.miedits

import com.jlees.miedits.editor.composition
import com.jlees.miedits.effects.Look
import com.jlees.miedits.effects.SoundFx
import com.jlees.miedits.projects.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The preview's Media3 composition builds for every kind of edit (Media3 checks its arguments as it's built). */
@RunWith(RobolectricTestRunner::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PreviewTest {
    private val clip = Clip("c", "file:///c.mp4", "c", 4000, width = 1920, height = 1080, look = Look(exposure = 0.5f, vignette = 0.3f), fx = SoundFx(preset = "robot", pitch = 2f))
    private val photo = Clip("p", "file:///p.jpg", "p", STILL_MAX_MS, outMs = 2000, still = true, hasAudio = false)
    private val video = Project("v", "V", Kind.VIDEO, clips = listOf(clip), createdAt = 0)

    @Test fun aVideoWithPhotosEffectsAndBackgrounds() {
        // a photo in the main track (a freeze frame): its sound track is made up of silence
        val withPhoto = video.copy(clips = listOf(clip, photo), backdrop = Backdrop(BackdropKind.BLUR))
        assertEquals(1, composition(withPhoto, mapOf("p" to "/cache/p.jpg"))!!.sequences.size)
        assertNotNull(composition(video.copy(backdrop = Backdrop(BackdropKind.COLOR, 0xFF00FF00), fx = SoundFx(wobble = 0.5f, gain = 0.4f))))
        // lanes too
        assertEquals(2, composition(video.addAudio(AudioClip("a", "file:///a.m4a", "a", AudioKind.MUSIC, 0, 0, 3000, fx = SoundFx(muffle = 0.5f))))!!.sequences.size)
    }

    // a phone's HDR video (HLG) is made normal before its look: Media3's colour table refuses HDR, which showed "can't
    // play" for every Adjust on a Pixel's clip
    @Test fun hdrIsToneMappedBeforeTheLook() {
        assertEquals(androidx.media3.transformer.Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL, composition(video, hdr = true)!!.hdrMode)
        assertEquals(androidx.media3.transformer.Composition.HDR_MODE_KEEP_HDR, composition(video)!!.hdrMode)
    }

    // a piece cut from its file's very start is still clipped there (a microsecond in): Media3 left one from exactly 0
    // unclipped, and a short one first in the edit never started (a 0.36 s first clip, 2026-12-16)
    @Test fun noPieceStartsAtExactlyZero() {
        val starts = composition(video.copy(clips = listOf(clip.copy(outMs = 362), clip.copy(id = "d", inMs = 362, speed = 2f))))!!
            .sequences[0].editedMediaItems.map { it.mediaItem.clippingConfiguration.startPositionUs }
        assertEquals(listOf(1L, 362_000L), starts)
    }

    // Media3 never starts a piece with under about half a second left (a jump cut's 0.26 s clip, 2026-12-16): playback
    // from there starts a little before, from the latest moment every track has enough left
    @Test fun playbackStartsWhereEveryTrackHasEnoughLeft() {
        val one = listOf(listOf(2000L, 2259L, 2518L, 4000L)) // a long piece, two short ones, a long one to the end
        assertEquals(1000L, com.jlees.miedits.editor.safeStart(one, 1000))        // 1 s left: as asked
        assertEquals(2000L - 700, com.jlees.miedits.editor.safeStart(one, 2100))  // in a short one: from 0.7 s before its start
        assertEquals(2000L - 700, com.jlees.miedits.editor.safeStart(one, 2400))
        assertEquals(3500L, com.jlees.miedits.editor.safeStart(one, 3500))        // the last piece: nothing after it to wait for
        // every track counts: a sound's gap ending at 1500 rules out 900..1490
        assertEquals(800L, com.jlees.miedits.editor.safeStart(one + listOf(listOf(1500L, 4000L)), 1200))
        // nowhere safe within reach (jump cuts not yet rendered as one): from the start of the piece it's in
        assertEquals(0L, com.jlees.miedits.editor.safeStart(listOf(listOf(259L, 518L, 777L, 5000L)), 100))
        val cuts = listOf((1..30).map { it * 280L })
        assertEquals(1400L, com.jlees.miedits.editor.safeStart(cuts, 1497))
        assertEquals(1400L, com.jlees.miedits.editor.safeStart(cuts, 1400))
        // stalled anyway: on to the next piece's start, on whichever track comes first; none after the last
        assertEquals(1680L, com.jlees.miedits.editor.nextPieceStart(cuts, 1497))
        assertEquals(1500L, com.jlees.miedits.editor.nextPieceStart(cuts + listOf(listOf(1500L, 9000L)), 1497))
        assertEquals(null, com.jlees.miedits.editor.nextPieceStart(cuts, 8300))
        // the composition gives each track's ends
        val ends = ArrayList<List<Long>>()
        composition(video.copy(clips = listOf(clip.copy(outMs = 1000), clip.copy(id = "d", inMs = 2000, outMs = 2259, speed = 1f))), bounds = ends)
        assertEquals(listOf(1000L, 1259L), ends[0])
    }

    @Test fun theBackgroundRoundAFramedClipIsBlackUnlessAColourIsPicked() {
        val b = com.jlees.miedits.projects.Backdrop()
        assertEquals(listOf(0f, 0f, 0f), com.jlees.miedits.editor.fillOf(b).toList())
        assertEquals(listOf(0f, 0f, 0f), com.jlees.miedits.editor.fillOf(b.copy(kind = com.jlees.miedits.projects.BackdropKind.BLUR)).toList())
        assertEquals(listOf(1f, 0f, 0f), com.jlees.miedits.editor.fillOf(b.copy(kind = com.jlees.miedits.projects.BackdropKind.COLOR, color = 0xFFFF0000)).toList())
    }
}
