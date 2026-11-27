// Timeline rules: where each clip sits, and every edit as a pure function from one Project to the next (no Android, no
// state), so undo is just keeping the old Project. The main track is magnetic: clips follow each other with no gaps,
// overlapping only by their transitions. Times are timeline milliseconds unless named "source".
package com.jlees.miedits.projects

import java.util.UUID

/** The shortest a clip can be trimmed or split to (timeline ms). */
const val MIN_CLIP_MS = 100L
const val MIN_SPEED = 0.25f
const val MAX_SPEED = 4f

/** A cut: no overlap at all (a plain Transition() still carries the 500ms a transition would take when picked). */
private val NO_TRANSITION = Transition(TransitionKind.CUT, 0)

/** How long [c] lasts on the timeline. */
fun Clip.length(): Long = ((outMs - inMs) / speed).toLong()

fun AudioClip.length(): Long = ((outMs - inMs) / speed).toLong()
fun AudioClip.endMs(): Long = startMs + length()

/**
 * The transition between clip [i] and the next, as it plays: none after the last clip, and never longer than half of
 * either clip, so a transition can't swallow a clip.
 */
fun Project.transitionAfter(i: Int): Transition {
    val t = clips.getOrNull(i)?.transition ?: return NO_TRANSITION
    clips.getOrNull(i + 1) ?: return NO_TRANSITION
    val next = clips[i + 1]
    if (t.kind == TransitionKind.CUT) return NO_TRANSITION
    return t.copy(ms = minOf(t.ms, clips[i].length() / 2, next.length() / 2).coerceAtLeast(0))
}

/** Where each clip starts on the timeline. */
fun Project.clipStarts(): List<Long> {
    val out = ArrayList<Long>(clips.size)
    var t = 0L
    clips.forEachIndexed { i, c -> out += t; t += c.length() - transitionAfter(i).ms }
    return out
}

/** How long the whole edit is: its main track, or a sound running on past it. */
fun Project.duration(): Long {
    val starts = clipStarts()
    val main = if (clips.isEmpty()) 0L else starts.last() + clips.last().length()
    return maxOf(main, audio.maxOfOrNull { it.endMs() } ?: 0L)
}

/** The clip playing at [t] (the later one inside a transition), or -1 past the end. */
fun Project.clipIndexAt(t: Long): Int {
    val starts = clipStarts()
    for (i in clips.indices.reversed()) if (t >= starts[i] && t < starts[i] + clips[i].length()) return i
    return if (clips.isNotEmpty() && t == duration()) clips.lastIndex else -1
}

private fun Project.mapClip(id: String, f: (Clip) -> Clip) = copy(clips = clips.map { if (it.id == id) f(it) else it })
private fun Project.mapAudio(id: String, f: (AudioClip) -> AudioClip) = copy(audio = audio.map { if (it.id == id) f(it) else it })

/** Adds [added] to the main track at [index] (the end by default). */
fun Project.insertClips(added: List<Clip>, index: Int = clips.size): Project {
    val i = index.coerceIn(0, clips.size)
    return copy(clips = clips.take(i) + added + clips.drop(i))
}

/**
 * Splits the clip under [t] into two at [t]; nothing when [t] is within [MIN_CLIP_MS] of either end. The first half
 * keeps the clip's id (and its selection), loses its transition to the second; the second gets [newId].
 */
fun Project.splitAt(t: Long, newId: String = UUID.randomUUID().toString()): Project {
    val i = clipIndexAt(t).takeIf { it >= 0 } ?: return this
    val c = clips[i]
    val into = t - clipStarts()[i]
    if (into < MIN_CLIP_MS || c.length() - into < MIN_CLIP_MS) return this
    val cut = c.inMs + (into * c.speed).toLong()
    val a = c.copy(outMs = cut, transition = Transition(), fadeOutMs = 0)
    val b = c.copy(id = newId, inMs = cut, fadeInMs = 0)
    return copy(clips = clips.take(i) + a + b + clips.drop(i + 1))
}

/** Moves clip [id]'s start in its file to [sourceIn], keeping it at least [MIN_CLIP_MS] long. */
fun Project.trimStart(id: String, sourceIn: Long): Project = mapClip(id) { c ->
    c.copy(inMs = sourceIn.coerceIn(0, c.outMs - (MIN_CLIP_MS * c.speed).toLong()))
}

/** Moves clip [id]'s end in its file to [sourceOut], keeping it at least [MIN_CLIP_MS] long. */
fun Project.trimEnd(id: String, sourceOut: Long): Project = mapClip(id) { c ->
    c.copy(outMs = sourceOut.coerceIn(c.inMs + (MIN_CLIP_MS * c.speed).toLong(), c.sourceMs))
}

/** Trims clip [id] to start ([start]) or end at timeline [t]; nothing unless [t] is [MIN_CLIP_MS] inside it. */
fun Project.trimClipAt(id: String, t: Long, start: Boolean): Project {
    val i = clips.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return this
    val c = clips[i]
    val into = t - clipStarts()[i]
    if (into < MIN_CLIP_MS || c.length() - into < MIN_CLIP_MS) return this
    val at = c.inMs + (into * c.speed).toLong()
    return if (start) trimStart(id, at) else trimEnd(id, at)
}

/** The clip a next ([d] 1) or previous (-1) step lands on: from clip [from], or with none, the one at [t] (else the first or last). */
fun Project.stepClip(from: Int?, t: Long, d: Int): Int? {
    if (clips.isEmpty()) return null
    if (from == null) return clipIndexAt(t).takeIf { it >= 0 } ?: if (d > 0) 0 else clips.lastIndex
    return (from + d).coerceIn(0, clips.lastIndex)
}

/** Moves clip [from] to place [to] on the main track (the others close up around it). */
fun Project.moveClip(from: Int, to: Int): Project {
    if (from !in clips.indices) return this
    val list = clips.toMutableList()
    val c = list.removeAt(from)
    list.add(to.coerceIn(0, list.size), c)
    return copy(clips = list)
}

fun Project.deleteClip(id: String): Project = copy(clips = clips.filterNot { it.id == id })

fun Project.duplicateClip(id: String, newId: String = UUID.randomUUID().toString()): Project {
    val i = clips.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return this
    return copy(clips = clips.take(i + 1) + clips[i].copy(id = newId) + clips.drop(i + 1))
}

fun Project.setSpeed(id: String, speed: Float): Project = mapClip(id) { it.copy(speed = speed.coerceIn(MIN_SPEED, MAX_SPEED)) }
fun Project.setVolume(id: String, volume: Float): Project = mapClip(id) { it.copy(volume = volume.coerceIn(0f, 2f)) }
fun Project.setAdjust(id: String, adjust: Adjust): Project = mapClip(id) { it.copy(adjust = adjust) }
fun Project.setTransition(id: String, t: Transition): Project = mapClip(id) { it.copy(transition = t) }
fun Project.setPitch(id: String, semitones: Int): Project = mapClip(id) { it.copy(pitch = semitones.coerceIn(-12, 12)) }
fun Project.setFades(id: String, inMs: Long, outMs: Long): Project = mapClip(id) { c ->
    val half = c.length() / 2
    c.copy(fadeInMs = inMs.coerceIn(0, half), fadeOutMs = outMs.coerceIn(0, half))
}

/**
 * Removes [from]..[to] of the timeline (an audio project's selected region), closing the gap: the clips are split at
 * both ends and what's between goes.
 */
fun Project.deleteRange(from: Long, to: Long, ids: () -> String = { UUID.randomUUID().toString() }): Project {
    val a = minOf(from, to); val b = maxOf(from, to)
    if (b - a < 1) return this
    val cut = splitAt(b, ids()).splitAt(a, ids())
    val starts = cut.clipStarts()
    return cut.copy(clips = cut.clips.filterIndexed { i, c -> val mid = starts[i] + c.length() / 2; mid < a || mid > b })
}

/** Keeps only [from]..[to] of the timeline. */
fun Project.keepRange(from: Long, to: Long, ids: () -> String = { UUID.randomUUID().toString() }): Project {
    val a = minOf(from, to); val b = maxOf(from, to)
    if (b - a < MIN_CLIP_MS) return this
    val cut = splitAt(b, ids()).splitAt(a, ids())
    val starts = cut.clipStarts()
    return cut.copy(clips = cut.clips.filterIndexed { i, c -> val mid = starts[i] + c.length() / 2; mid in a..b })
}

// ---- audio lanes

/**
 * The lane a new [kind] sound from [start] for [length] goes on: the first lane of that kind with room there, else a
 * new lane below the rest. Lanes hold one kind each.
 */
fun Project.laneFor(kind: AudioKind, start: Long, length: Long): Int {
    val lanes = audio.groupBy { it.lane }
    for (lane in lanes.keys.sorted()) {
        val on = lanes.getValue(lane)
        if (on.any { it.kind != kind }) continue
        if (on.none { start < it.endMs() && it.startMs < start + length }) return lane
    }
    return (lanes.keys.maxOrNull() ?: -1) + 1
}

/** Adds a sound at [start] on the right lane for its kind. */
fun Project.addAudio(a: AudioClip): Project = copy(audio = audio + a.copy(lane = laneFor(a.kind, a.startMs, a.length())))

/** Clip [id]'s sound onto a clip-audio lane, lined up under it; the clip itself goes silent. */
fun Project.detachAudio(id: String, newId: String = UUID.randomUUID().toString()): Project {
    val i = clips.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return this
    val c = clips[i]
    if (!c.hasAudio || c.audioDetached) return this
    val a = AudioClip(newId, c.uri, c.name, AudioKind.DETACHED, 0, clipStarts()[i], c.sourceMs, c.inMs, c.outMs, c.speed, c.volume, pitch = c.pitch)
    return mapClip(id) { it.copy(audioDetached = true) }.addAudio(a)
}

fun Project.moveAudio(id: String, start: Long): Project = mapAudio(id) { it.copy(startMs = start.coerceAtLeast(0)) }
fun Project.deleteAudio(id: String): Project = copy(audio = audio.filterNot { it.id == id })
fun Project.setAudioVolume(id: String, volume: Float): Project = mapAudio(id) { it.copy(volume = volume.coerceIn(0f, 2f)) }
fun Project.setAudioSpeed(id: String, speed: Float): Project = mapAudio(id) { it.copy(speed = speed.coerceIn(MIN_SPEED, MAX_SPEED)) }
fun Project.setAudioFades(id: String, inMs: Long, outMs: Long): Project = mapAudio(id) { a ->
    val half = a.length() / 2
    a.copy(fadeInMs = inMs.coerceIn(0, half), fadeOutMs = outMs.coerceIn(0, half))
}
fun Project.trimAudioStart(id: String, sourceIn: Long): Project = mapAudio(id) { a ->
    val newIn = sourceIn.coerceIn(0, a.outMs - (MIN_CLIP_MS * a.speed).toLong())
    // the end stays where it was on the timeline: the start moves with the trim
    a.copy(inMs = newIn, startMs = (a.startMs + ((newIn - a.inMs) / a.speed).toLong()).coerceAtLeast(0))
}
fun Project.trimAudioEnd(id: String, sourceOut: Long): Project = mapAudio(id) { a ->
    a.copy(outMs = sourceOut.coerceIn(a.inMs + (MIN_CLIP_MS * a.speed).toLong(), a.sourceMs))
}

/** Trims sound [id] to start ([start]) or end at timeline [t]; nothing unless [t] is [MIN_CLIP_MS] inside it. */
fun Project.trimSoundAt(id: String, t: Long, start: Boolean): Project {
    val a = audio.firstOrNull { it.id == id } ?: return this
    val into = t - a.startMs
    if (into < MIN_CLIP_MS || a.length() - into < MIN_CLIP_MS) return this
    val at = a.inMs + (into * a.speed).toLong()
    return if (start) trimAudioStart(id, at) else trimAudioEnd(id, at)
}

/** Splits sound [id] at timeline [t]; nothing within [MIN_CLIP_MS] of its ends. */
fun Project.splitAudioAt(id: String, t: Long, newId: String = UUID.randomUUID().toString()): Project {
    val a = audio.firstOrNull { it.id == id } ?: return this
    val into = t - a.startMs
    if (into < MIN_CLIP_MS || a.length() - into < MIN_CLIP_MS) return this
    val cut = a.inMs + (into * a.speed).toLong()
    return copy(audio = audio.flatMap { if (it.id != id) listOf(it) else listOf(it.copy(outMs = cut, fadeOutMs = 0), it.copy(id = newId, inMs = cut, startMs = t, fadeInMs = 0)) })
}
