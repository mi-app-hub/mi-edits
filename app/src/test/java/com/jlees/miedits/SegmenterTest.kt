package com.jlees.miedits

import com.jlees.miedits.effects.Mask
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.photo.Segmenter
import com.jlees.miedits.projects.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Select Subject's own steps, around the model: what goes in, what comes out, and where the mask is kept. */
class SegmenterTest {
    @Test fun theTapIsMarkedWhereItIs() {
        val n = Segmenter.SIZE
        val px = IntArray(n * n) { 0xFF336699.toInt() }
        val x = Segmenter.input(px, 0.25f, 0.75f)
        fun at(col: Int, row: Int, ch: Int) = x[(row * n + col) * 4 + ch]
        // colours 0..1
        assertEquals(0x33 / 255f, at(0, 0, 0), 1e-4f); assertEquals(0x66 / 255f, at(0, 0, 1), 1e-4f); assertEquals(0x99 / 255f, at(0, 0, 2), 1e-4f)
        // the tap: a disc round (128, 384), nothing elsewhere
        assertEquals(1f, at(128, 384, 3)); assertEquals(1f, at(133, 384, 3)); assertEquals(0f, at(140, 384, 3)); assertEquals(0f, at(384, 128, 3))
    }

    @Test fun theAnswerBecomesAMask() {
        val m = Segmenter.maskPixels(floatArrayOf(0f, 0.5f, 1f, 1.7f))
        assertEquals(listOf(0, 128, 255, 255), m.map { (it ushr 24) and 255 })
        assertTrue(m.all { it and 0xFFFFFF == 0 }) // black: only its alpha says anything
    }

    @Test fun aFoundSubjectsMaskIsPartOfTheProject() {
        val spot = Mask("m", "Subject", MaskKind.SUBJECT, image = "file:///data/media/Subject 1.png")
        val p = Project("p", "P", Kind.PHOTO, clips = listOf(Clip("c", "content://photo/1", "p", 5000, still = true, masks = listOf(spot))), createdAt = 0)
        // kept by the cleanup and backed up, and found again on another phone
        assertTrue("file:///data/media/Subject 1.png" in p.mediaUris())
        assertEquals("file:///here/Subject 1.png", p.mapUris { it.replace("/data/media/", "/here/") }.clips[0].masks[0].image)
    }

    @Test fun aStrokeThatComesBackRoundIsALoop() {
        // round something: ends meet
        val round = com.jlees.miedits.effects.Stroke((0..16).map { 0.5f + 0.1f * kotlin.math.cos(it / 16f * 6.2832f) }, (0..16).map { 0.5f + 0.1f * kotlin.math.sin(it / 16f * 6.2832f) }, 0.05f, 0f, false)
        assertTrue(Segmenter.isLoop(round))
        // over it: a line along it
        val over = com.jlees.miedits.effects.Stroke((0..16).map { 0.2f + it * 0.03f }, (0..16).map { 0.5f }, 0.05f, 0f, false)
        assertFalse(Segmenter.isLoop(over))
        // a dab isn't either
        assertFalse(Segmenter.isLoop(com.jlees.miedits.effects.Stroke(listOf(0.5f), listOf(0.5f), 0.05f, 0f, false)))
    }

    @Test fun aLoopIsTappedInsideAndTheThingInsideItWins() {
        val n = Segmenter.SIZE
        // inside: a square in the middle; the loop's line round it
        val inside = BooleanArray(n * n) { val x = it % n; val y = it / n; x in 200..300 && y in 200..300 }
        val line = ByteArray(n * n) { val x = it % n; val y = it / n; if ((x == 190 || x == 310) && y in 190..310 || (y == 190 || y == 310) && x in 190..310) -1 else 0 }
        val taps = Segmenter.tapsInside(inside)
        assertTrue(taps.isNotEmpty() && taps.size <= 5); assertTrue(taps.all { inside[it] })
        // the thing inside (filling it, off the line) beats what the line lies on (everywhere)
        val thing = FloatArray(n * n) { if (inside[it]) 1f else 0f }
        val ground = FloatArray(n * n) { 1f }
        assertTrue(Segmenter.loopScore(thing, inside, line) > Segmenter.loopScore(ground, inside, line))
        assertTrue(Segmenter.loopScore(ground, inside, line) < 0.1f)
    }

    @Test fun whatsFoundIsKeptToWhereTheStrokesReach() {
        val n = Segmenter.SIZE
        val reach = ByteArray(n * n) { if (it % n < 256) -1 else 0 } // the left half
        val found = FloatArray(n * n) { 1f }
        val kept = Segmenter.within(found, reach)!!
        assertEquals(1f, kept[100], 0f); assertEquals(0f, kept[400], 0f)
        // its doubt fades out: where it's half sure, half kept; under a third sure, none (no haze round the thing)
        val doubt = FloatArray(n * n) { i -> when { i % n < 100 -> 1f; i % n < 200 -> 0.5f; else -> 0.25f } }
        val d = Segmenter.within(doubt, reach)!!
        assertEquals(0.5f, d[n * 10 + 150], 1e-3f); assertEquals(0f, d[n * 10 + 240], 0f)
        // nothing much found there: null (what's painted is erased instead)
        assertEquals(null, Segmenter.within(FloatArray(n * n), reach))
    }

    @Test fun aTapOrCircleFindsTheWholeThingAsSelectSubjectDoes() {
        // Find Objects cut what it found down to the circle (and the tap's dot): a thing poking out of it was half erased.
        // Tapped or circled, it's the whole of it now, the model's soft edge kept for Isolate; brushed over, still kept
        // to where the brush reaches
        val n = Segmenter.SIZE
        val found = FloatArray(n * n) { i -> if (i % n in 100..400 && i / n in 100..400) 0.9f else 0f }
        val whole = Segmenter.within(found, null, grow = false)!!
        assertEquals(0.9f, whole[150 * n + 390], 0f)
        assertEquals(0f, whole[50 * n + 50], 0f)
        val reach = ByteArray(n * n) { i -> if (i % n < 200) -1 else 0 }
        assertEquals(0f, Segmenter.within(found, reach)!![150 * n + 390], 0f)
        // hardly anything found: nothing
        assertNull(Segmenter.within(FloatArray(n * n) { if (it == 5) 1f else 0f }, null))
        // a tap hardly moves; a stroke does
        assertTrue(Segmenter.isTap(com.jlees.miedits.effects.Stroke(listOf(0.5f, 0.505f), listOf(0.5f, 0.501f), 0.05f, 0f, false)))
        assertFalse(Segmenter.isTap(com.jlees.miedits.effects.Stroke(listOf(0.2f, 0.5f), listOf(0.5f, 0.5f), 0.05f, 0f, false)))
    }
}
