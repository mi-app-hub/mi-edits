package com.jlees.miedits

import com.jlees.miedits.data.json
import com.jlees.miedits.editor.Selection
import com.jlees.miedits.editor.selectionKind
import com.jlees.miedits.export.ExportOptions
import com.jlees.miedits.export.exportPlan
import com.jlees.miedits.media.MediaInfo
import com.jlees.miedits.projects.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

/** The bug audit of 2026-12-20 (older projects and the video editor): each fix, failing without it. */
class AuditFixesTest {
    private fun clip(id: String, ms: Long, t: Transition = Transition()) = Clip(id, "file:///$id.mp4", id, sourceMs = ms, transition = t, width = 1920, height = 1080, fps = 30f)
    private fun video(vararg c: Clip) = Project("p", "V", Kind.VIDEO, clips = c.toList(), createdAt = 0)
    private fun graph(p: Project, o: ExportOptions = ExportOptions()) = exportPlan(p, o, { it }, "o.mp4").args.let { it[it.indexOf("-filter_complex") + 1] }

    // ---- older projects as they're read

    @Test fun a010ProjectsSoundsMoveWithTheClipsWhenTransitionsCentre() {
        // 0.1.0: b started at 2000 - 500 = 1500 (overlapped by the fade); today at 2000. A sound under b moves with it.
        val p = video(clip("a", 2000, Transition(TransitionKind.FADE, 500)), clip("b", 2000))
            .copy(audio = listOf(AudioClip("s", "file:///s.mp3", "s", AudioKind.DETACHED, 0, 1500, 2000), AudioClip("m", "file:///m.mp3", "m", AudioKind.MUSIC, 1, 0, 1000)))
        val raw = json.encodeToJsonElement(Project.serializer(), p) as JsonObject
        val old = JsonObject(raw.filterKeys { it in setOf("id", "name", "kind", "aspect", "clips", "audio", "normalize", "createdAt", "editedAt", "deletedAt") })
        val up = upgraded(old, p)
        assertEquals(listOf(2000L, 0L), up.audio.map { it.startMs })
        // a project saved since (any later key) is today's already: nothing moves
        assertEquals(listOf(1500L, 0L), upgraded(raw, p).audio.map { it.startMs })
        // cuts only: nothing to move
        val cuts = video(clip("a", 2000), clip("b", 2000)).copy(audio = p.audio)
        assertEquals(cuts.audio, upgraded(old, cuts).audio)
    }

    @Test fun oneUnreadableProjectNeverHidesTheOthersAndIsKept() {
        val good = json.encodeToJsonElement(Project.serializer(), video(clip("a", 1000)))
        val newer = JsonObject(mapOf("id" to JsonPrimitive("n"), "name" to JsonPrimitive("N"), "kind" to JsonPrimitive("hologram"), "createdAt" to JsonPrimitive(1)))
        val (read, kept) = readProjects(JsonArray(listOf(good, newer)))
        assertEquals(listOf("p"), read.map { it.id })
        assertEquals(listOf(newer), kept)
    }

    @Test fun repeatedIdsAndKeyframeOrderAreMadeRightOnLoad() {
        var n = 0
        val p = video(clip("a", 1000).copy(keys = listOf(Keyframe(800, mapOf(Prop.X to 1f)), Keyframe(100, mapOf(Prop.X to 0f)))), clip("a", 1000))
            .copy(audio = listOf(AudioClip("a", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 1000)))
        val up = upgraded(json.encodeToJsonElement(Project.serializer(), p) as JsonObject, p) { "new${n++}" }
        assertEquals(3, (up.clips.map { it.id } + up.audio.map { it.id }).toSet().size)
        assertEquals(listOf(100L, 800L), up.clips[0].keys.map { it.at })
        // and a project already right is the same object
        val fine = video(clip("x", 1000))
        assertSame(fine, upgraded(json.encodeToJsonElement(Project.serializer(), fine) as JsonObject, fine))
    }

    @Test fun anOldShortClipTrimmedAtItsFilesEndStaysInsideIt() {
        // 0.15 s at the very end of its file (older builds allowed 0.1 s)
        val p = video(clip("a", 4000).copy(inMs = 3850, outMs = 4000))
        listOf(3900L, 4000L, 5000L).forEach { assertTrue(p.trimEnd("a", it).clips[0].outMs <= 4000L) }
        // speed: never forced below where it is (a 0.15 s clip at 1× stays able to be 1×)
        assertEquals(1f, p.setSpeed("a", 1f).clips[0].speed, 0f)
        // an overlay near its file's end, its speed slowed: never past the file
        val o = Overlay("v", OverlayKind.VIDEO, 0, 200, uri = "file:///v.mp4", sourceMs = 1000, inMs = 800)
        val q = video(clip("a", 4000)).copy(overlays = listOf(o))
        val slowed = q.setOverlaySpeed("v", 1f).setOverlaySpeed("v", 4f).overlays[0]
        assertTrue((slowed.inMs + slowed.lengthMs * slowed.speed) <= 1000 + 1)
        assertTrue(q.trimOverlayEnd("v", 5000).overlays[0].lengthMs <= 200)
    }

    @Test fun soundsNeverOverlapOnALaneAndCanChangeLanes() {
        val a = AudioClip("a", "file:///a.mp3", "a", AudioKind.MUSIC, 0, 0, 2000)
        val b = AudioClip("b", "file:///b.mp3", "b", AudioKind.MUSIC, 0, 3000, 2000)
        val p = video(clip("c", 6000)).copy(audio = listOf(a, b))
        // dragged over b on its lane: onto a lane with room
        val moved = p.moveAudio("a", 3500)
        assertNotEquals(0, moved.audio.first { it.id == "a" }.lane)
        // dragged to another lane
        assertEquals(1, p.moveAudio("b", 3000, 1).audio.first { it.id == "b" }.lane)
        // a's end trimmed past b's start stops at it
        assertTrue(p.trimAudioEnd("a", 5000).audio.first { it.id == "a" }.endMs() <= 3000)
    }

    @Test fun theAudioEditorKeepsWarpAudioAndRoom() {
        val s = AudioClip("s", "file:///s.mp3", "s", AudioKind.MUSIC, 0, 0, 2000, warp = true)
        val n = AudioClip("n", "file:///n.mp3", "n", AudioKind.MUSIC, 0, 2000, 2000)
        assertTrue(soundAsProject(s).clips[0].warp)
        val edited = soundAsProject(s).let { it.copy(clips = it.clips.map { c -> c.copy(speed = 0.5f) }) } // made 4 s long there
        val back = video(clip("c", 6000)).copy(audio = listOf(s, n)).withSoundEdited(s, edited)
        val piece = back.audio.first { it.id == "s" }
        assertTrue(piece.warp)
        assertFalse(back.audio.any { it.id != piece.id && it.lane == piece.lane && it.startMs < piece.endMs() && piece.startMs < it.endMs() })
    }

    @Test fun repairNeverMakesAnAudioProjectsClipsVideo() {
        val p = Project("a", "A", Kind.AUDIO, clips = listOf(Clip("c", "file:///v.mp4", "v", 4000, hasVideo = false)), createdAt = 0)
        val r = repaired(p, { MediaInfo("v", 4000, true, true, 1920, 1080, 30f) })
        assertFalse(r.project.clips[0].hasVideo)
    }

    @Test fun aNarrowCropZoomsWithoutThrowing() {
        // the least width, rounded just under it, at full height: its least zoom came out over its most
        val k = floatArrayOf(0.45f, 0f, 0.099999994f, 1f)
        listOf(0.5f, 1f, 2f).forEach { z -> keptZoomed(k, z).forEach { assertTrue(it.isFinite()) } }
    }

    // ---- the editor

    @Test fun aPanelClosesWhenAnotherKindOfThingIsPicked() {
        val p = video(clip("a", 1000), clip("b", 1000).copy(still = true)).copy(overlays = listOf(
            Overlay("t", OverlayKind.TEXT, 0, 1000, text = "x"), Overlay("v", OverlayKind.VIDEO, 0, 1000, uri = "file:///v.mp4")))
        assertNotEquals(selectionKind(p, Selection.Clip("a")), selectionKind(p, Selection.Clip("b")))
        assertNotEquals(selectionKind(p, Selection.Overlay("t")), selectionKind(p, Selection.Overlay("v")))
        assertEquals(selectionKind(p, Selection.Join("a")), selectionKind(p, Selection.Edge("a", true)))
    }

    @Test fun relinkTakesAPhotoForAPhotoAndKeepsACutInsideItsFile() {
        val p = video(clip("a", 9000).copy(inMs = 6000, outMs = 8000), Clip("ph", "file:///gone.jpg", "ph", STILL_MAX_MS, outMs = 3000, still = true))
            .copy(overlays = listOf(Overlay("o", OverlayKind.PHOTO, 0, 1000, uri = "file:///gone.jpg")))
        val photo = MediaInfo("new", 0, true, false, 400, 300, 0f, still = true)
        val r = p.relinked("file:///gone.jpg", "file:///new.jpg", photo)
        assertEquals("file:///new.jpg", r.clips[1].uri); assertEquals(3000L, r.clips[1].outMs)
        assertEquals("file:///new.jpg", r.overlays[0].uri)
        // a video for a photo: left as it was
        assertEquals(p, p.relinked("file:///gone.jpg", "file:///v.mp4", MediaInfo("v", 5000, true, true, 1920, 1080, 30f)))
        // a shorter video for a video: its cut within the new file, at least a quarter second
        val v = p.relinked("file:///a.mp4", "file:///b.mp4", MediaInfo("b", 5000, true, true, 1920, 1080, 30f)).clips[0]
        assertTrue(v.inMs >= 0 && v.outMs <= 5000 && v.outMs - v.inMs >= MIN_CLIP_MS)
    }

    @Test fun overlayBubblesNeverSitOnTheirNeighbours() {
        val o1 = Overlay("c1", OverlayKind.TEXT, 0, 1000, text = "a"); val o2 = Overlay("c2", OverlayKind.TEXT, 1000, 1000, text = "b")
        val p = video(clip("a", 3000)).copy(overlays = listOf(o1, o2))
        val bubbles = com.jlees.miedits.editor.endBubbles(p, p.clipStarts(), { t, _ -> t / 10f }, 0f, { 50f }, 1f)
        // the joint between the two captions has none; their outer ends keep theirs
        assertFalse(bubbles.any { (it.id == "c1" && !it.start) || (it.id == "c2" && it.start) })
        assertTrue(bubbles.any { it.id == "c1" && it.start } && bubbles.any { it.id == "c2" && !it.start })
    }

    // ---- the export

    @Test fun aVideosSoundOnlyHasItsVideosOverItsSound() {
        val p = video(clip("a", 3000)).copy(overlays = listOf(Overlay("v", OverlayKind.VIDEO, 500, 2000, uri = "file:///v.mp4", sourceMs = 5000, hasAudio = true)))
        val g = graph(p, ExportOptions(soundOnly = true))
        assertTrue(g, g.contains("[os0]") && g.contains("adelay=500"))
    }

    // ---- keyframes: ease, opacity and volume (the user, 2026-12-20)

    @Test fun keyframesEaseAndCarryOpacityAndVolume() {
        val o = Overlay("o", OverlayKind.VIDEO, 0, 4000, uri = "file:///v.mp4", sourceMs = 4000, hasAudio = true).toggleKey(0)
        var p = video(clip("a", 4000)).copy(overlays = listOf(o))
        p = p.changeOverlay("o") { placedAt(2000) { copy(opacity = 0.2f, volume = 0f) } }
        val mid = p.overlays[0].at(1000)
        assertTrue(mid.opacity in 0.2f..1f && mid.opacity != 1f && mid.opacity != 0.2f)
        assertEquals(0f, p.overlays[0].at(2000).volume, 0.001f)
        // ease: Hold at the first keyframe holds its values till the next
        assertEquals(Ease.SMOOTH, p.keyEaseAt("o", 0))
        p = p.easeKeyAt("o", 0, Ease.HOLD)
        assertEquals(Ease.HOLD, p.keyEaseAt("o", 0)); assertEquals(1f, p.overlays[0].at(1500).opacity, 0.001f)
        assertNull(p.keyEaseAt("o", 1000)) // not on a keyframe
        // the export fades it over time and turns its sound by the curve
        val g = graph(p)
        assertTrue(g, g.contains("blend=") && g.contains("c3_expr") && g.contains("volume=eval=frame"))
        // a clip's volume: into its keyframe at the playhead once it has keyframes; a neighbour's never runs on into it
        var q = video(clip("a", 4000).copy(linkNext = true), clip("b", 4000))
        q = q.copy(clips = q.clips.map { it.copy(keys = listOf(Keyframe(0, mapOf(Prop.SCALE to 1f)))) })
        q = q.setClipVolumeAt("b", 4000, 0.3f).setClipVolumeAt("b", 5000, 0.8f) // (on b's first keyframe: the one a smooth join borrows)
        assertEquals(0.8f, q.clipVolumeAt("b", 5000)!!, 0.001f)
        assertEquals(1f, q.clipVolumeAt("a", 3999)!!, 0.001f)
        assertTrue(q.framingKeys(0).all { Prop.VOLUME !in it.values })
        assertTrue(graph(q).contains("volume=eval=frame"))
    }

    // ---- the review of the fixes (2026-12-20)

    @Test fun aProjectThisVersionCantReadIsWrittenBackUntouched() {
        val dir = java.nio.file.Files.createTempDirectory("store").toFile()
        val good = json.encodeToJsonElement(Project.serializer(), video(clip("a", 1000)))
        val newer = JsonObject(mapOf("id" to JsonPrimitive("n"), "kind" to JsonPrimitive("hologram"), "media" to JsonPrimitive("file:///kept.mp4")))
        java.io.File(dir, "projects.json").writeText(JsonArray(listOf(good, newer)).toString())
        val s = ProjectsStore(com.jlees.miedits.data.JsonStore(dir))
        s.load(30)
        assertEquals(listOf("p"), s.projects.map { it.id }); assertEquals(1, s.unreadable.size)
        s.save(s.projects[0].copy(name = "Edited"))
        s.saver.writeNow()
        val back = json.parseToJsonElement(java.io.File(dir, "projects.json").readText()) as JsonArray
        assertTrue(back.contains(newer))
        dir.deleteRecursively()
    }

    @Test fun resetFramingKeepsAVolumeCurveAndOnlyFramingFrames() {
        val keys = listOf(Keyframe(0, mapOf(Prop.SCALE to 2f, Prop.VOLUME to 0.5f)), Keyframe(500, mapOf(Prop.VOLUME to 1f)))
        assertEquals(listOf(Keyframe(0, mapOf(Prop.VOLUME to 0.5f)), Keyframe(500, mapOf(Prop.VOLUME to 1f))), keys.withoutFraming())
        assertFalse(clip("a", 1000).copy(keys = keys.withoutFraming()).framed)
        assertTrue(clip("a", 1000).copy(keys = keys).framed)
        // a smooth join borrows the nearest keyframe that frames, past one holding only a volume
        val a = clip("a", 2000).copy(linkNext = true, keys = listOf(Keyframe(0, mapOf(Prop.SCALE to 1f))))
        val b = clip("b", 2000).copy(keys = listOf(Keyframe(0, mapOf(Prop.VOLUME to 0.2f)), Keyframe(1000, mapOf(Prop.SCALE to 3f))))
        assertTrue(video(a, b).framingKeys(0).any { it.values[Prop.SCALE] == 3f })
    }

    @Test fun onlyACurveThatChangesIsDrawnOverTime() {
        // keyframed for its place alone (every keyframe holds its opacity and volume too): no per-frame fade or volume
        val o = Overlay("o", OverlayKind.VIDEO, 0, 3000, uri = "file:///v.mp4", sourceMs = 3000, hasAudio = true).toggleKey(0)
        val p = video(clip("a", 3000)).copy(overlays = listOf(o)).changeOverlay("o") { placedAt(1000) { copy(x = 0.9f) } }
        assertFalse(p.overlays[0].keys.varies(Prop.OPACITY))
        val g = graph(p)
        assertFalse(g, g.contains("blend=") || g.contains("volume=eval=frame"))
        // a keyframed clip's volume held at one value: that value, plain
        val c = clip("c", 3000).copy(keys = listOf(Keyframe(0, mapOf(Prop.VOLUME to 0.5f)), Keyframe(1000, mapOf(Prop.VOLUME to 0.5f))))
        val gc = graph(video(c))
        assertTrue(gc, gc.contains("volume=0.5") && !gc.contains("volume=eval=frame"))
    }

    @Test fun splitHalvesWithDifferentVolumeCurvesAreNotOnePiece() {
        val a = clip("a", 4000).copy(outMs = 2000)
        val b = clip("a", 4000).copy(id = "b", inMs = 2000, keys = listOf(Keyframe(2500, mapOf(Prop.VOLUME to 0.2f)), Keyframe(3500, mapOf(Prop.VOLUME to 1f))))
        assertTrue(com.jlees.miedits.editor.continuous(a, b.copy(keys = emptyList())))
        assertFalse(com.jlees.miedits.editor.continuous(a, b))
    }

    @Test fun nothingSlowedOrTrimmedRunsOverItsNeighbour() {
        val a = AudioClip("a", "file:///a.mp3", "a", AudioKind.MUSIC, 0, 0, 4000, outMs = 1000)
        val b = AudioClip("b", "file:///b.mp3", "b", AudioKind.MUSIC, 0, 1000, 2000)
        val p = video(clip("c", 6000)).copy(audio = listOf(a, b))
        val slowed = p.setAudioSpeed("a", 0.5f)
        val sa = slowed.audio.first { it.id == "a" }
        assertFalse(slowed.audio.any { it.id != "a" && it.lane == sa.lane && it.startMs < sa.endMs() && sa.startMs < it.endMs() })
        val o1 = Overlay("o1", OverlayKind.TEXT, 0, 1000, text = "a"); val o2 = Overlay("o2", OverlayKind.TEXT, 1000, 1000, text = "b")
        val q = video(clip("c", 6000)).copy(overlays = listOf(o1, o2))
        assertEquals(1000L, q.trimOverlayEnd("o1", 1800).overlays[0].endMs)
        assertEquals(1000L, q.trimOverlayStart("o2", 200).overlays[1].startMs)
    }

    @Test fun aPhotoOverTheVideoCropsAsAVideoDoes() {
        // (the user, 2026-12-20: photos over the video have Crop too) its shape follows its crop, and a corner crops it
        // with the picture staying put
        val o = Overlay("p", OverlayKind.PHOTO, 0, 3000, uri = "file:///p.jpg", width = 400, height = 300, size = 0.5f)
        assertEquals(4f / 3f, o.pictureAspect!!, 0.001f)
        val sq = o.copy(crop = o.crop.withShown(0.125f, 0f, 0.875f, 1f))
        assertEquals(1f, sq.pictureAspect!!, 0.001f)
        val r = o.recropped(0.25f, 0f, 1f, 1f, 1000f, 1000f)
        assertTrue(r.x > o.x && r.size < o.size)
    }
}
