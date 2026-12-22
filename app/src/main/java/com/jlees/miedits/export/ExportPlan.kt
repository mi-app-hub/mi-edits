// What an export asks of ffmpeg: a project and the export choices in, the command out. Pure (no Android), so every
// part of it is tested: each clip cut from its file, sped up or slowed, fitted into the frame and coloured; the main
// track joined by cuts or transitions; the audio lanes mixed under it; and the chosen format's encoders.
package com.jlees.miedits.export

import com.jlees.miedits.projects.varies
import com.jlees.miedits.projects.at
import com.jlees.miedits.projects.volumeAt
import com.jlees.miedits.effects.withPresetDetail
import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.AudioClip
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.projects.edgeIn
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.clock
import com.jlees.miedits.projects.Overlay
import com.jlees.miedits.projects.OverlayAnim
import com.jlees.miedits.projects.OverlayKind
import com.jlees.miedits.projects.RISE_BY
import com.jlees.miedits.projects.SLIDE_BY
import com.jlees.miedits.projects.ZOOM_FROM
import com.jlees.miedits.projects.animMs
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.TransitionKind
import com.jlees.miedits.projects.clipStarts
import com.jlees.miedits.projects.duration
import com.jlees.miedits.projects.length
import com.jlees.miedits.projects.transitionAfter
import com.jlees.miedits.projects.extension
import com.jlees.miedits.projects.handles
import com.jlees.miedits.projects.Keyframe
import com.jlees.miedits.projects.Prop
import com.jlees.miedits.projects.Ease
import com.jlees.miedits.projects.largest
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

/** [soundOnly]: a video project's sound alone, as [audio]. */
data class ExportOptions(val quality: Quality = Quality.STANDARD, val video: VideoFormat = VideoFormat.MP4, val audio: AudioFormat = AudioFormat.MP3, val soundOnly: Boolean = false,
    /** The file's own date (ms; its creation_time), or null for now. */
    val datedAt: Long? = null,
    /** Frames a second, chosen (24, 30, 60); 0: as frameRate works it out from the clips and quality. */
    val fps: Int = 0)

/** The command, and what it makes: [totalMs] long, [width]×[height] (0×0 for audio), about [estimateBytes]. */
data class Plan(val args: List<String>, val totalMs: Long, val width: Int, val height: Int, val estimateBytes: Long, val ext: String, val mime: String)

/** Every sound's sample rate through an export (and the quick cuts, which must count samples as it does). */
internal const val RATE = 48000
private const val AUDIO_BITRATE = 192_000L
private const val GIF_FPS = 15
private const val GIF_MAX = 480

/**
 * A clip's picture ([chain], a filter chain so far) fitted into the [w]×[h] frame as [label], with what fills the rest:
 * black, a colour, or the picture itself filling the frame, blurred, behind it.
 */
private fun fitted(chain: String, b: com.jlees.miedits.projects.Backdrop, w: Int, h: Int, label: String, fps: Int, fills: Boolean = false,
                   place: com.jlees.miedits.projects.Placement = com.jlees.miedits.projects.Placement(), clipW: Int = 0, clipH: Int = 0): String {
    if (!place.isNone) return placed(chain, b, w, h, label, place, clipW, clipH, fps)
    val fit = "scale=$w:$h:force_original_aspect_ratio=decrease"
    // the blurred picture behind is made at an eighth of the size (a blur that wide loses nothing, and a full-size one
    // was most of an export's time); a clip that already fills the frame has nothing around it to fill (one a hair off
    // its shape is filled to the edges, a few pixels cropped, rather than given thin black bars)
    return when (b.kind) {
        com.jlees.miedits.projects.BackdropKind.BLUR -> if (fills) "$chain,scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,setsar=1,format=yuv420p[$label]" else
            "$chain,split[${label}f][${label}b];[${label}b]${blurGround(w, h)}[${label}bb];" +
                "[${label}f]$fit[${label}ff];[${label}bb][${label}ff]overlay=(W-w)/2:(H-h)/2,setsar=1,format=yuv420p[$label]"
        else -> "$chain,$fit,pad=$w:$h:(ow-iw)/2:(oh-ih)/2:color=${colorOf(b)},setsar=1,format=yuv420p[$label]"
    }
}

/**
 * The part of a [clipW]×[clipH] picture fitted in a [w]×[h] frame that its framing [pl] leaves in view (as the crop
 * x, y, width, height of the fitted picture, even numbers), and where that part's middle lands in the frame once
 * zoomed and turned: only what shows is zoomed, so a big zoom doesn't make every frame huge. Null when none of it shows.
 * Pure, for its test.
 */
internal fun placedPart(clipW: Int, clipH: Int, w: Int, h: Int, pl: com.jlees.miedits.projects.Placement): Pair<IntArray, FloatArray>? {
    val fit = minOf(w.toDouble() / clipW, h.toDouble() / clipH)
    val fw = (clipW * fit / 2).toInt() * 2; val fh = (clipH * fit / 2).toInt() * 2
    val a = Math.toRadians(pl.rotation.toDouble()); val cos = kotlin.math.cos(a); val sin = kotlin.math.sin(a)
    val cx = w / 2.0 + pl.x * w; val cy = h / 2.0 + pl.y * h
    // the frame's corners back in the fitted picture's own place (from its middle): turned back, at its size
    var x0 = Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
    for ((px, py) in listOf(0.0 to 0.0, w.toDouble() to 0.0, 0.0 to h.toDouble(), w.toDouble() to h.toDouble())) {
        val dx = px - cx; val dy = py - cy
        val qx = (cos * dx + sin * dy) / pl.scale; val qy = (-sin * dx + cos * dy) / pl.scale
        x0 = minOf(x0, qx); y0 = minOf(y0, qy); x1 = maxOf(x1, qx); y1 = maxOf(y1, qy)
    }
    // that, inside the picture, a pixel to spare each side, in whole even pixels
    val l = ((x0 + fw / 2.0 - 2).coerceIn(0.0, fw.toDouble()) / 2).toInt() * 2
    val t = ((y0 + fh / 2.0 - 2).coerceIn(0.0, fh.toDouble()) / 2).toInt() * 2
    val r = (kotlin.math.ceil((x1 + fw / 2.0 + 2).coerceIn(0.0, fw.toDouble()) / 2) * 2).toInt()
    val btm = (kotlin.math.ceil((y1 + fh / 2.0 + 2).coerceIn(0.0, fh.toDouble()) / 2) * 2).toInt()
    if (r - l < 2 || btm - t < 2) return null
    // the part's middle, from the picture's middle, zoomed and turned into the frame
    val mx = (l + r) / 2.0 - fw / 2.0; val my = (t + btm) / 2.0 - fh / 2.0
    val sx = cx + (cos * mx - sin * my) * pl.scale; val sy = cy + (sin * mx + cos * my) * pl.scale
    return intArrayOf(l, t, r - l, btm - t, fw, fh) to floatArrayOf(sx.toFloat(), sy.toFloat())
}

/**
 * [chain] as [label]f, and the background a framed clip is laid on as [label]g: the clip blurred, or black or a colour
 * made on its own at [fps] (laid on with `shortest=1`: it never ends). Not the clip split and painted over: the split
 * frame was copied to be painted, every frame, and that was most of a framed clip's export time (2026-12-17). [fps] 0:
 * a photo's one frame (painted over: a ground of its own ended it before its frame came).
 */
/**
 * The blurred picture behind a clip, filling a [w]×[h] frame: made at an eighth of the size (a blur that wide loses
 * nothing, and a full-size one was most of an export's time), then brought up. The fit's and a framed clip's ground alike.
 */
private fun blurGround(w: Int, h: Int): String {
    val bw = maxOf(2, w / 8 / 2 * 2); val bh = maxOf(2, h / 8 / 2 * 2)
    return "scale=$bw:$bh:force_original_aspect_ratio=increase,crop=$bw:$bh,gblur=sigma=${n(minOf(w, h) / 24.0 / 8)},scale=$w:$h"
}

private fun colorOf(b: com.jlees.miedits.projects.Backdrop) = if (b.kind == com.jlees.miedits.projects.BackdropKind.COLOR) "0x%06X".format(b.color and 0xFFFFFF) else "black"

private fun grounded(chain: String, b: com.jlees.miedits.projects.Backdrop, w: Int, h: Int, label: String, fps: Int): String {
    return when (b.kind) {
        com.jlees.miedits.projects.BackdropKind.BLUR -> "$chain,split[${label}f][${label}b];[${label}b]${blurGround(w, h)},format=yuv420p[${label}g]"
        else -> if (fps == 0) "$chain,split[${label}f][${label}b];[${label}b]drawbox=x=0:y=0:w=iw:h=ih:color=${colorOf(b)}:t=fill,scale=$w:$h,format=yuv420p[${label}g]"
            else "$chain[${label}f];color=c=${colorOf(b)}:s=${w}x$h:r=$fps,format=yuv420p[${label}g]"
    }
}

/**
 * A clip whose framing is keyframed ([c].keys), as [placed] draws a fixed one but moving over time: fitted, turned,
 * zoomed and laid on its background frame by frame, from expressions of the same curves the preview follows. [extInMs]:
 * how far before its own start its chain's clock starts (its run-on into a transition before it).
 */
private fun placedKeyed(chain: String, b: com.jlees.miedits.projects.Backdrop, w: Int, h: Int, label: String, c: Clip, extInMs: Long, fps: Int): String {
    val sec = { at: Long -> ((at - c.inMs) / c.speed + extInMs) / 1000.0 }
    fun e(p: Prop, base: Float) = keyExpr(c.keys, p, base, secOf = sec)
    val pl = c.place
    // turned only when some keyframe turns it: every keyframe holds a turn (0 when never turned), and a hypot-sized
    // see-through canvas turned and zoomed every frame was most of a keyframed clip's export time (the user, 2026-12-17:
    // an 18 s edit took a minute); unturned it's opaque, laid on with no blending
    val turned = pl.rotation != 0f || c.keys.any { (it.values[Prop.ROTATION] ?: 0f) != 0f }
    val turn = if (turned)
        ",rotate=a='${e(Prop.ROTATION, pl.rotation)}*PI/180':ow='hypot(iw,ih)':oh='hypot(iw,ih)':c=black@0" else ""
    val z = e(Prop.SCALE, pl.scale)
    return "${grounded(chain, b, w, h, label, fps)};" +
        "[${label}f]scale=$w:$h:force_original_aspect_ratio=decrease,format=${if (turned) "yuva420p" else "yuv420p"}$turn," +
        "scale=w='max(2,trunc(iw*$z/2)*2)':h='max(2,trunc(ih*$z/2)*2)':eval=frame[${label}c];" +
        "[${label}g][${label}c]overlay=x='W/2+W*${e(Prop.X, pl.x)}-w/2':y='H/2+H*${e(Prop.Y, pl.y)}-h/2':format=auto:shortest=1,setsar=1,format=yuv420p[$label]"
}

/**
 * A clip where its framing [pl] puts it in a [w]×[h] frame (zoomed, moved, turned; [clipW]×[clipH] its size as shown),
 * on the video's background: the part in view cut out, zoomed, turned (see-through round it), laid over the colour or
 * the clip blurred, as the preview's BackdropEffect draws it.
 */
private fun placed(chain: String, b: com.jlees.miedits.projects.Backdrop, w: Int, h: Int, label: String, pl: com.jlees.miedits.projects.Placement, clipW: Int, clipH: Int, fps: Int): String {
    val fit = "scale=$w:$h:force_original_aspect_ratio=decrease"
    val a = n(Math.toRadians(pl.rotation.toDouble()))
    val turn = if (pl.rotation != 0f) ",rotate=$a:ow=rotw($a):oh=roth($a):c=black@0" else ""
    // (see-through only when turned: unturned, it's laid on with nothing to blend)
    val fmt = if (pl.rotation != 0f) "yuva420p" else "yuv420p"
    val part = if (clipW > 0 && clipH > 0) placedPart(clipW, clipH, w, h, pl) else null
    val picture = if (part != null) {
        val (cut, at) = part
        val zw = maxOf(2, Math.round(cut[2] * pl.scale / 2) * 2); val zh = maxOf(2, Math.round(cut[3] * pl.scale / 2) * 2)
        "[${label}f]scale=${cut[4]}:${cut[5]},crop=${cut[2]}:${cut[3]}:${cut[0]}:${cut[1]},scale=$zw:$zh,format=$fmt$turn[${label}c];" +
            "[${label}g][${label}c]overlay=x=${n(at[0].toDouble())}-w/2:y=${n(at[1].toDouble())}-h/2:format=auto:shortest=1"
    } else {
        // (its size unknown: zoomed whole, and placed by its middle)
        "[${label}f]$fit,scale=trunc(iw*${n(pl.scale.toDouble())}/2)*2:trunc(ih*${n(pl.scale.toDouble())}/2)*2,format=$fmt$turn[${label}c];" +
            "[${label}g][${label}c]overlay=x=(W-w)/2+${n(pl.x * w.toDouble())}:y=(H-h)/2+${n(pl.y * h.toDouble())}:format=auto:shortest=1"
    }
    return "${grounded(chain, b, w, h, label, fps)};$picture,setsar=1,format=yuv420p[$label]"
}

/**
 * The commands that play [lengthMs] of [input] from [fromMs] backwards into [out]: it's reversed a piece at a time
 * (ffmpeg holds a whole piece's frames to reverse it, so pieces keep that small), the last piece first, then the pieces
 * are joined as they are by the [list] file (written to [listPath] first). The pieces are encoded by ffmpeg's own MPEG-4
 * encoder at a high quality, not the phone's: Android's hardware encoder can stall on a reversed piece's burst of frames
 * at its end (seen on the emulator), and these are only a source for the edit (its export encodes them again).
 */
data class ReversePlan(val pieces: List<List<String>>, val join: List<String>, val list: String)
const val REVERSE_PIECE_MS = 2000L
fun reversePlan(input: String, fromMs: Long, lengthMs: Long, hasVideo: Boolean, hasAudio: Boolean, dir: String, listPath: String, out: String): ReversePlan {
    val n = ((lengthMs + REVERSE_PIECE_MS - 1) / REVERSE_PIECE_MS).toInt().coerceAtLeast(1)
    val files = (0 until n).map { "$dir/piece$it.mp4" }
    val pieces = (0 until n).map { k ->
        // piece k is the k-th from the end
        val end = fromMs + lengthMs - k * REVERSE_PIECE_MS
        val start = maxOf(fromMs, end - REVERSE_PIECE_MS)
        listOf("-ss", sec(start), "-t", sec(end - start), "-i", input) +
            (if (hasVideo) listOf("-vf", "reverse,format=yuv420p", "-c:v", "mpeg4", "-q:v", "2") else listOf("-vn")) +
            (if (hasAudio) listOf("-af", "areverse", "-c:a", "aac", "-b:a", "${AUDIO_BITRATE / 1000}k") else listOf("-an")) + files[k]
    }
    val list = files.joinToString("\n") { "file '${it.replace("'", "'\\''")}'" }
    return ReversePlan(pieces, listOf("-f", "concat", "-safe", "0", "-i", listPath, "-c", "copy", "-movflags", "+faststart", out), list)
}

/**
 * [prop] over keyframes [keys] as an ffmpeg expression of t ([secOf]: a keyframe's time on that clock, seconds): the
 * same curve as Keyframes.valueAt (held before the first and after the last, eased as each says on to the next); [base]
 * when none sets it. Pure, for its test.
 */
internal fun keyExpr(keys: List<Keyframe>, prop: Prop, base: Float, t: String = "t", secOf: (Long) -> Double): String {
    val ks = keys.filter { prop in it.values }.sortedBy { it.at }
    if (ks.isEmpty()) return "(${n(base.toDouble())})"
    var e = "(${n(ks.last().values.getValue(prop).toDouble())})"
    for (i in ks.size - 2 downTo 0) {
        val a = ks[i]; val b = ks[i + 1]
        val ta = secOf(a.at); val tb = secOf(b.at)
        val va = "(${n(a.values.getValue(prop).toDouble())})"; val vb = "(${n(b.values.getValue(prop).toDouble())})"
        val p = "clip(($t-${n(ta)})/${n(maxOf(tb - ta, 0.001))},0,1)"
        val seg = when (a.ease) {
            Ease.HOLD -> va
            Ease.LINEAR -> "$va+($vb-$va)*$p"
            Ease.SMOOTH -> "$va+($vb-$va)*($p*$p*(3-2*$p))"
        }
        e = "if(lt($t,${n(tb)}),$seg,$e)"
    }
    return "($e)"
}

internal fun Overlay.keyed(p: Prop) = keys.any { p in it.values }

/** A clip's volume over time when keyframed: t its sound's own clock, the clip itself starting [startSec] into it. */
internal fun Clip.volumeExpr(startSec: Double = 0.0): String? =
    if (!keys.varies(Prop.VOLUME)) null else keyExpr(keys, Prop.VOLUME, volume) { startSec + (it - inMs) / speed / 1000.0 }

/**
 * An overlay's opacity as a filter: keyframed, its alpha times the curve over time (t its own, from its start) by
 * [blend], the one filter built in that takes time per pixel (a picture overlay's PNG is drawn opaque for it); else
 * fixed (a picture's is drawn into its PNG: none here then). Null when there's nothing to do.
 */
private fun overlayOpacity(o: Overlay, j: Int): String? = when {
    o.keys.varies(Prop.OPACITY) -> keyExpr(o.keys, Prop.OPACITY, o.opacity, t = "T") { o.keySec(it) - o.startMs / 1000.0 }.let { e ->
        "format=yuva420p,split[fa$j][fb$j];[fa$j][fb$j]blend=c0_expr=A:c1_expr=A:c2_expr=A:c3_expr='A*clip($e,0,1)',format=rgba"
    }
    o.kind == OverlayKind.VIDEO && o.at(o.startMs).opacity < 1f -> "colorchannelmixer=aa=${n(o.at(o.startMs).opacity.toDouble())}"
    else -> null
}

/** A video overlay's volume over time when keyframed (t its own, from its start). */
private fun overlayVolume(o: Overlay): String? = if (o.keys.varies(Prop.VOLUME)) keyExpr(o.keys, Prop.VOLUME, o.volume) { o.keySec(it) - o.startMs / 1000.0 } else null
/** An overlay's keyframe time (its own) on the output's clock, seconds. */
private fun Overlay.keySec(at: Long) = (startMs + (at - inMs) / speed) / 1000.0

/** An overlay's turn: as its keyframes say over time (t its own, from its start: before it's moved to its place in
 *  time), or fixed. Null when it's never turned. */
private fun overlayTurn(o: Overlay): String? = when {
    o.keyed(Prop.ROTATION) -> "rotate=a='${keyExpr(o.keys, Prop.ROTATION, o.rotation) { o.keySec(it) - o.startMs / 1000.0 }}*PI/180':ow='hypot(iw,ih)':oh='hypot(iw,ih)':c=black@0"
    o.rotation != 0f -> rotateFilter(o.rotation)
    else -> null
}

/** How long a transition's switch from one sound to the other takes when it doesn't blend them: no click, nothing heard. */
private const val SWITCH_MS = 20L

/** A video overlay's size in the export, [w] px wide frame: even, its picture's shape. */
fun overlayPixels(o: Overlay, w: Int): Pair<Int, Int> {
    fun even(x: Float) = (Math.round(x / 2) * 2).coerceAtLeast(2)
    val pw = even(o.size * w)
    return pw to (o.pictureAspect?.let { even(pw / it) } ?: pw)
}

// (every turn fills round itself with see-through black, each frame anew: c=none drew each frame over the last one's
// remains, and a keyframed turn smeared a trail of every angle it had passed, the user, 2026-12-17)
private fun rotateFilter(deg: Float) = n(Math.toRadians(deg.toDouble())).let { a -> "rotate=a=$a:ow=rotw($a):oh=roth($a):c=black@0" }

/** How far into its animation (ffmpeg's expression, of t): straight [linear], or eased out as the preview's movement. */
private fun progress(o: Overlay, coming: Boolean, linear: Boolean = false): String {
    val d = n(o.animMs(coming) / 1000.0)
    val p = if (coming) "clip((t-${n(o.startMs / 1000.0)})/$d,0,1)" else "clip((${n(o.endMs / 1000.0)}-t)/$d,0,1)"
    return if (linear) p else "(1-pow(1-$p,2))"
}

/** After an overlay's picture is ready: shifted to its start, faded on and off, and grown in or out for Zoom. */
private fun finish(chain: MutableList<String>, o: Overlay, start: String): List<String> {
    chain += "setpts=PTS-STARTPTS+$start/TB"
    if (o.animIn != OverlayAnim.NONE) chain += "fade=t=in:st=$start:d=${n(o.animMs(true) / 1000.0)}:alpha=1"
    if (o.animOut != OverlayAnim.NONE) chain += "fade=t=out:st=${n((o.endMs - o.animMs(false)) / 1000.0)}:d=${n(o.animMs(false) / 1000.0)}:alpha=1"
    val zoom = listOfNotNull(
        // keyframed size: its picture is drawn at the largest it gets, and scaled down from it over time
        if (o.keyed(Prop.SCALE)) "(${keyExpr(o.keys, Prop.SCALE, o.size) { o.keySec(it) }}/${n(o.largest.toDouble())})" else null,
        if (o.animIn == OverlayAnim.ZOOM) "(${n(ZOOM_FROM.toDouble())}+${n(1.0 - ZOOM_FROM)}*${progress(o, true)})" else null,
        if (o.animOut == OverlayAnim.ZOOM) "(${n(ZOOM_FROM.toDouble())}+${n(1.0 - ZOOM_FROM)}*${progress(o, false)})" else null,
    )
    if (zoom.isNotEmpty()) zoom.joinToString("*").let { z -> chain += "scale=w='max(2,iw*$z)':h='max(2,ih*$z)':eval=frame" }
    return chain
}

/** Where an overlay's picture goes (its centre on its place, moved as it slides or rises in and out). */
private fun overlayX(o: Overlay): String {
    val slide = listOfNotNull(
        if (o.animIn == OverlayAnim.SLIDE) "(1-${progress(o, true)})" else null,
        if (o.animOut == OverlayAnim.SLIDE) "(1-${progress(o, false)})" else null,
    )
    return "W*${keyExpr(o.keys, Prop.X, o.x) { o.keySec(it) }}-w/2" + if (slide.isEmpty()) "" else "-W*${n(SLIDE_BY.toDouble())}*(${slide.joinToString("+")})"
}
private fun overlayY(o: Overlay): String {
    val rise = listOfNotNull(
        if (o.animIn == OverlayAnim.RISE) "(1-${progress(o, true)})" else null,
        if (o.animOut == OverlayAnim.RISE) "(1-${progress(o, false)})" else null,
    )
    return "H*${keyExpr(o.keys, Prop.Y, o.y) { o.keySec(it) }}-h/2" + if (rise.isEmpty()) "" else "+H*${n(RISE_BY.toDouble())}*(${rise.joinToString("+")})"
}

/**
 * What a failed export says, from ffmpeg's last lines ([log]): the usual causes with what to do about them, else just
 * that [name] couldn't be exported.
 */
fun failureMessage(name: String, log: String): String = when {
    log.contains("No space left", ignoreCase = true) -> "Not enough space to export"
    log.contains(com.jlees.miedits.media.STALLED) -> "Exporting $name stopped moving on, so it was stopped. Try again, or Standard quality"
    log.contains("opening encoder", ignoreCase = true) -> "Couldn't start the video encoder" + (whyFailed(log)?.let { ": $it" } ?: "")
    else -> "Couldn't export $name" + (whyFailed(log)?.let { ": $it" } ?: "")
}

/**
 * ffmpeg's own reason, from its log's last two error lines, short and with no file names or paths in it (the user, 2026-12-17:
 * "Couldn't export" alone said nothing to go on, and release builds keep no log). Null when there's none. Pure, for its test.
 */
internal fun whyFailed(log: String, count: Int = 2, max: Int = 160): String? {
    // the specific lines, not ffmpeg's own sign-off under them ("Conversion failed!", its threads' and tasks' return
    // codes: the user, 2026-12-17, saw only those)
    val generic = listOf("conversion failed", "error opening output files", "exiting normally", "terminating thread with return code",
        "task finished with error code", "nothing was written into output file", "error closing", "exiting with exit code")
    val lines = log.lines().map { it.trim() }.filter { l ->
        l.isNotEmpty() && generic.none { l.contains(it, ignoreCase = true) } &&
            listOf("error", "invalid", "not found", "no such", "failed", "unable", "cannot", "unknown", "too many", "mismatch", "unsupported").any { l.contains(it, ignoreCase = true) }
    }.takeLast(count)
    if (lines.isEmpty()) return null
    return lines.joinToString(if (count > 2) "\n" else " / ") { line ->
        line.replace(Regex("^\\[[^\\]]*\\]\\s*"), "") // ("[fc#0 @ 0x…]")
            .let { com.jlees.miedits.logic.withoutPaths(it) }.replace(Regex("\\s+"), " ").trim()
    }.take(max).ifEmpty { null }
}

/**
 * What an export is working on at [ms] into [p], in words, for its card (the user, 2026-12-17: "if it's hanging, people
 * know what it's hanging on"): the clip (which of how many, a photo or a video) or the transition, the overlays over it
 * then, and where that is in the whole. Pure, for its test.
 */
fun exportStep(p: Project, ms: Long): String {
    val total = p.duration().coerceAtLeast(1)
    val at = ms.coerceIn(0, total)
    val starts = p.clipStarts()
    val n = p.clips.size
    val where = run {
        // a transition: half of it each side of its cut
        (0 until n - 1).firstOrNull { k ->
            val t = p.transitionAfter(k); val cut = starts[k + 1]
            t.kind != TransitionKind.CUT && at >= cut - t.ms / 2 && at < cut + t.ms / 2
        }?.let { k -> return@run "Transition ${(0 until k + 1).count { p.transitionAfter(it).kind != TransitionKind.CUT }}: ${p.transitionAfter(k).kind.label} between clips ${k + 1} and ${k + 2}" }
        val i = p.clips.indices.lastOrNull { starts[it] <= at }
        if (p.clips.isEmpty()) "Sound" // (an audio project of layers alone)
        else if (i == null || at >= starts.last() + p.clips.last().length()) "Sound past the last clip"
        else "Clip ${i + 1} of $n (" + (if (p.clips[i].still) "photo" else if (!p.clips[i].hasVideo) "sound" else "video") + ")"
    }
    val over = p.overlays.count { at >= it.startMs && at < it.endMs }
    return where + (if (over > 0) " with ${if (over == 1) "1 overlay" else "$over overlays"}" else "") + " · ${clock(at)} of ${clock(total)}"
}

/**
 * About how long an export has left, in words, from how far it is ([done], 0..1) and how long its encoding has taken
 * to get there ([elapsedMs]); null till there's enough to go on (5% and 3 s). Pure, for its test.
 */
fun timeLeft(done: Float, elapsedMs: Long): String? {
    if (done < 0.05f || elapsedMs < 3000 || done >= 1f) return null
    val left = (elapsedMs * (1 - done) / done / 1000).toLong()
    // (to the second, the user, 2026-12-20: in fives it sat still and then jumped)
    return if (left < 2) "Almost done" else "About ${spoken(left)} left"
}

/** [s] seconds as words: "1 min 20 s", "45 s", "2 min". */
fun spoken(s: Long): String = if (s < 60) "$s s" else "${s / 60} min" + (if (s % 60 > 0) " ${s % 60} s" else "")

/** WebM's video at [bitrate]: libvpx's VP8 (built in, ffmpeg/build.sh), at its quicker real-time settings. */
fun webmVideo(bitrate: Long) = listOf("-c:v", "libvpx", "-pix_fmt", "yuv420p", "-b:v", "$bitrate", "-deadline", "realtime", "-cpu-used", "6", "-lag-in-frames", "0")

/** [ms] as ISO 8601 in UTC ("2024-06-01T09:30:00.000Z"), as MP4's creation_time is written. */
internal fun isoUtc(ms: Long): String = java.time.Instant.ofEpochMilli(ms).truncatedTo(java.time.temporal.ChronoUnit.MILLIS).let {
    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC).format(it)
}

/** One frame held for [lengthMs] at [fps]: repeated from memory (the loop filter), timed from 0. */
internal fun hold(lengthMs: Long, fps: Int): String {
    val frames = maxOf(1L, Math.round(lengthMs / 1000.0 * fps))
    // (fps first: it puts the picture on a 1/fps clock, so the held frames' times are whole numbers; on a picture's own
    // 1/25 clock 30 fps rounded some onto the same time, and they were dropped)
    // (and fps again last: setpts leaves the frame rate unknown, and a transition beside a photo then failed to set itself
    // up when the phone's ffmpeg 7 rebuilt its filters, "frame rate (30/1) do not match … (1/0)", the user, 2026-12-17)
    return "fps=$fps,loop=loop=${frames - 1}:size=1:start=0,setpts=N/($fps*TB),fps=$fps"
}

/** Numbers as ffmpeg reads them: always a dot, whatever the phone's language. */
internal fun n(x: Double) = String.format(Locale.US, "%.3f", x).trimEnd('0').trimEnd('.')
internal fun sec(ms: Long) = n(ms / 1000.0)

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
fun frameRate(p: Project, q: Quality, chosen: Int = 0): Int = if (chosen > 0) chosen else if (q == Quality.BEST && p.clips.any { it.hasVideo && it.fps >= 50f }) 60 else 30

/** atempo only goes from 0.5× to 2× at a time: a bigger change is a chain of them. */
internal fun atempo(f: Double): List<String> {
    if (kotlin.math.abs(f - 1.0) < 1e-6) return emptyList()
    val out = ArrayList<String>(); var x = f
    while (x > 2.0) { out += "atempo=2"; x /= 2.0 }
    while (x < 0.5) { out += "atempo=0.5"; x /= 0.5 }
    out += "atempo=${n(x)}"
    return out
}

/**
 * A clip's look as ffmpeg filters, matching the preview (editor/LookEffects.kt) and the photo renderer: its colour
 * table from [cube] (a .cube file of Lut.toCube, null when the look doesn't change colour), then clarity, texture and
 * sharpening as unsharp masks on the brightness (radii from the picture's shorter side, [short] px), the vignette and
 * the grain.
 */
internal fun lookFilters(lookIn: com.jlees.miedits.effects.Look, cube: String?, short: Int): List<String> {
    val out = ArrayList<String>()
    // its preset's clarity, vignette and grain as well (the .cube carries only colour)
    val look = lookIn.withPresetDetail(com.jlees.miedits.effects.Looks)
    if (cube != null) out += "lut3d=file='${cube.replace("'", "\\'")}':interp=trilinear"
    fun odd(px: Int) = (px or 1).coerceIn(3, 23)
    // the blur first (as the photo renderer and the preview do), its size matching theirs
    if (look.blur > 0f) out += "gblur=sigma=${n(look.blur * com.jlees.miedits.photo.BLUR_MAX * short * 0.6)}"
    // (at the same reach as the photo renderer and the preview; unsharp takes amounts from -2 to 5)
    val reach = com.jlees.miedits.effects.DETAIL_REACH.toDouble()
    fun amount(a: Double) = n(a.coerceIn(-2.0, 5.0))
    if (look.clarity != 0f) out += "unsharp=luma_msize_x=${odd((short * 0.04f).toInt())}:luma_msize_y=${odd((short * 0.04f).toInt())}:luma_amount=${amount(look.clarity * 0.6 * reach)}"
    if (look.texture != 0f) out += "unsharp=luma_msize_x=${odd((short * 0.01f).toInt())}:luma_msize_y=${odd((short * 0.01f).toInt())}:luma_amount=${amount(look.texture * 0.9 * reach)}"
    if (look.sharpen != 0f) out += "unsharp=luma_msize_x=3:luma_msize_y=3:luma_amount=${amount(look.sharpen * 1.6 * reach)}"
    if (look.vignette != 0f) out += "vignette=angle=${n(kotlin.math.abs(look.vignette).coerceAtMost(1f) * Math.PI / 2.1)}" + if (look.vignette > 0f) ":mode=backward" else ""
    if (look.grain > 0f) out += "noise=c0s=${n((look.grain * 22.0 * reach).coerceAtMost(100.0))}:c0f=t+u"
    return out
}

/** Sound filters shared by main-track clips and lane sounds: speed (pitch kept), pitch, effects, volume, fades, one format. */
internal fun soundChain(speed: Float, pitch: Int, volume: Float, fadeIn: Long, fadeOut: Long, lengthMs: Long, fx: com.jlees.miedits.effects.SoundFx = com.jlees.miedits.effects.SoundFx(), startMs: Long = 0, warp: Boolean = false,
                        /** Its volume over time (keyframed: an expression of t, the chain's own clock), in place of [volume]. */
                        volumeExpr: String? = null): List<String> {
    val out = arrayListOf("asetpts=PTS-STARTPTS", "aresample=$RATE", "aformat=channel_layouts=stereo")
    out += com.jlees.miedits.effects.soundFilters(fx)
    // the pitch played faster or slower (asetrate), the tempo then put right; Warp Audio leaves its speed in the pitch
    val r = 2.0.pow(pitch / 12.0) * (if (warp) speed.toDouble() else 1.0)
    if (r != 1.0) out += listOf("asetrate=${n(RATE * r)}", "aresample=$RATE")
    out += atempo(speed / r)
    if (volumeExpr != null) out += "volume=eval=frame:volume='$volumeExpr'"
    else if (volume != 1f) out += "volume=${n(volume.toDouble())}"
    // ([startMs]: where the clip itself starts in its stream, after the run-in a transition before it reads)
    if (fadeIn > 0) out += "afade=t=in:st=${sec(startMs)}:d=${sec(fadeIn)}"
    if (fadeOut > 0) out += "afade=t=out:st=${sec(startMs + (lengthMs - fadeOut).coerceAtLeast(0))}:d=${sec(fadeOut)}"
    out += "aformat=sample_fmts=fltp:channel_layouts=stereo"
    return out
}

/**
 * A photo into the export: its full-range picture (a JPEG's 0–255) brought to video's 16–235 first. Left as it was, the
 * whole track went full range and was labelled video's: crushed blacks, clipped whites, videos too.
 */
private val STILL_IN = listOf("scale=out_range=tv", "format=yuv420p")

/** An HDR export's label: BT.2020, HLG's transfer or PQ's, video's range. */
internal fun hdrLabel(pq: Boolean) = "setparams=range=tv:color_primaries=bt2020:color_trc=${if (pq) "smpte2084" else "arib-std-b67"}:colorspace=bt2020nc"

private fun xfadeName(k: TransitionKind) = when (k) {
    TransitionKind.FADE -> "fade"; TransitionKind.DISSOLVE -> "dissolve"
    TransitionKind.FADE_BLACK -> "fadeblack"; TransitionKind.FADE_WHITE -> "fadewhite"; TransitionKind.CUT -> "fade"
    TransitionKind.WIPE -> "wipeleft"; TransitionKind.SLIDE -> "slideleft"; TransitionKind.CIRCLE -> "circleopen"
    TransitionKind.ZOOM -> "zoomin"; TransitionKind.PIXELIZE -> "pixelize"
}

/**
 * The export of [p] with [o], written to [out]. [path] turns a clip's uri into a path ffmpeg can open (Ffmpeg.Inputs).
 * [cube]: a clip's colour table as a .cube file (null when its look doesn't change colour). [still]: a photo clip's
 * picture drawn with its edits (PhotoRender.baked), which then carries its look already.
 * [overlayPng]: a text, sticker or photo overlay drawn for the frame (OverlayRender.exportPng: turned and see-through as
 * set; null leaves it out). [overlayMask]: a video overlay's shape as a mask (OverlayRender.maskPng), its look's colour
 * table [overlayCube].
 * A project with no clips has nothing to export: callers check first.
 */
fun exportPlan(
    p: Project, o: ExportOptions, path: (String) -> String, out: String,
    cube: (Clip) -> String? = { null }, still: (Clip) -> String? = { null },
    /** An HDR file's colour table to make it normal (Proxies.toSdr), when the export is to be normal (SDR): null, as it is. */
    hdrCube: (String) -> String? = { null },
    /** Whether a file is HDR (MediaFiles.isHdr): an export with HDR going through as it is keeps HDR's label. */
    hdrSource: (String) -> Boolean = { false },
    /** The HDR it keeps is PQ (HDR10), not HLG (a phone's own). */
    hdrPq: Boolean = false,
    overlayPng: (Overlay) -> String? = { null }, overlayMask: (Overlay) -> String? = { null }, overlayCube: (Overlay) -> String? = { null },
): Plan {
    // (an audio project of layers alone exports too: its main track is silence under them, the audit 2026-12-20)
    require(p.clips.isNotEmpty() || (p.kind != Kind.VIDEO && p.audio.isNotEmpty())) { "Nothing to export" }
    val video = p.kind == Kind.VIDEO && !o.soundOnly
    val gif = video && o.video == VideoFormat.GIF
    // a GIF has no sound, so the graph leaves it out entirely (ffmpeg 7 trips over sound sent only to a null sink)
    val sound = !gif
    val (w, h) = if (video) frameSize(p, o.quality) else 0 to 0
    val fps = if (video) frameRate(p, o.quality, o.fps) else 0
    val total = p.duration()
    val starts = p.clipStarts()

    val args = ArrayList<String>()
    val graph = ArrayList<String>()
    var input = 0
    fun addInput(uri: String, fromMs: Long, lengthMs: Long): Int {
        args += listOf("-ss", sec(fromMs), "-t", sec(lengthMs), "-i", path(uri))
        return input++
    }
    /** A picture (a photo, an overlay's drawing): read once, as one frame; [hold] repeats it. */
    fun addPicture(file: String): Int {
        args += listOf("-i", file)
        return input++
    }

    var made = false // an HDR clip made normal (hdrCube)
    // (whether any HDR picture goes through as it is: then its own label stays)
    val hdrAny = p.clips.any { it.hasVideo && !it.still && hdrSource(it.uri) } || p.overlays.any { it.kind == OverlayKind.VIDEO && hdrSource(it.uri) }
    // ---- each main-track clip: its picture as [v<i>], its sound as [a<i>] (silence when it has none, or it's detached),
    // running on past its own start and end by half of each transition beside it: into its file where the file has more
    // (Timeline.handles: a split clip's two halves blend the same frames, seamlessly), else its edge frame held and silence
    p.clips.forEachIndexed { i, c ->
        val own = c.length()
        val (extIn, extOut) = p.extension(i)
        val (hIn, hOut) = p.handles(i)
        val len = own + extIn + extOut
        val holdIn = extIn - hIn; val holdOut = extOut - hOut
        val baked = if (c.still) still(c) else null
        val k = if (c.still) addPicture(baked ?: path(c.picture))
            else addInput(c.uri, c.inMs - (hIn * c.speed).toLong(), c.outMs - c.inMs + ((hIn + hOut) * c.speed).toLong())
        val held = if (holdIn > 0 || holdOut > 0) listOf("tpad=start_mode=clone:start_duration=${sec(holdIn)}:stop_mode=clone:stop_duration=${sec(holdOut)}") else emptyList()
        // a photo drawn with its edits already wears its look; anything else gets its look here
        // a video brought down to the size the frame shows it at, first: its look and detail then work on that, not on a
        // phone's 4K (every later step fits it to the frame anyway, framing's zoom included)
        val need = if (!c.still && c.width > 0 && c.height > 0) minOf(w.toDouble() / c.width, h.toDouble() / c.height) else 1.0
        val pre = if (need < 0.95) listOf("scale=trunc(iw*${n(need)}/2)*2:trunc(ih*${n(need)}/2)*2") else emptyList()
        val looks = if (baked != null) emptyList() else lookFilters(c.look, cube(c), (minOf(c.width, c.height) * need.coerceAtMost(1.0)).toInt().takeIf { it > 0 } ?: 1080)
        if (video) {
            graph += if (c.hasVideo) {
                // colour first, on the clip's own picture: after the padding it would tint the black bars too
                // a video clip mirrored (a photo's flip is drawn into it already)
                val mirror = if (!c.still && c.crop.flipH) listOf("hflip") else emptyList()
                if (c.still && c.keys.isNotEmpty()) {
                    // a keyframed photo: held for its length first, then framed frame by frame
                    placedKeyed((STILL_IN + hold(len, fps)).joinToString(",", "[$k:v]"), p.backdrop, w, h, "v$i", c, extIn, fps)
                } else if (c.still) {
                    // a photo: its one frame drawn and fitted once, then held for its length (not decoded and fitted again
                    // for every frame)
                    fitted(STILL_IN.joinToString(",", "[$k:v]"), p.backdrop, w, h, "v${i}s", 0, place = c.place) +
                        ";[v${i}s]${hold(len, fps)}[v$i]"
                } else {
                    // (an HDR clip among photos and overlays made normal first, as the preview shows it: one HLG-labelled
                    // file showed every photo and overlay in it in HDR's colours, the user, 2026-12-17)
                    val tone = hdrCube(c.uri)?.let { made = true; com.jlees.miedits.media.toSdr(it) } ?: listOf("format=yuv420p")
                    val ownChain = (listOf("setpts=(PTS-STARTPTS)/${n(c.speed.toDouble())}", "fps=$fps") + pre + tone + held + mirror + looks).joinToString(",", "[$k:v]")
                    // (its size as shown, rotation applied; a video clip is never cropped)
                    val fills = c.width > 0 && c.height > 0 && kotlin.math.abs(c.width.toDouble() / c.height - w.toDouble() / h) < 0.01
                    // (held to exactly its length at the end, its frames numbered evenly: a held start or a framing's
                    // ground left its last frame where the next fps rounded it away, a frame short at every transition)
                    (if (c.keys.isNotEmpty()) placedKeyed(ownChain, p.backdrop, w, h, "v$i", c, extIn, fps)
                    else fitted(ownChain, p.backdrop, w, h, "v$i", fps, fills, c.place, c.width, c.height))
                        .removeSuffix("[v$i]") + ",tpad=stop_mode=clone:stop=1,setpts=N/($fps*TB),trim=duration=${sec(len)}[v$i]"
                }
            } else "color=c=black:s=${w}x$h:r=$fps:d=${sec(len)},format=yuv420p,setsar=1[v$i]"
        }
        // a clip's sound is padded to its length: one that ends before its picture would pull every later clip's sound early
        // (its fades from where its own sound starts in what was read, hIn: the hold before the file's start is added after them)
        if (sound) graph += if (c.hasAudio && !c.audioDetached && !c.still)
            (soundChain(c.speed, c.pitch, c.volumeAt(c.inMs), c.fadeInMs, c.fadeOutMs, own, c.fx, startMs = hIn, warp = c.warp,
                volumeExpr = c.volumeExpr(hIn / 1000.0)) + (if (holdIn > 0) listOf("adelay=$holdIn:all=1") else emptyList()) + listOf("apad", "atrim=duration=${sec(len)}")).joinToString(",", "[$k:a]", "[a$i]")
            else "anullsrc=r=$RATE:cl=stereo,atrim=duration=${sec(len)},aformat=sample_fmts=fltp:channel_layouts=stereo[a$i]"
    }

    if (p.clips.isEmpty() && sound) graph += "anullsrc=r=$RATE:cl=stereo,atrim=duration=${sec(total)},aformat=sample_fmts=fltp:channel_layouts=stereo[a0]"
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
            // (fps after concat: concat hands on a 1/1000000 clock, and a later xfade refuses inputs on different clocks)
            if (video) graph += "[$v][v$i]concat=n=2:v=1:a=0,fps=$fps[vj$i]"
            if (sound) graph += "[$a][a$i]concat=n=2:v=0:a=1[aj$i]"
        } else {
            // centred on the cut: it starts half a transition before clip i does
            // (both sides on the frame's rate first: xfade refuses inputs whose rates differ or aren't known)
            if (video) graph += "[$v]fps=$fps[xa$i];[v$i]fps=$fps[xb$i];[xa$i][xb$i]xfade=transition=${xfadeName(t.kind)}:duration=${sec(t.ms)}:offset=${sec(starts[i] - t.ms / 2)}[vj$i]"
            // (equal-loudness curves: a straight crossfade of two sounds dipped to half at its middle). Keep First: the next
            // clip's sound starts where the transition ends (its run-in cut off); Next Right Away: the first's ends where it
            // starts (its run-on cut off; what came before reaches the cut plus half the transition); either way a 20 ms
            // blend at the switch (no click) and the same length
            if (sound) graph += when (t.sound) {
                com.jlees.miedits.projects.TransitionSound.BLEND -> "[$a][a$i]acrossfade=d=${sec(t.ms)}:c1=qsin:c2=qsin[aj$i]"
                com.jlees.miedits.projects.TransitionSound.FIRST ->
                    "[a$i]atrim=start=${sec(t.ms - SWITCH_MS)},asetpts=PTS-STARTPTS[as$i];[$a][as$i]acrossfade=d=${sec(SWITCH_MS)}:c1=qsin:c2=qsin[aj$i]"
                com.jlees.miedits.projects.TransitionSound.NEXT ->
                    "[$a]atrim=end=${sec(starts[i] + t.ms / 2 - (t.ms - SWITCH_MS))}[as$i];[as$i][a$i]acrossfade=d=${sec(SWITCH_MS)}:c1=qsin:c2=qsin[aj$i]"
            }
        }
        v = "vj$i"; a = "aj$i"
    }
    // ---- the video's opening and closing: from black into its first clip, its last to black (the user, 2026-12-19),
    // over the clip's own time, as a join's xfade with black for the other side
    if (video) {
        val trackMs = starts[n - 1] + p.clips[n - 1].length()
        fun black(ms: Long, l: String) = "color=c=black:s=${w}x$h:r=$fps:d=${sec(ms)},format=yuv420p,setsar=1[$l]"
        p.edgeIn(opening = true)?.let { t ->
            graph += "${black(t.ms, "ob")};[$v]fps=$fps,setsar=1[oa];[ob][oa]xfade=transition=${xfadeName(t.kind)}:duration=${sec(t.ms)}:offset=0[vo]"; v = "vo"
        }
        p.edgeIn(opening = false)?.let { t ->
            graph += "${black(t.ms, "cb")};[$v]fps=$fps,setsar=1[ca];[ca][cb]xfade=transition=${xfadeName(t.kind)}:duration=${sec(t.ms)}:offset=${sec(trackMs - t.ms)}[vc]"; v = "vc"
        }
    }

    // ---- the audio lanes, each sound delayed to its place, mixed under the main track's sound
    val lanes = if (!sound) emptyList() else p.audio.sortedWith(compareBy<AudioClip>({ it.lane }, { it.startMs }))
    lanes.forEachIndexed { j, s ->
        val k = addInput(s.uri, s.inMs, s.outMs - s.inMs)
        graph += (soundChain(s.speed, s.pitch, s.volume, s.fadeInMs, s.fadeOutMs, s.length(), s.fx, warp = s.warp) + "adelay=${s.startMs}:all=1").joinToString(",", "[$k:a]", "[b$j]")
    }
    // ducking: a lane marked to dip does so whenever the main track's sound (speech) is loud, keyed off a copy of it
    val ducks = lanes.indices.filter { lanes[it].duck }
    if (ducks.isNotEmpty()) {
        graph += "[$a]asplit=${ducks.size + 1}[amain]" + ducks.joinToString("") { "[key$it]" }
        a = "amain"
        // (the key padded with silence: the compressor ends with its shorter input, and a dipped sound going on past the
        // clips was cut off where they ended, the audit 2026-12-20)
        ducks.forEach { j -> graph += "[key$j]apad[kp$j];[b$j][kp$j]sidechaincompress=threshold=0.03:ratio=8:attack=20:release=400:makeup=1[bd$j]" }
    }
    if (lanes.isNotEmpty()) {
        graph += "[$a]" + lanes.indices.joinToString("") { if (it in ducks) "[bd$it]" else "[b$it]" } + "amix=inputs=${lanes.size + 1}:duration=longest:normalize=0[amix]"
        a = "amix"
    }
    // the whole sound's effects (an audio project's master), then evening out its loudness
    if (sound && !p.fx.isNone) { graph += com.jlees.miedits.effects.soundFilters(p.fx).joinToString(",", "[$a]", "[amaster]"); a = "amaster" }
    if (!video && p.normalize) { graph += "[$a]loudnorm=I=-16:TP=-1.5:LRA=11,aresample=$RATE[anorm]"; a = "anorm" }

    // ---- the picture runs as long as the sound: black after the last clip when a sound goes on past it
    val mainLen = if (p.clips.isEmpty()) 0L else starts.last() + p.clips.last().length()
    if (video && total > mainLen) { graph += "[$v]tpad=stop_mode=add:stop_duration=${sec(total - mainLen)}:color=black[vpad]"; v = "vpad" }
    // (and the sound as long as the whole: a video over the video past the clips has its sound mixed onto this one's,
    // which ending at the clips cut it off)
    if (sound && p.kind == Kind.VIDEO && total > mainLen) { graph += "[$a]apad=whole_dur=${sec(total)}[apadded]"; a = "apadded" }

    // ---- the overlays, lowest row first, each laid on for its stretch: its picture shifted to its place in time, faded
    // and moved as it comes on and goes off (as the preview: projects/Overlays.kt's animAt)
    // a video over the video's sound ([k] its input, [len] its stretch), mixed in under the rest through [mid] to [out]:
    // the picture's export and Sound Only alike
    fun mixOverlaySound(ov: Overlay, k: Int, len: Long, mid: String, out: String) {
        graph += (soundChain(ov.speed, 0, ov.at(ov.startMs).volume, 0, 0, len, ov.fx, volumeExpr = overlayVolume(ov)) + "adelay=${ov.startMs}:all=1").joinToString(",", "[$k:a]", "[$mid]")
        graph += "[$a][$mid]amix=inputs=2:duration=first:normalize=0[$out]"
        a = out
    }
    if (video) p.overlays.filter { it.startMs < total }.sortedWith(compareBy({ it.layer }, { it.startMs })).forEachIndexed { j, ov ->
        val s0 = sec(ov.startMs); val len = minOf(ov.lengthMs, total - ov.startMs)
        val chain = ArrayList<String>()
        val k: Int
        if (ov.kind == OverlayKind.VIDEO) {
            // its file's stretch at its speed (as a clip's: setpts for the picture, atempo for the sound below), cut to
            // its crop's edges before it's scaled to its size
            k = addInput(ov.uri, ov.inMs, (len * ov.speed).toLong())
            val (pw, ph) = overlayPixels(if (ov.keys.isEmpty()) ov else ov.copy(size = ov.largest), w)
            val cr = ov.crop
            chain += listOf(if (ov.speed == 1f) "setpts=PTS-STARTPTS" else "setpts=(PTS-STARTPTS)/${n(ov.speed.toDouble())}", "fps=$fps") +
                (hdrCube(ov.uri)?.let { made = true; com.jlees.miedits.media.toSdr(it) } ?: listOf("format=yuv420p")) +
                (if (cr.keepsAll) emptyList() else listOf("crop=iw*${n((cr.right - cr.left).toDouble())}:ih*${n((cr.bottom - cr.top).toDouble())}:iw*${n(cr.left.toDouble())}:ih*${n(cr.top.toDouble())}")) +
                // (mirrored, as a clip is: More › Mirror, the part kept turned round)
                (if (cr.flipH) listOf("hflip") else emptyList()) +
                // (sized first, its look then worked on its own size, not its file's)
                listOf("scale=$pw:$ph", "setsar=1") + lookFilters(ov.look, overlayCube(ov), minOf(pw, ph))
            ov.key?.let { key ->
                // ffmpeg's chromakey measures the same colour distance as the preview's, over √2
                val near = com.jlees.miedits.projects.keyDistance(ov.keyStrength)
                chain += listOf("format=yuva420p", "chromakey=0x${"%06X".format(key and 0xFFFFFF)}:${n(near / 1.4142)}:${n(near * 0.5 / 1.4142)}")
            }
            chain += "format=rgba"
            val mask = overlayMask(ov)
            if (mask != null) {
                // read once and held, on the video's own frame clock (not decoded again for every frame)
                val m = addPicture(mask)
                graph += "[$m:v]format=gray,scale=$pw:$ph,${hold(len, fps)}[mk$j]"
                if (ov.key != null) {
                    // the green screen's see-through and the shape's, together
                    graph += (listOf("[$k:v]") + chain).let { it.first() + it.drop(1).joinToString(",") } + ",split[oc$j][oa$j]"
                    graph += "[oa$j]alphaextract[ka$j];[ka$j][mk$j]blend=all_mode=multiply,format=gray[am$j]"
                    graph += "[oc$j][am$j]alphamerge[om$j]"
                } else {
                    graph += chain.joinToString(",", "[$k:v]", "[oc$j]") + ";[oc$j][mk$j]alphamerge[om$j]"
                }
                chain.clear(); chain += "format=rgba"
                overlayOpacity(ov, j)?.let { chain += it }
                overlayTurn(ov)?.let { chain += it }
                graph += finish(chain, ov, s0).joinToString(",", "[om$j]", "[o$j]")
            } else {
                overlayOpacity(ov, j)?.let { chain += it }
                overlayTurn(ov)?.let { chain += it }
                graph += finish(chain, ov, s0).joinToString(",", "[$k:v]", "[o$j]")
            }
            // its sound, under the rest
            if (sound && ov.heard) mixOverlaySound(ov, k, len, "ob$j", "aov$j")
        } else {
            val png = overlayPng(ov) ?: return@forEachIndexed
            k = addPicture(png)
            // (its turn drawn into it, unless keyframed: then turned here, over time)
            graph += finish(arrayListOf("format=rgba", hold(len, fps)).apply { overlayOpacity(ov, j)?.let { add(it) }; if (ov.keyed(Prop.ROTATION)) overlayTurn(ov)?.let { add(it) } }, ov, s0).joinToString(",", "[$k:v]", "[o$j]")
        }
        graph += "[$v][o$j]overlay=x='${overlayX(ov)}':y='${overlayY(ov)}':enable='between(t,$s0,${sec(ov.startMs + len)})':eof_action=pass[vo$j]"
        v = "vo$j"
    }
    // a video's Sound Only: the sound of its videos over the video too (left out with their pictures, the audit 2026-12-20)
    if (!video && sound && p.kind == Kind.VIDEO) p.overlays.filter { it.kind == OverlayKind.VIDEO && it.startMs < total && it.heard }.forEachIndexed { j, ov ->
        val len = minOf(ov.lengthMs, total - ov.startMs)
        mixOverlaySound(ov, addInput(ov.uri, ov.inMs, (len * ov.speed).toLong()), len, "os$j", "aos$j")
    }
    // the whole picture labelled (the encoder takes its frames' own label): made normal, or with no HDR in it at all,
    // BT.709; HDR as it is. Always its range, video's 16–235: left unknown, a player that took it for 0–255 showed the
    // black round a framed clip as dark grey (the user, 2026-12-17)
    if (video && !gif) {
        // (HDR in full, not just its range: framed or opening from black, the first frame came from the plain black source,
        // and the file went out unlabelled, an HLG video shown washed out)
        graph += "[$v]" + (if (made || !hdrAny) com.jlees.miedits.media.SDR_LABEL else hdrLabel(hdrPq)) + "[vtag]"; v = "vtag"
    }
    if (gif) {
        val gw = minOf(w, GIF_MAX)
        // (each frame's own colours, so it's written as it goes: one palette for the whole read every frame first, wrote
        // nothing till the end, and the watchdog stopped a long one at 0%, the user, 2026-12-17)
        graph += "[$v]fps=$GIF_FPS,scale=$gw:-2:flags=lanczos,split[g1][g2];[g1]palettegen=stats_mode=single[pal];[g2][pal]paletteuse=new=1[vgif]"
        v = "vgif"
    }

    args += listOf("-filter_complex", graph.joinToString(";"))
    if (video) args += listOf("-map", "[$v]")
    if (!gif) args += listOf("-map", "[$a]")
    args += listOf("-t", sec(total))
    // a new file: none of the first input's tags (a phone video's date and place) carry over; its date is set below if kept
    args += listOf("-map_metadata", "-1")

    val vBitrate = if (video && !gif) (w.toLong() * h * fps * 8 / 100).coerceIn(1_000_000, 60_000_000) else 0L
    val (ext, mime) = when {
        gif -> { args += listOf("-loop", "0"); VideoFormat.GIF.ext to VideoFormat.GIF.mime }
        video -> {
            args += when (o.video) {
                // ffmpeg's own encoder (MPEG-4, half again the bitrate for the same look), never the phone's: each maker's
                // hardware encoder is its own, and a Pixel's took frames and never gave one back (every export sat at 0%,
                // 2026-12-15). WebM too: libvpx's VP8 (the phone's, even Android's own by name, hung at 0% on a Pixel,
                // the user, 2026-12-19)
                VideoFormat.WEBM -> webmVideo(vBitrate) + listOf("-c:a", "opus", "-strict", "-2", "-b:a", "128k")
                else -> listOf("-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-b:v", "${vBitrate * 3 / 2}", "-g", "${fps * 2}", "-c:a", "aac", "-b:a", "${AUDIO_BITRATE / 1000}k")
            }
            if (o.video == VideoFormat.MP4 || o.video == VideoFormat.MOV) args += listOf("-movflags", "+faststart")
            o.datedAt?.let { args += listOf("-metadata", "creation_time=${isoUtc(it)}") }
            o.video.ext to o.video.mime
        }
        else -> {
            args += listOf("-vn") + audioCodecArgs(o.audio.ext)
            o.datedAt?.let { args += listOf("-metadata", "creation_time=${isoUtc(it)}") }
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

/**
 * A sound file's encoder settings by its extension: one table for Export and the Converter (they were two, and only the
 * Converter's Vorbis had the mono fix: the structure audit 2026-12-21). Empty for one it doesn't know.
 */
internal fun audioCodecArgs(ext: String): List<String> = when (ext) {
    "mp3" -> listOf("-c:a", "libmp3lame", "-q:a", "2")
    "m4a" -> listOf("-c:a", "aac", "-b:a", "${AUDIO_BITRATE / 1000}k")
    "wav" -> listOf("-c:a", "pcm_s16le")
    "flac" -> listOf("-c:a", "flac")
    "opus" -> listOf("-c:a", "opus", "-strict", "-2", "-b:a", "128k")
    "ogg" -> listOf("-c:a", "vorbis", "-strict", "-2", "-ac", "2", "-q:a", "5") // (ffmpeg's Vorbis takes only stereo: a mono recording failed)
    else -> emptyList()
}

/** Whether a video over the video is heard: it has sound of its own, not detached, and not silent at its start unless its volume's keyframed. */
private val Overlay.heard get() = hasAudio && !audioDetached && (at(startMs).volume > 0f || keys.varies(Prop.VOLUME))
