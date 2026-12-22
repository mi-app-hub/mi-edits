// Keyframes: a clip's framing or an overlay's place, size and turn changing over time. As OpenShot's and MLT's engines
// do it, a property isn't a value but a curve: points in time, each with a value, eased between (smooth, straight, or
// held till the next). Static is the special case of no points (the item's own fields).
//
// Each keyframe is one moment of one item (a diamond on its timeline bar), holding a value for any of its properties
// ([Prop]): a property a keyframe doesn't name is left to the others (or the item's own field). A new property to animate
// is one more [Prop] and the line reading it where the item is drawn; nothing else changes.
//
// Its time is the item's own footage ([Clip.keyTime], [Overlay.keyTime]: ms into its file, or from its start for text):
// trimming, splitting and speed changes move no keyframe off what it was set on, and both halves of a split keep the
// whole curve, so nothing jumps at the cut. Pure: the preview, the export and the gestures all read it through here.
package com.jlees.miedits.projects

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What a keyframe can set. A clip's framing: [X], [Y], [SCALE], [ROTATION]; an overlay's: the same ([SCALE] its size). */
@Serializable enum class Prop {
    @SerialName("x") X, @SerialName("y") Y, @SerialName("scale") SCALE, @SerialName("rotation") ROTATION,
    /** An overlay's opacity, and a clip's or a video over the video's volume (the user, 2026-12-20: more than its place). */
    @SerialName("opacity") OPACITY, @SerialName("volume") VOLUME,
}

/** How a value goes from a keyframe to the next: easing in and out, straight, or held until the next one. */
@Serializable enum class Ease(val label: String) {
    @SerialName("smooth") SMOOTH("Smooth"), @SerialName("linear") LINEAR("Straight"), @SerialName("hold") HOLD("Hold"),
}

/** What a clip's framing is made of (its zoom, place and turn), as against its other keyframed values. */
val FRAMING = setOf(Prop.X, Prop.Y, Prop.SCALE, Prop.ROTATION)

/** One moment: at [at] (the item's own time, ms), these [values]; [ease]: how it goes on to the next. */
@Serializable data class Keyframe(val at: Long, val values: Map<Prop, Float>, val ease: Ease = Ease.SMOOTH)

/** Keyframes closer than this (ms) are the same one: a frame at 30 fps, so a tap at the playhead finds the one it's on. */
const val KEY_NEAR_MS = 34L

/** How far between two keyframes (0..1) a value is at [p] of the way in time, eased as [e] says. Pure. */
fun eased(e: Ease, p: Float): Float = when (e) {
    Ease.LINEAR -> p
    Ease.HOLD -> 0f
    Ease.SMOOTH -> p * p * (3f - 2f * p)
}

/**
 * [prop] at [t] (the item's own time): between the keyframes that set it, eased as the earlier one says; before the
 * first or after the last, that one's value; [base] when none sets it. Pure.
 */
fun List<Keyframe>.valueAt(prop: Prop, t: Long, base: Float): Float {
    var before: Keyframe? = null; var after: Keyframe? = null
    for (k in this) {
        if (prop !in k.values) continue
        if (k.at <= t) { if (before == null || k.at >= before.at) before = k }
        else if (after == null || k.at < after.at) after = k
    }
    val a = before?.values?.get(prop); val b = after?.values?.get(prop)
    return when {
        a == null && b == null -> base
        a == null -> b!!
        b == null -> a
        else -> a + (b - a) * eased(before!!.ease, ((t - before.at).toFloat() / (after!!.at - before.at)).coerceIn(0f, 1f))
    }
}

/** The keyframe at [t], if one is within [KEY_NEAR_MS]. */
fun List<Keyframe>.near(t: Long): Keyframe? = filter { kotlin.math.abs(it.at - t) <= KEY_NEAR_MS }.minByOrNull { kotlin.math.abs(it.at - t) }

/** With [values] set at [t]: into the keyframe there (its other values kept), or a new one; kept in time order. Pure. */
fun List<Keyframe>.set(t: Long, values: Map<Prop, Float>): List<Keyframe> {
    val k = near(t)
    return if (k != null) map { if (it === k) it.copy(values = it.values + values) else it }
    else (this + Keyframe(t, values, lastOrNull { it.at <= t }?.ease ?: Ease.SMOOTH)).sortedBy { it.at }
}

/** Without the keyframe at [t]. */
fun List<Keyframe>.without(t: Long): List<Keyframe> = near(t)?.let { k -> filterNot { it === k } } ?: this

/** The keyframe at [t] eased [e] on to the next. */
fun List<Keyframe>.eased(t: Long, e: Ease): List<Keyframe> = near(t)?.let { k -> map { if (it === k) it.copy(ease = e) else it } } ?: this

// ---- a clip's framing

/** Where in its file clip [this] is when the timeline is [into] ms into it (the time its keyframes are kept in). */
fun Clip.keyTime(into: Long): Long = inMs + (into * speed).toLong()

/** Its framing at [t] in its own time: [k]'s keyframes (its own, or framingKeys': run on from a neighbour), else its own. */
fun Clip.placeAt(t: Long, k: List<Keyframe> = keys): Placement = if (k.isEmpty()) place else Placement(
    k.valueAt(Prop.SCALE, t, place.scale), k.valueAt(Prop.X, t, place.x), k.valueAt(Prop.Y, t, place.y), k.valueAt(Prop.ROTATION, t, place.rotation),
)

/**
 * Clip [i]'s keyframes as it's framed: its own, and where a join between it and a neighbour is smooth
 * ([Clip.linkNext], both keyframed) the neighbour's nearest one too, put at its own moment on the timeline in this
 * clip's time (a time past its footage is fine). So the last keyframe before the join and the first after it are one
 * stretch of one curve, eased as the earlier one says, whichever clip is showing: a zoom carries on across a cut or
 * through a transition. The preview, scrubbing, transitions' frames and the export all read this; edits write the
 * clip's own. Pure.
 */
fun Project.framingKeys(i: Int): List<Keyframe> {
    val c = clips[i]
    if (c.keys.isEmpty()) return c.keys
    val prevLinked = i > 0 && clips[i - 1].linkNext && clips[i - 1].keys.isNotEmpty()
    val nextLinked = c.linkNext && i < clips.lastIndex && clips[i + 1].keys.isNotEmpty()
    if (!prevLinked && !nextLinked) return c.keys
    val starts = clipStarts()
    fun onTimeline(j: Int, at: Long) = starts[j] + (at - clips[j].inMs) / clips[j].speed
    fun mine(t: Float) = c.inMs + ((t - starts[i]) * c.speed).toLong()
    val out = c.keys.toMutableList()
    // (only its framing: a neighbour's volume is its own, never run on into this clip's)
    fun framing(k: Keyframe) = k.copy(values = k.values.filterKeys { it in FRAMING })
    // (the nearest keyframe that frames: one holding only a volume has nothing to join)
    fun framers(j: Int) = clips[j].keys.filter { k -> k.values.keys.any { it in FRAMING } }
    if (nextLinked) framers(i + 1).minByOrNull { it.at }?.let { k -> out += framing(k).copy(at = mine(onTimeline(i + 1, k.at))) }
    if (prevLinked) framers(i - 1).maxByOrNull { it.at }?.let { k -> out += framing(k).copy(at = mine(onTimeline(i - 1, k.at))) }
    return out.sortedBy { it.at }
}

/** [this] with each clip's keyframes as it's framed ([framingKeys]), for drawing it (the export). */
fun Project.withLinkedKeys(): Project =
    if (clips.none { it.linkNext }) this else copy(clips = clips.mapIndexed { i, c -> c.copy(keys = framingKeys(i)) })

/** The keyframe at [from] moved to [to] (own times), kept between its neighbours; and where it landed. Pure. */
fun List<Keyframe>.moved(from: Long, to: Long): Pair<List<Keyframe>, Long>? {
    val k = near(from) ?: return null
    val sorted = sortedBy { it.at }; val i = sorted.indexOf(k)
    val lo = sorted.getOrNull(i - 1)?.let { it.at + KEY_NEAR_MS + 1 } ?: Long.MIN_VALUE
    val hi = sorted.getOrNull(i + 1)?.let { it.at - KEY_NEAR_MS - 1 } ?: Long.MAX_VALUE
    val at = to.coerceIn(lo, maxOf(lo, hi))
    return sorted.map { if (it === k) it.copy(at = at) else it } to at
}

/**
 * Item [id]'s keyframe at [from] (timeline) moved to [to] (timeline), kept within the item and between its neighbours;
 * and where it landed (timeline). Null when there's none at [from].
 */
fun Project.moveKey(id: String, from: Long, to: Long): Pair<Project, Long>? {
    val i = clips.indexOfFirst { it.id == id }
    if (i >= 0) {
        val c = clips[i]; val s = clipStarts()[i]
        val (keys, at) = c.keys.moved(clipKeyTime(id, from), clipKeyTime(id, to)) ?: return null
        return copy(clips = clips.toMutableList().also { it[i] = c.copy(keys = keys) }) to (s + ((at - c.inMs) / c.speed).toLong())
    }
    val o = overlays.firstOrNull { it.id == id } ?: return null
    val (keys, at) = o.keys.moved(o.keyTime(from), o.keyTime(to.coerceIn(o.startMs, o.endMs))) ?: return null
    return changeOverlay(id) { copy(keys = keys) } to (o.startMs + ((at - o.inMs) / o.speed).toLong())
}

/** Clip [id]'s own time at [t] on the timeline (its keyframes' time), held to its stretch. */
fun Project.clipKeyTime(id: String, t: Long): Long {
    val i = clips.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return 0
    val c = clips[i]
    return c.keyTime((t - clipStarts()[i]).coerceIn(0, c.length()))
}

/** Clip [id]'s framing at [t] on the timeline (as it's shown: a smooth join's curve included, [framingKeys]). */
fun Project.clipPlaceAt(id: String, t: Long): Placement? = clips.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { i -> clips[i].placeAt(clipKeyTime(id, t), framingKeys(i)) }

/** Framed at all, at any moment (zoomed, moved or turned, or keyframed). */
val Clip.framed get() = !place.isNone || keys.any { k -> k.values.keys.any { it in FRAMING } }

/** These keyframes with their framing taken out (Reset Framing): a volume curve stays; one left with nothing goes. */
fun List<Keyframe>.withoutFraming(): List<Keyframe> = mapNotNull { k -> k.copy(values = k.values - FRAMING).takeIf { it.values.isNotEmpty() } }

/**
 * Whether [p] changes over these keyframes (two different values or more): only then is it drawn over time (a curve
 * every frame costs; every keyframe holds an overlay's opacity and volume, mostly never changed). Pure.
 */
fun List<Keyframe>.varies(p: Prop): Boolean = mapNotNull { it.values[p] }.distinct().size > 1

/**
 * Clip [id]'s framing at timeline [t] changed by [f] from how it shows there (a smooth join's borrowed curve included,
 * [clipPlaceAt]), written into its own keyframe there (or its own framing). From its own keyframes alone, a Zoom slider
 * on a smoothly joined clip wrote the turn its own curve had there, not the one showing, and the Turn slider jumped
 * (the user, 2026-12-20). Pure.
 */
fun Project.placeClipAt(id: String, t: Long, f: (Placement) -> Placement): Project {
    val shown = clipPlaceAt(id, t) ?: return this
    val k = clipKeyTime(id, t)
    return copy(clips = clips.map { if (it.id == id) it.placedAt(k) { f(shown) } else it })
}

private fun Placement.values() = mapOf(Prop.X to x, Prop.Y to y, Prop.SCALE to scale, Prop.ROTATION to rotation)

/**
 * Its framing changed at [t] (its own time) by [f], from what it is then: into its keyframe there (a new one if it has
 * keyframes and none is there), or its own framing when it has none. Every framing edit goes through here.
 */
fun Clip.placedAt(t: Long, f: (Placement) -> Placement): Clip =
    if (keys.isEmpty()) copy(place = f(place)) else copy(keys = keys.set(t, f(placeAt(t)).values()))

/** A keyframe at [t] of how it's framed then (the first one: it starts animating), or that one taken away (the last one
 *  taken away leaves it framed as that one had it, so nothing jumps). */
fun Clip.toggleKey(t: Long, shown: Placement = placeAt(t)): Clip = keys.near(t)?.let { k ->
    val left = keys.without(t)
    if (left.isEmpty()) copy(keys = left, place = placeAt(k.at), volume = volumeAt(k.at)) else copy(keys = left)
} ?: copy(keys = keys.set(t, shown.values() + (Prop.VOLUME to volumeAt(t))))

/** Its volume at [t] in its own time: its keyframes' when any sets it, else its own. */
fun Clip.volumeAt(t: Long): Float = keys.valueAt(Prop.VOLUME, t, volume)

/** Clip [id]'s volume at timeline [t]. */
fun Project.clipVolumeAt(id: String, t: Long): Float? = clips.firstOrNull { it.id == id }?.volumeAt(clipKeyTime(id, t))

/** Clip [id]'s volume set at timeline [t]: into its keyframe there (a new one) when it has keyframes, else its own. */
fun Project.setClipVolumeAt(id: String, t: Long, v: Float): Project {
    val k = clipKeyTime(id, t); val vol = v.coerceIn(0f, 2f)
    return copy(clips = clips.map { c -> if (c.id != id) c else if (c.keys.isEmpty()) c.copy(volume = vol) else c.copy(keys = c.keys.set(k, mapOf(Prop.VOLUME to vol))) })
}

/** How the keyframe of clip or overlay [id] at timeline [t] eases on to the next; null when there's none there. */
fun Project.keyEaseAt(id: String, t: Long): Ease? =
    clips.firstOrNull { it.id == id }?.let { it.keys.near(clipKeyTime(id, t))?.ease }
        ?: overlays.firstOrNull { it.id == id }?.let { it.keys.near(it.keyTime(t))?.ease }

/** The keyframe of clip or overlay [id] at timeline [t] eased [e] on to the next (the user, 2026-12-20: Smooth, Straight, Hold). */
fun Project.easeKeyAt(id: String, t: Long, e: Ease): Project = when {
    clips.any { it.id == id } -> clipKeyTime(id, t).let { k -> copy(clips = clips.map { if (it.id == id) it.copy(keys = it.keys.eased(k, e)) else it }) }
    else -> changeOverlay(id) { copy(keys = keys.eased(keyTime(t), e)) }
}

// ---- an overlay's place, size and turn

/** Its own time at [t] on the timeline (its keyframes' time): into its file for a video, from its start otherwise. */
fun Overlay.keyTime(t: Long): Long = sourceAt(t)

/** As it is at [t] on the timeline: its place, size and turn from its keyframes (its own when it has none). */
fun Overlay.at(t: Long): Overlay {
    if (keys.isEmpty()) return this
    val k = keyTime(t)
    return copy(x = keys.valueAt(Prop.X, k, x), y = keys.valueAt(Prop.Y, k, y), size = keys.valueAt(Prop.SCALE, k, size), rotation = keys.valueAt(Prop.ROTATION, k, rotation),
        opacity = keys.valueAt(Prop.OPACITY, k, opacity), volume = keys.valueAt(Prop.VOLUME, k, volume))
}

private fun Overlay.placeValues() = mapOf(Prop.X to x, Prop.Y to y, Prop.SCALE to size, Prop.ROTATION to rotation, Prop.OPACITY to opacity, Prop.VOLUME to volume)

/** Moved, sized or turned at [t] by [f], from where it is then: into its keyframe there (or a new one) when it has
 *  keyframes, else its own fields. Every gesture and action on an overlay's place goes through here. */
fun Overlay.placedAt(t: Long, f: Overlay.() -> Overlay): Overlay {
    if (keys.isEmpty()) return f()
    val now = at(t).f()
    return copy(keys = keys.set(keyTime(t), now.placeValues()))
}

/** A keyframe at [t] (timeline) of where it is then, or that one taken away (the last leaves it where that one had it). */
fun Overlay.toggleKey(t: Long): Overlay {
    val k = keyTime(t)
    return keys.near(k)?.let { key ->
        val left = keys.without(k)
        if (left.isEmpty()) copy(keys = left, x = key.values[Prop.X] ?: x, y = key.values[Prop.Y] ?: y, size = key.values[Prop.SCALE] ?: size, rotation = key.values[Prop.ROTATION] ?: rotation,
            opacity = key.values[Prop.OPACITY] ?: opacity, volume = key.values[Prop.VOLUME] ?: volume)
        else copy(keys = left)
    } ?: copy(keys = keys.set(k, at(t).placeValues()))
}

// ---- in the project: the selected thing's keyframe at the playhead

/** Whether clip or overlay [id] has a keyframe at [t] on the timeline. */
fun Project.hasKeyAt(id: String, t: Long): Boolean =
    clips.firstOrNull { it.id == id }?.let { it.keys.near(clipKeyTime(id, t)) != null }
        ?: overlays.firstOrNull { it.id == id }?.let { it.keys.near(it.keyTime(t)) != null } ?: false

/** A keyframe on clip or overlay [id] at [t] on the timeline, or the one there taken away. */
fun Project.toggleKeyAt(id: String, t: Long): Project = when {
    clips.any { it.id == id } -> clipKeyTime(id, t).let { k -> val shown = clipPlaceAt(id, t)!!; copy(clips = clips.map { if (it.id == id) it.toggleKey(k, shown) else it }) }
    else -> changeOverlay(id) { toggleKey(t) }
}

/**
 * Where every keyframed clip's and overlay's keyframes are on the timeline (ms), by id: [keyMoments] for them all, the
 * clips' starts worked out once (per item at every frame, the timeline's drawing grew with keyframed clips × clips, the
 * speed audit 2026-12-21).
 */
fun Project.allKeyMoments(): Map<String, List<Long>> {
    val starts = clipStarts()
    val out = HashMap<String, List<Long>>()
    clips.forEachIndexed { i, c -> if (c.keys.isNotEmpty()) { val s = starts[i]; out[c.id] = c.keys.map { s + ((it.at - c.inMs) / c.speed).toLong() }.filter { it in s..s + c.length() } } }
    overlays.forEach { o -> if (o.keys.isNotEmpty()) out[o.id] = o.keys.map { o.startMs + ((it.at - o.inMs) / o.speed).toLong() }.filter { it in o.startMs..o.endMs } }
    return out
}

/** Where on the timeline item [id]'s keyframes are (ms), for drawing them. */
fun Project.keyMoments(id: String): List<Long> = allKeyMoments()[id].orEmpty()

/** The largest size it reaches (its picture is drawn this big for the export, and scaled down from it, never up). */
val Overlay.largest get() = maxOf(size, keys.maxOfOrNull { it.values[Prop.SCALE] ?: 0f } ?: 0f)
