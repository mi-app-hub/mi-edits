package com.jlees.miedits

import com.jlees.miedits.editor.TimeMap
import com.jlees.miedits.projects.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where moments sit on a video's timeline (editor/TimelineDraw.kt's TimeMap): clips as they are, a gap per join. */
class TimeMapTest {
    private fun clip(id: String, ms: Long, t: Transition = Transition()) = Clip(id, "file:///$id.mp4", id, sourceMs = ms, transition = t)
    private fun video(vararg c: Clip) = Project("p", "V", Kind.VIDEO, clips = c.toList(), createdAt = 0)

    @Test fun aCutsGapIsCrossedAtOnce() {
        // 1 px a ms, a 20 px gap: a ends at 1000 px, b starts at 1020 px, and 1000 ms is b's start (after the gap)
        val m = TimeMap(video(clip("a", 1000), clip("b", 1000)), 1f, 20f)
        assertEquals(500f, m.x(500f), 0.01f)
        assertEquals(1000f, m.x(1000f, left = true), 0.01f) // where a ends
        assertEquals(1020f, m.x(1000f), 0.01f)              // where b starts
        assertEquals(1520f, m.x(1500f), 0.01f)
        // the gap is all one moment: the cut
        assertEquals(1000f, m.t(1010f), 0.01f)
        assertEquals(1500f, m.t(1520f), 0.01f)
        assertEquals(1010f, m.joinX(1000), 0.01f) // its button in the middle of the gap
    }

    @Test fun aTransitionsTimeIsCrossedInItsGap() {
        // a 400 ms transition centred on the cut at 1000: a's own part ends at 800, b's starts at 1200; the 20 px gap
        // between stands for those 400 ms, so the playhead goes through it slowly (20 px for 400 ms, not 400)
        val m = TimeMap(video(clip("a", 1000, Transition(TransitionKind.FADE, 400)), clip("b", 1000)), 1f, 20f)
        assertEquals(800f, m.x(800f), 0.01f)
        assertEquals(810f, m.x(1000f), 0.01f)  // the cut: the middle of the gap
        assertEquals(820f, m.x(1200f), 0.01f)
        assertEquals(1620f, m.x(2000f), 0.01f) // the end: the whole timeline is the clips' own parts and one gap
        assertEquals(1000f, m.t(810f), 0.01f)
        assertEquals(810f, m.joinX(1200), 0.01f)
        // forwards and back again everywhere, always moving on
        var last = -1f
        for (t in 0..2000 step 25) { val x = m.x(t.toFloat()); assertTrue("$t", x >= last); assertEquals(t.toFloat(), m.t(x), 0.5f); last = x }
    }

    @Test fun aFlickGlidesThroughJumpCutsWithoutStopping() {
        // ten quarter-second jump cuts: drawn with their gaps, time stands still across each one (a finger dragging
        // catches there); the flick's own map has none, so every step of its glide moves the playhead on
        val p = video(*Array(10) { clip("c$it", 250) })
        val drawn = TimeMap(p, 1f, 20f)
        assertEquals(drawn.t(250f), drawn.t(260f), 0.01f) // (in the first gap)
        val flat = TimeMap(p, 1f, 0f)
        var last = -1f
        for (x in 0..2500 step 5) { val t = flat.t(x.toFloat()); assertTrue("stood still at $x", t > last); last = t }
    }

    @Test fun anAudioProjectIsAStraightLine() {
        val a = Project("p", "A", Kind.AUDIO, clips = listOf(clip("a", 1000), clip("b", 1000)), createdAt = 0)
        val m = TimeMap(a, 0.5f, 0f)
        assertEquals(750f, m.x(1500f), 0.01f); assertEquals(1500f, m.t(750f), 0.01f)
    }

    // scrubbing with a clip selected, the playhead stops on its first moment and its last frame for a little way past
    // each edge, rather than running on into the next clip (the user, 2026-12-16)
    @Test fun theSelectedClipsEdgesHoldThePlayhead() {
        // a ends at 1000 px (a cut: b starts at 1020 px); 24 px of hold
        val m = TimeMap(video(clip("a", 1000), clip("b", 1000)), 1f, 20f)
        assertEquals(999L, m.heldAt(1000f, 0, 1000, 24f))  // a's last frame, at its edge
        assertEquals(999L, m.heldAt(1015f, 0, 1000, 24f))  // and on past it, into the gap
        assertEquals(null, m.heldAt(1030f, 0, 1000, 24f))  // then let go: b
        assertEquals(null, m.heldAt(500f, 0, 1000, 24f))   // inside it, it moves as ever
        // b selected: its first moment, from a little before its start
        assertEquals(1000L, m.heldAt(1005f, 1000, 2000, 24f))
        assertEquals(null, m.heldAt(990f, 1000, 2000, 24f))
        // a transition: a's last frame is at the cut, the gap's middle (a's part runs on into it)
        val f = TimeMap(video(clip("a", 1000, Transition(TransitionKind.FADE, 400)), clip("b", 1000)), 1f, 20f)
        assertEquals(999L, f.heldAt(f.x(1000f, left = true) + 10f, 0, 1000, 24f))
    }
}
