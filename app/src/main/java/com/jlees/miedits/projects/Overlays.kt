// What sits over a video's picture: text, stickers, photos and videos (picture-in-picture) and captions, each on the
// Overlays lane above the main track for a stretch of the timeline, placed in the frame by its centre, size and turn.
// The preview draws them over the player (overlay/OverlayLayer.kt) and the export lays them on with ffmpeg's overlay,
// both from the same drawn picture (overlay/OverlayRender.kt), so they match. Part of the saved project format: change it
// only by adding fields with defaults.
package com.jlees.miedits.projects

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable enum class OverlayKind(val label: String, val icon: String) {
    @SerialName("text") TEXT("Text", "title"), @SerialName("sticker") STICKER("Sticker", "mood"),
    @SerialName("photo") PHOTO("Photo", "photo"), @SerialName("video") VIDEO("Video", "movie"),
}

/** How an overlay comes on or goes off (over [ANIM_MS]). */
@Serializable enum class OverlayAnim(val label: String, val icon: String) {
    @SerialName("none") NONE("None", "block"), @SerialName("fade") FADE("Fade", "contrast"), @SerialName("rise") RISE("Rise", "arrow_upward"),
    @SerialName("slide") SLIDE("Slide", "arrow_forward"), @SerialName("zoom") ZOOM("Zoom", "fullscreen"),
}

/** The shape an overlay is cut to. */
@Serializable enum class OverlayShape(val label: String) {
    @SerialName("none") NONE("None"), @SerialName("rounded") ROUNDED("Rounded"), @SerialName("circle") CIRCLE("Circle"),
}

/** A text overlay's typeface. */
@Serializable enum class OverlayFont(val label: String) {
    @SerialName("sans") SANS("Sans"), @SerialName("serif") SERIF("Serif"), @SerialName("mono") MONO("Mono"),
    @SerialName("round") ROUNDED("Rounded"), @SerialName("condensed") CONDENSED("Condensed"),
}

/** Behind a text overlay's words. */
@Serializable enum class TextBack(val label: String) {
    @SerialName("none") NONE("None"), @SerialName("shadow") SHADOW("Shadow"), @SerialName("box") BOX("Box"), @SerialName("soft") SOFT("Soft Box"),
}

const val ANIM_MS = 400L

/** How near a colour has to be to a green screen's (OverlayRender.chromaDistance) to go, at a key strength of 0..1. */
fun keyDistance(strength: Float) = 0.05f + strength * 0.3f
const val OVERLAY_DEFAULT_MS = 3000L
const val OVERLAY_MIN_MS = MIN_CLIP_MS

@Serializable data class Overlay(
    val id: String,
    val kind: OverlayKind,
    val startMs: Long,
    val lengthMs: Long,
    /** Its row on the Overlays lane: a higher row is drawn over a lower one. */
    val layer: Int = 0,
    // ---- text and stickers (a sticker is an emoji)
    val text: String = "",
    val font: OverlayFont = OverlayFont.SANS,
    val bold: Boolean = true,
    /** ARGB. */
    val color: Long = 0xFFFFFFFF,
    val back: TextBack = TextBack.SHADOW,
    /** ARGB, behind the words for [TextBack.BOX] and [TextBack.SOFT]. */
    val backColor: Long = 0xFF000000,
    /** -1 left, 0 centre, 1 right. */
    val align: Int = 0,
    /** A caption (from a subtitle file): kept to the captions' own style. */
    val caption: Boolean = false,
    // ---- photos and videos
    val uri: String = "",
    val name: String = "",
    val sourceMs: Long = 0,
    val inMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val hasAudio: Boolean = false,
    val volume: Float = 1f,
    /** A video's sound moved onto a lane of its own (Detach Sound): the video itself silent, its volume kept. */
    val audioDetached: Boolean = false,
    /** A video's speed (as a clip's: its stretch of the timeline plays [speed]× of its file; the pitch kept). */
    val speed: Float = 1f,
    /** A video's sound's effects, shared with the audio editor and every other sound. */
    val fx: com.jlees.miedits.effects.SoundFx = com.jlees.miedits.effects.SoundFx(),
    val look: com.jlees.miedits.effects.Look = com.jlees.miedits.effects.Look(),
    val crop: com.jlees.miedits.effects.Crop = com.jlees.miedits.effects.Crop(),
    val masks: List<com.jlees.miedits.effects.Mask> = emptyList(),
    /** Green screen: this colour (RGB) taken out, with [keyStrength] (0..1) of the colours near it. */
    val key: Long? = null,
    val keyStrength: Float = 0.35f,
    // ---- where it sits: its centre as a share of the frame, its size (a picture's width, or text's size, as a share of
    // the frame's width), its turn in degrees
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val size: Float = 0.5f,
    val rotation: Float = 0f,
    val opacity: Float = 1f,
    val shape: OverlayShape = OverlayShape.NONE,
    // (none until chosen, the user, 2026-12-15; saved projects keep theirs: every field is written out)
    val animIn: OverlayAnim = OverlayAnim.NONE,
    val animOut: OverlayAnim = OverlayAnim.NONE,
    /** How long its way in and out take (its Transitions' Length), ms. */
    val animInMs: Long = ANIM_MS,
    val animOutMs: Long = ANIM_MS,
    /** Its place, size and turn over time (Keyframes.kt): when there are any, they say where it is at each moment. */
    val keys: List<Keyframe> = emptyList(),
) {
    val endMs get() = startMs + lengthMs
    val media get() = kind == OverlayKind.PHOTO || kind == OverlayKind.VIDEO
    /** Where in its file a video is at [t] on the timeline (its speed taken in). */
    fun sourceAt(t: Long): Long = inMs + ((t - startMs).coerceIn(0, lengthMs) * speed).toLong()
    /** How much of its file a video plays over its stretch. */
    val sourceLength get() = (lengthMs * speed).toLong()
    /**
     * A video's picture's shape (width / height) as shown: its file's, cut to its crop's edges (Crop: left, top, right,
     * bottom, shares of the frame); null when its size isn't known.
     */
    val pictureAspect: Float? get() = if (width <= 0 || height <= 0) null
        else width * (crop.right - crop.left).coerceAtLeast(0.05f) / (height * (crop.bottom - crop.top).coerceAtLeast(0.05f))
    /** As a photo clip, for the photo editor and the photo renderer. */
    fun asClip() = Clip(id, uri, name.ifEmpty { "Photo" }, STILL_MAX_MS, 0, lengthMs, still = true, hasAudio = false, width = width, height = height, look = look, crop = crop, masks = masks)
    /** Showing at [t]. */
    fun on(t: Long) = t in startMs until endMs
}

/**
 * How far an overlay is into coming on (0 → 1 over its way in's length, [animInMs], at most half its own) and how far
 * from going off (1 → 0), at [t], straight (its fades: ffmpeg's are straight too); its movement eases out (fast, then
 * settling).
 */
fun Overlay.animMs(coming: Boolean) = minOf(if (coming) animInMs else animOutMs, lengthMs / 2).coerceAtLeast(1)
fun Overlay.inAt(t: Long): Float = if (animIn == OverlayAnim.NONE) 1f else ((t - startMs).toFloat() / animMs(true)).coerceIn(0f, 1f)
fun Overlay.outAt(t: Long): Float = if (animOut == OverlayAnim.NONE) 1f else ((endMs - t).toFloat() / animMs(false)).coerceIn(0f, 1f)
private fun ease(p: Float) = 1f - (1f - p) * (1f - p)

/** How far each animation moves it: a share of the frame (rise: down, slide: left), or zoom's smallest scale. */
const val RISE_BY = 0.08f
const val SLIDE_BY = 0.15f
const val ZOOM_FROM = 0.6f

/** Where an overlay is drawn at [t] while animating: its opacity, its offset (shares of the frame) and its scale. */
data class AnimState(val alpha: Float, val dx: Float, val dy: Float, val scale: Float)
fun Overlay.animAt(t: Long): AnimState {
    var alpha = opacity; var dx = 0f; var dy = 0f; var scale = 1f
    for ((a, p) in listOf(animIn to inAt(t), animOut to outAt(t))) {
        if (a == OverlayAnim.NONE) continue
        alpha *= p
        val k = ease(p)
        when (a) {
            OverlayAnim.RISE -> dy += RISE_BY * (1f - k)
            OverlayAnim.SLIDE -> dx -= SLIDE_BY * (1f - k)
            OverlayAnim.ZOOM -> scale *= ZOOM_FROM + (1f - ZOOM_FROM) * k
            else -> {}
        }
    }
    return AnimState(alpha, dx, dy, scale)
}

private fun Project.mapOverlay(id: String, f: (Overlay) -> Overlay) = copy(overlays = overlays.map { if (it.id == id) f(it) else it })

/** The lowest row free over [start]..[start]+[length] (a new row on top when none is). */
fun Project.layerFor(start: Long, length: Long, except: String? = null): Int {
    val taken = overlays.filter { it.id != except && start < it.endMs && it.startMs < start + length }.map { it.layer }.toSet()
    return generateSequence(0) { it + 1 }.first { it !in taken }
}

/** [o] added on the first free row over its stretch, never running past the end of the edit. */
fun Project.addOverlay(o: Overlay): Project {
    val end = duration().takeIf { it > 0 } ?: o.endMs
    val start = o.startMs.coerceIn(0, maxOf(0, end - OVERLAY_MIN_MS))
    val len = o.lengthMs.coerceAtMost(maxOf(OVERLAY_MIN_MS, end - start))
    return copy(overlays = overlays + o.copy(startMs = start, lengthMs = len, layer = layerFor(start, len)))
}

fun Project.changeOverlay(id: String, f: Overlay.() -> Overlay): Project = mapOverlay(id) { it.f() }
fun Project.deleteOverlay(id: String): Project = copy(overlays = overlays.filterNot { it.id == id })

/** Slid along the timeline to [start]; onto another row if it now overlaps one on its own. */
fun Project.moveOverlay(id: String, start: Long): Project {
    val o = overlays.firstOrNull { it.id == id } ?: return this
    val s = start.coerceAtLeast(0)
    val clash = overlays.any { it.id != id && it.layer == o.layer && s < it.endMs && it.startMs < s + o.lengthMs }
    return mapOverlay(id) { it.copy(startMs = s, layer = if (clash) layerFor(s, o.lengthMs, id) else o.layer) }
}

/** Its start edge to [start] (its end stays put; a video's cut moves with it). */
fun Project.trimOverlayStart(id: String, start: Long): Project = mapOverlay(id) { o ->
    val minStart = if (o.kind == OverlayKind.VIDEO) o.startMs - (o.inMs / o.speed).toLong() else 0L
    // (never back over the one before it on its row: on a row they never overlap, the review 2026-12-20)
    val before = overlays.filter { it.id != o.id && it.layer == o.layer && it.endMs <= o.startMs }.maxOfOrNull { it.endMs } ?: 0L
    val s = start.within(maxOf(0, minStart, before), o.endMs - OVERLAY_MIN_MS)
    // (a text's or a picture's own time, its keyframes', moves with its start too: they stay where they were set)
    o.copy(startMs = s, lengthMs = o.endMs - s, inMs = if (o.kind == OverlayKind.VIDEO) (o.inMs + (s - o.startMs) * o.speed).toLong().coerceAtLeast(0) else o.inMs + (s - o.startMs))
}

/** Its end edge to [end] (a video never past the end of its file). */
fun Project.trimOverlayEnd(id: String, end: Long): Project = mapOverlay(id) { o ->
    val file = if (o.kind == OverlayKind.VIDEO) ((o.sourceMs - o.inMs) / o.speed).toLong() else Long.MAX_VALUE
    // (never on over the one after it on its row)
    val next = overlays.filter { it.id != o.id && it.layer == o.layer && it.startMs >= o.endMs }.minOfOrNull { it.startMs - o.startMs } ?: Long.MAX_VALUE
    o.copy(lengthMs = (end - o.startMs).endWithin(OVERLAY_MIN_MS, minOf(file, next)))
}


fun Project.duplicateOverlay(id: String, newId: String = UUID.randomUUID().toString()): Project {
    val o = overlays.firstOrNull { it.id == id } ?: return this
    return addOverlay(o.copy(id = newId, startMs = o.endMs))
}

/**
 * A video's speed set: the same stretch of its file, so it runs longer or shorter on the timeline (never past its
 * file's end; never shorter than an overlay can be).
 */
fun Project.setOverlaySpeed(id: String, speed: Float): Project = mapOverlay(id) { o ->
    val sp = speed.coerceIn(MIN_SPEED, MAX_SPEED)
    if (o.kind != OverlayKind.VIDEO || sp == o.speed) return@mapOverlay o
    o.copy(speed = sp, lengthMs = (o.lengthMs * o.speed / sp).toLong().endWithin(OVERLAY_MIN_MS, ((o.sourceMs - o.inMs) / sp).toLong().coerceAtLeast(1)))
}.let { p -> p.overlays.firstOrNull { it.id == id }?.let { o -> p.moveOverlay(id, o.startMs) } ?: p } // (made longer over the next on its row: onto a row with room)

/** Split at [t] into two, one after the other. */
fun Project.splitOverlay(id: String, t: Long, newId: String = UUID.randomUUID().toString()): Project {
    val o = overlays.firstOrNull { it.id == id } ?: return this
    if (t - o.startMs < OVERLAY_MIN_MS || o.endMs - t < OVERLAY_MIN_MS) return this
    // (its way in stays with the first half and its way out with the second: both on each, it went off and came on again
    // at every cut)
    val second = o.copy(id = newId, startMs = t, lengthMs = o.endMs - t, inMs = o.sourceAt(t), animIn = OverlayAnim.NONE)
    return copy(overlays = overlays.flatMap { if (it.id == id) listOf(it.copy(lengthMs = t - o.startMs, animOut = OverlayAnim.NONE), second) else listOf(it) })
}

/**
 * Video overlay [id]'s frame at [t] held as [photo] (its look, crop and mirroring, placed where the video is then):
 * the video split there and its rest moved on after the photo, as a clip's freeze frame pushes the rest of the track
 * on. Near either end (no room to split), the photo goes on a row of its own.
 */
fun Project.freezeOverlayAt(id: String, t: Long, photo: Overlay, restId: String = UUID.randomUUID().toString()): Project {
    val o = overlays.firstOrNull { it.id == id } ?: return this
    if (t < o.startMs || t >= o.endMs) return this
    // never past the end of the edit (an overlay there can't be reached): the photo held at most to it, and the rest of
    // the video, pushed on after it, cut where the edit ends (or gone, when none of it is left before then)
    val end = duration().takeIf { it > 0 } ?: Long.MAX_VALUE
    val len = minOf(photo.lengthMs, end - t).coerceAtLeast(OVERLAY_MIN_MS)
    val split = splitOverlay(id, t, restId)
    if (split === this) return addOverlay(photo.copy(startMs = t, lengthMs = len))
    val restStart = t + len
    val pushed = if (end - restStart < OVERLAY_MIN_MS) split.deleteOverlay(restId)
        else split.moveOverlay(restId, restStart).changeOverlay(restId) { copy(lengthMs = minOf(lengthMs, end - restStart)) }
    // (on the video's row when it's free there, else a row of its own)
    val clash = pushed.overlays.any { it.layer == o.layer && it.startMs < t + len && t < it.endMs && it.id != id }
    return pushed.copy(overlays = pushed.overlays + photo.copy(startMs = t, lengthMs = len, layer = if (clash) pushed.layerFor(t, len) else o.layer))
}

/** Video overlay [id]'s sound onto a sound lane, lined up under it, with its volume, speed and effects; the video goes silent ([Overlay.audioDetached]). */
fun Project.detachOverlayAudio(id: String, newId: String = UUID.randomUUID().toString()): Project {
    // (not while its volume is keyframed: a sound on a lane has one volume, as a clip's, the audit 2026-12-20)
    val o = overlays.firstOrNull { it.id == id }?.takeIf { it.kind == OverlayKind.VIDEO && it.hasAudio && !it.audioDetached && !it.keys.varies(Prop.VOLUME) } ?: return this
    // (at the volume it plays at, keyframed or not, as a clip's)
    val a = AudioClip(newId, o.uri, o.name, AudioKind.DETACHED, 0, o.startMs, o.sourceMs, o.inMs, o.inMs + o.sourceLength, o.speed, o.at(o.startMs).volume, fx = o.fx)
    // (marked, not muted: muted, Unmute played it twice, and Detach came back for a second copy)
    return changeOverlay(id) { copy(audioDetached = true) }.addAudio(a)
}

/**
 * Overlay [id] at [start] on row [layer] (-1: under every row, the others moved up one to make room), as a held overlay
 * dragged to another row: anything there in its way goes to a free row of its own (swapped onto the row it left, it
 * could land on another overlay there).
 */
fun Project.placeOverlay(id: String, start: Long, layer: Int): Project {
    if (overlays.none { it.id == id }) return this
    var p = if (layer < 0) copy(overlays = overlays.map { it.copy(layer = it.layer + 1) }) else this
    val to = layer.coerceAtLeast(0)
    p = p.mapOverlay(id) { it.copy(startMs = start.coerceAtLeast(0), layer = to) }
    val o = p.overlays.first { it.id == id }
    p.overlays.filter { it.id != id && it.layer == to && it.startMs < o.endMs && o.startMs < it.endMs }.forEach { c ->
        p = p.mapOverlay(c.id) { it.copy(layer = p.layerFor(it.startMs, it.lengthMs, except = it.id)) }
    }
    return p
}

/** [c]'s kept part as it shows (left, top, right, bottom shares): mirrored, its sides swap. Pure. */
fun shownCrop(c: com.jlees.miedits.effects.Crop): FloatArray =
    if (c.flipH) floatArrayOf(1f - c.right, c.top, 1f - c.left, c.bottom) else floatArrayOf(c.left, c.top, c.right, c.bottom)

/** [this] crop with its kept part set as it shows ([shownCrop]'s sides). Pure. */
fun com.jlees.miedits.effects.Crop.withShown(l: Float, t: Float, r: Float, b: Float): com.jlees.miedits.effects.Crop =
    if (flipH) copy(left = 1f - r, top = t, right = 1f - l, bottom = b) else copy(left = l, top = t, right = r, bottom = b)

/**
 * A video over the video cropped by hand to [l]..[r], [t]..[b] (shares of its picture as it shows) with its whole
 * picture staying where it is in a [fw]×[fh] frame: its place and size follow the part kept, as a corner's dragged in
 * crop mode (OverlayLayer). Pure.
 */
fun Overlay.recropped(l: Float, t: Float, r: Float, b: Float, fw: Float, fh: Float): Overlay {
    val s = shownCrop(crop)
    val w = size * fw; val h = w / (pictureAspect ?: 1f)
    val fullW = w / (s[2] - s[0]); val fullH = h / (s[3] - s[1])
    // the kept part's middle moved within the picture, turned as the overlay is
    val dx = ((l + r) / 2 - (s[0] + s[2]) / 2) * fullW; val dy = ((t + b) / 2 - (s[1] + s[3]) / 2) * fullH
    val a = Math.toRadians(rotation.toDouble())
    val sx = (dx * kotlin.math.cos(a) - dy * kotlin.math.sin(a)).toFloat(); val sy = (dx * kotlin.math.sin(a) + dy * kotlin.math.cos(a)).toFloat()
    return copy(x = x + sx / fw, y = y + sy / fh, size = (r - l) * fullW / fw, crop = crop.withShown(l, t, r, b))
}

/**
 * A crop's kept part, [k] = left, top, width, height (shares of its picture), as two fingers zoom the picture by [zoom]
 * (over 1: in, the part smaller) about its middle: its shape kept, never past its picture, no side under [least]. Pure.
 */
fun keptZoomed(k: FloatArray, zoom: Float, least: Float = 0.1f): FloatArray {
    val w = k[2]; val h = k[3]
    // (its least never above its most: a part already at the least, rounded, threw here, the audit 2026-12-20)
    val most = minOf(1f / w, 1f / h)
    val s = (1f / zoom).coerceIn(minOf(maxOf(least / w, least / h), most), most)
    val nw = w * s; val nh = h * s
    return floatArrayOf((k[0] + w / 2 - nw / 2).coerceIn(0f, 1f - nw), (k[1] + h / 2 - nh / 2).coerceIn(0f, 1f - nh), nw, nh)
}

/** [k] (as [keptZoomed]'s) with the picture under it moved by [dx], [dy] (shares of the kept part as it shows), never past its picture. Pure. */
fun keptPanned(k: FloatArray, dx: Float, dy: Float): FloatArray =
    floatArrayOf((k[0] - dx * k[2]).coerceIn(0f, 1f - k[2]), (k[1] - dy * k[3]).coerceIn(0f, 1f - k[3]), k[2], k[3])

/** A turn slider's track round [rotation]: the whole turn it's in, half a turn each way, so dragging past an end goes on round. Pure. */
fun turnTrack(rotation: Float): ClosedFloatingPointRange<Float> = (Math.round(rotation / 360f) * 360f).let { (it - 180f)..(it + 180f) }

/** A subtitle file's (.srt) captions: each one's times and text. Unreadable blocks are skipped. */
fun parseSrt(text: String): List<Triple<Long, Long, String>> {
    val time = Regex("""(\d+):(\d{1,2}):(\d{1,2})[,.](\d{1,3})""")
    // (Android's regex engine wants a closing brace escaped too)
    val tags = Regex("<[^>]+>|\\{[^}]+\\}")
    fun ms(m: MatchResult) = m.groupValues.let { g -> ((g[1].toLong() * 60 + g[2].toLong()) * 60 + g[3].toLong()) * 1000 + g[4].padEnd(3, '0').toLong() }
    return text.replace("\r", "").removePrefix("\uFEFF").split(Regex("\n\\s*\n")).mapNotNull { block ->
        val lines = block.trim().lines()
        val at = lines.indexOfFirst { "-->" in it }.takeIf { it >= 0 } ?: return@mapNotNull null
        val (a, b) = time.findAll(lines[at]).toList().takeIf { it.size == 2 } ?: return@mapNotNull null
        val words = lines.drop(at + 1).joinToString("\n") { it.replace(tags, "").trim() }.trim()
        if (words.isEmpty() || ms(b) <= ms(a)) null else Triple(ms(a), ms(b), words)
    }
}

/** Captions from a subtitle file, along the bottom of the frame on a row of their own. */
fun Project.addCaptions(captions: List<Triple<Long, Long, String>>, ids: () -> String = { UUID.randomUUID().toString() }): Project {
    if (captions.isEmpty()) return this
    val layer = (overlays.maxOfOrNull { it.layer } ?: -1) + 1
    return copy(overlays = overlays + captions.map { (a, b, t) ->
        Overlay(ids(), OverlayKind.TEXT, a, b - a, layer, text = t, caption = true, bold = false, back = TextBack.SOFT, backColor = 0xA0000000, y = 0.86f, size = 0.32f, animIn = OverlayAnim.NONE, animOut = OverlayAnim.NONE)
    })
}

/** The overlays on each row (its layer), in time order: how the timeline draws them and finds their bubbles. Pure. */
fun Project.overlayRows(): Map<Int, List<Overlay>> = overlays.groupBy { it.layer }.mapValues { (_, row) -> row.sortedBy { it.startMs } }

/**
 * [this] with photo overlay [id] as the photo editor left it ([edited], its photo as a clip): its look, crop and spot
 * edits; null, unchanged. On closing that editor and as the app's left (a rule, tested, as [withSoundEdited] is). Pure.
 */
fun Project.withOverlayPhotoEdited(id: String, edited: Clip?): Project =
    edited?.let { c -> changeOverlay(id) { copy(look = c.look, crop = c.crop, masks = c.masks) } } ?: this
