package com.jlees.miedits

import com.jlees.miedits.editor.composition
import com.jlees.miedits.editor.previewRuns
import com.jlees.miedits.editor.soundPieces
import com.jlees.miedits.export.ExportOptions
import com.jlees.miedits.export.exportPlan
import com.jlees.miedits.projects.*
import org.junit.Assert.*
import org.junit.Test
import com.jlees.miedits.editor.Selection
import androidx.compose.ui.unit.dp

/** The audio editor made as the video editor (the user, 2026-12-20): crossfades, pitch, volume keyframes. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AudioEditorTest {
    private fun clip(id: String, t: Transition = Transition(), fadeIn: Long = 0) =
        Clip(id, "file:///$id.m4a", id, sourceMs = 10_000, inMs = 2000, outMs = 6000, hasVideo = false, transition = t, fadeInMs = fadeIn)
    private fun audio(vararg c: Clip) = Project("a", "A", Kind.AUDIO, clips = c.toList(), createdAt = 0)
    private fun graph(p: Project) = exportPlan(p, ExportOptions(), { it }, "o.m4a").args.let { it[it.indexOf("-filter_complex") + 1] }

    @Test fun clipsCrossfadeInTheExportAndThePreview() {
        val p = audio(clip("a", Transition(TransitionKind.FADE, 800)), clip("b"))
        assertTrue(graph(p), graph(p).contains("acrossfade"))
        // the preview: the sound from the two tracks that take turns, no main track of silent items (an item with neither
        // a picture nor a sound is refused)
        val comp = composition(p)!!
        assertEquals(2, comp.sequences.size)
        val pieces = p.soundPieces(p.previewRuns())
        assertEquals(800L, pieces[0].fadeOutMs); assertEquals(800L, pieces[1].fadeInMs)
        // a plain cut: the main track as before
        assertEquals(1, composition(audio(clip("a"), clip("b")))!!.sequences.size)
    }

    @Test fun aClipsOwnFadesAreHeardBesideACrossfade() {
        // b fades in over 1 s from its own start, 400 ms into its piece (the crossfade's run-in before it)
        val p = audio(clip("a", Transition(TransitionKind.FADE, 800)), clip("b", fadeIn = 1000))
        val b = p.soundPieces(p.previewRuns())[1]
        assertEquals(1000L, b.ownInMs); assertEquals(400L, b.ownFromMs); assertEquals(400L + 4000L, b.ownToMs)
        // in a video too (the same path, where every clip's own fades went unheard with any transition)
        val v = p.copy(kind = Kind.VIDEO, clips = p.clips.map { it.copy(hasVideo = true) })
        assertEquals(1000L, v.soundPieces(v.previewRuns())[1].ownInMs)
    }

    @Test fun pitchAndVolumeKeyframesForEveryKindOfSound() {
        val s = AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 4000)
        val p = audio(clip("a")).copy(audio = listOf(s))
        assertEquals(-12, p.setAudioPitch("s", -20).audio[0].pitch)
        // an audio project's clip keyframes its volume as a video's does
        val k = p.toggleKeyAt("a", 0).setClipVolumeAt("a", 2000, 0.2f)
        assertEquals(0.2f, k.clipVolumeAt("a", 2000)!!, 0.001f)
        assertTrue(graph(k).contains("volume=eval=frame"))
    }

    @Test fun theAudioTimelineLeavesRoomForKeyframesAndLayers() {
        // the main track's height takes neither keyframes nor layers into account (a first one moves nothing; sized by
        // its layers, a sound dragged onto a new lane moved it under the finger, the audit 2026-12-20), and with keyframes
        // and two layers the whole timeline still fits its room (it was as tall as it could be, the user, 2026-12-20)
        for (room in 220..800 step 20) for (lanes in 0..2) {
            val main = com.jlees.miedits.editor.audioMainHeight(room.dp)
            assertTrue("$room $lanes", com.jlees.miedits.editor.TimelineRows(main.value, true, 0, false, lanes).height.dp <= room.dp)
            assertTrue(main <= 200.dp)
        }
    }

    @Test fun soundsLayerOverAnAudioProject() {
        // a layer is a sound on a lane, mixed in the preview (a sequence of its own) and the export, as a video's music
        val s = AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 4000)
        val t = AudioClip("t", "file:///t.mp3", "t", AudioKind.MUSIC, 0, 1000, 4000)
        val p = audio(clip("a")).addAudio(s).addAudio(t)
        assertEquals(2, p.audio.map { it.lane }.distinct().size) // the second overlaps: a lane of its own
        assertEquals(3, composition(p)!!.sequences.size)
        assertTrue(graph(p), graph(p).contains("amix=inputs=3"))
        // crossfaded clips with a layer going on past them: the first of the sound's two tracks runs to the end of the
        // edit, so the preview plays the layer out
        val long = audio(clip("a", Transition(TransitionKind.FADE, 800)), clip("b")).addAudio(AudioClip("u", "file:///u.mp3", "u", AudioKind.MUSIC, 0, 0, 20_000))
        val bounds = ArrayList<List<Long>>()
        composition(long, bounds = bounds)!!
        assertEquals(long.duration(), bounds[0].last())
    }

    @Test fun anAudioProjectsPillSaysWhatItsToolsAre() {
        val ed = com.jlees.miedits.editor.EditorState(audio(clip("a"), clip("b")).addAudio(AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 4000))) {}
        fun tools() = com.jlees.miedits.editor.pillTools(ed, {}, {}, {}, {}, {}, {}, {}).map { it.caption }
        // a layer's tools are its clips' (no Edit: it's in the audio editor already)
        ed.selection = Selection.Sound("s"); assertEquals(listOf("Split", "Speed", "Sound", "More"), tools())
        ed.selection = Selection.Clip("a"); assertEquals(listOf("Split", "Speed", "Sound", "More"), tools())
        // a join is a crossfade
        ed.selection = Selection.Join("a"); assertEquals("Crossfade", tools().first())
    }

    @Test fun theLevelMeterReadsLoudnessNotTheLoudestSample() {
        // speech recorded hot (a phone's: its 10 ms peaks anywhere up to -1 dB) reads in the yellow, not the red: the
        // loudest sample alone read it at the top
        val speech = FloatArray(1000) { (it * 37 % 100) / 100f * 0.85f + 0.05f }
        val c = Clip("a", "file:///a.m4a", "a", sourceMs = 10_000, hasVideo = false)
        val p = audio(c)
        val waves = mapOf("file:///a.m4a" to speech)
        val db = com.jlees.miedits.editor.db(com.jlees.miedits.editor.levelAt(p, 2000, waves))
        assertTrue("$db", db < com.jlees.miedits.editor.METER_RED_DB && db > com.jlees.miedits.editor.METER_YELLOW_DB)
        // a steady tone at full scale is in the red; silence reads nothing
        assertTrue(com.jlees.miedits.editor.db(com.jlees.miedits.editor.levelAt(p, 2000, mapOf(c.uri to FloatArray(1000) { 1f }))) > com.jlees.miedits.editor.METER_RED_DB)
        assertEquals(0f, com.jlees.miedits.editor.meterFraction(com.jlees.miedits.editor.levelAt(p, 2000, mapOf(c.uri to FloatArray(1000)))), 0f)
        // a phone recording's quiet (its hiss, -40 dB) sits at the bottom of the bar, not half way up the green; the
        // zones' edges where they're drawn
        assertTrue(com.jlees.miedits.editor.alongScale(-40f) < 0.1f)
        // paused, it reads nothing (it read the sound under the playhead and sat up the green)
        assertEquals(0f, com.jlees.miedits.editor.meterReading(false, p, 2000, waves), 0f)
        assertTrue(com.jlees.miedits.editor.meterReading(true, p, 2000, waves) > 0.5f)
        assertEquals(0.55f, com.jlees.miedits.editor.alongScale(com.jlees.miedits.editor.METER_YELLOW_DB), 0.001f)
        assertEquals(1f, com.jlees.miedits.editor.alongScale(0f), 0.001f)
        // what's heard: the clip at half volume reads 6 dB lower, its fade in silent at its start, a layer adds to it
        val tone = mapOf(c.uri to FloatArray(1000) { 0.5f }, "file:///s.mp3" to FloatArray(1000) { 0.5f })
        val full = com.jlees.miedits.editor.levelAt(p, 2000, tone)
        assertEquals(full / 2, com.jlees.miedits.editor.levelAt(audio(c.copy(volume = 0.5f)), 2000, tone), 0.001f)
        assertEquals(0f, com.jlees.miedits.editor.levelAt(audio(c.copy(fadeInMs = 1000)), 0, tone), 0.001f)
        // a spike reads as it's heard: 20 ms into a sound after silence, within 1.5 dB of its level (the last 300 ms
        // averaged read it 7 dB low, the user, 2026-12-20: the meter lagged every rise)
        val spike = mapOf(c.uri to FloatArray(1000) { if (it >= 200) 0.5f else 0f })
        val steady = com.jlees.miedits.editor.db(com.jlees.miedits.editor.levelAt(p, 4000, spike))
        assertEquals(steady, com.jlees.miedits.editor.db(com.jlees.miedits.editor.levelAt(p, 2020, spike)), 1.5f)
        val layered = p.addAudio(AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 5000))
        assertTrue(com.jlees.miedits.editor.levelAt(layered, 2000, tone) > full * 1.3f)
    }

    @Test fun theAudioPillIsTheVideosWithNothingSelected() {
        // Add, Record, Settings (a video's Text between); Fit beside the time in both; no whole-sound Effects: each clip's
        // and layer's Sound has them (the user, 2026-12-20)
        val a = com.jlees.miedits.editor.EditorState(audio(clip("a"))) {}
        fun tools() = com.jlees.miedits.editor.pillTools(a, {}, {}, {}, {}, {}, {}, {}).map { it.caption }
        assertEquals(listOf("Add", "Record", "Settings"), tools())
        // a project with whole-sound effects from before keeps the tool, to change or take them off
        a.edit { copy(fx = com.jlees.miedits.effects.SoundFx(denoise = 0.5f)) }
        assertEquals(listOf("Add", "Record", "Effects", "Settings"), tools())
    }

    @Test fun theAudioEditorSharesTheVideoEditorsWays() {
        // a region's Pill: Split first, as everything's, and no Play (both editors play from their transport row)
        val ed = com.jlees.miedits.editor.EditorState(audio(clip("a"))) {}
        ed.selection = Selection.Region(100, 900)
        assertEquals(listOf("Split", "Delete", "Keep", "Clear"), com.jlees.miedits.editor.pillTools(ed, {}, {}, {}, {}, {}, {}, {}).map { it.caption })
        // a layer can dip under the main track's sound, as a video's sound under its clips' (Dip Under Speech)
        val p = audio(clip("a")).addAudio(AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 4000, duck = true))
        assertTrue(graph(p), graph(p).contains("sidechaincompress"))
    }

    // ---- the audit of the audio editor's changes, 2026-12-20

    @Test fun aClipWithNoSoundNeverCrashesTheAudioEditor() {
        // an audio project's clip with no sound (a file repaired to one): its preview item took out both picture and sound,
        // which Media3 refuses, and the editor crashed at every opening; the sound tracks leave it out
        val p = audio(clip("a"), clip("b").copy(hasAudio = false))
        assertNotNull(composition(p))
        // and Relink never makes one: an audio clip isn't relinked to a file without sound
        val silent = com.jlees.miedits.media.MediaInfo("v", 8000, hasVideo = true, hasAudio = false, width = 1, height = 1, fps = 30f)
        assertEquals(p.clips[0], p.relinked(p.clips[0].uri, "file:///v.mp4", silent).clips[0])
    }

    @Test fun aVideosSoundInTheAudioEditorOffersNoCrossfadesOrKeyframes() {
        // its pieces go back as sounds on a lane, which hold neither: Done dropped them without a word
        val ed = com.jlees.miedits.editor.EditorState(audio(clip("a"), clip("b")), forSound = true) {}
        ed.selection = Selection.Clip("a"); ed.playhead = 100
        assertNull(com.jlees.miedits.editor.keyTarget(ed))
        assertTrue(com.jlees.miedits.editor.transitionActions(ed).isEmpty())
        // an audio project's own: both
        val own = com.jlees.miedits.editor.EditorState(audio(clip("a"), clip("b"))) {}
        own.selection = Selection.Clip("a"); own.playhead = 100
        assertEquals("a", com.jlees.miedits.editor.keyTarget(own))
        assertTrue(com.jlees.miedits.editor.transitionActions(own).isNotEmpty())
    }

    @Test fun theOverviewNeverTakesTheTimelinesRoom() {
        // dragged tall, then the phone turned (or a backup from a taller phone): held to the room there is
        assertEquals(80f + 0f, com.jlees.miedits.editor.overviewHeight(400f, 300f), 0f)
        assertTrue(com.jlees.miedits.editor.overviewHeight(400f, 900f) <= 900f - 56f - 300f)
        assertEquals(200f, com.jlees.miedits.editor.overviewHeight(200f, 900f), 0f)
    }

    @Test fun aDippedLayerPlaysOutAndLayersAloneExport() {
        // the dip's key padded: the compressor ended with the clips, cutting off a dipped sound going on past them
        val p = audio(clip("a")).addAudio(AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 20_000, duck = true))
        assertTrue(graph(p), graph(p).contains("[key0]apad[kp0]"))
        // an audio project of layers alone exports, silence under them (it failed: "Nothing to export")
        val layers = Project("l", "L", Kind.AUDIO, createdAt = 0).addAudio(AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 4000))
        val g = graph(layers)
        assertTrue(g, g.contains("anullsrc") && g.contains("amix=inputs=2"))
    }

    @Test fun aFlingToScrollNeverDeletesAClip() {
        // fast and far enough deletes a video's selected clip; fast but short is a fling to scroll and leaves it
        assertTrue(com.jlees.miedits.editor.flickDeletes(40f * 2.75f, 1200f * 2.75f, 2.75f))
        assertFalse(com.jlees.miedits.editor.flickDeletes(20f * 2.75f, 1200f * 2.75f, 2.75f))
        // far enough alone deletes; the speed is in dp a second (in pixels it was a third as fast on a phone's screen):
        // 691 dp/s is under it
        assertTrue(com.jlees.miedits.editor.flickDeletes(80f * 2.75f, 0f, 2.75f))
        assertFalse(com.jlees.miedits.editor.flickDeletes(40f * 2.75f, 1900f, 2.75f))
    }

    @Test fun theLiftBringsTheRowAboveThePanelAndNoHigher() {
        assertEquals(112f, com.jlees.miedits.editor.liftPx(rowBottom = 1100f, panelTop = 1000f, blockTop = 800f, topLimit = 200f, gap = 12f), 0f)
        assertEquals(0f, com.jlees.miedits.editor.liftPx(900f, 1000f, 800f, 200f, 12f), 0f)
        assertEquals(600f, com.jlees.miedits.editor.liftPx(2000f, 1000f, 800f, 200f, 12f), 0f)
    }

    @Test fun theMeterHearsLouderAndQuieter() {
        val c = Clip("a", "file:///a.m4a", "a", sourceMs = 10_000, hasVideo = false)
        val tone = mapOf(c.uri to FloatArray(1000) { 0.25f })
        val plain = com.jlees.miedits.editor.levelAt(audio(c), 2000, tone)
        val louder = audio(c.copy(fx = com.jlees.miedits.effects.SoundFx(gain = 1f / 3f))) // +6 dB
        assertEquals(plain * 2f, com.jlees.miedits.editor.levelAt(louder, 2000, tone), plain * 0.05f)
    }

    @Test fun detachingAKeyframedVolumeSaysWhyNot() {
        // a sound on a lane has one volume: the curve went without a word; now nothing changes (the panel says why)
        val v = Project("v", "V", Kind.VIDEO, clips = listOf(clip("a").copy(hasVideo = true)), createdAt = 0)
        val keyed = v.toggleKeyAt("a", 0).setClipVolumeAt("a", 3000, 0.2f)
        assertEquals(keyed, keyed.detachAudio("a"))
        assertEquals(1, v.detachAudio("a").audio.size)
        val o = Overlay("o", OverlayKind.VIDEO, 0, 2000, uri = "file:///o.mp4", hasAudio = true)
        val ovKeyed = v.copy(overlays = listOf(o.copy(keys = listOf(Keyframe(0, mapOf(Prop.VOLUME to 0.3f)), Keyframe(1000, mapOf(Prop.VOLUME to 1f))))))
        assertEquals(ovKeyed, ovKeyed.detachOverlayAudio("o"))
        assertEquals(1, v.copy(overlays = listOf(o)).detachOverlayAudio("o").audio.size)
    }

    @Test fun aFileWithNoSoundIsntAddedQuietly() {
        fun info(video: Boolean, sound: Boolean, still: Boolean = false) = com.jlees.miedits.media.MediaInfo("f", 1000, video, sound, 1, 1, 30f, still)
        assertFalse(com.jlees.miedits.editor.addable(info(true, false), video = true, asSound = true)) // Sound from Video, silent
        assertTrue(com.jlees.miedits.editor.addable(info(true, false), video = true, asSound = false)) // a silent clip in a video
        assertFalse(com.jlees.miedits.editor.addable(info(true, true, still = true), video = false, asSound = false)) // a photo in audio
        assertTrue(com.jlees.miedits.editor.addable(info(false, true), video = false, asSound = false))
    }

    @Test fun theWholeSoundsEffectsStayWhileTheirPanelIsOpen() {
        val ed = com.jlees.miedits.editor.EditorState(audio(clip("a"))) {}
        ed.tool = com.jlees.miedits.editor.Tool.EFFECTS // its Reset took the button from under the open panel
        assertTrue(com.jlees.miedits.editor.pillTools(ed, {}, {}, {}, {}, {}, {}, {}).any { it.caption == "Effects" })
    }

    // ---- the audit of the fix round, 2026-12-20

    @Test fun detachingKeepsTheVolumeThatPlays() {
        // muted on its one keyframe (every keyframe holds a volume; its own field stays 100%): the lane plays muted
        val v = Project("v", "V", Kind.VIDEO, clips = listOf(clip("a").copy(hasVideo = true)), createdAt = 0)
        val muted = v.toggleKeyAt("a", 0).setClipVolumeAt("a", 0, 0f)
        assertEquals(1f, muted.clips[0].volume, 0f)
        assertEquals(0f, muted.detachAudio("a").audio.single().volume, 0f)
        val o = Overlay("o", OverlayKind.VIDEO, 0, 2000, uri = "file:///o.mp4", hasAudio = true, keys = listOf(Keyframe(0, mapOf(Prop.VOLUME to 0.25f))))
        assertEquals(0.25f, v.copy(overlays = listOf(o)).detachOverlayAudio("o").audio.single().volume, 0.001f)
    }

    @Test fun aTrimmedEndOnACutFollowsTheFinger() {
        // two clips cut together at 4 s; a sound's end on the cut is drawn on the gap's near side (x 400): measured from
        // the far side (x 422) it jumped a gap ahead of the finger
        val two = Project("v", "V", Kind.VIDEO, clips = listOf(clip("a").copy(hasVideo = true), clip("b").copy(hasVideo = true)), createdAt = 0)
        val map = com.jlees.miedits.editor.TimeMap(two, 0.1f, 22f)
        assertEquals(-500f, com.jlees.miedits.editor.trimDelta(map, 4000, end = true, ddx = -50f), 1f)
        assertEquals(80f, com.jlees.miedits.editor.trimDelta(map, 4000, end = true, ddx = 30f), 1f)
        // across the join it never drifts: 1 s (x 100) dragged 500 px lands past the gap, at 5.78 s, not 6 s
        assertEquals(4780f, com.jlees.miedits.editor.trimDelta(map, 1000, end = false, ddx = 500f), 1f)
        // the snap is in time: a clip's end at 4 s dragged to 3.01 s lands on a playhead at 3 s (inside the clip), and one
        // dragged to 4.03 s on a playhead in the next clip at 4.02 s: measured on screen, one side of a cut's gap or the
        // other was a gap off
        assertEquals(-1000L, com.jlees.miedits.editor.edgeSnap(3010f, 4000, playhead = 3000, pxPerMs = 0.1f, snapPx = 12f))
        assertEquals(20L, com.jlees.miedits.editor.edgeSnap(4030f, 4000, playhead = 4020, pxPerMs = 0.1f, snapPx = 12f))
        assertNull(com.jlees.miedits.editor.edgeSnap(4200f, 4000, playhead = 4000, pxPerMs = 0.1f, snapPx = 12f))
    }

    @Test fun theRoomUnderTheRowsShrinksWithTheScroll() {
        // holding: a whole view's room, so the bottom row can come up under the ruler
        assertEquals(500, com.jlees.miedits.editor.roomUnderPx(true, 0, 800, 500))
        // let go: only what the scroll still reaches past the rows (taken away at once, the timeline jumped)
        assertEquals(200, com.jlees.miedits.editor.roomUnderPx(false, 500, 800, 500))
        assertEquals(0, com.jlees.miedits.editor.roomUnderPx(false, 300, 800, 500))
    }

    @Test fun anAudioProjectWithNoSoundStillPlaysToItsEnd() {
        // every clip silent: one silent track as long as the edit, or Play stood still
        val p = audio(clip("a").copy(hasAudio = false), clip("b").copy(hasAudio = false))
        val bounds = ArrayList<List<Long>>()
        assertEquals(1, composition(p, bounds = bounds)!!.sequences.size)
        assertEquals(p.duration(), bounds.single().last())
    }

    @Test fun whatAddAndExportSay() {
        assertEquals("1 file couldn't be read and 2 files had no sound", com.jlees.miedits.editor.addedNote(1, 2))
        assertEquals("2 files couldn't be read", com.jlees.miedits.editor.addedNote(2, 0))
        assertEquals("1 file had no sound", com.jlees.miedits.editor.addedNote(0, 1))
        assertNull(com.jlees.miedits.editor.addedNote(0, 0))
        // a layers-only export's step: its sound, not "past the last clip"
        val layers = Project("l", "L", Kind.AUDIO, createdAt = 0).addAudio(AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 4000))
        assertTrue(com.jlees.miedits.export.exportStep(layers, 1000), com.jlees.miedits.export.exportStep(layers, 1000).startsWith("Sound"))
        assertFalse(com.jlees.miedits.export.exportStep(layers, 1000).contains("past the last clip"))
        // the export's check, one for the top bar and the menu
        assertEquals("Add a clip to export", com.jlees.miedits.editor.exportBlocker(Project("v", "V", Kind.VIDEO, createdAt = 0)))
        assertNull(com.jlees.miedits.editor.exportBlocker(layers))
    }

    @Test fun anOverlaysGoneBubbleIsntMovedOntoTheOpening() {
        val v = Project("v", "V", Kind.VIDEO, clips = listOf(clip("a").copy(hasVideo = true)), createdAt = 0)
        val withO = v.copy(overlays = listOf(Overlay("o", OverlayKind.TEXT, 0, 1000, text = "hi")))
        // undo took the overlay away: its way in goes with it (it moved onto the video's opening, the panel still open)
        assertNull(com.jlees.miedits.editor.keptSelection(Selection.Edge("o", true), withO, v))
        // the video's own start stays its start, on whichever clip is first now
        val two = v.copy(clips = listOf(clip("z").copy(hasVideo = true)) + v.clips)
        assertEquals(Selection.Edge("z", true), com.jlees.miedits.editor.keptSelection(Selection.Edge("a", true), v, two))
    }
}
