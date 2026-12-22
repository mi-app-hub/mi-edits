package com.jlees.miedits

import com.jlees.miedits.media.QUICK_MS
import com.jlees.miedits.media.quickArgs
import com.jlees.miedits.media.quickKey
import com.jlees.miedits.media.quickStretches
import com.jlees.miedits.projects.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Stretches of quick cuts rendered for the preview (media/QuickCuts.kt): which, and the command that makes one. */
class QuickCutsTest {
    private fun clip(id: String, inMs: Long, outMs: Long, speed: Float = 1f, t: Transition = Transition()) =
        Clip(id, "file:///v.mp4", id, 5000, inMs = inMs, outMs = outMs, speed = speed, width = 1920, height = 1080, transition = t)

    // the user's project's shape (2026-12-16): a short clip, a slow one into a fade to white, a long one, three 4x jump
    // cuts, a slowed clip to end
    private val shape = Project("p", "V", Kind.VIDEO, clips = listOf(
        clip("a", 0, 362), clip("b", 362, 1340, 0.5f, Transition(TransitionKind.FADE_WHITE, 1000)), clip("c", 1340, 3873),
        clip("d", 3873, 4909, 0.45f), clip("e", 3873, 4909, 4f), clip("f", 3873, 4909, 4f), clip("g", 3873, 4909, 4f), clip("h", 839, 1792, 0.65f),
    ), createdAt = 0)

    @Test fun stretchesAreJumpCutsAwayFromBlendingTransitions() {
        // a+b hold a short clip, but b runs into the fade: a alone isn't a stretch; c borders the fade too: d..h
        assertEquals(listOf(3..7), shape.quickStretches())
        // nothing short: nothing to render
        assertEquals(emptyList<IntRange>(), shape.copy(clips = shape.clips.map { it.copy(speed = 0.2f) }).quickStretches())
        // a photo or a change of size ends one
        val sized = shape.copy(clips = shape.clips.mapIndexed { i, c -> if (i == 5) c.copy(width = 1080, height = 1920) else c })
        assertEquals(listOf(3..4), sized.quickStretches().filter { it.first == 3 })
        assertTrue(QUICK_MS in 500..2000)
    }

    @Test fun anyChangeToAClipIsANewFile() {
        val k = shape.quickKey(3..7)
        assertEquals(k, shape.copy(name = "Renamed").quickKey(3..7))
        assertNotEquals(k, shape.copy(clips = shape.clips.mapIndexed { i, c -> if (i == 5) c.copy(volume = 0.5f) else c }).quickKey(3..7))
        assertNotEquals(k, shape.copy(clips = shape.clips.mapIndexed { i, c -> if (i == 4) c.copy(speed = 2f) else c }).quickKey(3..7))
    }

    @Test fun eachClipGetsExactlyItsFramesAndSamples() {
        val args = quickArgs(shape, 3..7, { "/in.mp4" }, "/out.mp4")
        val g = args[args.indexOf("-filter_complex") + 1]
        val frames = Regex("end_frame=(\\d+)").findAll(g).sumOf { it.groupValues[1].toLong() }
        val samples = Regex("end_sample=(\\d+)").findAll(g).sumOf { it.groupValues[1].toLong() }
        val total = (3..7).sumOf { shape.clips[it].length() }
        assertEquals(Math.ceil(total * 30 / 1000.0).toLong(), frames)   // no frame lost or gained over the stretch
        assertEquals(Math.round(total * 48000 / 1000.0), samples)
        assertTrue(g.endsWith("concat=n=5:v=1:a=1[vj][a];[vj]fps=30[v]"))
        // every filter it uses is built into the app's ffmpeg
        val built = File("../ffmpeg/build.sh").takeIf { it.exists() } ?: File("ffmpeg/build.sh")
        val filters = built.readLines().first { it.startsWith("FILTERS=") }.substringAfter('=').split(',').toSet()
        val used = g.split(';', ',').map { it.substringAfterLast(']').substringBefore('=').substringBefore('[') }.filter { it.isNotBlank() && it[0].isLetter() }.toSet()
        assertTrue((used - filters).toString(), filters.containsAll(used))
    }
}
