package com.jlees.miedits

import com.jlees.miedits.export.keyExpr
import com.jlees.miedits.projects.*
import org.junit.Assert.*
import org.junit.Test

class KeyframesTest {
    private val two = listOf(Keyframe(1000, mapOf(Prop.X to 0f)), Keyframe(3000, mapOf(Prop.X to 1f)))

    @Test fun aCurveHoldsItsEndsAndEasesBetween() {
        assertEquals(0f, two.valueAt(Prop.X, 0, 9f), 1e-6f)      // before the first: the first's
        assertEquals(1f, two.valueAt(Prop.X, 5000, 9f), 1e-6f)   // after the last: the last's
        assertEquals(0.5f, two.valueAt(Prop.X, 2000, 9f), 1e-6f) // smooth is symmetric: half way at half time
        assertTrue(two.valueAt(Prop.X, 1500, 9f) < 0.25f)        // ...and slow to leave
        assertEquals(0.25f, two.map { it.copy(ease = Ease.LINEAR) }.valueAt(Prop.X, 1500, 9f), 1e-6f)
        assertEquals(0f, two.map { it.copy(ease = Ease.HOLD) }.valueAt(Prop.X, 2999, 9f), 1e-6f)
        assertEquals(9f, two.valueAt(Prop.Y, 2000, 9f), 1e-6f)  // a property no keyframe sets: the item's own
    }

    @Test fun aTurnPastAWholeTurnSpinsRoundBetweenKeyframes() {
        // 0° to 720° (the user, 2026-12-20: spin something between two keyframes): twice round, never the short way
        val spin = listOf(Keyframe(0, mapOf(Prop.ROTATION to 0f), Ease.LINEAR), Keyframe(2000, mapOf(Prop.ROTATION to 720f)))
        assertEquals(360f, spin.valueAt(Prop.ROTATION, 1000, 0f), 1e-3f)
        assertEquals(180f, spin.valueAt(Prop.ROTATION, 500, 0f), 1e-3f)
    }

    @Test fun settingAtAKeyframeChangesItAndElsewhereAddsOne() {
        val k = two.set(1010, mapOf(Prop.X to 0.3f, Prop.Y to 0.4f)) // within a frame: the same keyframe
        assertEquals(2, k.size); assertEquals(mapOf(Prop.X to 0.3f, Prop.Y to 0.4f), k[0].values)
        val k2 = two.set(2000, mapOf(Prop.X to 0.9f))
        assertEquals(listOf(1000L, 2000L, 3000L), k2.map { it.at })
        assertEquals(two, two.set(2000, mapOf(Prop.X to 0.9f)).without(2000))
    }

    @Test fun aFramedClipAnimatesOnceItHasAKeyframeAndStopsWithoutJumping() {
        val c = Clip("a", "file:///a.mp4", "a", sourceMs = 10_000, place = Placement(scale = 2f))
        // no keyframes: an edit changes its framing for the whole clip
        assertEquals(1.5f, c.placedAt(4000) { it.copy(scale = 1.5f) }.place.scale)
        // one keyframe, then an edit elsewhere: a second keyframe there; the first holds where it was set
        val k = c.toggleKey(1000).placedAt(4000) { it.copy(scale = 3f) }
        assertEquals(2, k.keys.size)
        assertEquals(2f, k.placeAt(500).scale); assertEquals(3f, k.placeAt(5000).scale)
        // the last keyframe taken away leaves it as that one had it
        val one = k.toggleKey(1000)
        assertEquals(3f, one.toggleKey(4000).let { assertTrue(it.keys.isEmpty()); it.place.scale })
    }

    @Test fun splittingOrTrimmingNeverMovesAKeyframe() {
        val c = Clip("a", "file:///a.mp4", "a", sourceMs = 10_000, outMs = 10_000, keys = two)
        val p = Project("p", "P", Kind.VIDEO, clips = listOf(c), createdAt = 0)
        val before = (0L..10_000L step 250).map { p.clipPlaceAt("a", it)!!.x }
        val split = p.splitAt(2000, "b")
        val after = (0L..10_000L step 250).map { t -> split.clipPlaceAt(split.clips[split.clipIndexAt(t).coerceAtLeast(0)].id, t)!!.x }
        assertEquals(before, after) // the cut is seamless: both halves keep the one curve
        // an overlay's start trimmed: its keyframes stay at the same moments on the timeline
        val o = Overlay("o", OverlayKind.TEXT, 1000, 4000, text = "Hi").toggleKey(1500).placedAt(3000) { copy(x = 0.9f) }
        val q = Project("q", "Q", Kind.VIDEO, overlays = listOf(o), createdAt = 0)
        assertEquals(listOf(1500L, 3000L), q.keyMoments("o"))
        assertEquals(listOf(1500L, 3000L), q.trimOverlayStart("o", 1200).keyMoments("o"))
        assertEquals(listOf(3000L), q.splitOverlay("o", 2000, "o2").keyMoments("o2").filter { it >= 2000 })
    }

    @Test fun theExportFollowsTheSameCurve() {
        for (ease in Ease.entries) {
            val keys = listOf(Keyframe(500, mapOf(Prop.SCALE to 1f), ease), Keyframe(1500, mapOf(Prop.SCALE to 2.5f), ease), Keyframe(2500, mapOf(Prop.SCALE to 0.5f)))
            val e = keyExpr(keys, Prop.SCALE, 7f) { it / 1000.0 }
            for (ms in 0L..3000L step 37) assertEquals("$ease at $ms", keys.valueAt(Prop.SCALE, ms, 7f).toDouble(), Expr(e).at(ms / 1000.0), 0.002)
        }
        assertEquals(7.0, Expr(keyExpr(emptyList(), Prop.X, 7f) { 0.0 }).at(1.0), 1e-9)
    }

    /** Just enough of ffmpeg's expression language to check ours: numbers, t, + - * /, if, lt, clip. */
    private class Expr(val s: String) {
        var i = 0; var t = 0.0
        fun at(t: Double): Double { this.t = t; i = 0; return sum().also { assertEquals(s.length, i) } }
        fun sum(): Double { var v = prod(); while (i < s.length && s[i] in "+-") { val op = s[i++]; val r = prod(); v = if (op == '+') v + r else v - r }; return v }
        fun prod(): Double { var v = unary(); while (i < s.length && s[i] in "*/") { val op = s[i++]; val r = unary(); v = if (op == '*') v * r else v / r }; return v }
        fun unary(): Double = if (s[i] == '-') { i++; -unary() } else atom()
        fun atom(): Double {
            if (s[i] == '(') { i++; val v = sum(); i++; return v }
            val name = Regex("[a-z]+").find(s, i)?.takeIf { it.range.first == i }?.value
            if (name == "t") { i++; return t }
            if (name != null) {
                i += name.length + 1
                val args = mutableListOf(sum()); while (s[i] == ',') { i++; args += sum() }; i++
                return when (name) {
                    "if" -> if (args[0] != 0.0) args[1] else args[2]
                    "lt" -> if (args[0] < args[1]) 1.0 else 0.0
                    "clip" -> args[0].coerceIn(args[1], args[2])
                    else -> error(name)
                }
            }
            val m = Regex("[0-9.]+").find(s, i)!!; i = m.range.last + 1; return m.value.toDouble()
        }
    }

    // a keyframe dragged along the timeline moves in time, never past its neighbours or off its clip, one edit
    @Test fun aKeyframeMovesInTimeBetweenItsNeighbours() {
        val three = two + Keyframe(5000, mapOf(Prop.X to 0.5f))
        assertEquals(listOf(1000L, 2000L, 5000L), three.moved(3000, 2000)!!.first.map { it.at })
        // not past the one before or after (a frame's room kept)
        assertEquals(1000L + KEY_NEAR_MS + 1, three.moved(3000, 0)!!.second)
        assertEquals(5000L - KEY_NEAR_MS - 1, three.moved(3000, 9000)!!.second)
        assertEquals(null, three.moved(4000, 4500)) // none there
        // in a project: timeline times, a clip at 2x after a 1 s clip (its own time = 2 per timeline ms, from its in)
        val a = Clip("a", "file:///a.mp4", "a", 9000, outMs = 1000)
        val b = Clip("b", "file:///b.mp4", "b", 9000, outMs = 4000, speed = 2f, keys = listOf(Keyframe(1000, mapOf(Prop.SCALE to 1f)), Keyframe(3000, mapOf(Prop.SCALE to 2f))))
        val p = Project("p", "V", Kind.VIDEO, clips = listOf(a, b), createdAt = 0)
        assertEquals(listOf(1500L, 2500L), p.keyMoments("b"))
        val (moved, landed) = p.moveKey("b", 2500, 2000)!!
        assertEquals(2000L, landed)
        assertEquals(listOf(1500L, 2000L), moved.keyMoments("b"))
        // kept on its clip: dragged past its end, it stops at the end
        assertEquals(3000L, p.moveKey("b", 2500, 9000)!!.second)
    }

    // a smooth join: the last keyframe before the cut and the first after are one stretch of one curve, whichever clip
    // shows it, so a zoom carries on across the cut without a jump; off, each clip keeps its own (2026-12-16)
    @Test fun aSmoothJoinCarriesTheFramingAcrossTheCut() {
        // a: 0..2000, its last keyframe (scale 1) at 1000; b: 2000..4000, its first (scale 3) at 3000 on the timeline
        val a = Clip("a", "file:///a.mp4", "a", 9000, outMs = 2000, keys = listOf(Keyframe(1000, mapOf(Prop.SCALE to 1f), Ease.LINEAR)))
        val b = Clip("b", "file:///b.mp4", "b", 9000, inMs = 500, outMs = 2500, keys = listOf(Keyframe(1500, mapOf(Prop.SCALE to 3f))))
        val off = Project("p", "V", Kind.VIDEO, clips = listOf(a, b), createdAt = 0)
        val on = off.copy(clips = listOf(a.copy(linkNext = true), b))
        // separate: a holds 1 to its end, b holds 3 from its start: a jump at the cut
        assertEquals(1f, off.clipPlaceAt("a", 1999)!!.scale, 0.001f)
        assertEquals(3f, off.clipPlaceAt("b", 2000)!!.scale, 0.001f)
        // smooth: halfway from 1000 to 3000 is the cut, 2 on both sides of it; a quarter of the way, 1.5 on a
        assertEquals(2f, on.clipPlaceAt("a", 1999)!!.scale, 0.01f)
        assertEquals(2f, on.clipPlaceAt("b", 2000)!!.scale, 0.01f)
        assertEquals(1.5f, on.clipPlaceAt("a", 1500)!!.scale, 0.01f)
        assertEquals(2.5f, on.clipPlaceAt("b", 2500)!!.scale, 0.01f)
        // the clips' own keyframes are untouched (edits write those); the export draws the joined ones
        assertEquals(1, on.clips[0].keys.size)
        assertEquals(2, on.withLinkedKeys().clips[0].keys.size)
        // the export's expressions follow the joined curve too, b's borrowed keyframe before its own start included
        for (i in 0..1) {
            val c = on.withLinkedKeys().clips[i]; val start = on.clipStarts()[i]
            val e = keyExpr(c.keys, Prop.SCALE, 1f) { at -> (at - c.inMs) / c.speed / 1000.0 }
            for (t in start until start + c.length() step 97) assertEquals(on.clipPlaceAt(c.id, t)!!.scale.toDouble(), Expr(e).at((t - start) / 1000.0), 0.002)
        }
        // a neighbour without keyframes: nothing to join
        assertEquals(1, on.copy(clips = listOf(a.copy(linkNext = true), b.copy(keys = emptyList()))).framingKeys(0).size)
    }

    @Test fun aFramingSliderChangesOnlyItsOwnSettingOnASmoothlyJoinedClip() {
        // a turns 0 at 1000; b 90 at its own 1500 (3000 on the timeline); joined, a shows 22.5 at 1500, its own curve 0
        val a = Clip("a", "file:///a.mp4", "a", 9000, outMs = 2000, linkNext = true,
            keys = listOf(Keyframe(1000, mapOf(Prop.SCALE to 1f, Prop.ROTATION to 0f), Ease.LINEAR)))
        val b = Clip("b", "file:///b.mp4", "b", 9000, inMs = 500, outMs = 2500, keys = listOf(Keyframe(1500, mapOf(Prop.SCALE to 1f, Prop.ROTATION to 90f))))
        val p = Project("p", "V", Kind.VIDEO, clips = listOf(a, b), createdAt = 0)
        val before = p.clipPlaceAt("a", 1500)!!
        assertEquals(22.5f, before.rotation, 0.01f)
        // Zoom moved: the zoom changes, the turn showing stays (the user, 2026-12-20: the other slider moved)
        val zoomed = p.placeClipAt("a", 1500) { it.copy(scale = 2f) }.clipPlaceAt("a", 1500)!!
        assertEquals(2f, zoomed.scale, 0.001f)
        assertEquals(before.rotation, zoomed.rotation, 0.01f)
        assertEquals(before.x, zoomed.x, 0.001f); assertEquals(before.y, zoomed.y, 0.001f)
        // Turn moved: the zoom showing stays
        val turned = p.placeClipAt("a", 1500) { it.copy(rotation = 45f) }.clipPlaceAt("a", 1500)!!
        assertEquals(45f, turned.rotation, 0.01f); assertEquals(before.scale, turned.scale, 0.001f)
        // without keyframes, the clip's own framing
        val plain = Project("q", "V", Kind.VIDEO, clips = listOf(Clip("c", "file:///c.mp4", "c", 4000, place = Placement(rotation = 30f))), createdAt = 0)
        assertEquals(Placement(scale = 2f, rotation = 30f), plain.placeClipAt("c", 100) { it.copy(scale = 2f) }.clips[0].place)
    }

    @Test fun aPictureZoomedFarInCanBeMovedToItsEdges() {
        // at 8x its top edge is 4 frames up from its middle: moved there, it isn't stopped at a fixed 1.5
        val far = Placement(scale = 8f).moved(1f, 0f, 3.5f, 0f)
        org.junit.Assert.assertEquals(3.5f, far.y, 0.0001f)
        // and not past half of it and half a frame more; at its own size, as before
        org.junit.Assert.assertEquals(4.5f, Placement(scale = 8f).moved(1f, 0f, 9f, 0f).y, 0.0001f)
        org.junit.Assert.assertEquals(1.5f, Placement().moved(1f, 3f, 0f, 0f).x, 0.0001f)
    }
}
