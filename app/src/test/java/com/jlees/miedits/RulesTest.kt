package com.jlees.miedits

import com.jlees.miedits.export.*
import com.jlees.miedits.projects.*
import com.jlees.miedits.media.MediaInfo
import com.jlees.miedits.effects.withAmount
import com.jlees.miedits.effects.upgraded
import com.jlees.miedits.effects.turnedOn
import com.jlees.miedits.effects.isOn
import com.jlees.miedits.effects.amountOf
import com.jlees.miedits.effects.fromBefore
import com.jlees.miedits.effects.toLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val day = 86_400_000L
    private fun p(id: String, name: String = id, edited: Long = 0, deleted: Long? = null, kind: Kind = Kind.VIDEO) =
        Project(id, name, kind, createdAt = 0, editedAt = edited, deletedAt = deleted)

    @Test fun homeShowsLiveProjectsNewestFirst() {
        val all = listOf(p("a", edited = 1), p("b", edited = 3), p("c", deleted = 5), p("d", "Beach", edited = 2), p("e", edited = 4, kind = Kind.AUDIO))
        assertEquals(listOf("e", "b", "d", "a"), visibleProjects(all, "").map { it.id })
        assertEquals(listOf("d"), visibleProjects(all, "bea").map { it.id })
        // one kind only
        assertEquals(listOf("e"), visibleProjects(all, "", Kind.AUDIO).map { it.id })
        assertEquals(listOf("b", "d", "a"), visibleProjects(all, "", Kind.VIDEO).map { it.id })
        assertEquals(listOf("c"), trashed(all).map { it.id })
    }

    @Test fun trashLetsGoAfterItsPeriod() {
        val now = 40 * day
        val all = listOf(p("old", deleted = now - 31 * day), p("new", deleted = now - 2 * day), p("live"))
        assertEquals(listOf("new", "live"), purgeExpired(all, now, 30).map { it.id })
        assertEquals(all, purgeExpired(all, now, 90)) // nothing that old
        assertEquals(1, expiredCount(all, now, 30))
        assertEquals(28, daysLeft(all[1], now, 30))
        assertEquals(1, daysLeft(all[0], now, 30)) // past its time, until it's let go: at least a day
    }

    @Test fun newNamesTakeTheFirstFreeNumber() {
        assertEquals("Video 1", defaultName(Kind.VIDEO, emptyList()))
        assertEquals("Video 3", defaultName(Kind.VIDEO, listOf(p("a", "Video 1"), p("b", "Video 2"), p("c", "Audio 3"))))
        assertEquals("Audio 1", defaultName(Kind.AUDIO, listOf(p("a", "Video 1"))))
    }

    @Test fun clocks() {
        assertEquals("0:07", clock(7_400)); assertEquals("1:02:03", clock(3_723_000)); assertEquals("0:07.4", clockTenths(7_400))
    }

    // ---- export

    private fun clip(id: String, ms: Long, w: Int = 1920, h: Int = 1080, speed: Float = 1f, t: Transition = Transition(), fps: Float = 30f) =
        Clip(id, "file:///$id.mp4", id, sourceMs = ms, speed = speed, transition = t, width = w, height = h, fps = fps)

    @Test fun theVideoOpensFromBlackAndClosesToBlack() {
        val fade = Transition(TransitionKind.FADE, 800)
        val v = Project("p", "V", Kind.VIDEO, Aspect.LANDSCAPE, clips = listOf(clip("a", 3000), clip("b", 2000, t = Transition(TransitionKind.WIPE, 600))), createdAt = 0)
        // a clip's way in and out: the join beside it, or the video's own opening and closing at its ends
        val q = v.setClipEdge("a", true, fade).setClipEdge("b", false, Transition(TransitionKind.WIPE, 1000)).setClipEdge("b", true, Transition(TransitionKind.SLIDE, 400))
        assertEquals(fade, q.opening); assertEquals(TransitionKind.WIPE, q.closing.kind)
        assertEquals(TransitionKind.SLIDE, q.clips[0].transition.kind); assertEquals(q.clips[0].transition, q.clipEdge("b", true)); assertEquals(q.clips[0].transition, q.clipEdge("a", false))
        // in the export: black xfaded in at the start and out at the end, the length unchanged
        val g = graph(exportPlan(q, ExportOptions(), { it }, "o.mp4"))
        assertTrue(g, g.contains("color=c=black:s=1920x1080:r=30:d=0.8,format=yuv420p,setsar=1[ob]") && g.contains("[ob][oa]xfade=transition=fade:duration=0.8:offset=0[vo]"))
        assertTrue(g, g.contains("[ca][cb]xfade=transition=wipeleft:duration=1:offset=4[vc]") && g.contains("[vc]setparams"))
        // none: no black at all; one clip with both: each gets at most half of it
        assertFalse(graph(exportPlan(v, ExportOptions(), { it }, "o.mp4")).contains("color=c=black:s=1920x1080:r=30:d="))
        val one = v.copy(clips = listOf(clip("a", 1000)), opening = Transition(TransitionKind.FADE, 2000), closing = Transition(TransitionKind.FADE, 2000))
        assertEquals(500L, one.edgeIn(true)!!.ms); assertEquals(500L, one.edgeIn(false)!!.ms)
        // the preview's: black the other side, outgoing at the close
        val edges = listOf(com.jlees.miedits.editor.TransitionEdge(0, 800_000, TransitionKind.FADE, opening = true), com.jlees.miedits.editor.TransitionEdge(4_000_000, 5_000_000, TransitionKind.WIPE, opening = false))
        assertEquals(0.5f, com.jlees.miedits.editor.edgeAt(400_000, edges)!!.progress, 1e-3f); assertEquals(false, com.jlees.miedits.editor.edgeAt(400_000, edges)!!.outgoing)
        assertEquals(true, com.jlees.miedits.editor.edgeAt(4_500_000, edges)!!.outgoing); assertEquals(null, com.jlees.miedits.editor.edgeAt(2_000_000, edges))
    }

    @Test fun aVideoOverTheVideoFreezesDetachesAndMirrorsAsAClip() {
        val vid = Overlay("v", OverlayKind.VIDEO, 1000, 4000, uri = "file:///v.mp4", sourceMs = 9000, inMs = 2000, hasAudio = true, volume = 0.8f, speed = 2f, x = 0.3f)
        val p = Project("p", "V", Kind.VIDEO, Aspect.LANDSCAPE, clips = listOf(clip("a", 9000)), overlays = listOf(vid), createdAt = 0)
        // frozen at 3 s: the video split there, its rest after the photo, the photo where it was on its row
        val photo = Overlay("ph", OverlayKind.PHOTO, 0, 3000, uri = "file:///f.jpg", x = 0.3f)
        val f = p.freezeOverlayAt("v", 3000, photo, restId = "r")
        val first = f.overlays.first { it.id == "v" }; val rest = f.overlays.first { it.id == "r" }; val ph = f.overlays.first { it.id == "ph" }
        assertEquals(2000L, first.lengthMs); assertEquals(3000L, ph.startMs); assertEquals(6000L, rest.startMs)
        assertEquals(vid.sourceAt(3000), rest.inMs); assertEquals(vid.layer, ph.layer)
        // its sound onto a lane under it, with its speed and volume; the video silent
        val d = p.detachOverlayAudio("v", "s")
        val s0 = d.audio.single(); assertEquals(1000L, s0.startMs); assertEquals(2000L, s0.inMs); assertEquals(2000L + 8000L, s0.outMs)
        assertEquals(2f, s0.speed, 0f); assertEquals(0.8f, s0.volume, 0f)
        // (marked, its volume kept: muted, Unmute played it twice)
        assertTrue(d.overlays.single().audioDetached); assertEquals(0.8f, d.overlays.single().volume, 0f)
        assertEquals(d, d.detachOverlayAudio("v", "s2")) // (once)
        assertFalse(graph(exportPlan(d, ExportOptions(), { it }, "o.mp4")).contains("[ob0]"))
        // a split hands its way in to the first half and its way out to the second
        val faded = p.copy(overlays = listOf(vid.copy(animIn = OverlayAnim.FADE, animOut = OverlayAnim.FADE)))
        val halves = faded.splitOverlay("v", 3000, "h").overlays
        assertEquals(OverlayAnim.NONE, halves[0].animOut); assertEquals(OverlayAnim.FADE, halves[0].animIn)
        assertEquals(OverlayAnim.NONE, halves[1].animIn); assertEquals(OverlayAnim.FADE, halves[1].animOut)
        // frozen near the end: nothing pushed past the edit's end (9 s), the photo held only to it
        val late = p.freezeOverlayAt("v", 4800, photo, restId = "r2")
        assertTrue(late.overlays.all { it.endMs <= 9000 })
        // reversed: a keyframe stays on its picture (file 3 s of 2-6 s is 3 s from the reversed copy's end)
        assertEquals(listOf(1000L, 3000L), com.jlees.miedits.editor.reversedKeys(listOf(Keyframe(3000, emptyMap()), Keyframe(5000, emptyMap())), 2000, 4000).map { it.at })
        // mirrored: turned round after its crop, in the export
        val g = graph(exportPlan(p.copy(overlays = listOf(vid.copy(crop = com.jlees.miedits.effects.Crop(flipH = true)))), ExportOptions(), { it }, "o.mp4"))
        assertTrue(g, g.contains("hflip"))
        assertFalse(graph(exportPlan(p, ExportOptions(), { it }, "o.mp4")).contains("hflip"))
    }

    @Test fun theAuditsExportFixesStay() {
        val v = Project("p", "V", Kind.VIDEO, Aspect.LANDSCAPE, clips = listOf(clip("a", 3000, t = Transition(TransitionKind.DISSOLVE, 1000)), clip("b", 3000)), createdAt = 0)
        // each video clip held to exactly its length, its frames numbered evenly (a frame short at every transition)
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4"))
        assertTrue(g, g.contains("tpad=stop_mode=clone:stop=1,setpts=N/(30*TB),trim=duration=3.5[v0]"))
        // a photo's full range brought to video's (crushed blacks, clipped whites)
        val ph = Clip("ph", "file:///p.jpg", "p", STILL_MAX_MS, outMs = 2000, hasVideo = true, hasAudio = false, width = 1600, height = 1200, still = true)
        val pg = graph(exportPlan(v.copy(clips = listOf(ph)), ExportOptions(), { it }, "o.mp4", still = { "/p.jpg" }))
        assertTrue(pg, pg.contains("scale=out_range=tv,format=yuv420p"))
        // HDR alone, opening from black: labelled HDR in full (the black source's frame first left it unlabelled)
        val hg = graph(exportPlan(v.copy(clips = listOf(clip("h", 3000)), opening = Transition(TransitionKind.FADE, 1000)), ExportOptions(), { it }, "o.mp4", hdrSource = { true }))
        assertTrue(hg, hg.contains("color_trc=arib-std-b67:colorspace=bt2020nc[vtag]"))
        assertTrue(graph(exportPlan(v.copy(clips = listOf(clip("h", 3000))), ExportOptions(), { it }, "o.mp4", hdrSource = { true }, hdrPq = true)).contains("color_trc=smpte2084"))
    }

    @Test fun theVideoRunsOnTillTheLastOverlayEnds() {
        val v = Project("p", "V", Kind.VIDEO, Aspect.LANDSCAPE, clips = listOf(clip("a", 3000)),
            overlays = listOf(Overlay("t", OverlayKind.TEXT, 2000, 3000, text = "hi")), createdAt = 0)
        assertEquals(5000L, v.duration())
        // the export: black after the clip, the sound padded on, both to the end of the text
        val plan = exportPlan(v, ExportOptions(), { it }, "o.mp4", overlayPng = { "/t.png" })
        val g = graph(plan)
        assertTrue(g, g.contains("tpad=stop_mode=add:stop_duration=2:color=black") && g.contains("apad=whole_dur=5"))
        assertEquals("5", plan.args[plan.args.lastIndexOf("-t") + 1])
    }

    @Test fun aVideoOverTheVideoCroppedByHandKeepsItsPictureInPlace() {
        val o = Overlay("v", OverlayKind.VIDEO, 0, 3000, uri = "file:///v.mp4", width = 1600, height = 900, x = 0.5f, y = 0.5f, size = 0.4f)
        // its right half cut away: half the width, its middle a quarter of the picture to the left (the left half stays put)
        val r = o.recropped(0f, 0f, 0.5f, 1f, 1000f, 1000f)
        assertEquals(0.2f, r.size, 1e-4f); assertEquals(0.4f, r.x, 1e-4f); assertEquals(0.5f, r.y, 1e-4f); assertEquals(0.5f, r.crop.right, 1e-4f)
        // mirrored: the sides as they show (the left as seen is the file's right)
        val m = o.copy(crop = com.jlees.miedits.effects.Crop(flipH = true)).recropped(0f, 0f, 0.5f, 1f, 1000f, 1000f)
        assertEquals(0.5f, m.crop.left, 1e-4f); assertEquals(1f, m.crop.right, 1e-4f)
        assertEquals(listOf(0f, 0f, 0.5f, 1f), shownCrop(m.crop).toList())
    }

    @Test fun anOverlaysWayInAndOutTakeTheirOwnLengths() {
        val o = Overlay("o", OverlayKind.TEXT, 1000, 4000, text = "hi", animIn = OverlayAnim.FADE, animOut = OverlayAnim.SLIDE, animInMs = 1000, animOutMs = 200)
        assertEquals(0.5f, o.inAt(1500), 1e-3f); assertEquals(0.5f, o.outAt(4900), 1e-3f)
        // never more than half of it
        assertEquals(2000L, o.copy(animInMs = 9000).animMs(true))
        val v = Project("p", "V", Kind.VIDEO, Aspect.LANDSCAPE, clips = listOf(clip("a", 6000)), overlays = listOf(o), createdAt = 0)
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4", overlayPng = { "/o.png" }))
        assertTrue(g, g.contains("fade=t=in:st=1:d=1:alpha=1") && g.contains("fade=t=out:st=4.8:d=0.2:alpha=1"))
    }

    @Test fun frameFollowsTheShapeAndQuality() {
        val v = Project("p", "V", Kind.VIDEO, Aspect.PORTRAIT, clips = listOf(clip("a", 1000)), createdAt = 0)
        assertEquals(1080 to 1920, frameSize(v, Quality.STANDARD))
        assertEquals(720 to 1280, frameSize(v, Quality.SMALL))
        assertEquals(1080 to 1920, frameSize(v, Quality.BEST)) // Best never upscales past the clips' own 1080
        assertEquals(1920 to 1080, frameSize(v.copy(aspect = Aspect.LANDSCAPE), Quality.STANDARD))
        assertEquals(1080 to 1350, frameSize(v.copy(aspect = Aspect.FOUR_FIVE), Quality.STANDARD))
        assertEquals(1920 to 1080, frameSize(v.copy(aspect = Aspect.ORIGINAL), Quality.STANDARD))
        assertEquals(2160 to 3840, frameSize(v.copy(clips = listOf(clip("a", 1000, 3840, 2160))), Quality.BEST))
        assertEquals(60, frameRate(v.copy(clips = listOf(clip("a", 1000, fps = 59.9f))), Quality.BEST))
        assertEquals(30, frameRate(v.copy(clips = listOf(clip("a", 1000, fps = 59.9f))), Quality.STANDARD))
    }

    @Test fun atempoChainsBigChanges() {
        assertEquals(emptyList<String>(), atempo(1.0))
        assertEquals(listOf("atempo=2", "atempo=2"), atempo(4.0))
        assertEquals(listOf("atempo=0.5", "atempo=0.5"), atempo(0.25))
    }

    private fun graph(plan: Plan) = plan.args[plan.args.indexOf("-filter_complex") + 1]

    @Test fun allCutsAreOneConcat() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 2000), clip("b", 3000, speed = 2f)), createdAt = 0)
        val plan = exportPlan(v, ExportOptions(), { it.removePrefix("file://") }, "/out.mp4")
        val g = graph(plan)
        assertTrue(g.contains("[v0][a0][v1][a1]concat=n=2:v=1:a=1[vm][am]"))
        assertTrue(g.contains("setpts=(PTS-STARTPTS)/2"))
        assertTrue(g.contains("atempo=2"))
        assertEquals(listOf("-ss", "0", "-t", "2", "-i", "/a.mp4"), plan.args.take(6))
        assertEquals(3500L, plan.totalMs)
        // ffmpeg's own encoder, never the phone's (a Pixel's never gave a frame back)
        // (the joined picture labelled last, BT.709 and its range: then mapped)
        assertTrue(g.contains("[vm]setparams=range=tv"))
        assertTrue(plan.args.containsAll(listOf("-c:v", "mpeg4", "-map", "[vtag]", "[am]")) && "h264_mediacodec" !in plan.args)
        assertEquals("/out.mp4", plan.args.last())
        assertFalse(g.contains(",")  && g.contains("1,5")) // numbers never use a decimal comma
    }

    @Test fun transitionsAreXfadesCentredOnTheCut() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 4000, t = Transition(TransitionKind.FADE_BLACK, 1000)), clip("b", 4000), clip("c", 2000)), createdAt = 0)
        val plan = exportPlan(v, ExportOptions(), { it }, "o.mp4")
        val g = graph(plan)
        // b starts at 4s, and the fade runs from 3.5s to 4.5s
        // (both sides on the frame's rate first: xfade refuses inputs whose rates differ or aren't known)
        assertTrue(g, g.contains("[v0]fps=30[xa1];[v1]fps=30[xb1];[xa1][xb1]xfade=transition=fadeblack:duration=1:offset=3.5[vj1]"))
        assertTrue(g, g.contains("[a0][a1]acrossfade=d=1:c1=qsin:c2=qsin[aj1]"))
        assertTrue(g.contains("[vj1][v2]concat=n=2:v=1:a=0,fps=30[vj2]"))
        // a's file ends with a and b's starts with b: half a second of each edge frame held for the fade
        assertTrue(g, g.contains("tpad=start_mode=clone:start_duration=0:stop_mode=clone:stop_duration=0.5"))
        assertTrue(g, g.contains("tpad=start_mode=clone:start_duration=0.5:stop_mode=clone:stop_duration=0"))
        assertEquals(10000L, plan.totalMs) // the transition doesn't shorten anything
    }

    @Test fun aClipsFramingZoomsMovesAndTurnsItInTheFrame() {
        // not framed: the whole picture, its middle on the frame's
        val (cut0, at0) = com.jlees.miedits.export.placedPart(1920, 1080, 1080, 1920, Placement(0.99f))!!
        assertEquals(1080, cut0[4]); assertEquals(606, cut0[5]); assertEquals(0, cut0[0]); assertEquals(cut0[4], cut0[2])
        assertEquals(540f, at0[0], 1f); assertEquals(960f, at0[1], 1f)
        // zoomed in 4× on a landscape clip in a landscape frame: only about a quarter of it each way is cut out to zoom
        val (cut, at) = com.jlees.miedits.export.placedPart(1920, 1080, 1920, 1080, Placement(scale = 4f))!!
        assertTrue(cut.toList().toString(), cut[2] in 480..490 && cut[3] in 270..280)
        assertEquals(960f, at[0], 2f); assertEquals(540f, at[1], 2f)
        // moved right a quarter of the frame: its middle lands there
        val (_, moved) = com.jlees.miedits.export.placedPart(1920, 1080, 1920, 1080, Placement(scale = 0.5f, x = 0.25f))!!
        assertEquals(1440f, moved[0], 2f)
        // moved right out of the frame altogether: nothing to draw
        assertEquals(null, com.jlees.miedits.export.placedPart(1920, 1080, 1920, 1080, Placement(scale = 0.3f, x = 1.4f)))
        // in the export: cut, zoomed, turned see-through, over the background; unframed clips untouched
        val v = Project("p", "V", Kind.VIDEO, aspect = Aspect.LANDSCAPE, clips = listOf(clip("a", 3000).copy(place = Placement(scale = 1.5f, rotation = 10f))), createdAt = 0)
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4"))
        // (turned onto see-through black each frame: c=none drew each frame over the last one's remains, a smear)
        assertTrue(g, g.contains("rotate=") && g.contains("c=black@0") && !g.contains("c=none") && g.contains("overlay=") && g.contains("shortest=1"))
        // (its black made on its own, not the clip split and painted: that copied every frame, most of the export's time)
        assertTrue(g, g.contains("color=c=black:s=1920x1080:r=30") && !g.contains("split"))
        assertFalse(graph(exportPlan(v.copy(clips = listOf(clip("a", 3000))), ExportOptions(), { it }, "o.mp4")).contains("rotate="))
        // keyframed but never turned (every keyframe holds a turn, 0): no turn, nothing see-through, as fast as a zoom gets
        val keys = listOf(Keyframe(0, mapOf(Prop.SCALE to 1f, Prop.ROTATION to 0f)), Keyframe(2000, mapOf(Prop.SCALE to 2f, Prop.ROTATION to 0f)))
        val zoom = graph(exportPlan(v.copy(clips = listOf(clip("a", 3000).copy(keys = keys))), ExportOptions(), { it }, "o.mp4"))
        assertTrue(zoom, zoom.contains("eval=frame") && !zoom.contains("rotate=") && !zoom.contains("yuva420p"))
        val turning = graph(exportPlan(v.copy(clips = listOf(clip("a", 3000).copy(keys = keys.mapIndexed { i, k -> k.copy(values = k.values + (Prop.ROTATION to i * 30f)) }))), ExportOptions(), { it }, "o.mp4"))
        assertTrue(turning, turning.contains("rotate=a=") && turning.contains("yuva420p"))
        // a framed photo's one frame still gets its ground (one made on its own ended the photo before its frame came)
        val ph = graph(exportPlan(v.copy(clips = listOf(clip("a", 3000).copy(still = true, place = Placement(scale = 0.8f)))), ExportOptions(), { it }, "o.mp4"))
        assertTrue(ph, ph.contains("drawbox=") && !ph.contains("color=c=black:s="))
    }

    @Test fun aFramingsGestureSettlesOnStraightAndWhole() {
        // a slow turn away from straight isn't held there: the running value moves on, only what's kept settles
        var raw = Placement()
        repeat(10) { raw = raw.moved(1f, 0f, 0f, 0.5f) }
        assertEquals(5f, raw.rotation, 0.01f); assertEquals(5f, raw.snapped().rotation, 0.01f)
        assertEquals(0f, Placement(rotation = 1.5f).snapped().rotation, 0f)
        assertEquals(90f, Placement(rotation = 91.8f).snapped().rotation, 0f)
        assertEquals(-180f, Placement(rotation = -179f).snapped().rotation, 0f)
        // any number of turns (spun between keyframes): never brought back within one, a whole turn still settles
        assertEquals(725f, Placement(rotation = 725f).snapped().rotation, 0f)
        assertEquals(720f, Placement(rotation = 722f).snapped().rotation, 0f)
        assertEquals(-450f, Placement(rotation = -452f).snapped().rotation, 0f)
        assertEquals(1f, Placement(scale = 1.02f).snapped().scale, 0f)
        // a pull you feel: a few degrees, a few percent
        assertEquals(0f, Placement(rotation = 3.5f).snapped().rotation, 0f); assertEquals(-90f, Placement(rotation = -93f).snapped().rotation, 0f)
        assertEquals(1f, Placement(scale = 0.96f).snapped().scale, 0f); assertEquals(0f, Placement(y = -0.02f).snapped().y, 0f)
        assertEquals(listOf(true, true, true, true), Placement(rotation = 2f, scale = 1.03f).snapped().settled)
        assertEquals(listOf(false, false, true, true), Placement(rotation = 20f, scale = 1.3f).snapped().settled)
        assertEquals(0f, Placement(x = 0.01f).snapped().x, 0f)
        assertEquals(0.2f, Placement().moved(0.01f, 0f, 0f, 0f).scale, 0f) // never smaller than a fifth
    }

    @Test fun aTransitionsSoundBlendsKeepsTheFirstOrStartsTheNext() {
        fun plan(sound: TransitionSound): String {
            val clips = listOf(clip("a", 3000).copy(transition = Transition(TransitionKind.FADE_WHITE, 800, sound)), clip("b", 3000))
            val args = exportPlan(Project("p", "V", Kind.VIDEO, clips = clips, createdAt = 0), ExportOptions(), { it }, "o.mp4").args
            return args[args.indexOf("-filter_complex") + 1]
        }
        assertTrue(plan(TransitionSound.BLEND).contains("acrossfade=d=0.8:"))
        // Keep First: the next clip's sound from where the transition ends (its 0.78 s of run-in cut off), a 20 ms switch
        val first = plan(TransitionSound.FIRST)
        assertTrue(first, first.contains("[a1]atrim=start=0.78,asetpts=PTS-STARTPTS[as1]") && first.contains("acrossfade=d=0.02:"))
        // Next Right Away: what came before ends where the transition starts (the cut at 3 s, plus 0.4, less 0.78)
        val next = plan(TransitionSound.NEXT)
        assertTrue(next, next.contains("atrim=end=2.62[as1]") && next.contains("acrossfade=d=0.02:"))
    }

    @Test fun aDuplicateIsAProjectOfItsOwnSharingItsMedia() {
        val p = Project("p", "Trip", Kind.VIDEO, clips = listOf(clip("a", 3000)), createdAt = 1, editedAt = 5)
            .addAudio(AudioClip("m", "file:///m.mp3", "m", AudioKind.MUSIC, 0, 0, 2000))
            .copy(overlays = listOf(Overlay("o", OverlayKind.TEXT, 0, 1000, text = "Hi")))
        var n = 0
        val d = com.jlees.miedits.projects.duplicateOf(p, listOf(p), now = 99) { "n${n++}" }
        assertEquals("Trip (Copy)", d.name); assertEquals(99L, d.createdAt); assertEquals(99L, d.editedAt)
        // every id its own, the media the same files
        val ids = listOf(d.id) + d.clips.map { it.id } + d.audio.map { it.id } + d.overlays.map { it.id }
        assertTrue(ids.none { it in setOf("p", "a", "m", "o") } && ids.toSet().size == ids.size)
        assertEquals(p.mediaUris(), d.mediaUris())
        // the next one along
        assertEquals("Trip (Copy 2)", com.jlees.miedits.projects.duplicateOf(p, listOf(p, d), now = 100).name)
    }

    @Test fun repairingMakesAProjectAgreeWithItsFiles() {
        val keys = listOf(Keyframe(800, mapOf(Prop.X to 0.1f)), Keyframe(100, mapOf(Prop.X to 0f)), Keyframe(800, mapOf(Prop.X to 0.2f)))
        val p = Project("p", "Old", Kind.VIDEO, createdAt = 0, clips = listOf(
            // its file is 4 s now: the cut past its end comes back within it
            Clip("a", "file:///a.mp4", "a", sourceMs = 9000, inMs = 1000, outMs = 8000, keys = keys),
            // the same id twice, and a clip with nothing left in it
            Clip("a", "file:///b.mp4", "b", sourceMs = 5000, inMs = 2000, outMs = 2050),
            Clip("c", "file:///gone.mp4", "c", sourceMs = 3000),
        ))
        val facts = mapOf("file:///a.mp4" to MediaInfo("a", 4000, true, true, 1920, 1080, 30f), "file:///b.mp4" to MediaInfo("b", 5000, true, true, 1920, 1080, 30f))
        val r = com.jlees.miedits.projects.repaired(p, { facts[it] }) { "new" }
        assertEquals(listOf(4000L, 3000L), r.project.clips.map { it.outMs })
        assertEquals(4000L, r.project.clips[0].sourceMs)
        assertEquals(listOf("a", "c"), r.project.clips.map { it.id }) // the empty one gone; the missing file's kept
        assertEquals(listOf(100L, 800L), r.project.clips[0].keys.map { it.at }) // in order, one per moment
        assertEquals(1, r.missing)
        assertTrue(r.changes.toString(), r.changes.any { "length" in it } && r.changes.any { "empty" in it } && r.changes.any { "keyframes" in it })
        // a project that's fine stays as it is
        val fine = Project("f", "Fine", Kind.VIDEO, createdAt = 0, clips = listOf(Clip("a", "file:///b.mp4", "b", sourceMs = 5000, width = 1920, height = 1080)))
        val again = com.jlees.miedits.projects.repaired(fine, { facts[it] })
        assertEquals(fine, again.project); assertTrue(again.changes.isEmpty())
    }

    @Test fun theTopBarSaysWhatAProjectIs() {
        val p = Project("p", "V", Kind.VIDEO, aspect = Aspect.PORTRAIT, createdAt = 0, clips = listOf(clip("a", 3000), clip("b", 2000)))
            .addAudio(AudioClip("m", "file:///m.mp3", "m", AudioKind.MUSIC, 0, 0, 2000))
        assertEquals("0:05 · 2 clips · 1 sound · 9:16", com.jlees.miedits.editor.projectFacts(p))
        assertEquals("0:05 · 2 clips · 1 sound · 16:9", com.jlees.miedits.editor.projectFacts(p.copy(aspect = Aspect.ORIGINAL)))
    }

    @Test fun aClipsSoundFadesFromItsOwnStartAfterAHeldTransition() {
        // b starts at its file's start: the transition's run-in is held picture and silence added after its fades, so
        // the fade-in starts at 0 of what was read (late, it silenced b's first half second) and the fade-out ends at its end
        val b = clip("b", 4000).copy(fadeInMs = 300, fadeOutMs = 1000)
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 4000, t = Transition(TransitionKind.FADE, 1000)), b), createdAt = 0)
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4"))
        assertTrue(g, g.contains("afade=t=in:st=0:d=0.3"))
        assertTrue(g, g.contains("afade=t=out:st=3:d=1"))
        assertTrue(g, g.contains("adelay=500:all=1"))
    }

    @Test fun aSplitClipsTransitionBlendsItsOwnFrames() {
        // one shot split in two with a fade: each half reads on into the other's footage, nothing is held, so the fade
        // blends the very same frames (seamless)
        val whole = Clip("w", "file:///w.mp4", "w", sourceMs = 6000, inMs = 1000, outMs = 5000, width = 1920, height = 1080)
        val split = Project("p", "V", Kind.VIDEO, clips = listOf(whole), createdAt = 0).splitAt(2000, newId = "w2")
        val v = split.copy(clips = listOf(split.clips[0].copy(transition = Transition(TransitionKind.FADE, 1000)), split.clips[1]))
        val plan = exportPlan(v, ExportOptions(), { it }, "o.mp4")
        val g = graph(plan)
        assertFalse(g, g.contains("tpad=start_mode"))
        // the first half: 1s..3s of the file and half a second past it; the second: half a second before 3s, to 5s
        assertTrue(plan.args.joinToString(" "), plan.args.joinToString(" ").contains("-ss 1 -t 2.5 -i file:///w.mp4"))
        assertTrue(plan.args.joinToString(" "), plan.args.joinToString(" ").contains("-ss 2.5 -t 2.5 -i file:///w.mp4"))
        assertTrue(g, g.contains("xfade=transition=fade:duration=1:offset=1.5"))
        assertEquals(4000L, plan.totalMs)
    }

    @Test fun lanesMixUnderAndDetachedClipsGoSilent() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 3000)), createdAt = 0)
            .addAudio(AudioClip("m", "file:///m.mp3", "song", AudioKind.MUSIC, 0, 1500, 4000, volume = 0.5f)).detachAudio("a", "d")
        val plan = exportPlan(v, ExportOptions(), { it }, "o.mp4")
        val g = graph(plan)
        assertTrue(g.contains("anullsrc=r=48000:cl=stereo,atrim=duration=3"))
        assertTrue(g.contains("adelay=1500:all=1"))
        assertTrue(g.contains("amix=inputs=3:duration=longest:normalize=0[amix]"))
        assertTrue(g.contains("tpad=stop_mode=add:stop_duration=2.5")) // the song runs 2.5s past the video
        assertEquals(5500L, plan.totalMs)
    }

    @Test fun audioProjectsExportSoundOnly() {
        val a = Project("p", "A", Kind.AUDIO, clips = listOf(clip("a", 3000).copy(hasVideo = false, fadeInMs = 500, pitch = 12)), normalize = true, createdAt = 0)
        val plan = exportPlan(a, ExportOptions(audio = AudioFormat.MP3), { it }, "o.mp3")
        val g = graph(plan)
        assertFalse(g.contains("[0:v]"))
        assertTrue(g.contains("afade=t=in:st=0:d=0.5"))
        assertTrue(g.contains("asetrate=96000"))
        assertTrue(g.contains("loudnorm"))
        assertTrue(plan.args.containsAll(listOf("-vn", "libmp3lame")))
        assertEquals("mp3", plan.ext)
    }

    @Test fun gifsDropTheSound() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 2000, t = Transition(TransitionKind.FADE, 500)), clip("b", 2000)), createdAt = 0)
            .addAudio(AudioClip("m", "u", "song", AudioKind.MUSIC, 0, 0, 1000))
        val plan = exportPlan(v, ExportOptions(video = VideoFormat.GIF), { it }, "o.gif")
        assertTrue(graph(plan).contains("xfade"))
        assertEquals(2, plan.args.count { it == "-i" }) // the song isn't even read
        assertTrue(graph(plan).contains("palettegen"))
        assertFalse(graph(plan).contains("[a0]")) // no sound in the graph at all
        assertFalse(graph(plan).contains("anull"))
    }

    @Test fun anOldClipsSliderColourExportsAsTheLookItShowsAs() {
        // the first version's sliders: the look the preview shows them as (the export ran other sums, the audit 2026-12-20)
        val c = clip("a", 1000).copy(adjust = Adjust(brightness = 0.4f, contrast = 0.2f, saturation = -0.5f, warmth = 0.5f))
        val p = Project("p", "V", Kind.VIDEO, clips = listOf(c), createdAt = 0).withLooks()
        assertEquals(c.adjust.toLook(), p.clips[0].look); assertTrue(p.clips[0].adjust.isNone)
        val g = graph(exportPlan(p, ExportOptions(), { it }, "o.mp4", cube = { "look.cube" }))
        assertFalse(g, g.contains("eq=") || g.contains("lutyuv")) // GPL eq is not in mi. Edits' build; no old sums
        // its colour table before the letterbox, so the black bars stay black
        assertTrue(g, g.contains("lut3d") && g.indexOf("lut3d") < g.indexOf("pad="))
    }

    @Test fun fileNamesAreSafe() { assertEquals("a b c", safeName("a/b:c")); assertEquals("mi. Edits", safeName("  ")) }

    @Test fun aLaneSoundKeepsItsPitchInTheExport() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 3000).copy(pitch = 12)), createdAt = 0).detachAudio("a", "d")
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4"))
        assertTrue(g.contains("asetrate=96000")) // an octave up, on the detached lane
    }

    @Test fun failedExportsSayWhatToDo() {
        assertEquals("Not enough space to export", failureMessage("V", "av_interleaved_write_frame(): No space left on device"))
        // (the encoder refusing: what it said, e.g. libvpx's own reason)
        assertEquals("Couldn't start the video encoder: Failed to initialize encoder: Invalid parameter / Error while opening encoder - maybe incorrect parameters",
            failureMessage("V", "Failed to initialize encoder: Invalid parameter\nError while opening encoder - maybe incorrect parameters"))
        // (anything else: ffmpeg's own reason with it)
        assertEquals("Couldn't export V: Invalid data found when processing input", failureMessage("V", "Invalid data found when processing input"))
    }

    @Test fun anEditedCopyCanKeepItsOriginalsDate() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 2000)), createdAt = 0)
        val now = exportPlan(v, ExportOptions(), { it }, "o.mp4").args
        // nothing of the source's tags (its date, its place) carries over, and no date is set: it's dated now
        assertTrue(now.containsAll(listOf("-map_metadata", "-1")))
        assertFalse(now.any { it.startsWith("creation_time") })
        val kept = exportPlan(v, ExportOptions(datedAt = 1_717_234_200_123L), { it }, "o.mp4").args
        assertEquals("creation_time=2024-06-01T09:30:00.123Z", kept[kept.indexOf("-metadata") + 1])
        assertTrue(kept.indexOf("-metadata") < kept.lastIndex) // before the output
        // a sound exported from it is dated too
        val sound = exportPlan(v, ExportOptions(datedAt = 1_717_234_200_123L, audio = AudioFormat.M4A, soundOnly = true), { it }, "o.m4a").args
        assertTrue(sound.contains("creation_time=2024-06-01T09:30:00.123Z"))
    }

    @Test fun theBlurredBackgroundIsSmallAndOnlyWhereItShows() {
        // a 16:9 clip in a 9:16 video: blurred at an eighth of the frame, then stretched up
        val v = Project("p", "V", Kind.VIDEO, Aspect.PORTRAIT, clips = listOf(clip("a", 2000)), backdrop = Backdrop(BackdropKind.BLUR), createdAt = 0)
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4"))
        assertTrue(g, g.contains("scale=134:240:force_original_aspect_ratio=increase,crop=134:240,gblur=sigma=5.625,scale=1080:1920"))
        // a clip that fills the frame has nothing around it: no blur at all
        val full = graph(exportPlan(v.copy(clips = listOf(clip("a", 2000, w = 1080, h = 1920))), ExportOptions(), { it }, "o.mp4"))
        assertFalse(full, full.contains("gblur"))
    }

    @Test fun aCutBeforeATransitionStaysOnOneClock() {
        // cut, then fade: concat's 1/1000000 clock must be put back on the frame clock before xfade, or ffmpeg refuses it
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 2000), clip("b", 2000, t = Transition(TransitionKind.FADE, 500)), clip("c", 2000)), createdAt = 0)
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4"))
        assertTrue(g, g.contains("[v0][v1]concat=n=2:v=1:a=0,fps=30[vj1]"))
        assertTrue(g, g.contains("xfade=transition=fade"))
        // and each clip's sound lasts exactly its length, so later clips keep in step with their pictures
        assertTrue(g, g.contains("apad,atrim=duration=2[a0]"))
    }

    @Test fun effectsPlayAtTheirAmountsAndTogether() {
        val fx = com.jlees.miedits.effects.SoundFx()
        fun effect(k: String) = com.jlees.miedits.effects.SOUND_PRESETS.first { it.key == k }
        com.jlees.miedits.effects.SOUND_PRESETS.filter { it.controls.isEmpty() }.forEach { p ->
            // on: all of it, exactly its settings
            val a = p.applied()
            assertTrue(a.shows(p))
            assertEquals(com.jlees.miedits.effects.soundFilters(p.fx), com.jlees.miedits.effects.soundFilters(a))
            // half: half of each of its settings
            val h = a.withAmount(p, 0.5f).resolved()
            assertEquals(p.fx.compress * 0.5f, h.compress, 1e-6f)
            com.jlees.miedits.effects.EqBand.entries.forEach { b -> assertEquals(p.fx.band(b) * 0.5f, h.band(b), 1e-6f) }
            // none of it: off, nothing heard
            assertTrue(a.withAmount(p, 0f).isNone)
        }
        // two at once: each still on at its own amount, both heard (EQ added, the rest the most either asks)
        val two = fx.turnedOn(effect("warm")).withAmount(effect("hall"), 0.5f)
        assertTrue(two.isOn(effect("warm"))); assertEquals(0.5f, two.amountOf(effect("hall")), 0f)
        val r = two.resolved()
        assertEquals(0.3f, r.band(com.jlees.miedits.effects.EqBand.LOW), 1e-6f); assertEquals(0.3f, r.reverb, 1e-6f)
        // and one with its own sliders alongside: Pitch down while Warm is on
        val three = effect("pitch").controls[0].set(two, -4f)
        assertTrue(three.isOn(effect("pitch")) && three.isOn(effect("warm")))
        assertEquals(-4f, three.resolved().pitch, 0f)
        // effects no longer offered play as they did
        assertEquals(0.5f, fx.copy(preset = "louder").resolved().gain, 0f)
        assertEquals(7f, fx.copy(preset = "high").resolved().pitch, 0f)
        assertEquals(com.jlees.miedits.effects.SoundFx(), (null as com.jlees.miedits.effects.SoundPreset?).applied())
    }

    @Test fun pitchWobbleBassAndTrebleAreSetByTheirOwnSliders() {
        fun effect(k: String) = com.jlees.miedits.effects.SOUND_PRESETS.first { it.key == k }
        fun slide(k: String, i: Int, v: Float) = effect(k).let { e -> e.controls[i].set(e.applied(), v) }
        fun filters(f: com.jlees.miedits.effects.SoundFx) = com.jlees.miedits.effects.soundFilters(f)
        // nothing on: none of them is
        assertTrue(com.jlees.miedits.effects.SOUND_PRESETS.none { com.jlees.miedits.effects.SoundFx().isOn(it) })
        // Pitch: from the middle, down deeper, up higher, whole semitones
        assertEquals(0f, effect("pitch").controls[0].get(effect("pitch").applied()), 0f)
        assertEquals(-5f, slide("pitch", 0, -4.6f).resolved().pitch, 0f)
        assertTrue(filters(slide("pitch", 0, 3f)).any { it.startsWith("asetrate=") })
        assertTrue(filters(slide("pitch", 0, 0f)).isEmpty())
        // Wobble: its amount and how fast
        val w = slide("wobble2", 1, 8f)
        assertEquals(0.6f, w.resolved().wobble, 0f)
        assertTrue(filters(w).toString(), filters(w).any { it.startsWith("vibrato=f=8") })
        assertTrue(filters(slide("wobble2", 0, 0f)).isEmpty())
        // Bass and Treble: more to the right, less to the left, nothing in the middle
        assertTrue(filters(slide("bass", 0, 1f)).contains("equalizer=f=80:t=q:w=1:g=12.6"))
        assertTrue(filters(slide("bass", 0, -1f)).contains("equalizer=f=80:t=q:w=1:g=-12.6"))
        assertEquals(-1f, effect("bass").controls[0].get(slide("bass", 0, -1f)), 1e-6f)
        assertTrue(filters(slide("treble", 0, 1f)).contains("equalizer=f=10000:t=q:w=1:g=12.6"))
        assertTrue(filters(slide("treble", 0, 0f)).isEmpty())
        assertTrue(slide("bass", 0, 0.5f).isOn(effect("bass")))
    }

    @Test fun anEffectFromBeforeShowsAsTodaysAndSoundsTheSame() {
        fun effect(k: String) = com.jlees.miedits.effects.SOUND_PRESETS.first { it.key == k }
        val fx = com.jlees.miedits.effects.SoundFx()
        // retired ones folded into one with sliders, at full and at half
        mapOf("wobble" to "wobble2", "high" to "pitch", "deep" to "pitch", "bass_boost" to "bass", "less_bass" to "bass", "treble_boost" to "treble").forEach { (old, now) ->
            listOf(1f, 0.5f).forEach { a ->
                val before = fx.copy(preset = old, amount = a)
                val after = before.upgraded()
                assertTrue("$old at $a shows as $now", after.isOn(effect(now)))
                assertEquals("$old at $a", com.jlees.miedits.effects.soundFilters(before), com.jlees.miedits.effects.soundFilters(after))
            }
        }
        // yesterday's one effect at an amount: today's mix, the same
        val podcast = fx.copy(preset = "podcast", amount = 0.3f)
        assertEquals(0.3f, podcast.upgraded().amountOf(effect("podcast")), 0f)
        assertEquals(com.jlees.miedits.effects.soundFilters(podcast), com.jlees.miedits.effects.soundFilters(podcast.upgraded()))
        // a project from before effects were saved by name: its own copy of one's settings
        assertTrue(effect("radio").fx.upgraded().isOn(effect("radio")))
        assertTrue(fx.copy(wobble = 0.6f).upgraded().isOn(effect("wobble2")))
        // the old Wobble at full: its Amount slider at 0.6, at its usual pace
        val w = fx.copy(preset = "wobble").upgraded()
        assertEquals(0.6f, effect("wobble2").controls[0].get(w), 0f); assertEquals(5f, effect("wobble2").controls[1].get(w), 0f)
        // and what has no new home (Louder) stays, and is said to be from before
        assertEquals(fx.copy(preset = "louder"), fx.copy(preset = "louder").upgraded())
        assertTrue(fx.copy(preset = "louder").upgraded().fromBefore())
        assertTrue(!podcast.upgraded().fromBefore())
    }

    @Test fun aFailedExportSaysWhyWithoutNamingFiles() {
        val log = """
            Input #1, mp3, from '/data/user/0/com.jlees.miedits/files/media/abc.mp3':
            [fc#0 @ 0x967004000] Filter 'amix:default' has output 0 (amix) unconnected
            Error binding filtergraph inputs/outputs: Invalid argument
        """.trimIndent()
        assertEquals("Couldn't export P: Error binding filtergraph inputs/outputs: Invalid argument", failureMessage("P", log))
        assertEquals("Invalid data found when processing input", whyFailed("/data/x/abc.mp3: Invalid data found when processing input"))
        assertEquals("No such filter: 'foo'", whyFailed("[AVFilterGraph @ 0x12ab] No such filter: 'foo'"))
        assertEquals("Couldn't export P", failureMessage("P", "frame=10 fps=30"))
        // ffmpeg's sign-off left out: the lines before it say what went wrong
        assertEquals("Couldn't export P: Error while filtering: Invalid argument / Failed to inject frame into filter network: Invalid argument",
            failureMessage("P", "Error while filtering: Invalid argument\nFailed to inject frame into filter network: Invalid argument\nConversion failed!"))
    }

    @Test fun anHdrClipAmongPhotosIsMadeNormalAndTheExportSaysSo() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 2000)), createdAt = 0)
        val sdr = "setparams=range=tv:color_primaries=bt709:color_trc=bt709:colorspace=bt709[vtag]"
        // made normal: its colour table on its own picture, and the whole picture labelled BT.709, video range
        val made = exportPlan(v, ExportOptions(), { it }, "o.mp4", hdrCube = { "/c/hlg.cube" }, hdrSource = { true }).args.joinToString(" ")
        assertTrue(made, made.contains("lut3d=file='/c/hlg.cube'") && made.contains(sdr))
        // HDR alone stays HDR: its own label, only its range said
        val hdr = exportPlan(v, ExportOptions(), { it }, "o.mp4", hdrSource = { true }).args.joinToString(" ")
        assertTrue(hdr, !hdr.contains("lut3d=file") && hdr.contains("setparams=range=tv:color_primaries=bt2020:color_trc=arib-std-b67:colorspace=bt2020nc[vtag]"))
        // no HDR at all: labelled, range and all (left unknown, black round a framed clip showed dark grey)
        val plain = exportPlan(v, ExportOptions(), { it }, "o.mp4").args.joinToString(" ")
        assertTrue(plain, !plain.contains("lut3d=file") && plain.contains(sdr))
    }

    @Test fun anExportSaysAboutHowLongItHasLeft() {
        // not till there's enough to go on
        assertEquals(null, timeLeft(0.02f, 10_000)); assertEquals(null, timeLeft(0.5f, 1_000))
        // a quarter done in 15 s: about 45 s left
        assertEquals("About 45 s left", timeLeft(0.25f, 15_000))
        assertEquals("About 1 min 30 s left", timeLeft(0.25f, 30_000))
        // (to the second: in fives it sat still and then jumped)
        assertEquals("About 3 s left", timeLeft(0.95f, 60_000)); assertEquals("About 7 s left", timeLeft(0.9f, 63_000))
        assertEquals("Almost done", timeLeft(0.99f, 60_000))
        assertEquals("1 min 5 s", spoken(65)); assertEquals("2 min 2 s", spoken(122)); assertEquals("2 min", spoken(120)); assertEquals("40 s", spoken(40))
    }

    @Test fun anExportSaysWhatItIsWorkingOn() {
        val photo = clip("b", 2000).copy(still = true)
        val p = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 2000, t = Transition(TransitionKind.FADE, 1000)), photo, clip("c", 2000)),
            overlays = listOf(Overlay("o", OverlayKind.TEXT, 4500, 1000, text = "Hi")), createdAt = 0)
        assertEquals("Clip 1 of 3 (video) · 0:00 of 0:06", exportStep(p, 0))
        // half the fade each side of its cut, at 2 s
        assertEquals("Transition 1: Fade between clips 1 and 2 · 0:01 of 0:06", exportStep(p, 1600))
        assertEquals("Clip 2 of 3 (photo) · 0:03 of 0:06", exportStep(p, 3000))
        assertEquals("Clip 3 of 3 (video) with 1 overlay · 0:04 of 0:06", exportStep(p, 4600))
    }

    @Test fun aHeldPhotoKeepsItsFrameRateForATransition() {
        // setpts leaves a frame rate unknown, and xfade beside a photo then refused to set itself up (the phone's ffmpeg 7)
        assertTrue(hold(3000, 30).endsWith("setpts=N/(30*TB),fps=30"))
    }

    @Test fun aClipKnowsWhereItIsInItsTransitions() {
        // a 4s clip with half a 1s wipe at its start (it's the incoming clip there) and half a 2s circle at its end (outgoing)
        val joins = listOf(com.jlees.miedits.editor.TransitionJoin(0, 500_000, TransitionKind.WIPE, null, null),
            com.jlees.miedits.editor.TransitionJoin(4_000_000, 1_000_000, TransitionKind.CIRCLE, null, null))
        val at = { t: Long -> com.jlees.miedits.editor.joinAt(t, joins)?.first }
        // a quarter second in: halfway through its half, three quarters through the whole wipe (the cut was at its start)
        assertEquals(com.jlees.miedits.editor.TransitionNow(TransitionKind.WIPE, false, 0.75f, 0.5f), at(250_000))
        assertEquals(null, at(1_500_000))
        // a quarter second before its end: three quarters through its half, so 3/8 through the whole circle
        assertEquals(com.jlees.miedits.editor.TransitionNow(TransitionKind.CIRCLE, true, 0.375f, 0.75f), at(3_750_000))
        // the cut itself is halfway through, from either side
        assertEquals(0.5f, at(3_999_999)!!.progress, 1e-3f); assertEquals(0.5f, at(0)!!.progress, 1e-3f)
        // a cut inside a piece (a split clip through its own transition): both halves, each with its own other clip
        val inside = listOf(com.jlees.miedits.editor.TransitionJoin(2_000_000, 400_000, TransitionKind.FADE_WHITE, null, null))
        assertEquals(true, com.jlees.miedits.editor.joinAt(1_700_000, inside)!!.first.outgoing)
        assertEquals(0.75f, com.jlees.miedits.editor.joinAt(2_200_000, inside)!!.first.progress, 1e-3f)
        assertEquals(null, com.jlees.miedits.editor.joinAt(2_400_000, inside))
        // every kind but a cut has a look of its own in the preview's shader
        assertEquals(TransitionKind.entries.toSet() - TransitionKind.CUT, com.jlees.miedits.editor.TransitionProgram.KINDS.toSet())
    }
}

/** What tapping [this] on no effects sets (None: none): the panel's tap, for the tests (the app sets it through `turnedOn`). */
private fun com.jlees.miedits.effects.SoundPreset?.applied() = this?.let { com.jlees.miedits.effects.SoundFx().turnedOn(it) } ?: com.jlees.miedits.effects.SoundFx()

/** Whether [p] (null: None) is on: None when nothing is. */
private fun com.jlees.miedits.effects.SoundFx.shows(p: com.jlees.miedits.effects.SoundPreset?) = if (p == null) isNone else isOn(p)
