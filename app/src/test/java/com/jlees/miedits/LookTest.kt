package com.jlees.miedits

import com.jlees.miedits.effects.Band
import com.jlees.miedits.effects.ColourOps
import com.jlees.miedits.effects.CurvePoints
import com.jlees.miedits.effects.Curves
import com.jlees.miedits.effects.Look
import com.jlees.miedits.effects.Lut
import com.jlees.miedits.effects.Mask
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.effects.MixBand
import com.jlees.miedits.effects.Preset
import com.jlees.miedits.effects.Presets
import com.jlees.miedits.effects.maskWeight
import com.jlees.miedits.effects.midtones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.jlees.miedits.effects.withPresetDetail
import kotlin.math.abs

/** A look's colour table: nothing changes with no adjustments, each slider moves colour the way it says, .cube files round-trip. */
class LookTest {
    private fun out(look: Look, r: Float, g: Float, b: Float, presets: Presets = Presets.NONE): FloatArray =
        floatArrayOf(r, g, b).also { Lut.of(look, presets).apply(it) }
    private fun luma(c: FloatArray) = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]

    @Test fun noLookChangesNothing() {
        for (v in listOf(0f, 0.1f, 0.5f, 0.9f, 1f)) {
            val c = out(Look(), v, v * 0.5f, 1f - v)
            assertEquals(v, c[0], 0.01f); assertEquals(v * 0.5f, c[1], 0.01f); assertEquals(1f - v, c[2], 0.01f)
        }
    }

    @Test fun lightSlidersMoveBrightness() {
        val grey = 0.4f
        assertTrue(luma(out(Look(exposure = 1f), grey, grey, grey)) > grey + 0.1f)
        assertTrue(luma(out(Look(exposure = -1f), grey, grey, grey)) < grey - 0.1f)
        assertTrue(luma(out(Look(shadows = 1f), 0.1f, 0.1f, 0.1f)) > 0.15f)
        assertTrue(luma(out(Look(highlights = -1f), 0.9f, 0.9f, 0.9f)) < 0.82f)
        // contrast spreads the tones apart around the middle
        val c = Look(contrast = 1f)
        assertTrue(luma(out(c, 0.25f, 0.25f, 0.25f)) < 0.25f && luma(out(c, 0.75f, 0.75f, 0.75f)) > 0.75f)
    }

    @Test fun colourSliders() {
        val warm = out(Look(temp = 1f), 0.5f, 0.5f, 0.5f)
        assertTrue(warm[0] > warm[2])
        val mono = out(Look(saturation = -1f), 0.8f, 0.3f, 0.1f)
        assertEquals(mono[0], mono[1], 0.01f); assertEquals(mono[1], mono[2], 0.01f)
        // the mix's red band, darkened, darkens red and leaves blue
        val red = Look().withBand(Band.RED, MixBand(lum = -1f))
        assertTrue(luma(out(red, 0.8f, 0.1f, 0.1f)) < luma(floatArrayOf(0.8f, 0.1f, 0.1f)) - 0.01f)
        val blue = out(red, 0.1f, 0.1f, 0.8f); assertEquals(0.8f, blue[2], 0.02f)
    }

    @Test fun curvesBendTheTones() {
        val lift = Look(curves = Curves(rgb = CurvePoints(listOf(0.5f), listOf(0.7f))))
        assertTrue(out(lift, 0.5f, 0.5f, 0.5f)[0] > 0.65f)
        // end points stay put
        assertEquals(0f, out(lift, 0f, 0f, 0f)[0], 0.01f); assertEquals(1f, out(lift, 1f, 1f, 1f)[0], 0.01f)
    }

    @Test fun presetsMixInByAmount() {
        val presets = Presets { id -> if (id == "p") Preset.OfLook(Look(saturation = -1f)) else null }
        val full = out(Look(preset = "p"), 0.8f, 0.2f, 0.2f, presets)
        assertEquals(full[0], full[1], 0.01f)
        val half = out(Look(preset = "p", presetAmount = 0.5f), 0.8f, 0.2f, 0.2f, presets)
        assertTrue(half[0] > half[1] + 0.1f && half[0] < 0.8f)
        // a preset that names itself doesn't loop forever
        val loop = Presets { Preset.OfLook(Look(preset = "x", exposure = 0.1f)) }
        out(Look(preset = "x"), 0.5f, 0.5f, 0.5f, loop)
    }

    @Test fun cubeFilesRoundTrip() {
        val lut = Lut.of(Look(temp = 0.5f, contrast = 0.3f), size = 9)
        val back = Lut.parseCube(lut.toCube())
        assertNotNull(back); back!!
        assertEquals(9, back.size)
        for (i in lut.data.indices) assertTrue(abs(lut.data[i] - back.data[i]) < 1e-4f)
        // the outputs are colours, kept within 0..1 (DOMAIN names the input's range); a broken file isn't a table
        val scaled = Lut.parseCube("LUT_3D_SIZE 2\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 2 2 2\n" + "0 0 0\n2 0 0\n0 2 0\n2 2 0\n0 0 2\n2 0 2\n0 2 2\n2 2 2\n")!!
        assertEquals(1f, scaled.data[3], 1e-6f)
        assertNull(Lut.parseCube("LUT_3D_SIZE 3\n0 0 0\n"))
        assertNull(Lut.parseCube("not a cube"))
        // nor is one with a value that isn't a real number (it would reach the preview and ffmpeg)
        assertNull(Lut.parseCube("LUT_3D_SIZE 2\n" + "0 0 0\nNaN 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1\n"))
    }

    @Test fun masksFadeWhereTheySay() {
        val linear = Mask("m", "Sky", MaskKind.LINEAR, x1 = 0.5f, y1 = 0f, x2 = 0.5f, y2 = 1f)
        assertEquals(1f, maskWeight(linear, 0.5f, 0f), 1e-4f)
        assertEquals(0f, maskWeight(linear, 0.5f, 1f), 1e-4f)
        assertEquals(0.5f, maskWeight(linear, 0.2f, 0.5f), 1e-4f)
        val radial = Mask("r", "Glow", MaskKind.RADIAL, x1 = 0.5f, y1 = 0.5f, rx = 0.2f, ry = 0.2f, feather = 0.5f)
        assertEquals(1f, maskWeight(radial, 0.5f, 0.5f), 1e-4f)
        assertEquals(0f, maskWeight(radial, 0.9f, 0.5f), 1e-4f)
        assertEquals(1f, maskWeight(radial.copy(invert = true), 0.9f, 0.5f), 1e-4f)
    }

    @Test fun aBorderAndCanvasGoRoundThePhoto() {
        val none = com.jlees.miedits.effects.framedSize(400, 300, com.jlees.miedits.effects.Crop())
        org.junit.Assert.assertArrayEquals(intArrayOf(400, 300, 0, 0), none)
        // 10% of the shorter side each way
        org.junit.Assert.assertArrayEquals(intArrayOf(460, 360, 30, 30), com.jlees.miedits.effects.framedSize(400, 300, com.jlees.miedits.effects.Crop(border = 0.1f)))
        // a square canvas: the landscape photo fitted in the middle, room above and below
        org.junit.Assert.assertArrayEquals(intArrayOf(400, 400, 0, 50), com.jlees.miedits.effects.framedSize(400, 300, com.jlees.miedits.effects.Crop(canvas = 1f)))
        org.junit.Assert.assertTrue(com.jlees.miedits.effects.Crop(border = 0.1f).unframed().isNone)
    }

    @Test fun aReadyMadeLookBringsItsVignetteGrainAndClarity() {
        // a preset's detail isn't in its colour table: every renderer adds it from here
        val noir = com.jlees.miedits.effects.Look(preset = "builtin:noir").withPresetDetail(com.jlees.miedits.effects.Looks)
        assertEquals(-0.35f, noir.vignette, 1e-4f)
        val half = com.jlees.miedits.effects.Look(preset = "builtin:dramatic", presetAmount = 0.5f).withPresetDetail(com.jlees.miedits.effects.Looks)
        assertEquals(0.2f, half.clarity, 1e-4f)
        assertTrue(com.jlees.miedits.effects.Look().withPresetDetail(com.jlees.miedits.effects.Looks).isNone)
    }

    @Test fun warmAndCoolAreVisiblyWarmAndCool() {
        fun mid(id: String) = floatArrayOf(0.5f, 0.5f, 0.5f).also { com.jlees.miedits.effects.Lut.of(com.jlees.miedits.effects.Look(preset = id), com.jlees.miedits.effects.Looks).apply(it) }
        val w = mid("builtin:warm"); val c = mid("builtin:cool")
        assertTrue("warm: ${w.toList()}", w[0] - w[2] > 0.06f)
        assertTrue("cool: ${c.toList()}", c[2] - c[0] > 0.06f)
    }

    @Test fun aSavedLookOnAPresetKeepsItsDetail() {
        // Save as Look on Dramatic: the saved look wears the preset, and the photo keeps Dramatic's clarity
        val presets = Presets { id -> when (id) {
            "dramatic" -> Preset.OfLook(Look(clarity = 0.4f, vignette = -0.3f))
            "mine" -> Preset.OfLook(Look(preset = "dramatic"))
            else -> null
        } }
        val l = Look(preset = "mine").withPresetDetail(presets)
        assertEquals(0.4f, l.clarity, 0.001f); assertEquals(-0.3f, l.vignette, 0.001f)
        // a loop of looks wearing each other stops, two deep
        Look(preset = "x").withPresetDetail(Presets { Preset.OfLook(Look(preset = "x", clarity = 0.1f)) })
        // and it stops where the colour stops (ColourOps, two deep): never a third look's detail without its colour
        val chain = Presets { id -> when (id) {
            "l1" -> Preset.OfLook(Look(preset = "l2")); "l2" -> Preset.OfLook(Look(preset = "l3")); "l3" -> Preset.OfLook(Look(clarity = 0.4f)); else -> null
        } }
        assertEquals(0f, Look(preset = "l1").withPresetDetail(chain).clarity, 0.001f)
    }

    @Test fun screenReadersBrightenTheMidtonesWithOnePoint() {
        val once = midtones(CurvePoints(listOf(0f, 1f), listOf(0f, 1f)), 0.1f)
        assertEquals(listOf(0f, 0.5f, 1f), once.x)
        assertEquals(0.6f, once.y[1], 1e-4f)
        // again: the same point moves, no second one is added; it stops at the top
        val twice = midtones(once, 0.1f)
        assertEquals(3, twice.x.size)
        assertEquals(0.7f, twice.y[1], 1e-4f)
        assertEquals(1f, midtones(twice, 0.5f).y[1], 1e-4f)
    }

    @Test fun slidersAreStrongAtTheirEnds() {
        // +100% should be a lot (you can always go back to 70%): a dark grey goes near black, a dull red turns vivid
        fun out(l: Look, r: Float, g: Float, b: Float) = floatArrayOf(r, g, b).also { ColourOps(l, Presets { null }).apply(it) }
        out(Look(contrast = 1f), 0.25f, 0.25f, 0.25f)[0].let { assertTrue("contrast+ $it", it < 0.1f) }
        out(Look(contrast = -1f), 0.1f, 0.1f, 0.1f)[0].let { assertTrue("contrast- $it", it > 0.35f) }
        val red = out(Look(saturation = 1f), 0.6f, 0.4f, 0.4f)
        assertTrue("chroma ${red[0] - red[1]}", red[0] - red[1] > 0.45f)
        out(Look(temp = 1f), 0.5f, 0.5f, 0.5f).let { it[0] - it[2] }.let { assertTrue("warm $it", it > 0.3f) }
    }

    @Test fun toneSlidersNeverTurnABrighterToneDarker() {
        // at ±100% each one keeps every grey in order (Highlights at -70% turned snow grey and banded when it didn't)
        fun out(l: Look, v: Float) = floatArrayOf(v, v, v).also { ColourOps(l, Presets { null }).apply(it) }[1]
        val looks = listOf(-1f, 1f).flatMap { a -> listOf(Look(highlights = a), Look(shadows = a), Look(whites = a), Look(blacks = a), Look(highlights = a, whites = a), Look(shadows = a, blacks = a)) } +
            // contrast past +50% with them (2·S − y fell at its ends: bright skies banded grey)
            listOf(Look(contrast = 1f, highlights = -1f), Look(contrast = 0.8f, highlights = -0.6f), Look(contrast = 1f, shadows = 0.5f), Look(contrast = 1f, fade = 1f), Look(contrast = 0.7f))
        for (l in looks) {
            var last = -1f
            for (i in 0..200) {
                val y = out(l, i / 200f)
                assertTrue("$l at ${i / 200f}: $y after $last", y >= last - 1e-4f)
                last = y
            }
        }
    }

    @Test fun noSaturationIsGreyEvenWithLessDehaze() {
        // Saturation -100% and Dehaze -100%: grey, not the opposite colour
        val px = floatArrayOf(0.8f, 0.3f, 0.2f).also { ColourOps(Look(saturation = -1f, dehaze = -1f), Presets { null }).apply(it) }
        assertTrue(px.toList().toString(), maxOf(px[0], px[1], px[2]) - minOf(px[0], px[1], px[2]) < 0.01f)
    }

    @Test fun liftedShadowsDontTurnNoiseIntoColour() {
        // a near-black pixel with a little colour noise, shadows lifted all the way: it comes out a dark grey-ish tone,
        // not a vivid blue (its colour was scaled ×10 and more)
        val px = floatArrayOf(0.02f, 0.02f, 0.05f).also { ColourOps(Look(shadows = 1f), Presets { null }).apply(it) }
        val chroma = maxOf(px[0], px[1], px[2]) - minOf(px[0], px[1], px[2])
        assertTrue("chroma $chroma of ${px.toList()}", chroma < 0.12f)
    }

    @Test fun aSlidersValueTypedInBecomesTheValueThatShowsAsIt() {
        val numberIn = { t: String -> com.jlees.miedits.effects.numberIn(t) }
        assertEquals(120.0, numberIn("120%")!!, 0.0); assertEquals(-12.0, numberIn("−12")!!, 0.0); assertEquals(1.5, numberIn("1.5×")!!, 0.0)
        assertEquals(null, numberIn("Off"))
        // a volume shown as a percentage: 150 typed is 1.5; a speed shown as itself; past either end, the end
        val pct = { v: Float -> "${Math.round(v * 100)}%" }
        assertEquals(1.5f, com.jlees.miedits.effects.valueFor(150.0, 0f..2f, pct)!!, 0.01f)
        assertEquals(2f, com.jlees.miedits.effects.valueFor(500.0, 0f..2f, pct)!!, 0f)
        assertEquals(0.25f, com.jlees.miedits.effects.valueFor(0.25, 0.25f..4f) { "${it}×" }!!, 0f)
        assertEquals(2.5f, com.jlees.miedits.effects.valueFor(2.5, 0.25f..4f) { "${Math.round(it * 100) / 100.0}×" }!!, 0.01f)
        // a turn typed past the track (any number of turns): the number itself, not half a degree off it
        val deg = { v: Float -> "${Math.round(v)}°" }
        assertEquals(720f, com.jlees.miedits.effects.valueFor(720.0, -36000f..36000f, deg)!!, 0f)
        assertEquals(-1080f, com.jlees.miedits.effects.valueFor(-1080.0, -36000f..36000f, deg)!!, 0f)
        // shown without a number: nothing to type
        assertEquals(null, com.jlees.miedits.effects.valueFor(1.0, 0f..1f) { "Off" })
    }

    // a Pixel's HLG video made normal as Android's thumbnails and Media3's preview show it: black stays black, the peak
    // is white, greys stay grey and get lighter steadily, HLG's 50% as Media3 gives it (not left as its signal, which
    // looked faded, nor made far brighter, BT.2408's way, 2026-12-16)
    @Test fun hdrToSdrMatchesThePhone() {
        val hlg = Lut.hdrToSdr(pq = false)
        fun at(lut: Lut, v: Float, g: Float = v, b: Float = v) = floatArrayOf(v, g, b).also { lut.apply(it) }
        org.junit.Assert.assertArrayEquals(floatArrayOf(0f, 0f, 0f), at(hlg, 0f), 0.001f)
        org.junit.Assert.assertArrayEquals(floatArrayOf(1f, 1f, 1f), at(hlg, 1f), 0.01f)
        // (read on the table's own points: the photo renderer's trilinear lookup blends in off-grey neighbours; ffmpeg's
        // tetrahedral one, used for this, is exact along the greys)
        val ramp = (0..32).map { at(hlg, it / 32f) }
        assertTrue(ramp.zipWithNext().all { (a, b) -> b[1] >= a[1] } && ramp.all { kotlin.math.abs(it[0] - it[1]) < 0.01f && kotlin.math.abs(it[2] - it[1]) < 0.01f })
        // HLG's 50%: a twelfth of its light, to the 1.0736, then gamma 2.2
        org.junit.Assert.assertEquals(Math.pow(Math.pow(1.0 / 12, 1.0735674018211279), 1 / 2.2).toFloat(), at(hlg, 0.5f)[1], 0.01f)
        // BT.2020's pure green is beyond BT.709's: clipped there, still green
        val green = at(hlg, 0f, 0.8f, 0f)
        assertTrue(green[1] > 0.5f && green[0] < 0.05f && green[2] < 0.05f)
        // PQ: black is black; its 50% (92 nits) a share of SDR's 500
        val pq = Lut.hdrToSdr(pq = true)
        org.junit.Assert.assertEquals(0f, at(pq, 0f)[1], 0.001f)
        org.junit.Assert.assertEquals(Math.pow(92.0 / 500, 1 / 2.2).toFloat(), at(pq, 0.5f)[1], 0.02f)
    }
}
