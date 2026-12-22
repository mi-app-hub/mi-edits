package com.jlees.miedits

import com.jlees.miedits.editor.EditorState
import com.jlees.miedits.editor.Selection
import com.jlees.miedits.editor.deleteWithUndo
import com.jlees.miedits.editor.pillTools
import com.jlees.miedits.editor.fitZoom
import com.jlees.miedits.editor.MIN_ZOOM
import com.jlees.miedits.editor.MAX_ZOOM
import com.jlees.miedits.editor.thumbTimes
import com.jlees.miedits.projects.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    private fun clip(id: String, ms: Long, speed: Float = 1f, t: Transition = Transition()) = Clip(id, "file:///$id.mp4", id, sourceMs = ms, speed = speed, transition = t)
    private fun video(vararg c: Clip) = Project("p", "Video 1", Kind.VIDEO, clips = c.toList(), createdAt = 0)

    @Test fun clipsFollowEachOtherAndSpeedChangesLength() {
        val p = video(clip("a", 4000), clip("b", 2000, speed = 2f), clip("c", 3000))
        assertEquals(listOf(0L, 4000L, 5000L), p.clipStarts())
        assertEquals(8000L, p.duration())
        assertEquals(1, p.clipIndexAt(4500))
        assertEquals(-1, p.clipIndexAt(9000))
    }

    @Test fun transitionsSitOnTheCutAndNeverChangeTheTiming() {
        // clips follow each other end to end whatever the transition: adding one never moves anything
        val p = video(clip("a", 4000, t = Transition(TransitionKind.FADE, 1000)), clip("b", 1000))
        assertEquals(listOf(0L, 4000L), p.clipStarts())
        assertEquals(5000L, p.duration())
        assertEquals(1000L, p.transitionAfter(0).ms) // up to the shorter clip: half of it on each side of the cut
        assertEquals(500L, video(clip("a", 4000, t = Transition(TransitionKind.FADE, 2000)), clip("b", 500)).transitionAfter(0).ms)
        // a cut has no transition, and the last clip's transition goes nowhere
        assertEquals(0L, video(clip("a", 1000, t = Transition(TransitionKind.FADE, 400))).transitionAfter(0).ms)
    }

    @Test fun aTransitionRunsIntoEachClipsOwnFootage() {
        // a clip split in two, a fade between: each half runs on into the other's frames (the same file), half a
        // transition each way; at the file's very ends there's nothing to run into (its edge frame is held instead)
        val whole = Clip("w", "file:///w.mp4", "w", sourceMs = 6000, inMs = 1000, outMs = 5000)
        val p = video(whole).splitAt(2000, newId = "w2").let { it.copy(clips = listOf(it.clips[0].copy(transition = Transition(TransitionKind.FADE, 800)), it.clips[1])) }
        assertEquals(listOf(0L, 2000L), p.clipStarts()); assertEquals(4000L, p.duration())
        assertEquals(0L to 400L, p.extension(0)); assertEquals(400L to 0L, p.extension(1))
        assertEquals(0L to 400L, p.handles(0)); assertEquals(400L to 0L, p.handles(1))
        val edge = video(clip("a", 2000, t = Transition(TransitionKind.FADE, 800)), clip("b", 2000))
        assertEquals(0L to 0L, edge.handles(0)) // a's file ends where a does
        assertEquals(0L to 400L, edge.extension(0))
    }

    @Test fun splitCutsTheClipUnderThePlayhead() {
        val p = video(clip("a", 4000), clip("b", 2000, speed = 2f)).splitAt(4500, newId = "b2")
        assertEquals(listOf("a", "b", "b2"), p.clips.map { it.id })
        assertEquals(1000L, p.clips[1].outMs) // 500ms of timeline at 2x is 1000ms of the file
        assertEquals(1000L, p.clips[2].inMs)
        assertEquals(5000L, p.duration())
        // too near an edge: nothing
        assertEquals(p, p.splitAt(4040))
    }

    @Test fun trimKeepsAMinimumLength() {
        val p = video(clip("a", 4000)).trimStart("a", 3990).trimEnd("a", 0)
        assertEquals(MIN_CLIP_MS, p.clips[0].length())
    }

    @Test fun moveDeleteDuplicate() {
        val p = video(clip("a", 1000), clip("b", 1000), clip("c", 1000))
        assertEquals(listOf("b", "c", "a"), p.moveClip(0, 2).clips.map { it.id })
        assertEquals(listOf("a", "c"), p.deleteClip("b").clips.map { it.id })
        assertEquals(listOf("a", "a2", "b", "c"), p.duplicateClip("a", "a2").clips.map { it.id })
    }

    @Test fun speedIsClamped() {
        val p = video(clip("a", 1000))
        assertEquals(MAX_SPEED, p.setSpeed("a", 10f).clips[0].speed)
        assertEquals(MIN_SPEED, p.setSpeed("a", 0f).clips[0].speed)
    }

    @Test fun deleteRangeClosesTheGap() {
        var n = 0
        val p = video(clip("a", 10_000)).deleteRange(2000, 5000) { "x${n++}" }
        assertEquals(7000L, p.duration())
        assertEquals(listOf(0L to 2000L, 5000L to 10_000L), p.clips.map { it.inMs to it.outMs })
        val k = video(clip("a", 10_000)).keepRange(2000, 5000) { "y${n++}" }
        assertEquals(listOf(2000L to 5000L), k.clips.map { it.inMs to it.outMs })
    }

    @Test fun soundsKeepToLanesOfTheirKind() {
        var p = video(clip("a", 10_000))
        p = p.addAudio(AudioClip("m1", "u", "song", AudioKind.MUSIC, 0, 0, 5000))
        p = p.addAudio(AudioClip("m2", "u", "song", AudioKind.MUSIC, 0, 2000, 5000)) // overlaps m1: a second music lane
        p = p.addAudio(AudioClip("m3", "u", "song", AudioKind.MUSIC, 0, 7500, 1000)) // room on the first
        p = p.detachAudio("a", newId = "d1") // clip audio never shares a music lane
        val lane = p.audio.associate { it.id to it.lane }
        assertEquals(0, lane["m1"]); assertEquals(1, lane["m2"]); assertEquals(0, lane["m3"]); assertEquals(2, lane["d1"])
        assertTrue(p.clips[0].audioDetached)
        // already detached: nothing more
        assertEquals(p, p.detachAudio("a"))
    }

    @Test fun soundsOutlastingTheVideoLengthenTheEdit() {
        val p = video(clip("a", 3000)).addAudio(AudioClip("m", "u", "song", AudioKind.MUSIC, 0, 1000, 5000))
        assertEquals(6000L, p.duration())
    }

    @Test fun trimmingASoundsStartKeepsItsEndInPlace() {
        val p = video(clip("a", 3000)).addAudio(AudioClip("m", "u", "song", AudioKind.MUSIC, 0, 1000, 5000)).trimAudioStart("m", 2000)
        assertEquals(3000L, p.audio[0].startMs)
        assertEquals(6000L, p.audio[0].endMs())
    }

    @Test fun undoRedoAndGestures() {
        val saved = ArrayList<Project>()
        val ed = EditorState(video(clip("a", 1000), clip("b", 1000))) { saved += it }
        ed.edit { deleteClip("a") }
        assertTrue(ed.canUndo)
        ed.undo(); assertEquals(2, ed.project.clips.size)
        ed.redo(); assertEquals(1, ed.project.clips.size)
        // a slider's many moves undo as one
        ed.undo()
        ed.live { setClipVolumeAt("a", 0, 0.5f) }; ed.live { setClipVolumeAt("a", 0, 0.2f) }; ed.endGesture()
        ed.undo(); assertEquals(1f, ed.project.clips[0].volume)
        assertFalse(ed.canRedo.not())
        // a deleted clip can't stay selected
        ed.selection = com.jlees.miedits.editor.Selection.Clip("b")
        ed.edit { deleteClip("b") }
        assertEquals(null, ed.selection)
    }

    @Test fun anUnfinishedGestureIsItsOwnUndo() {
        // a trim whose touch was taken away (no endGesture), then another edit: Undo takes back the edit, then the trim
        val ed = EditorState(video(clip("a", 4000), clip("b", 1000))) {}
        ed.live { trimEnd("a", 3000) }
        ed.edit { deleteClip("b") }
        ed.undo(); assertEquals(2, ed.project.clips.size); assertEquals(3000L, ed.project.clips[0].outMs)
        ed.undo(); assertEquals(4000L, ed.project.clips[0].outMs)
    }

    @Test fun deletingWithUndoPutsItBack() {
        val ed = EditorState(video(clip("a", 1000), clip("b", 1000))) {}
        ed.deleteWithUndo("Clip deleted") { deleteClip("a") }
        assertEquals(1, ed.project.clips.size)
        com.jlees.miedits.ui.common.Notices.current!!.undo()
        assertEquals(2, ed.project.clips.size)
    }

    @Test fun anUndoFromAClosedEditorDoesNothing() {
        // the notice outlives its editor: reopened and edited since, the old state mustn't save over the new one
        var saved: Project? = null
        val ed = EditorState(video(clip("a", 1000), clip("b", 1000))) { saved = it }
        ed.deleteWithUndo("Clip deleted") { deleteClip("a") }
        val afterDelete = saved
        ed.closed = true
        com.jlees.miedits.ui.common.Notices.current!!.undo()
        assertEquals(1, ed.project.clips.size); assertEquals(afterDelete, saved)
    }

    @Test fun trimmingToThePlayhead() {
        val p = video(clip("a", 4000), clip("b", 10_000, speed = 2f)) // b plays 4000..9000
        assertEquals(1500L, p.trimClipAt("a", 1500, start = true).clips[0].inMs)
        assertEquals(1500L, p.trimClipAt("a", 1500, start = false).clips[0].outMs)
        assertEquals(2000L, p.trimClipAt("b", 5000, start = true).clips[1].inMs) // 1s in at 2x is 2s of its file
        assertEquals(p, p.trimClipAt("a", 50, start = true)) // too near its edge
        assertEquals(p, p.trimClipAt("a", 6000, start = true)) // not inside it
        val s = video().addAudio(AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 1000, 5000))
        val trimmed = s.trimSoundAt("s", 2000, start = true).audio[0]
        assertEquals(1000L, trimmed.inMs); assertEquals(2000L, trimmed.startMs); assertEquals(6000L, trimmed.endMs())
        assertEquals(3000L, s.trimSoundAt("s", 4000, start = false).audio[0].outMs)
    }

    @Test fun steppingThroughClips() {
        val p = video(clip("a", 1000), clip("b", 1000), clip("c", 1000))
        assertEquals(1, p.stepClip(null, 1500, 1)) // nothing selected: the clip under the playhead
        assertEquals(0, p.stepClip(null, 9999, 1)) // past the end: the first going forward
        assertEquals(2, p.stepClip(null, 9999, -1)) // and the last going back
        assertEquals(2, p.stepClip(1, 0, 1)); assertEquals(2, p.stepClip(2, 0, 1)) // stops at the ends
        assertEquals(null, video().stepClip(null, 0, 1))
    }

    @Test fun detachedSoundKeepsItsPitch() {
        val p = video(clip("a", 2000).copy(pitch = 5)).detachAudio("a", "d")
        assertEquals(5, p.audio[0].pitch)
    }

    @Test fun thumbnailsSpreadOverTheWholeFile() {
        val t = thumbTimes(60_000)
        assertEquals(24, t.size)
        assertTrue(t.zipWithNext().all { (a, b) -> b > a }); assertTrue(t.first() > 0 && t.last() < 60_000)
        assertEquals(2, thumbTimes(500).size)
    }

    @Test fun aSelectedThingsBubblesFadeOutOfItsWay() {
        val p = video(clip("a", 1000), clip("b", 1000))
        val d = 3f; val xOf = { t: Long, _: Boolean -> 500f + t * 0.3f }
        fun start(aside: Float) = com.jlees.miedits.editor.endBubbles(p, p.clipStarts(), xOf, 0f, { null }, d) { aside }.first { it.start }
        // as close as a join's (half a gap), and gone while its clip is selected, in the same place
        assertEquals(500f + d - 11 * d, start(0f).x, 1f); assertEquals(1f, start(0f).alpha, 0f)
        assertEquals(start(0f).x, start(1f).x, 0f); assertEquals(0f, start(1f).alpha, 0f)
        // a join's while either clip beside it is
        assertEquals(0f, com.jlees.miedits.editor.joinAlpha(p, 1) { if (it == "a") 1f else 0f }, 0f)
        assertEquals(0f, com.jlees.miedits.editor.joinAlpha(p, 1) { if (it == "b") 1f else 0f }, 0f)
        assertEquals(1f, com.jlees.miedits.editor.joinAlpha(p, 1) { 0f }, 0f)
    }

    @Test fun theVideosStartAndEndStayPickedAsItsClipsChange() {
        val ed = EditorState(video(clip("a", 1000), clip("b", 1000), clip("c", 1000))) {}
        ed.selection = Selection.Edge("a", true)
        ed.edit { deleteClip("a") }
        assertEquals(Selection.Edge("b", true), ed.selection)
        ed.selection = Selection.Edge("c", false)
        ed.edit { deleteClip("c") }
        assertEquals(Selection.Edge("b", false), ed.selection)
    }

    @Test fun anOverlayWithNoTransitionStillHasItsBubbles() {
        val p = video(clip("a", 3000)).copy(overlays = listOf(Overlay("o", OverlayKind.TEXT, 500, 1000, text = "x")))
        val b = com.jlees.miedits.editor.endBubbles(p, p.clipStarts(), { t, _ -> t * 0.3f }, 0f, { 10f }, 3f)
        assertEquals(2, b.count { it.id == "o" && it.alpha == 1f && it.icon == null })
    }

    @Test fun nothingGetsShorterThanAQuarterSecond() {
        assertEquals(250L, MIN_CLIP_MS)
        val p = video(clip("a", 1000))
        // sped up no further than leaves it a quarter second (1 s of file: 4× at most)
        assertEquals(4f, p.setSpeed("a", 16f).clips[0].speed, 0.001f)
        assertTrue(p.setSpeed("a", 16f).clips[0].length() >= MIN_CLIP_MS)
        // no split within a quarter second of either end
        assertEquals(p, p.splitAt(200)); assertEquals(2, p.splitAt(300).clips.size)
    }

    @Test fun theSelectionsLengthAndPlaceUnderTheTime() {
        val p = video(clip("a", 2000), clip("b", 2400))
        assertEquals(2000L to 4400L, com.jlees.miedits.editor.selectedSpan(p, Selection.Clip("b")))
        assertEquals("2.40 s", com.jlees.miedits.editor.spanLength(2400)); assertEquals("0.25 s", com.jlees.miedits.editor.spanLength(250))
        assertEquals("2.43 s", com.jlees.miedits.editor.spanLength(2437)); assertEquals("1:05.20", com.jlees.miedits.editor.spanLength(65_200))
        assertEquals(null, com.jlees.miedits.editor.selectedSpan(p, null))
    }

    @Test fun thePillNeverHoldsMoreThanSix() {
        // (six: a video over the video's Split, Speed, Adjust, Sound, Style, More; the user, 2026-12-19)
        val kinds = OverlayKind.entries.map { k -> Overlay(k.name, k, 0, 1000, text = "x") }
        val ed = EditorState(video(clip("a", 1000)).copy(overlays = kinds)) {}
        fun tools() = pillTools(ed, {}, {}, {}, {}, {}, {}, {})
        (listOf(null, Selection.Clip("a"), Selection.Region(0, 500)) + kinds.map { Selection.Overlay(it.id) }).forEach { ed.selection = it; assertTrue("$it", tools().size <= 6) }
        // every overlay: Split first, then Style and More last, as one another; a video's a clip's own (its Style in Adjust)
        kinds.forEach { o -> ed.selection = Selection.Overlay(o.id); val t = tools().map { it.caption }
            if (o.kind == OverlayKind.VIDEO) assertEquals(listOf("Split", "Speed", "Adjust", "Sound", "More"), t)
            // a photo's Adjust as a video's, its Style a page of it (the user, 2026-12-20)
            else if (o.kind == OverlayKind.PHOTO) assertEquals(listOf("Split", "Edit", "Adjust", "More"), t)
            else assertEquals("${o.kind}", listOf("Split", "Style", "More"), listOf(t.first()) + t.takeLast(2)) }
        // a photo in the main track: Adjust too
        val ph = EditorState(video(clip("a", 1000).copy(still = true))) {}
        ph.selection = Selection.Clip("a")
        assertEquals(listOf("Split", "Edit", "Adjust", "More"), pillTools(ph, {}, {}, {}, {}, {}, {}, {}).map { it.caption })
        // Split is a selected clip's tool, not the Pill's with nothing selected (Export is in the project's menu)
        ed.selection = null
        assertTrue(tools().none { it.icon == "content_cut" || it.label == "Export" })
        ed.selection = Selection.Clip("a")
        assertTrue(tools().any { it.icon == "content_cut" })
    }

    @Test fun fitShowsTheWholeEditAroundThePlayhead() {
        // 360dp wide, playhead at the start of a 10s edit: all 10s fit in the half to the right of the playhead
        val z = fitZoom(360f, 0, 10_000)
        assertTrue(10_000 * z <= 180f && 10_000 * z > 150f)
        // the playhead in the middle: each half only needs 5s
        assertEquals(fitZoom(360f, 0, 5_000), fitZoom(360f, 5_000, 10_000), 1e-6f)
        // never past the zoom limits, however short or long
        assertEquals(MAX_ZOOM, fitZoom(360f, 0, 10), 0f)
        assertEquals(MIN_ZOOM, fitZoom(360f, 0, 36_000_000), 0f)
    }

    @Test fun aSoundEditedInTheAudioEditorComesBack() {
        val p = video(clip("a", 20_000)).addAudio(AudioClip("s", "file:///s.m4a", "Song", AudioKind.MUSIC, 0, 2000, 10_000, inMs = 1000, outMs = 9000, duck = true))
        val s = p.audio.single()
        val sub = soundAsProject(s)
        assertEquals(8000, sub.duration())
        // unchanged, it comes back as it was
        assertEquals(p, p.withSoundEdited(s, sub))
        // split, the middle cut out and an effect on the whole: two pieces from where it started, on its lane
        val edited = sub.splitAt(3000, "x").deleteRange(3000, 5000) { "y" }.copy(fx = com.jlees.miedits.effects.SoundFx(compress = 0.5f))
        val back = p.withSoundEdited(s, edited).audio
        assertEquals(listOf(2000L, 5000L), back.map { it.startMs })
        assertTrue(back.all { it.lane == s.lane && it.duck && it.kind == AudioKind.MUSIC && it.fx.compress == 0.5f })
        assertEquals("s", back.first().id)
    }

    @Test fun aFreezeFrameGoesBetweenTheHalves() {
        val p = video(clip("a", 4000), clip("b", 4000))
        val still = Clip("f", "file:///f.jpg", "f", STILL_MAX_MS, outMs = 3000, still = true)
        assertEquals(listOf("a", "f", "x", "b"), p.freezeAt(2000, still, "x").clips.map { it.id })
        // right at a join: between the clips; at the very end: after them all
        assertEquals(listOf("a", "f", "b"), p.freezeAt(4000, still).clips.map { it.id })
        assertEquals(listOf("a", "b", "f"), p.freezeAt(8000, still).clips.map { it.id })
        assertEquals(11_000, p.freezeAt(2000, still, "x").duration())
    }

    @Test fun mediaUrisCoverOverlaysToo() {
        val p = video(clip("a", 4000)).copy(overlays = listOf(Overlay("o", OverlayKind.PHOTO, 0, 1000, uri = "file:///o.png"), Overlay("t", OverlayKind.TEXT, 0, 1000)))
        assertEquals(listOf("file:///a.mp4", "file:///o.png"), p.mediaUris())
        assertEquals("X", p.mapUris { "X" }.overlays.first().uri)
        assertEquals("", p.mapUris { "X" }.overlays.last().uri)
    }

    @Test fun detachingSoundKeepsItsEffectsAndFades() {
        val fx = com.jlees.miedits.effects.SoundFx(denoise = 0.5f)
        val p = Project("p", "V", Kind.VIDEO, clips = listOf(Clip("c", "file:///a.mp4", "a", 4000, fadeInMs = 300, fadeOutMs = 600, fx = fx)), createdAt = 0)
            .detachAudio("c", newId = "s")
        val s = p.audio.single()
        assertEquals(fx, s.fx); assertEquals(300L, s.fadeInMs); assertEquals(600L, s.fadeOutMs)
        assertTrue(p.clips.single().audioDetached)
    }

    @Test fun aSplitAndReorderedSoundKeepsItsIdsApart() {
        // the sound split in the audio editor, its two pieces swapped: its id may only stay on the first piece
        val s = AudioClip("s", "file:///m.mp3", "m", AudioKind.MUSIC, 0, 0, 4000)
        val edited = Project("e", "E", Kind.AUDIO, clips = listOf(Clip("x", "file:///m.mp3", "m", 4000, inMs = 2000), Clip("s", "file:///m.mp3", "m", 4000, outMs = 2000)), createdAt = 0)
        val ids = Project("p", "V", Kind.VIDEO, audio = listOf(s), createdAt = 0).withSoundEdited(s, edited).audio.map { it.id }
        assertEquals(2, ids.size); assertEquals(2, ids.toSet().size); assertEquals("s", ids[0])
    }

    @Test fun trimmingSomethingVeryShortNeverThrows() {
        // shorter than the shortest a trim allows (a 100 ms file): it stays put rather than crashing the app
        val p = Project("p", "V", Kind.VIDEO, clips = listOf(Clip("c", "file:///a.mp4", "a", 100)),
            overlays = listOf(Overlay("o", OverlayKind.VIDEO, 0, 100, uri = "file:///b.mp4", sourceMs = 100)), createdAt = 0)
        p.trimStart("c", 50); p.trimEnd("c", 50)
        p.trimOverlayEnd("o", 50); p.trimOverlayStart("o", 50)
    }

    @Test fun linksSwappedForCopiesNeverComeBackWithUndo() {
        val linked = "content://media/picker/0/x/media/1"; val copied = "file:///data/media/a.mp4"
        val p = Project("p", "V", Kind.VIDEO, clips = listOf(Clip("a", linked, "a", 5000)), createdAt = 0)
        var saved: Project? = null
        val ed = com.jlees.miedits.editor.EditorState(p) { saved = it }
        ed.edit { copy(name = "Renamed") }
        ed.remapUris { if (it == linked) copied else it }
        assertEquals(copied, ed.project.clips.single().uri); assertEquals(copied, saved!!.clips.single().uri)
        // the swap isn't an edit of its own, and the edit before it, undone, keeps the copy
        ed.undo()
        assertEquals("V", ed.project.name); assertEquals(copied, ed.project.clips.single().uri)
        assertFalse(ed.canUndo)
    }

    @Test fun aPlayerTimingOutIsntTakenForABrokenClip() {
        val timeout = RuntimeException("Unexpected runtime error", RuntimeException("Player release timed out."))
        assertTrue(com.jlees.miedits.editor.timedOut(timeout))
        assertTrue(com.jlees.miedits.editor.timedOut(RuntimeException("InternalPlayer release timeout")))
        // a file it can't read is the clip's: the notice says so
        assertFalse(com.jlees.miedits.editor.timedOut(RuntimeException("Source error", java.io.FileNotFoundException("gone"))))
    }

    @Test fun theLastClipIsUnderThePlayheadOnlyAtTheClipsOwnEnd() {
        // the edit runs on past the clips (text here): at its very end it's black, no clip under the playhead (it said
        // the last one, and the clip tools showed over black, the audit 2026-12-20); at the clips' end, the last clip
        val p = video(clip("a", 3000), clip("b", 2000)).copy(overlays = listOf(Overlay("o", OverlayKind.TEXT, 0, 8000, text = "x")))
        assertEquals(8000L, p.duration())
        assertEquals(1, p.clipIndexAt(5000))
        assertEquals(-1, p.clipIndexAt(8000))
    }
}
