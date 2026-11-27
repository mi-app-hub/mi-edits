package com.jlees.miedits

import com.jlees.miedits.editor.EditorState
import com.jlees.miedits.editor.Selection
import com.jlees.miedits.editor.deleteWithUndo
import com.jlees.miedits.editor.pillTools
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

    @Test fun transitionsOverlapAndNeverSwallowAClip() {
        val p = video(clip("a", 4000, t = Transition(TransitionKind.FADE, 1000)), clip("b", 1000))
        assertEquals(listOf(0L, 3500L), p.clipStarts()) // capped at half of b (500)
        assertEquals(4500L, p.duration())
        // a cut has no overlap, and the last clip's transition goes nowhere
        assertEquals(0L, video(clip("a", 1000, t = Transition(TransitionKind.FADE, 400))).transitionAfter(0).ms)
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
        ed.live { setVolume("a", 0.5f) }; ed.live { setVolume("a", 0.2f) }; ed.endGesture()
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

    @Test fun thePillNeverHoldsMoreThanFive() {
        val ed = EditorState(video(clip("a", 1000))) {}
        fun tools() = pillTools(ed, {}, {}, {}, {}, {}, {})
        listOf(null, Selection.Clip("a"), Selection.Region(0, 500)).forEach { ed.selection = it; assertTrue(tools().size <= 5) }
        // a video with only sounds can still be told to export (it says what's missing)
        val sounds = EditorState(video().addAudio(AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 1000))) {}
        assertTrue(pillTools(sounds, {}, {}, {}, {}, {}, {}).first { it.label == "Export" }.enabled)
    }
}
