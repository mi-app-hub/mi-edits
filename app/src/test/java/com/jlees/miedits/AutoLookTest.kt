package com.jlees.miedits

import com.jlees.miedits.effects.AutoLook
import com.jlees.miedits.effects.AutoLook.Kind
import com.jlees.miedits.effects.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auto (effects/AutoLook.kt): what kind of photo it is, and the light and colour it sets for it. */
class AutoLookTest {
    private fun grey(v: Int) = -0x1000000 or (v shl 16) or (v shl 8) or v
    /** A photo of [n] pixels: each (share, grey) part in turn, the rest [rest]. */
    private fun photo(rest: Int, vararg parts: Pair<Float, Int>, n: Int = 4000): IntArray {
        val px = IntArray(n) { grey(rest) }; var at = 0
        for ((share, v) in parts) { val k = (share * n).toInt(); for (i in at until at + k) px[i] = grey(v); at += k }
        return px
    }
    /** A photo with a colour cast: that colour from dark to bright (one flat colour has nothing to read). */
    private fun rgb(r: Int, g: Int, b: Int, n: Int = 4000) = IntArray(n) { i ->
        val k = 0.4f + 1.1f * i / n; fun c(v: Int) = (v * k).toInt().coerceIn(0, 255)
        -0x1000000 or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }

    @Test fun aDarkPhotoIsBroughtUpAndABrightOneIsntTakenDown() {
        // nothing near white: underexposed, brought up
        val (kind, dark) = AutoLook.analyse(photo(40, 0.02f to 90))
        assertEquals(Kind.UNDEREXPOSED, kind); assertTrue("${dark.exposure}", dark.exposure > 0.8f)
        // a normal photo (its tones across the range) is left about as it is
        val (k2, normal) = AutoLook.analyse(photo(118, 0.02f to 245, 0.02f to 8))
        assertEquals(Kind.NORMAL, k2); assertEquals(0f, normal.exposure, 0.15f)
        // a bright scene (snow) stays bright
        assertEquals(0f, AutoLook.of(photo(232, 0.02f to 20)).exposure, 0f)
    }

    @Test fun eachKindOfPhotoGetsItsOwnBalance() {
        // a night scene (dark, with lights): only a little lift, its mood kept
        val (night, n) = AutoLook.analyse(photo(25, 0.02f to 250))
        assertEquals(Kind.NIGHT, night); assertTrue("${n.exposure}", n.exposure <= 0.4f); assertEquals(0f, n.whites, 0f)
        // backlit (a dark subject against a bright sky): shadows up, highlights down
        val (back, b) = AutoLook.analyse(photo(110, 0.3f to 15, 0.25f to 240))
        assertEquals(Kind.BACKLIT, back); assertTrue(b.shadows >= 0.3f && b.highlights <= -0.3f)
        // hazy (no real black, everything bunched together): deeper blacks and contrast
        val (hazy, h) = AutoLook.analyse(photo(170, 0.2f to 120, 0.2f to 220))
        assertEquals(Kind.HAZY, hazy); assertTrue(h.blacks <= -0.25f && h.contrast >= 0.15f)
        // burnt out (much of it clipped): a finished photo is left white (no grey snow), a raw's highlights brought back
        val over = photo(240, 0.3f to 255, 0.05f to 60)
        val (k, finished) = AutoLook.analyse(over)
        assertEquals(Kind.OVEREXPOSED, k); assertEquals(0f, finished.exposure, 0f); assertTrue(finished.highlights >= -0.1f)
        val raw = AutoLook.of(over, raw = true)
        assertTrue(raw.exposure < 0f && raw.highlights < finished.highlights)
    }

    @Test fun aRawFileGetsAFullerLiftThanAFinishedPhoto() {
        val px = photo(118, 0.02f to 245, 0.02f to 8)
        val finished = AutoLook.of(px); val raw = AutoLook.of(px, raw = true)
        assertTrue(raw.exposure > finished.exposure && raw.contrast > finished.contrast && raw.vibrance > finished.vibrance)
    }

    @Test fun aColourCastIsTakenOutPartOfTheWay() {
        // a blue cast warms (temp up), a green one goes towards magenta (tint up); a neutral photo stays neutral
        assertTrue(AutoLook.of(rgb(100, 110, 140)).temp > 0.05f)
        assertTrue(AutoLook.of(rgb(110, 140, 110)).tint > 0.05f)
        val neutral = AutoLook.of(photo(120, 0.02f to 245))
        assertEquals(0f, neutral.temp, 0f); assertEquals(0f, neutral.tint, 0f)
    }

    @Test fun aFlatFrameIsLeftAlone() {
        // a black fade-in, a white flash, a grey card: nothing to read (black was lifted almost 2 stops)
        for (v in listOf(0, 128, 255)) assertEquals("grey $v", Look(), AutoLook.of(photo(v)))
    }

    @Test fun autoTurnsOffToExactlyWhatWasThere() {
        val mine = Look(exposure = 0.7f, whites = 0.2f, temp = -0.3f, clarity = 0.4f, preset = "film", grain = 0.3f)
        val on = AutoLook.applied(mine, AutoLook.of(photo(40, 0.02f to 90)))
        assertTrue(on.auto); assertTrue(on.exposure != 0.7f)
        // the rest of the look is left as it is
        assertEquals(0.4f, on.clarity); assertEquals("film", on.preset); assertEquals(0.3f, on.grain)
        // tapped off: back to what it was, light and colour and all
        val off = AutoLook.removed(on)
        assertFalse(off.auto); assertNull(off.autoBase); assertEquals(mine, off)
        // tapped on twice (a new photo, say), off still goes back to before the first
        assertEquals(mine, AutoLook.removed(AutoLook.applied(on, AutoLook.of(photo(200)))))
        // Auto's memory of the old values never changes the picture by itself
        assertFalse(Look(autoBase = com.jlees.miedits.effects.AutoBase(exposure = 1f)).changesColour)
    }
}
