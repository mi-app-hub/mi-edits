package com.jlees.miedits

import com.jlees.miedits.projects.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Overlays' timeline rules, their animation and subtitle files. */
class OverlayTest {
    private val video = Project("p", "V", Kind.VIDEO, clips = listOf(Clip("c", "file:///c.mp4", "c", 20_000)), createdAt = 0)
    private fun text(id: String, start: Long, len: Long = 3000) = Overlay(id, OverlayKind.TEXT, start, len, text = id)

    @Test fun overlaysTakeTheFirstFreeRowAndStayInsideTheEdit() {
        val p = video.addOverlay(text("a", 1000)).addOverlay(text("b", 2000)).addOverlay(text("c", 5000)).addOverlay(text("d", 19_000))
        assertEquals(listOf(0, 1, 0, 0), p.overlays.map { it.layer })
        // never past the end
        assertEquals(1000L, p.overlays.last().lengthMs)
    }

    @Test fun movingOntoAnotherMovesItUpARow() {
        val p = video.addOverlay(text("a", 0)).addOverlay(text("b", 5000)).moveOverlay("b", 1000)
        assertEquals(1, p.overlays.first { it.id == "b" }.layer)
        // moved clear again, it keeps the row it's on
        assertEquals(1, p.moveOverlay("b", 10_000).overlays.first { it.id == "b" }.layer)
    }

    @Test fun trimmingAVideoMovesItsCutAndStopsAtItsFile() {
        val v = Overlay("v", OverlayKind.VIDEO, 2000, 4000, sourceMs = 6000, inMs = 1000)
        val p = video.copy(overlays = listOf(v))
        val s = p.trimOverlayStart("v", 500).overlays.single()
        // its start can't go before its file's start (1s before)
        assertEquals(1000L, s.startMs); assertEquals(0L, s.inMs); assertEquals(5000L, s.lengthMs)
        assertEquals(5000L, p.trimOverlayEnd("v", 20_000).overlays.single().lengthMs)
        // split: the second half's cut starts later in the file
        val parts = p.splitOverlay("v", 3000, "w").overlays
        assertEquals(listOf(1000L, 3000L), parts.map { it.lengthMs }); assertEquals(2000L, parts[1].inMs)
    }

    @Test fun anOverlayDraggedToARowPushesWhatsThereToAFreeOne() {
        // row 0: a (0-2 s) and e (2.5-5.5 s); row 1: b (1-4 s). a dragged up onto b's row: b can't go to row 0 (e's there)
        val p = video.copy(overlays = listOf(text("a", 0, 2000), text("e", 2500), text("b", 1000).copy(layer = 1)))
        val q = p.placeOverlay("a", 0, 1)
        fun layer(id: String) = q.overlays.first { it.id == id }.layer
        assertEquals(1, layer("a")); assertEquals(0, layer("e")); assertEquals(2, layer("b"))
        // no two on one row over the same moment
        q.overlays.forEach { x -> assertTrue(q.overlays.none { y -> y.id != x.id && y.layer == x.layer && y.startMs < x.endMs && x.startMs < y.endMs }) }
        // under every row: the rest move up one
        val under = p.placeOverlay("b", 1000, -1)
        assertEquals(0, under.overlays.first { it.id == "b" }.layer); assertEquals(1, under.overlays.first { it.id == "a" }.layer)
    }

    @Test fun animationsComeOnAndGoOff() {
        val o = text("a", 1000, 2000).copy(animIn = OverlayAnim.RISE, animOut = OverlayAnim.ZOOM)
        assertEquals(0f, o.animAt(1000).alpha, 0.001f)
        assertEquals(RISE_BY, o.animAt(1000).dy, 0.001f)
        val mid = o.animAt(2000); assertEquals(1f, mid.alpha, 0.001f); assertEquals(0f, mid.dy, 0.001f); assertEquals(1f, mid.scale, 0.001f)
        assertEquals(ZOOM_FROM, o.animAt(3000).scale, 0.001f)
        assertEquals(0.5f, o.copy(animIn = OverlayAnim.NONE, opacity = 0.5f).animAt(1000).alpha, 0.001f)
    }

    @Test fun subtitleFilesBecomeCaptions() {
        val srt = "﻿1\r\n00:00:01,000 --> 00:00:02,500\r\nHello <i>there</i>\r\n\r\n2\n00:00:03.2 --> 00:00:04,000\nTwo\nlines\n\nbroken\n"
        val c = parseSrt(srt)
        assertEquals(listOf(Triple(1000L, 2500L, "Hello there"), Triple(3200L, 4000L, "Two\nlines")), c)
        var n = 0
        val p = video.addOverlay(text("a", 0)).addCaptions(c) { "cap${n++}" }
        assertEquals(2, p.overlays.count { it.caption })
        assertTrue(p.overlays.filter { it.caption }.all { it.layer == 1 && it.y > 0.8f })
    }

    @Test fun aVideosSpeedRunsItsFileFasterAndItsEdgesFollow() {
        val v = Overlay("v", OverlayKind.VIDEO, 2000, 4000, sourceMs = 10_000, inMs = 1000)
        // twice as fast: the same 4s of its file over 2s of the timeline
        val fast = video.copy(overlays = listOf(v)).setOverlaySpeed("v", 2f).overlays.single()
        assertEquals(2000L, fast.lengthMs); assertEquals(4000L, fast.sourceLength)
        assertEquals(1000L + 2000L, fast.sourceAt(3000)) // a second in: two seconds into its stretch of file
        // slower: longer, never past its file's end (9s left at half speed is 18s, its 4s stretch is 8s)
        assertEquals(8000L, video.copy(overlays = listOf(v)).setOverlaySpeed("v", 0.5f).overlays.single().lengthMs)
        // its end stops at its file's end, measured at its speed: 9s of file left is 4.5s at 2×
        assertEquals(4500L, video.copy(overlays = listOf(fast)).trimOverlayEnd("v", 20_000).overlays.single().lengthMs)
        // split: the second half starts where the file is at the split
        val parts = video.copy(overlays = listOf(fast)).splitOverlay("v", 3000, "w").overlays
        assertEquals(3000L, parts.first { it.id == "w" }.inMs)
    }

    @Test fun aCroppedVideoTakesItsKeptPartsShapeEverywhere() {
        val v = Overlay("v", OverlayKind.VIDEO, 0, 3000, width = 1920, height = 1080, sourceMs = 3000, size = 0.5f,
            crop = com.jlees.miedits.effects.Crop(left = 0.25f, right = 0.75f))
        assertEquals(960f / 1080f, v.pictureAspect!!, 0.001f)
        val (pw, ph) = com.jlees.miedits.export.overlayPixels(v, 1080)
        assertEquals(540, pw); assertEquals(Math.round(540 / (960f / 1080f) / 2) * 2, ph)
        // the export cuts it to its kept part and plays it at its speed
        val plan = com.jlees.miedits.export.exportPlan(video.copy(overlays = listOf(v.copy(speed = 2f))), com.jlees.miedits.export.ExportOptions(), { it }, "o.mp4")
        val g = plan.args[plan.args.indexOf("-filter_complex") + 1]
        assertTrue(g, g.contains("crop=iw*0.5:ih*1:iw*0.25:ih*0") && g.contains("setpts=(PTS-STARTPTS)/2"))
    }

    @Test fun cropModeZoomsAndMovesFromWhereItIs() {
        fun near(want: FloatArray, got: FloatArray) = want.indices.forEach { assertEquals("${got.toList()}", want[it], got[it], 0.001f) }
        // the whole picture kept; zoomed in twice: the middle half
        val z = keptZoomed(floatArrayOf(0f, 0f, 1f, 1f), 2f)
        near(floatArrayOf(0.25f, 0.25f, 0.5f, 0.5f), z)
        // the picture moved right a fifth of the part: the part moves left in it
        val p = keptPanned(z, 0.2f, 0f)
        near(floatArrayOf(0.15f, 0.25f, 0.5f, 0.5f), p)
        // a finger left down after the pinch carries on from there, its zoom kept (2026-12-20: it went back to how it began)
        near(floatArrayOf(0.05f, 0.25f, 0.5f, 0.5f), keptPanned(p, 0.2f, 0f))
        // never past the picture, never zoomed out past it, never under the least
        near(floatArrayOf(0f, 0.25f, 0.5f, 0.5f), keptPanned(p, 5f, 0f))
        near(floatArrayOf(0f, 0f, 1f, 1f), keptZoomed(z, 0.1f))
        assertEquals(0.1f, keptZoomed(z, 100f)[2], 0.001f)
        // a wide part keeps its shape
        val wide = keptZoomed(floatArrayOf(0f, 0.25f, 1f, 0.5f), 2f)
        assertEquals(2f, wide[2] / wide[3], 0.001f)
    }

    @Test fun aTurnSlidersTrackGoesOnRound() {
        assertEquals(-180f..180f, turnTrack(0f)); assertEquals(-180f..180f, turnTrack(179f))
        assertEquals(540f..900f, turnTrack(725f)); assertEquals(-540f..-180f, turnTrack(-400f))
        // any turn sits within its track
        listOf(-1000f, -181f, 0f, 181f, 359f, 7200f).forEach { r -> assertTrue("$r", r in turnTrack(r)) }
    }
}
