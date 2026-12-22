package com.jlees.miedits

import com.jlees.miedits.photo.Models
import com.jlees.miedits.photo.Retouch
import com.jlees.miedits.projects.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Erase, Upscale and the models the photo tools download: their own steps, around the models. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // (org.json is Android's)
class RetouchTest {
    private val PHOTO_MAX = com.jlees.miedits.photo.PHOTO_MAX_EDGE

    @Test fun theAiFillsWindowsCoverTheWholePictureAndGoOutwardFromThePhoto() {
        val r = com.jlees.miedits.photo.Retouch
        // every pixel along a side is in a window, windows overlap, the last is flush with the end
        for (len in listOf(512, 600, 1024, 1536, 1537)) {
            val xs = r.fillWindows(len, 512)
            assertEquals(0, xs.first()); assertEquals(maxOf(0, len - 512), xs.last())
            xs.zipWithNext().forEach { (a, b) -> assertTrue("$len: $xs", b - a in 1..384) }
        }
        // a 4×2 picture, windows 2 across: the left half known (the photo), the right half to fill
        val known = booleanArrayOf(true, true, false, false, true, true, false, false)
        val wins = listOf(0 to 0, 1 to 0, 2 to 0)
        // the window half on the photo goes first (it knows the most of those with anything to fill)
        assertEquals(1 to 0, r.nextFillWindow(known, 4, wins, 2))
        // one pass keeps only a band beside what's known: in a row of 6, the photo at the left, 2 out
        val near = r.nearKnown(floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f), 6, 2)
        assertEquals(listOf(true, true, true, false, false, false), near.take(6))
        // nothing left to fill: done
        assertEquals(null, r.nextFillWindow(BooleanArray(8) { true }, 4, wins, 2))
    }

    @Test fun everyModelIsListedForThisApp() {
        // models/models.json is the list the models release carries: each tool's model, for the format this app's code
        // expects, its file's licence written down, and (where the file is here) its fingerprint and size right
        val dir = listOf("../models", "models").map { java.io.File(it) }.first { it.isDirectory }
        val list = org.json.JSONObject(java.io.File(dir, "models.json").readText())
        val licences = java.io.File(dir, "LICENSES.md").readText()
        for (m in Models.ALL) {
            val e = Models.find(list, m.id, m.format)
            assertTrue("${m.id} isn't listed at format ${m.format}", e != null)
            assertTrue(e!!.file, e.file in licences)
            val f = java.io.File(dir, e.file)
            if (f.exists()) {
                assertEquals(e.file, e.sha256, java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) })
                assertEquals(e.file, e.bytes, f.length())
            }
        }
        assertEquals("https://github.com/mi-app-hub/mi-edits/releases/download/models/", Models.BASE)
    }

    @Test fun theListsNewestEntryForThisFormatIsTheOne() {
        val sha = { c: Char -> c.toString().repeat(64) }
        val list = org.json.JSONObject("""{"models":[
            {"id":"erase","format":1,"file":"a.tflite","sha256":"${sha('a')}","bytes":5},
            {"id":"erase","format":2,"file":"c.tflite","sha256":"${sha('c')}","bytes":5},
            {"id":"erase","format":1,"file":"b.tflite","sha256":"${sha('b')}","bytes":5},
            {"id":"upscale","format":1,"file":"../evil","sha256":"${sha('d')}","bytes":5}]}""")
        // a replaced model: the later entry; a new format is only for apps that understand it
        assertEquals("b.tflite", Models.find(list, "erase", 1)?.file)
        assertEquals("c.tflite", Models.find(list, "erase", 2)?.file)
        assertEquals(null, Models.find(list, "erase", 3))
        // a file name that isn't a plain name is never used
        assertEquals(null, Models.find(list, "upscale", 1))
    }

    @Test fun upscalesPiecesCoverEveryPixelOnce() {
        for ((w, h) in listOf(1 to 1, 100 to 60, 112 to 112, 113 to 300, 1024 to 768)) {
            val seen = IntArray(w * h)
            val step = Retouch.TILE - 2 * Retouch.PAD
            for ((x, y) in Retouch.tiles(w, h)) for (yy in y until minOf(y + step, h)) for (xx in x until minOf(x + step, w)) seen[yy * w + xx]++
            assertTrue("$w×$h", seen.all { it == 1 })
        }
    }

    @Test fun eraseGivesTheModelThePaintedPartAndItsSurroundings() {
        // a small dab in a big photo: 512 round it, centred on it
        assertArrayEquals(intArrayOf(744, 344, 1256, 856), Retouch.eraseRegion(990, 590, 1010, 610, 4000, 3000))
        // a big stroke: twice its size; near an edge: kept inside
        assertArrayEquals(intArrayOf(0, 0, 1200, 1000), Retouch.eraseRegion(0, 0, 600, 500, 4000, 3000))
        // a photo smaller than the model: all of it
        assertArrayEquals(intArrayOf(0, 0, 300, 200), Retouch.eraseRegion(100, 50, 120, 70, 300, 200))
        // a stroke right across: as wide as the photo, never past it
        assertArrayEquals(intArrayOf(0, 1244, 4000, 1756), Retouch.eraseRegion(0, 1400, 4000, 1600, 4000, 3000))
    }

    @Test fun erasesInputAndAnswer() {
        val n = Retouch.ERASE_SIZE * Retouch.ERASE_SIZE
        val px = IntArray(n) { 0xFFFF8000.toInt() }
        val keep = FloatArray(n) { if (it == 0) 0f else 1f }
        val x = Retouch.eraseInput(px, keep)
        // channels first: the mask less a half, then the colours -1..1, nothing where it's painted over
        assertEquals(-0.5f, x[0], 0f); assertEquals(0.5f, x[1], 0f)
        assertEquals(1f, x[n + 1], 1e-3f); assertEquals(0.0039f, x[2 * n + 1], 1e-3f); assertEquals(-1f, x[3 * n + 1], 1e-3f)
        assertEquals(0f, x[n], 0f); assertEquals(0f, x[3 * n], 0f)
        // the answer comes back as the colours it says, opaque
        val out = FloatArray(3 * n).also { it[0] = 1f; it[n] = 0f; it[2 * n] = -1f }
        assertEquals(0xFFFF8000.toInt(), Retouch.erasePixels(out)[0])
    }

    @Test fun anErasedOrUpscaledPictureIsPartOfTheProject() {
        val c = Clip("c", "content://photo/1", "p", 5000, still = true, base = "file:///data/media/Erased 1.jpg", width = 600, height = 400)
        val p = Project("p", "P", Kind.PHOTO, clips = listOf(c), createdAt = 0)
        // drawn instead of the photo, which stays pointed at (Undo goes back to it)
        assertEquals("file:///data/media/Erased 1.jpg", c.picture); assertEquals("content://photo/1", c.copy(base = null).picture)
        assertTrue(c.styled)
        // kept by the cleanup, backed up, found again on another phone, let go with the project
        assertTrue("file:///data/media/Erased 1.jpg" in p.mediaUris()); assertTrue("content://photo/1" in p.mediaUris())
        assertEquals("file:///here/Erased 1.jpg", p.mapUris { it.replace("/data/media/", "/here/") }.clips[0].base)
    }

    @Test fun enhanceEnlargesSmallPhotosAndCleansBigOnesAtTheirSize() {
        // a sharp photo: read as big as it goes (up to 2048), out four times a small one, twice a middling one, a big one its size
        assertEquals(Retouch.EnhancePlan(600, 2400), Retouch.enhancePlan(600))
        assertEquals(Retouch.EnhancePlan(1500, 3000), Retouch.enhancePlan(1500))
        assertEquals(Retouch.EnhancePlan(2048, 3840), Retouch.enhancePlan(3840))
        assertEquals(Retouch.EnhancePlan(2048, PHOTO_MAX), Retouch.enhancePlan(8000)) // never more than 2048 read, 4096 out
        for (l in listOf(1, 640, 1024, 1025, 2048, 2049, 3000, 4096, 12000)) for (blur in listOf(1f, 1.5f, 2.6f, 4f, 9f)) {
            val p = Retouch.enhancePlan(l, blur)
            assertTrue("$l $blur $p", p.read <= 2048 && p.out <= PHOTO_MAX && p.out >= minOf(l, PHOTO_MAX) && p.out <= p.read * Retouch.SCALE)
        }
        // more of the photo kept when it stays its size (texture), less when it's enlarged (the model's edges)
        assertTrue(Retouch.enhanceKeep(bigger = false) > Retouch.enhanceKeep(bigger = true))
    }

    @Test fun aSoftPhotoIsReadSmallerSoTheModelRebuildsItsEdges() {
        // a 3000 px photo blurred about 2 px: read at about a third (its edges look crisp to the model there), out its size
        val soft = Retouch.enhancePlan(3000, blur = 3.1f)
        assertEquals(3000, soft.out); assertTrue("${soft.read}", soft.read in 900..1100)
        // as soft as it gets: a quarter, the model's whole 4× back up
        assertEquals(Retouch.EnhancePlan(750, 3000), Retouch.enhancePlan(3000, blur = 4f))
        // a small soft photo comes out smaller than a sharp one would (detail there is invented, not found), never below its own size
        assertEquals(Retouch.EnhancePlan(400, 1600), Retouch.enhancePlan(800, blur = 2f))
        // the softer it was, the less of it goes back in, but never so little the model's painting shows on its own
        assertTrue(Retouch.enhanceKeep(false, blur = 3f) < Retouch.enhanceKeep(false, blur = 1f))
        for (b in listOf(1f, 2f, 4f, 9f)) assertTrue(Retouch.enhanceKeep(true, b) >= 0.15f && Retouch.enhanceKeep(false, b) >= 0.15f)
    }

    @Test fun anEdgesWidthTellsHowSoftThePhotoIs() {
        // a square of soft and sharp steps (dark to light, across), at several blurs: wider each time
        fun steps(sigma: Double, n: Int = 128) = FloatArray(n * n) { i ->
            val x = i % n; val y = i / n
            // a step every 32 px, alternately up and down, a little texture so it isn't one flat value
            var v = 0.0
            for (e in 16 until n step 32) v += 140.0 / (1 + kotlin.math.exp(-(x - e) / (0.6 * maxOf(sigma, 0.3))))
            (50 + (v % 280).let { if (it > 140) 280 - it else it } + (y % 3)).toFloat()
        }
        val w = listOf(0.3, 1.5, 3.0).map { Retouch.edgeWidth(steps(it), 128) }
        assertTrue(w.toString(), w.all { it != null })
        assertTrue(w.toString(), w[0]!! < w[1]!! && w[1]!! < w[2]!!)
        // a flat square has no edges to tell by
        assertEquals(null, Retouch.edgeWidth(FloatArray(128 * 128) { 120f }, 128))
    }

    @Test fun theGraphicsChipIsUsedOnlyWhenItGivesTheSameAnswer() {
        fun buf(vararg v: Float) = java.nio.ByteBuffer.allocateDirect(v.size * 4).order(java.nio.ByteOrder.nativeOrder()).apply { asFloatBuffer().put(v) }
        assertTrue(com.jlees.miedits.photo.same(buf(0.1f, 0.5f, 0.9f), buf(0.11f, 0.49f, 0.9f), 0.03f))
        assertFalse(com.jlees.miedits.photo.same(buf(0.1f, 0.5f, 0.9f), buf(0.4f, 0.1f, 0.2f), 0.03f))
        assertFalse(com.jlees.miedits.photo.same(buf(0.1f, Float.NaN), buf(0.1f, 0.2f), 0.03f))
        assertFalse(com.jlees.miedits.photo.same(buf(0.1f), buf(0.1f, 0.2f), 0.03f))
    }

    @Test fun eraseHasOneModelAndHighQualitysFilesGo() {
        // High Quality (Big-LaMa) went (the user, 2026-12-20: hardly better, far slower): one Erase model, and the
        // 197 MB a phone downloaded for it is taken off at launch; the other models' files and the list stay
        assertEquals(listOf("select", "erase", "upscale"), Models.ALL.map { it.id })
        val ids = Models.ALL.map { it.id }.toSet()
        assertTrue(Models.retired("erase_hq.tflite", ids)); assertTrue(Models.retired("erase_hq.gpu", ids))
        assertFalse(Models.retired("erase.tflite", ids)); assertFalse(Models.retired("erase.json", ids))
        assertFalse(Models.retired("models.json", ids))
    }
}
