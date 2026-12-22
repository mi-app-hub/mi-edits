package com.jlees.miedits

import android.graphics.Bitmap
import com.jlees.miedits.effects.*
import com.jlees.miedits.photo.PhotoRender
import com.jlees.miedits.projects.Clip
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The photo engine end to end: every setting the panels offer, each built-in look, every spot-edit start and the
 * border fills change the photo they're drawn on (an effect that silently does nothing is a bug), and drafts are close
 * to the full render.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoEngineTest {
    /** A small photo with darks, mids, lights, colours and fine detail, so every kind of change shows. */
    private val photo: Bitmap = Bitmap.createBitmap(IntArray(96 * 64) { i ->
        val x = i % 96; val y = i / 96
        // a ramp with fine detail on it (a checker), so sharpening and clarity have edges to work on
        val d = if ((x / 3 + y / 3) % 2 == 0) 30 else -30
        val r = (x * 255 / 95 + d).coerceIn(0, 255); val g = (y * 255 / 63 + d).coerceIn(0, 255); val b = ((x + y) * 255 / 158 + d).coerceIn(0, 255)
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }, 96, 64, Bitmap.Config.ARGB_8888)

    private fun render(l: Look = Look(), crop: Crop = Crop(), masks: List<Mask> = emptyList(), draft: Boolean = false) =
        runBlocking { PhotoRender.render(photo, Clip("c", "", "", 0, still = true, look = l, crop = crop, masks = masks), draft = draft) }

    private fun diff(a: Bitmap, b: Bitmap): Double {
        if (a.width != b.width || a.height != b.height) return 255.0
        var sum = 0L
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            sum += kotlin.math.abs(((p shr 16) and 255) - ((q shr 16) and 255)) + kotlin.math.abs(((p shr 8) and 255) - ((q shr 8) and 255)) + kotlin.math.abs((p and 255) - (q and 255))
        }
        return sum.toDouble() / (a.width * a.height * 3)
    }

    @Test fun everySettingChangesThePhoto() {
        val base = render()
        val settings = mapOf(
            "exposure" to Look(exposure = 1f), "contrast" to Look(contrast = 0.6f), "highlights" to Look(highlights = -0.8f),
            "shadows" to Look(shadows = 0.8f), "whites" to Look(whites = 0.8f), "blacks" to Look(blacks = -0.8f),
            "temp" to Look(temp = 0.6f), "tint" to Look(tint = 0.6f), "vibrance" to Look(vibrance = 0.8f), "saturation" to Look(saturation = -0.8f),
            "clarity" to Look(clarity = 0.8f), "texture" to Look(texture = 0.8f), "dehaze" to Look(dehaze = 0.8f), "vignette" to Look(vignette = -0.8f),
            "grain" to Look(grain = 0.8f), "fade" to Look(fade = 0.8f), "sharpen" to Look(sharpen = 1f), "blur" to Look(blur = 0.6f),
            "curve" to Look(curves = Curves(rgb = CurvePoints(listOf(0.5f), listOf(0.75f)))),
            "mix" to Look().withBand(Band.RED, MixBand(sat = -1f)),
            "grading" to Look(grading = Grading(shadows = Tone(200f, 0.8f), highlights = Tone(30f, 0.8f))),
        )
        val dead = settings.filter { (_, l) -> diff(base, render(l)) < 0.5 }.keys
        assertTrue("these change nothing: $dead", dead.isEmpty())
    }

    @Test fun everyBuiltInLookChangesThePhoto() {
        val base = render()
        val dead = BUILT_IN_LOOKS.filter { diff(base, render(Look(preset = it.id))) < 1.0 }.map { it.name }
        assertTrue("these looks change nothing: $dead", dead.isEmpty())
        // and half of one is between none and all of it
        val full = diff(base, render(Look(preset = BUILT_IN_LOOKS[0].id))); val half = diff(base, render(Look(preset = BUILT_IN_LOOKS[0].id, presetAmount = 0.5f)))
        assertTrue("$half of $full", half > 0.2 * full && half < 0.8 * full)
    }

    @Test fun everySpotEditStartShowsAtOnce() {
        val base = render()
        val dead = com.jlees.miedits.photo.SPOT_STARTS.filter { st ->
            val m = st.make("m", 1.5f).let { if (it.kind.painted) it.copy(strokes = listOf(Stroke(listOf(0.3f, 0.5f, 0.7f), listOf(0.5f, 0.5f, 0.5f), 0.2f, 0.5f))) else it }
            // a plain shape starts with no change of its own: give it one
            val mm = if (m.look.isNone) m.copy(look = Look(exposure = 1f)) else m
            diff(base, render(masks = listOf(mm))) < 0.3
        }.map { it.label }
        assertTrue("these spot edits change nothing: $dead", dead.isEmpty())
    }

    @Test fun cropsAndBordersShapeThePicture() {
        val half = render(crop = Crop(right = 0.5f))
        assertTrue(half.width == 48 && half.height == 64)
        for (f in BorderFill.entries) {
            val b = render(crop = Crop(border = 0.2f, fill = f, fillColor = 0xFFFF0000))
            assertTrue("$f: ${b.width}x${b.height}", b.width > 96 && b.height > 64)
        }
        val turned = render(crop = Crop(quarter = 1))
        assertTrue(turned.width == 64 && turned.height == 96)
    }

    @Test fun theBlurBorderIsSmooth() {
        // a real blur: neighbouring pixels of the blurred fill differ only a little (a stretched thumbnail steps in blocks)
        val b = render(crop = Crop(border = 0.3f, fill = BorderFill.BLUR))
        var worst = 0
        for (x in 1 until 20) { val p = b.getPixel(x, 4); val q = b.getPixel(x - 1, 4); worst = maxOf(worst, kotlin.math.abs(((p shr 8) and 255) - ((q shr 8) and 255))) }
        assertTrue("steps of $worst", worst < 24)
    }

    @Test fun draftsAreCloseToTheFullPicture() {
        val l = Look(exposure = 0.5f, temp = 0.4f, saturation = 0.3f, preset = BUILT_IN_LOOKS[3].id)
        assertTrue(diff(render(l), render(l, draft = true)) < 3.0)
    }
}
