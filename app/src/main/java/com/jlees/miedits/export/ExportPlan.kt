// What an export asks of ffmpeg: a project and the export choices in, the command out. Pure (no Android), so every
// part of it is tested: each clip cut from its file, sped up or slowed, fitted into the frame and coloured; the main
// track joined by cuts or transitions; the audio lanes mixed under it; and the chosen format's encoders.
package com.jlees.miedits.export

import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.AudioClip
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.TransitionKind
import com.jlees.miedits.projects.clipStarts
import com.jlees.miedits.projects.duration
import com.jlees.miedits.projects.length
import com.jlees.miedits.projects.transitionAfter
import java.util.Locale
import kotlin.math.pow

/** Export quality: [short] is the frame's shorter side (Best: the clips' own, up to 4K). */
enum class Quality(val label: String, val short: Int) { SMALL("Small", 720), STANDARD("Standard", 1080), BEST("Best", 2160) }

enum class VideoFormat(val label: String, val ext: String, val mime: String) {
    MP4("MP4", "mp4", "video/mp4"), MOV("MOV", "mov", "video/quicktime"), WEBM("WebM", "webm", "video/webm"),
    MKV("MKV", "mkv", "video/x-matroska"), GIF("GIF", "gif", "image/gif"),
}

enum class AudioFormat(val label: String, val ext: String, val mime: String) {
    MP3("MP3", "mp3", "audio/mpeg"), M4A("M4A", "m4a", "audio/mp4"), WAV("WAV", "wav", "audio/wav"),
    FLAC("FLAC", "flac", "audio/flac"), OPUS("Opus", "opus", "audio/ogg"), OGG("OGG", "ogg", "audio/ogg"),
}

data class ExportOptions(val quality: Quality = Quality.STANDARD, val video: VideoFormat = VideoFormat.MP4, val audio: AudioFormat = AudioFormat.MP3)

/** The command, and what it makes: [totalMs] long, [width]×[height] (0×0 for audio), about [estimateBytes]. */
data class Plan(val args: List<String>, val totalMs: Long, val width: Int, val height: Int, val estimateBytes: Long, val ext: String, val mime: String)

private const val RATE = 48000
private const val AUDIO_BITRATE = 192_000L
private const val GIF_FPS = 15
private const val GIF_MAX = 480

/**
 * What a failed export says, from ffmpeg's last lines ([log]): the usual causes with what to do about them, else just
 * that [name] couldn't be exported.
 */
fun failureMessage(name: String, log: String): String = when {
    log.contains("No space left", ignoreCase = true) -> "Not enough space to export"
    log.contains("opening encoder", ignoreCase = true) || (log.contains("_mediacodec") && log.contains("fail", ignoreCase = true)) ->
        "This phone can't export that. Try Standard or MP4"
    else -> "Couldn't export $name"
}

/** Numbers as ffmpeg reads them: always a dot, whatever the phone's language. */
internal fun n(x: Double) = String.format(Locale.US, "%.3f", x).trimEnd('0').trimEnd('.')
private fun sec(ms: Long) = n(ms / 1000.0)

/** The frame a video project exports to, at [q]: its aspect ratio, the shorter side [Quality.short], even sizes. */
fun frameSize(p: Project, q: Quality): Pair<Int, Int> {
    val video = p.clips.filter { it.hasVideo && it.width > 0 && it.height > 0 }
    val sourceShort = video.maxOfOrNull { minOf(it.width, it.height) } ?: 1080
    val short = if (q == Quality.BEST) sourceShort.coerceIn(720, Quality.BEST.short) else q.short
    val (rw, rh) = if (p.aspect == Aspect.ORIGINAL) video.firstOrNull()?.let { it.width to it.height } ?: (9 to 16) else p.aspect.w to p.aspect.h
    fun even(x: Double) = (Math.round(x / 2) * 2).toInt()
    return if (rw <= rh) even(short.toDouble()) to even(short.toDouble() * rh / rw) else even(short.toDouble() * rw / rh) to even(short.toDouble())
}

/** The frame rate a video project exports at: 30, or 60 at Best when a clip was filmed at 50 or more. */
fun frameRate(p: Project, q: Quality): Int = if (q == Quality.BEST && p.clips.any { it.hasVideo && it.fps >= 50f }) 60 else 30

/** atempo only goes from 0.5× to 2× at a time: a bigger change is a chain of them. */
internal fun atempo(f: Double): List<String> {
    if (kotlin.math.abs(f - 1.0) < 1e-6) return emptyList()
    val out = ArrayList<String>(); var x = f
    while (x > 2.0) { out += "atempo=2"; x /= 2.0 }
    while (x < 0.5) { out += "atempo=0.5"; x /= 0.5 }
    out += "atempo=${n(x)}"
    return out
}

/** A clip's colour sliders as ffmpeg filters (matching the preview's: Preview.kt). */
internal fun adjustFilters(c: Clip): List<String> {
    val a = c.adjust
    if (a.isNone) return emptyList()
    val out = ArrayList<String>()
    // LGPL filters only (ffmpeg's eq is GPL): brightness and contrast on the luma, saturation with hue
    if (a.brightness != 0f || a.contrast != 0f)
        out += "lutyuv=y='clip((val-128)*${n(1.0 + a.contrast * 0.5)}+128+${n(a.brightness * 0.25 * 255)},0,255)'"
    if (a.saturation != 0f) out += "hue=s=${n(1.0 + a.saturation)}"
    if (a.warmth != 0f || a.tint != 0f)
        out += "colorchannelmixer=rr=${n(1.0 + a.warmth * 0.12)}:gg=${n(1.0 - a.tint * 0.12)}:bb=${n(1.0 - a.warmth * 0.12)}"
    return out
}

/** Sound filters shared by main-track clips and lane sounds: speed (pitch kept), pitch, volume, fades, one format. */
private fun soundChain(speed: Float, pitch: Int, volume: Float, fadeIn: Long, fadeOut: Long, lengthMs: Long): List<String> {
    val out = arrayListOf("asetpts=PTS-STARTPTS", "aresample=$RATE")
    val r = 2.0.pow(pitch / 12.0)
    if (pitch != 0) out += listOf("asetrate=${n(RATE * r)}", "aresample=$RATE")
    out += atempo(speed / r)
    if (volume != 1f) out += "volume=${n(volume.toDouble())}"
    if (fadeIn > 0) out += "afade=t=in:st=0:d=${sec(fadeIn)}"
    if (fadeOut > 0) out += "afade=t=out:st=${sec((lengthMs - fadeOut).coerceAtLeast(0))}:d=${sec(fadeOut)}"
    out += "aformat=sample_fmts=fltp:channel_layouts=stereo"
    return out
}

private fun xfadeName(k: TransitionKind) = when (k) {
    TransitionKind.FADE -> "fade"; TransitionKind.DISSOLVE -> "dissolve"
    TransitionKind.FADE_BLACK -> "fadeblack"; TransitionKind.FADE_WHITE -> "fadewhite"; TransitionKind.CUT -> "fade"
}

/**
 * The export of [p] with [o], written to [out]. [path] turns a clip's uri into a path ffmpeg can open (Ffmpeg.Inputs).
 * A project with no clips has nothing to export: callers check first.
 */
fun exportPlan(p: Project, o: ExportOptions, path: (String) -> String, out: String): Plan {
    require(p.clips.isNotEmpty()) { "Nothing to export" }
    val video = p.kind == Kind.VIDEO
    val gif = video && o.video == VideoFormat.GIF
    // a GIF has no sound, so the graph leaves it out entirely (ffmpeg 7 trips over sound sent only to a null sink)
    val sound = !gif
    val (w, h) = if (video) frameSize(p, o.quality) else 0 to 0
    val fps = if (video) frameRate(p, o.quality) else 0
    val total = p.duration()
    val starts = p.clipStarts()

    val args = ArrayList<String>()
    val graph = ArrayList<String>()
    var input = 0
    fun addInput(uri: String, fromMs: Long, lengthMs: Long): Int {
        args += listOf("-ss", sec(fromMs), "-t", sec(lengthMs), "-i", path(uri))
        return input++
    }

    // ---- each main-track clip: its picture as [v<i>], its sound as [a<i>] (silence when it has none, or it's detached)
    p.clips.forEachIndexed { i, c ->
        val len = c.length()
        val k = addInput(c.uri, c.inMs, c.outMs - c.inMs)
        if (video) {
            graph += if (c.hasVideo) {
                // colour first, on the clip's own picture: after the padding it would tint the black bars too
                (listOf("setpts=(PTS-STARTPTS)/${n(c.speed.toDouble())}", "fps=$fps", "format=yuv420p") + adjustFilters(c) +
                    listOf("scale=$w:$h:force_original_aspect_ratio=decrease", "pad=$w:$h:(ow-iw)/2:(oh-ih)/2:color=black", "setsar=1", "format=yuv420p"))
                    .joinToString(",", "[$k:v]", "[v$i]")
            } else "color=c=black:s=${w}x$h:r=$fps:d=${sec(len)},format=yuv420p,setsar=1[v$i]"
        }
        if (sound) graph += if (c.hasAudio && !c.audioDetached) soundChain(c.speed, c.pitch, c.volume, c.fadeInMs, c.fadeOutMs, len).joinToString(",", "[$k:a]", "[a$i]")
            else "anullsrc=r=$RATE:cl=stereo,atrim=duration=${sec(len)},aformat=sample_fmts=fltp:channel_layouts=stereo[a$i]"
    }

    // ---- the main track joined: one concat when it's all cuts, else clip by clip (concat for a cut, xfade for a transition)
    val n = p.clips.size
    var v = "v0"; var a = "a0"
    if ((0 until n - 1).all { p.transitionAfter(it).kind == TransitionKind.CUT }) {
        if (n > 1) {
            graph += (0 until n).joinToString("") { (if (video) "[v$it]" else "") + (if (sound) "[a$it]" else "") } +
                "concat=n=$n:v=${if (video) 1 else 0}:a=${if (sound) 1 else 0}" + (if (video) "[vm]" else "") + (if (sound) "[am]" else "")
            v = "vm"; a = "am"
        }
    } else for (i in 1 until n) {
        val t = p.transitionAfter(i - 1)
        if (t.kind == TransitionKind.CUT) {
            if (video) graph += "[$v][v$i]concat=n=2:v=1:a=0[vj$i]"
            if (sound) graph += "[$a][a$i]concat=n=2:v=0:a=1[aj$i]"
        } else {
            if (video) graph += "[$v][v$i]xfade=transition=${xfadeName(t.kind)}:duration=${sec(t.ms)}:offset=${sec(starts[i])}[vj$i]"
            if (sound) graph += "[$a][a$i]acrossfade=d=${sec(t.ms)}[aj$i]"
        }
        v = "vj$i"; a = "aj$i"
    }

    // ---- the audio lanes, each sound delayed to its place, mixed under the main track's sound
    val lanes = if (!sound) emptyList() else p.audio.sortedWith(compareBy<AudioClip>({ it.lane }, { it.startMs }))
    lanes.forEachIndexed { j, s ->
        val k = addInput(s.uri, s.inMs, s.outMs - s.inMs)
        graph += (soundChain(s.speed, s.pitch, s.volume, s.fadeInMs, s.fadeOutMs, s.length()) + "adelay=${s.startMs}:all=1").joinToString(",", "[$k:a]", "[b$j]")
    }
    if (lanes.isNotEmpty()) {
        graph += "[$a]" + lanes.indices.joinToString("") { "[b$it]" } + "amix=inputs=${lanes.size + 1}:duration=longest:normalize=0[amix]"
        a = "amix"
    }
    if (!video && p.normalize) { graph += "[$a]loudnorm=I=-16:TP=-1.5:LRA=11,aresample=$RATE[anorm]"; a = "anorm" }

    // ---- the picture runs as long as the sound: black after the last clip when a sound goes on past it
    val mainLen = starts.last() + p.clips.last().length()
    if (video && total > mainLen) { graph += "[$v]tpad=stop_mode=add:stop_duration=${sec(total - mainLen)}:color=black[vpad]"; v = "vpad" }
    if (gif) {
        val gw = minOf(w, GIF_MAX)
        graph += "[$v]fps=$GIF_FPS,scale=$gw:-2:flags=lanczos,split[g1][g2];[g1]palettegen[pal];[g2][pal]paletteuse[vgif]"
        v = "vgif"
    }

    args += listOf("-filter_complex", graph.joinToString(";"))
    if (video) args += listOf("-map", "[$v]")
    if (!gif) args += listOf("-map", "[$a]")
    args += listOf("-t", sec(total))

    val vBitrate = if (video && !gif) (w.toLong() * h * fps * 8 / 100).coerceIn(1_000_000, 60_000_000) else 0L
    val (ext, mime) = when {
        gif -> { args += listOf("-loop", "0"); VideoFormat.GIF.ext to VideoFormat.GIF.mime }
        video -> {
            args += when (o.video) {
                VideoFormat.WEBM -> listOf("-c:v", "vp8_mediacodec", "-b:v", "$vBitrate", "-c:a", "opus", "-strict", "-2", "-b:a", "128k")
                else -> listOf("-c:v", "h264_mediacodec", "-b:v", "$vBitrate", "-g", "${fps * 2}", "-c:a", "aac", "-b:a", "${AUDIO_BITRATE / 1000}k")
            }
            if (o.video == VideoFormat.MP4 || o.video == VideoFormat.MOV) args += listOf("-movflags", "+faststart")
            o.video.ext to o.video.mime
        }
        else -> {
            args += listOf("-vn") + when (o.audio) {
                AudioFormat.MP3 -> listOf("-c:a", "libmp3lame", "-q:a", "2")
                AudioFormat.M4A -> listOf("-c:a", "aac", "-b:a", "${AUDIO_BITRATE / 1000}k")
                AudioFormat.WAV -> listOf("-c:a", "pcm_s16le")
                AudioFormat.FLAC -> listOf("-c:a", "flac")
                AudioFormat.OPUS -> listOf("-c:a", "opus", "-strict", "-2", "-b:a", "128k")
                AudioFormat.OGG -> listOf("-c:a", "vorbis", "-strict", "-2", "-q:a", "5")
            }
            o.audio.ext to o.audio.mime
        }
    }
    args += out

    val estimate = when {
        gif -> minOf(w, GIF_MAX).toLong() * (minOf(w, GIF_MAX).toLong() * h / maxOf(w, 1)) * GIF_FPS * total / 1000 / 6
        video -> (vBitrate + AUDIO_BITRATE) * total / 8000
        o.audio == AudioFormat.WAV -> RATE * 4L * total / 1000
        o.audio == AudioFormat.FLAC -> RATE * 4L * total / 1000 * 6 / 10
        else -> AUDIO_BITRATE * total / 8000
    }
    return Plan(args, total, w, h, estimate, ext, mime)
}
