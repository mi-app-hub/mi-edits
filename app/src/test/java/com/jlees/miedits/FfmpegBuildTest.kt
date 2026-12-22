package com.jlees.miedits

import com.jlees.miedits.export.*
import com.jlees.miedits.projects.*
import org.junit.Assert.assertEquals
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

    /** Every part of a look: colour (a table), clarity, texture, sharpening, vignette and grain. */
    private val fullLook = com.jlees.miedits.effects.Look(exposure = 0.3f, clarity = 0.4f, texture = 0.2f, sharpen = 0.5f, vignette = -0.4f, grain = 0.3f)

    /** Every sound effect, wide and narrow. */
    private val fullFx = com.jlees.miedits.effects.SoundFx(eq = listOf(0.5f, -0.5f, 0f, 0.2f, 0.1f), compress = 0.5f, denoise = 0.4f, reverb = 0.3f, width = 0.4f, voice = true,
        pitch = 3f, wobble = 0.5f, robot = 0.6f, muffle = 0.4f, gain = 0.5f)

    /** Every kind of overlay and every way of animating, masking and keying one. */
    private val overlays = listOf(
        Overlay("t", OverlayKind.TEXT, 0, 2000, text = "Hi", animIn = OverlayAnim.SLIDE, animOut = OverlayAnim.RISE),
        Overlay("s", OverlayKind.STICKER, 500, 2000, layer = 1, text = "🔥", animIn = OverlayAnim.ZOOM, animOut = OverlayAnim.ZOOM),
        Overlay("p", OverlayKind.PHOTO, 1000, 2000, uri = "file:///o.png", width = 800, height = 600),
        // keyframed: moved, sized and turned over time
        Overlay("k", OverlayKind.TEXT, 0, 3000, text = "Key", keys = listOf(Keyframe(0, mapOf(Prop.X to 0.2f, Prop.SCALE to 0.3f, Prop.ROTATION to 0f)),
            Keyframe(1500, mapOf(Prop.X to 0.8f, Prop.SCALE to 0.6f, Prop.ROTATION to 45f), Ease.LINEAR))),
        Overlay("kv", OverlayKind.VIDEO, 0, 2000, layer = 4, uri = "file:///pip.mp4", sourceMs = 5000, width = 1280, height = 720,
            keys = listOf(Keyframe(0, mapOf(Prop.Y to 0.2f, Prop.ROTATION to -20f)), Keyframe(1000, mapOf(Prop.Y to 0.7f, Prop.ROTATION to 20f)))),
        Overlay("v", OverlayKind.VIDEO, 1000, 3000, layer = 2, uri = "file:///pip.mp4", sourceMs = 5000, width = 1280, height = 720, hasAudio = true,
            key = 0x00FF00, shape = OverlayShape.CIRCLE, rotation = 15f, opacity = 0.8f, look = fullLook),
        Overlay("v2", OverlayKind.VIDEO, 0, 1000, layer = 3, uri = "file:///pip.mp4", sourceMs = 5000, shape = OverlayShape.ROUNDED),
    )

    /** Projects using every feature: cuts and each transition, colour, looks, photos, speed, pitch, lanes, loudness. */
    private fun projects(): List<Project> {
        val clips = TransitionKind.entries.mapIndexed { i, k -> clip("c$i", 3000, Transition(k, 400)) } + clip("last", 2000).copy(look = fullLook, fx = fullFx.copy(width = -0.5f)) +
            // a keyframed framing (zooming and turning as it plays)
            clip("kf", 2000).copy(keys = listOf(Keyframe(0, mapOf(Prop.SCALE to 1f, Prop.ROTATION to 0f)), Keyframe(1500, mapOf(Prop.SCALE to 1.6f, Prop.ROTATION to 10f, Prop.X to 0.1f)))) +
            Clip("photo", "file:///p.jpg", "p", STILL_MAX_MS, outMs = 2000, still = true, hasAudio = false, width = 4000, height = 3000, look = fullLook.copy(vignette = 0.4f))
        val video = Project("v", "V", Kind.VIDEO, clips = clips, createdAt = 0).addAudio(AudioClip("m", "u", "s", AudioKind.MUSIC, 0, 500, 9000, fadeInMs = 100, fx = fullFx, duck = true)).detachAudio("c0", "d")
            .copy(fx = com.jlees.miedits.effects.SoundFx(preset = "podcast"), overlays = overlays)
        return listOf(video, video.copy(clips = clips.map { it.copy(transition = Transition()) }, backdrop = Backdrop(BackdropKind.BLUR)),
            video.copy(backdrop = Backdrop(BackdropKind.COLOR, 0xFFFF2D92)), video.copy(kind = Kind.AUDIO, normalize = true))
    }

    private fun plans(): List<Plan> = projects().flatMap { p ->
        if (p.kind == Kind.AUDIO) AudioFormat.entries.map { exportPlan(p, ExportOptions(audio = it), { it }, "o") } +
            listOf(exportPlan(p.copy(kind = Kind.VIDEO), ExportOptions(soundOnly = true), { it }, "o"))
        // with a photo not drawn yet (its look as filters) and drawn (its look already in it)
        else VideoFormat.entries.flatMap { f -> listOf<(Clip) -> String?>({ null }, { "/cache/still.jpg" }).map { still ->
            exportPlan(p, ExportOptions(video = f), { it }, "o", cube = { "/cache/look.cube" }, still = still,
                overlayPng = { "/cache/${it.id}.png" }, overlayMask = { "/cache/mask.png" }, overlayCube = { "/cache/look.cube" })
        } }
    }

    @Test fun previewCopiesUseOnlyWhatsBuilt() {
        val args = com.jlees.miedits.media.proxyArgs("/in.mp4", "/out.mp4")
        val filters = args[args.indexOf("-vf") + 1].replace(Regex("'[^']*'"), "").split(',').map { it.substringBefore('=') }
        assertTrue(filters.toString(), filters.all { it in list("FILTERS") })
        assertTrue(args[args.indexOf("-c:v") + 1] in list("ENCODERS") && args[args.indexOf("-c:a") + 1] in list("ENCODERS") && "mp4" in list("MUXERS"))
        // a whole picture every 10 frames, none predicted from later ones: any moment is near one to start from
        assertEquals("10", args[args.indexOf("-g") + 1]); assertEquals("0", args[args.indexOf("-bf") + 1])
        // labelled plain BT.709 by a filter (ffmpeg's encoder takes each frame's own label: an HLG video's copy said HLG)
        assertTrue(args[args.indexOf("-vf") + 1].endsWith("setparams=range=tv:color_primaries=bt709:color_trc=bt709:colorspace=bt709"))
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
        val used = plans().flatMap { p -> p.args.zipWithNext().filter { it.first == "-c:v" || it.first == "-c:a" }.map { it.second } }
            // (ffmpeg names libvpx's VP8 encoder "libvpx"; configure calls it libvpx_vp8)
            .map { if (it == "libvpx") "libvpx_vp8" else it }.toSet()
        assertTrue("not built: ${used - encoders}", encoders.containsAll(used))
        val muxerFor = mapOf("mp4" to "mp4", "mov" to "mov", "webm" to "webm", "mkv" to "matroska", "gif" to "gif", "mp3" to "mp3",
            "m4a" to "ipod", "wav" to "wav", "flac" to "flac", "opus" to "opus", "ogg" to "ogg")
        val formats = plans().map { muxerFor.getValue(it.ext) }.toSet() + "pcm_s16le" // the waveforms' raw samples
        assertTrue("not built: ${formats - muxers}", muxers.containsAll(formats))
    }

    @Test fun looksAndPhotosInTheGraph() {
        val p = projects().first()
        val plan = exportPlan(p, ExportOptions(), { it }, "o", cube = { "/c/look.cube" }, still = { "/c/still.jpg" })
        val g = plan.args[plan.args.indexOf("-filter_complex") + 1]
        assertTrue(g.contains("lut3d=file='/c/look.cube'"))
        assertTrue(g.contains("unsharp=") && g.contains("vignette=angle=") && g.contains("noise=c0s="))
        // the photo is read once (one frame, not decoded again for every frame) and held from memory for its length
        val i = plan.args.indexOf("/c/still.jpg")
        assertTrue(i > 0 && plan.args[i - 1] == "-i" && "-loop" !in plan.args.subList(maxOf(0, i - 4), i))
        assertTrue(g.contains("fps=30,loop=loop=59:size=1:start=0,setpts=N/(30*TB)"))
        // a vignette that lightens runs backward
        assertTrue(com.jlees.miedits.export.lookFilters(fullLook.copy(vignette = 0.5f), null, 1080).any { it.endsWith(":mode=backward") })
    }

    @Test fun soundEffectsInTheGraph() {
        val plan = exportPlan(projects().first(), ExportOptions(), { it }, "o", cube = { null }, still = { null })
        val g = plan.args[plan.args.indexOf("-filter_complex") + 1]
        assertTrue(g.contains("afftdn=") && g.contains("acompressor=") && g.contains("aecho=") && g.contains("extrastereo=") && g.contains("pan=stereo|"))
        // the music dips under the main track's sound
        assertTrue(g.contains("sidechaincompress"))
        // nothing is added for no effects
        assertTrue(com.jlees.miedits.effects.soundFilters(com.jlees.miedits.effects.SoundFx()).isEmpty())
        // a setting of its own wins over its preset's
        assertTrue(com.jlees.miedits.effects.SoundFx(compress = 0.1f, preset = "radio").resolved().compress == 0.1f)
    }

    @Test fun overlaysInTheGraph() {
        val plan = exportPlan(projects().first(), ExportOptions(), { it }, "o", overlayPng = { "/c/${it.id}.png" }, overlayMask = { "/c/mask-${it.id}.png" })
        val g = plan.args[plan.args.indexOf("-filter_complex") + 1]
        // each one laid on for its stretch, lowest row first (and the keyframed clip on its background)
        assertEquals(8, Regex("overlay=x=").findAll(g).count())
        assertTrue(g.indexOf("between(t,0,2)") < g.indexOf("between(t,1,4)"))
        // the video's green screen and circle together, turned, see-through, and its sound mixed in
        assertTrue(g.contains("chromakey=0x00FF00") && g.contains("blend=all_mode=multiply") && g.contains("rotate=a=") && g.contains("colorchannelmixer=aa=0.8"))
        assertTrue(g.contains("adelay=1000:all=1[ob"))
        // a sticker zooms in and out, text slides in and rises out
        assertTrue(g.contains(":eval=frame") && g.contains("-W*0.15*") && g.contains("+H*0.08*"))
        // a picture without its drawing is left out
        val none = exportPlan(projects().first(), ExportOptions(), { it }, "o")
        assertEquals(4, Regex("overlay=x=").findAll(none.args[none.args.indexOf("-filter_complex") + 1]).count())
        // keyframed: moved, sized and turned over time, a clip's framing too
        assertTrue(g.contains("ow='hypot(iw,ih)'") && g.contains("W*(if(lt(t,") && g.contains("trunc(iw*(if(lt(t,"))
    }

    @Test fun funVoicesBackgroundsAndSoundOnly() {
        val g = com.jlees.miedits.effects.soundFilters(fullFx).joinToString(",")
        assertTrue(g.contains("asetrate=") && g.contains("aeval='val(ch)*") && g.contains("vibrato=") && g.contains("lowpass=") && g.contains("volume=9dB") && g.contains("alimiter"))
        // a preset of the fun ones goes through too, and a setting of its own still wins
        assertTrue(com.jlees.miedits.effects.SoundFx(preset = "robot").resolved().robot > 0f)
        assertTrue(com.jlees.miedits.effects.SoundFx(preset = "high", pitch = -2f).resolved().pitch == -2f)
        val all = plans().map { it.args[it.args.indexOf("-filter_complex") + 1] }
        assertTrue(all.any { it.contains("gblur=sigma=") } && all.any { it.contains("color=0xFF2D92") })
        // a video's sound alone: no picture in it, an audio file out
        val sound = exportPlan(projects().first(), ExportOptions(soundOnly = true, audio = AudioFormat.WAV), { it }, "o")
        assertTrue("-map" in sound.args && sound.args.none { it.startsWith("[v") } && sound.ext == "wav" && sound.width == 0)
    }

    @Test fun reversingGoesAPieceAtATimeLastFirst() {
        val r = reversePlan("/in.mp4", 1000, 4500, hasVideo = true, hasAudio = false, dir = "/d", listPath = "/d/l.txt", out = "/o.mp4")
        assertTrue(r.pieces.size == 3)
        // the first piece is the end of the cut
        assertTrue(r.pieces[0].subList(0, 4) == listOf("-ss", "3.5", "-t", "2") && r.pieces[2].subList(0, 4) == listOf("-ss", "1", "-t", "0.5"))
        assertTrue(r.pieces.all { "reverse,format=yuv420p" in it && "-an" in it })
        assertTrue(r.list.lines() == listOf("file '/d/piece0.mp4'", "file '/d/piece1.mp4'", "file '/d/piece2.mp4'") && "concat" in r.join)
        assertTrue("concat" in list("DEMUXERS") && "mpeg4" in list("ENCODERS"))
    }
}
