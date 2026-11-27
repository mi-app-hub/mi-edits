package com.jlees.miedits

import com.jlees.miedits.export.*
import com.jlees.miedits.projects.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val day = 86_400_000L
    private fun p(id: String, name: String = id, edited: Long = 0, deleted: Long? = null, kind: Kind = Kind.VIDEO) =
        Project(id, name, kind, createdAt = 0, editedAt = edited, deletedAt = deleted)

    @Test fun homeShowsLiveProjectsNewestFirst() {
        val all = listOf(p("a", edited = 1), p("b", edited = 3), p("c", deleted = 5), p("d", "Beach", edited = 2))
        assertEquals(listOf("b", "d", "a"), visibleProjects(all, "").map { it.id })
        assertEquals(listOf("d"), visibleProjects(all, "bea").map { it.id })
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
        assertTrue(plan.args.containsAll(listOf("-c:v", "h264_mediacodec", "-map", "[vm]", "[am]")))
        assertEquals("/out.mp4", plan.args.last())
        assertFalse(g.contains(",")  && g.contains("1,5")) // numbers never use a decimal comma
    }

    @Test fun transitionsAreXfadesAtTheirStarts() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 4000, t = Transition(TransitionKind.FADE_BLACK, 1000)), clip("b", 4000), clip("c", 2000)), createdAt = 0)
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4"))
        assertTrue(g.contains("[v0][v1]xfade=transition=fadeblack:duration=1:offset=3[vj1]"))
        assertTrue(g.contains("[a0][a1]acrossfade=d=1[aj1]"))
        assertTrue(g.contains("[vj1][v2]concat=n=2:v=1:a=0[vj2]"))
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

    @Test fun colourUsesLgplFiltersOnly() {
        val c = clip("a", 1000).copy(adjust = Adjust(brightness = 0.4f, contrast = 0.2f, saturation = -0.5f, warmth = 0.5f))
        val f = adjustFilters(c).joinToString(",")
        assertFalse(f.contains("eq=")) // GPL in ffmpeg: not in mi. Edits' build
        assertTrue(f.contains("lutyuv=y='clip((val-128)*1.1+128+25.5,0,255)'"))
        assertTrue(f.contains("hue=s=0.5"))
        assertTrue(f.contains("colorchannelmixer=rr=1.06"))
        assertEquals(emptyList<String>(), adjustFilters(clip("b", 1000)))
        // applied before the letterbox, so the black bars stay black
        val g = graph(exportPlan(Project("p", "V", Kind.VIDEO, clips = listOf(c), createdAt = 0), ExportOptions(), { it }, "o.mp4"))
        assertTrue(g.indexOf("lutyuv") < g.indexOf("pad="))
    }

    @Test fun fileNamesAreSafe() { assertEquals("a b c", safeName("a/b:c")); assertEquals("mi. Edits", safeName("  ")) }

    @Test fun aLaneSoundKeepsItsPitchInTheExport() {
        val v = Project("p", "V", Kind.VIDEO, clips = listOf(clip("a", 3000).copy(pitch = 12)), createdAt = 0).detachAudio("a", "d")
        val g = graph(exportPlan(v, ExportOptions(), { it }, "o.mp4"))
        assertTrue(g.contains("asetrate=96000")) // an octave up, on the detached lane
    }

    @Test fun failedExportsSayWhatToDo() {
        assertEquals("Not enough space to export", failureMessage("V", "av_interleaved_write_frame(): No space left on device"))
        assertEquals("This phone can't export that. Try Standard or MP4", failureMessage("V", "Error while opening encoder - maybe incorrect parameters"))
        assertEquals("This phone can't export that. Try Standard or MP4", failureMessage("V", "[h264_mediacodec @ 0x1] MediaCodec configure failed"))
        assertEquals("Couldn't export V", failureMessage("V", "Invalid data found when processing input"))
    }
}
