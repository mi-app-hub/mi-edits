package com.jlees.miedits

import android.graphics.Bitmap
import com.jlees.miedits.effects.Crop
import com.jlees.miedits.effects.flippedAsSeen
import com.jlees.miedits.effects.flippedVerticallyAsSeen
import com.jlees.miedits.effects.mirroredAsSeen
import com.jlees.miedits.effects.upsideDownAsSeen
import com.jlees.miedits.effects.Look
import com.jlees.miedits.effects.Mask
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.photo.PhotoRender
import com.jlees.miedits.projects.Clip
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The photo renderer: a mask changes only where it is; a crop keeps the part asked for. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoRenderTest {
    private fun grey(w: Int, h: Int) = Bitmap.createBitmap(IntArray(w * h) { 0xFF808080.toInt() }, w, h, Bitmap.Config.ARGB_8888)
    private fun red(b: Bitmap, x: Int, y: Int) = (b.getPixel(x, y) shr 16) and 255
    private val clip = Clip("c", "file:///p.jpg", "p", 0, still = true, width = 120, height = 80)

    @Test fun aMaskChangesOnlyWhereItIs() = runBlocking {
        val m = Mask("m", "Glow", MaskKind.RADIAL, x1 = 0.5f, y1 = 0.5f, rx = 0.2f, ry = 0.2f, look = Look(exposure = -1f))
        val out = PhotoRender.render(grey(120, 80), clip.copy(masks = listOf(m)))
        assertTrue("the middle darkens: ${red(out, 60, 40)}", red(out, 60, 40) < 0x80 - 15)
        assertEquals(0x80.toFloat(), red(out, 5, 5).toFloat(), 2f)
    }

    @Test fun aCropKeepsThePartAskedFor() = runBlocking {
        val out = PhotoRender.render(grey(120, 80), clip.copy(crop = Crop(left = 0.25f, right = 0.75f)))
        assertEquals(60, out.width); assertEquals(80, out.height)
    }

    @Test fun flippingATurnedPhotoMirrorsItAsSeen() = runBlocking {
        // red on the left: turned a quarter clockwise, the red is along the top; mirrored left to right as seen, it
        // stays along the top (the old flip mirrored before the turn and put it at the bottom)
        val half = Bitmap.createBitmap(IntArray(120 * 80) { i -> if (i % 120 < 60) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }, 120, 80, Bitmap.Config.ARGB_8888)
        val turned = Crop(quarter = 1)
        val out = PhotoRender.render(half, clip.copy(crop = turned.flippedAsSeen()))
        assertEquals(80, out.width)
        assertTrue("red at the top: ${red(out, 40, 8)}", red(out, 40, 8) > 200)
        assertTrue("blue at the bottom: ${red(out, 40, 112)}", red(out, 40, 112) < 50)
        // and the tilt mirrors with it
        assertEquals(-5f, Crop(straighten = 5f).flippedAsSeen().straighten)
        // and so does what's cropped: the left part kept becomes the right part
        Crop(left = 0.1f, right = 0.6f).flippedAsSeen().let { assertEquals(0.4f, it.left, 1e-4f); assertEquals(0.9f, it.right, 1e-4f) }
    }

    @Test fun oldStillsAreTrimmed() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = java.io.File(ctx.cacheDir, "stills").apply { deleteRecursively(); mkdirs() }
        val now = System.currentTimeMillis()
        val old = java.io.File(dir, "old.jpg").apply { writeText("x"); setLastModified(now - 8L * 24 * 3600 * 1000) }
        val fresh = java.io.File(dir, "fresh.jpg").apply { writeText("y"); setLastModified(now) }
        PhotoRender.trimStills(ctx, now)
        assertTrue(!old.exists()); assertTrue(fresh.exists())
    }

    @Test fun aSpotEditBlursOnlyWhereItIs() = runBlocking {
        // fine black and white stripes; an oval spot edit on the left half blurs them there, the right half stays sharp
        val stripes = Bitmap.createBitmap(IntArray(120 * 80) { i -> if ((i % 120) % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }, 120, 80, Bitmap.Config.ARGB_8888)
        val spot = Mask("m", "Blur", MaskKind.RADIAL, x1 = 0.25f, y1 = 0.5f, rx = 0.2f, ry = 0.4f, feather = 0.05f, look = Look(blur = 1f))
        val out = PhotoRender.render(stripes, clip.copy(masks = listOf(spot)))
        fun contrast(x: Int) = kotlin.math.abs(red(out, x, 40) - red(out, x + 1, 40))
        assertTrue("blurred inside: ${contrast(30)}", contrast(30) < 80)
        assertTrue("sharp outside: ${contrast(100)}", contrast(100) > 200)
    }

    @Test fun aFoundSubjectChangesOnlyWhatWasFound() = runBlocking {
        // the found mask: the left half of the picture
        val f = java.io.File.createTempFile("subject", ".png")
        f.outputStream().use { Bitmap.createBitmap(IntArray(120 * 80) { i -> if (i % 120 < 60) 0xFF000000.toInt() else 0 }, 120, 80, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val spot = Mask("m", "Subject", MaskKind.SUBJECT, image = android.net.Uri.fromFile(f).toString(), look = Look(exposure = 2f))
        val out = PhotoRender.render(grey(120, 80), clip.copy(masks = listOf(spot)))
        assertTrue("brighter where found: ${red(out, 20, 40)}", red(out, 20, 40) > 0xC0)
        assertEquals(0x80.toFloat(), red(out, 100, 40).toFloat(), 2f)
        // Select Background: the same, turned round
        val bg = PhotoRender.render(grey(120, 80), clip.copy(masks = listOf(spot.copy(invert = true))))
        assertEquals(0x80.toFloat(), red(bg, 20, 40).toFloat(), 2f)
        assertTrue(red(bg, 100, 40) > 0xC0)
    }

    @Test fun aBlurredBackgroundTakesNoneOfTheSubject() = runBlocking {
        // white subject on the left, black background on the right; the background blurred hard
        val pic = Bitmap.createBitmap(IntArray(120 * 80) { i -> if (i % 120 < 60) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }, 120, 80, Bitmap.Config.ARGB_8888)
        val f = java.io.File.createTempFile("background", ".png")
        f.outputStream().use { Bitmap.createBitmap(IntArray(120 * 80) { i -> if (i % 120 >= 60) 0xFF000000.toInt() else 0 }, 120, 80, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val bg = Mask("m", "Background", MaskKind.SUBJECT, image = android.net.Uri.fromFile(f).toString(), look = Look(blur = 1f))
        val out = PhotoRender.render(pic, clip.copy(masks = listOf(bg)))
        // just past the subject's edge the background is still black: no white glow blurred into it
        assertTrue("no glow: ${red(out, 66, 40)}", red(out, 66, 40) < 40)
        assertTrue("the subject stays white: ${red(out, 30, 40)}", red(out, 30, 40) > 240)
    }

    @Test fun aStraightenedCropIsWhatTheFrameShows() = runBlocking {
        // the frame is drawn over the whole photo straightened; the export straightened about the kept part's own middle
        // and missed it by up to a tenth. Now the left half kept is the left half of the straightened whole
        val w = 200; val h = 120
        val pic = Bitmap.createBitmap(IntArray(w * h) { i -> val x = i % w; val y = i / w; (0xFF shl 24) or ((x * 255 / w) shl 16) or ((y * 255 / h) shl 8) }, w, h, Bitmap.Config.ARGB_8888)
        val c = Clip("c", "file:///p.jpg", "p", 0, still = true, width = w, height = h)
        val whole = PhotoRender.render(pic, c.copy(crop = Crop(straighten = 10f)))
        val half = PhotoRender.render(pic, c.copy(crop = Crop(straighten = 10f, right = 0.5f)))
        assertEquals(whole.width / 2, half.width)
        for ((x, y) in listOf(10 to 10, 50 to 60, 90 to 100)) {
            val a = whole.getPixel(x, y); val b = half.getPixel(x, y)
            assertEquals("red at $x,$y", (a shr 16) and 255, (b shr 16) and 255, 6)
            assertEquals("green at $x,$y", (a shr 8) and 255, (b shr 8) and 255, 6)
        }
    }

    private fun assertEquals(msg: String, a: Int, b: Int, tol: Int) = assertTrue("$msg: $a vs $b", kotlin.math.abs(a - b) <= tol)

    @Test fun anExportIsTheSizeItsChipSays() {
        // read at the export's size before cropping, a half-cropped photo saved at half what its chip said
        val half = Crop(left = 0.25f, right = 0.75f, top = 0.25f, bottom = 0.75f)
        assertEquals(2000 to 1500, com.jlees.miedits.photo.photoExportSize(2048, 4000, 3000, half))
        assertEquals(4096, com.jlees.miedits.photo.exportReadEdge(2048, 4000, 3000, half))
        // never read past the most a photo is read at: a huge photo's Full Size says what it'll really be
        val (fw, fh) = com.jlees.miedits.photo.photoExportSize(com.jlees.miedits.photo.PHOTO_MAX_EDGE, 8000, 6000, half)
        assertEquals(com.jlees.miedits.photo.PHOTO_MAX_EDGE / 2, fw); assertEquals(com.jlees.miedits.photo.PHOTO_MAX_EDGE * 3 / 8, fh)
        // uncropped, as before
        assertEquals(2048 to 1536, com.jlees.miedits.photo.photoExportSize(2048, 4000, 3000, Crop()))
    }

    @Test fun aTinyPhotoCanBeEnhanced() {
        // its blur was measured in squares bigger than the photo: Enhance always failed under 32 px
        assertEquals(1f, com.jlees.miedits.photo.Retouch.blurOf(grey(3, 3)), 0f)
        com.jlees.miedits.photo.Retouch.blurOf(grey(20, 14))
    }

    @Test fun flipTurnsThePhotoUpsideDownAsSeen() = runBlocking {
        // red along the top: Flip puts it along the bottom, turned or not (a quarter turn flips its other flag)
        val top = Bitmap.createBitmap(IntArray(120 * 80) { i -> if (i / 120 < 40) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }, 120, 80, Bitmap.Config.ARGB_8888)
        val flat = PhotoRender.render(top, clip.copy(crop = Crop().flippedVerticallyAsSeen()))
        assertTrue("red at the bottom: ${red(flat, 60, 75)}", red(flat, 60, 75) > 200)
        assertTrue("blue at the top: ${red(flat, 60, 5)}", red(flat, 60, 5) < 50)
        // turned a quarter, the red runs down the right; flipped as seen it stays on the right (only top and bottom swap)
        val turned = PhotoRender.render(top, clip.copy(crop = Crop(quarter = 1)))
        val turnedFlipped = PhotoRender.render(top, clip.copy(crop = Crop(quarter = 1).flippedVerticallyAsSeen()))
        assertEquals(red(turned, 75, 5), red(turnedFlipped, 75, 115))
        // twice is none; its tile's ring is Flip's alone, Mirror's its own
        val once = Crop(straighten = 4f, top = 0.1f, bottom = 0.7f, keystone = listOf(0.1f, 0.05f, 1f, 0f, 1f, 1f, 0f, 0.9f)).flippedVerticallyAsSeen()
        assertEquals(-4f, once.straighten); assertEquals(0.3f, once.top, 1e-5f); assertEquals(0.9f, once.bottom, 1e-5f)
        assertEquals(listOf(0f, 0.1f, 1f, 0f, 1f, 1f, 0.1f, 0.95f), once.keystone.map { Math.round(it * 100) / 100f })
        val back = once.flippedVerticallyAsSeen()
        assertEquals(0.1f, back.top, 1e-5f); assertEquals(0.05f, back.keystone[1], 1e-5f)
        assertTrue(once.upsideDownAsSeen && !once.mirroredAsSeen)
        assertTrue(Crop(quarter = 1).flippedVerticallyAsSeen().upsideDownAsSeen)
    }

    @Test fun onlyRealTransparencyMakesEnhanceKeepIt() {
        // a PNG's alpha channel with nothing see-through (a screenshot) was saved as a PNG four times the size
        val opaque = Bitmap.createBitmap(IntArray(16) { 0xFF336699.toInt() }, 4, 4, Bitmap.Config.ARGB_8888)
        val cut = Bitmap.createBitmap(IntArray(16) { i -> if (i == 5) 0x00000000 else 0xFF336699.toInt() }, 4, 4, Bitmap.Config.ARGB_8888)
        assertTrue(opaque.hasAlpha())
        org.junit.Assert.assertFalse(com.jlees.miedits.photo.Retouch.seeThroughPixels(opaque))
        assertTrue(com.jlees.miedits.photo.Retouch.seeThroughPixels(cut))
    }
}
