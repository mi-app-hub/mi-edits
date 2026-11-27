package com.jlees.miedits

import com.jlees.miedits.export.*
import com.jlees.miedits.projects.*
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ffmpeg/build.sh builds only the filters, encoders and muxers on its lists. Every one the app's commands use must be
 * on them, or that export (or the waveforms) fails on the phone with "No such filter" / "Unknown encoder".
 */
class FfmpegBuildTest {
    private val script = File("../ffmpeg/build.sh").takeIf { it.exists() } ?: File("ffmpeg/build.sh")
    private fun list(name: String) = script.readLines().first { it.startsWith("$name=") }.substringAfter('=').split(',').toSet()

    private fun clip(id: String, ms: Long, t: Transition = Transition()) = Clip(id, "file:///$id.mp4", id, ms, width = 1920, height = 1080, transition = t,
        adjust = Adjust(0.2f, 0.2f, 0.2f, 0.2f, 0.2f), speed = 1.5f, fadeInMs = 200, pitch = 2)

    /** Projects using every feature: cuts and each transition, colour, speed, pitch, lanes, loudness. */
    private fun projects(): List<Project> {
        val clips = TransitionKind.entries.mapIndexed { i, k -> clip("c$i", 3000, Transition(k, 400)) } + clip("last", 2000)
        val video = Project("v", "V", Kind.VIDEO, clips = clips, createdAt = 0).addAudio(AudioClip("m", "u", "s", AudioKind.MUSIC, 0, 500, 9000, fadeInMs = 100)).detachAudio("c0", "d")
        return listOf(video, video.copy(clips = clips.map { it.copy(transition = Transition()) }), video.copy(kind = Kind.AUDIO, normalize = true))
    }

    private fun plans(): List<Plan> = projects().flatMap { p ->
        if (p.kind == Kind.AUDIO) AudioFormat.entries.map { exportPlan(p, ExportOptions(audio = it), { it }, "o") }
        else VideoFormat.entries.map { exportPlan(p, ExportOptions(video = it), { it }, "o") }
    }

    @Test fun everyFilterIsBuilt() {
        val built = list("FILTERS")
        val used = plans().flatMap { plan ->
            plan.args[plan.args.indexOf("-filter_complex") + 1].split(';', ',')
                .map { it.replace(Regex("\\[[^]]*]"), "").substringBefore('=').trim() }
                .filter { it.matches(Regex("[a-z][a-z0-9_]*")) }
        }.toSet()
        assertTrue("not built: ${used - built}", built.containsAll(used))
    }

    @Test fun everyEncoderAndFormatIsBuilt() {
        val encoders = list("ENCODERS"); val muxers = list("MUXERS")
        val used = plans().flatMap { p -> p.args.zipWithNext().filter { it.first == "-c:v" || it.first == "-c:a" }.map { it.second } }.toSet()
        assertTrue("not built: ${used - encoders}", encoders.containsAll(used))
        val muxerFor = mapOf("mp4" to "mp4", "mov" to "mov", "webm" to "webm", "mkv" to "matroska", "gif" to "gif", "mp3" to "mp3",
            "m4a" to "ipod", "wav" to "wav", "flac" to "flac", "opus" to "opus", "ogg" to "ogg")
        val formats = plans().map { muxerFor.getValue(it.ext) }.toSet() + "pcm_s16le" // the waveforms' raw samples
        assertTrue("not built: ${formats - muxers}", muxers.containsAll(formats))
    }
}
