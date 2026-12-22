// Timeline rules: where each clip sits, and every edit as a pure function from one Project to the next (no Android, no
// state), so undo is just keeping the old Project. The main track is magnetic: clips follow each other with no gaps and
// no overlap. A transition sits centred on the cut between two clips, each side running on into its clip's own footage
// past the cut (its "handles": the file before the next clip's start and after this one's end), so adding one never
// changes when anything plays, and between the two halves of a split clip it's seamless (the same frames on both
// sides). Times are timeline milliseconds unless named "source".
package com.jlees.miedits.projects

import java.util.UUID

/**
 * The shortest a clip, a sound or an overlay can be made by trimming, splitting or speeding up: a quarter second, about
 * 8 frames (the user, 2026-12-20: at 0.1 s, 3 frames, a slip of a trim left a clip too short to see or play).
 */
const val MIN_CLIP_MS = 250L

/**
 * Shorter than this, nothing's left of a clip, sound or overlay (Repair takes it out). Not [MIN_CLIP_MS]: before it rose
 * to a quarter second (2026-12-20) things were made as short as this, and Repair took those out of older projects.
 */
const val GONE_MS = 100L
const val MIN_SPEED = 0.25f
const val MAX_SPEED = 4f

/** A cut: no overlap at all (a plain Transition() still carries the 500ms a transition would take when picked). */
private val NO_TRANSITION = Transition(TransitionKind.CUT, 0)

/**
 * Kept between [lo] and [hi], and at [lo] when there's no room between them (something shorter than the shortest a
 * trim allows: a very short file). [coerceIn] throws there, and a trim crashed the app.
 */
internal fun Long.within(lo: Long, hi: Long): Long = coerceIn(lo, maxOf(lo, hi))

/**
 * An end moved to [this], at least [lo] and never past [hi] (its file's end), even when [lo] is past it: an older clip
 * shorter than today's least sat at its file's end, and [within] put its end past the file (the audit, 2026-12-20).
 */
internal fun Long.endWithin(lo: Long, hi: Long): Long = coerceIn(minOf(lo, hi), hi)

/** The fastest [speed] may be for a piece [sourceLen] of its file long: never shorter than [MIN_CLIP_MS], but never slower than it already is allowed. */
internal fun speedFor(speed: Float, current: Float, sourceLen: Long): Float =
    speed.coerceIn(MIN_SPEED, maxOf(MIN_SPEED, current.coerceAtMost(MAX_SPEED), minOf(MAX_SPEED, sourceLen.toFloat() / MIN_CLIP_MS)))

/** How long a clip lasts on the timeline. */
fun Clip.length(): Long = ((outMs - inMs) / speed).toLong()

fun AudioClip.length(): Long = ((outMs - inMs) / speed).toLong()
fun AudioClip.endMs(): Long = startMs + length()

/**
 * The transition between clip [i] and the next, as it plays: none after the last clip, and never longer than either
 * clip, so its half on each side of the cut takes at most half of a clip.
 */
fun Project.transitionAfter(i: Int): Transition {
    val t = clips.getOrNull(i)?.transition ?: return NO_TRANSITION
    clips.getOrNull(i + 1) ?: return NO_TRANSITION
    val next = clips[i + 1]
    if (t.kind == TransitionKind.CUT) return NO_TRANSITION
    // (an even number of ms: half sits on each side of the cut)
    // (none at all next to a near-empty clip: ffmpeg's crossfade of 0 falls back to a default length of its own)
    val ms = (minOf(t.ms, clips[i].length(), next.length()).coerceAtLeast(0) / 2) * 2
    return if (ms < 2) NO_TRANSITION else t.copy(ms = ms)
}

/**
 * The video's [opening] (from black into its first clip) or [closing] (its last clip to black), as it plays: held to its
 * clip's length (both on one clip: half each), an even number of ms; null when there's none. As a join's, never changing
 * the timing.
 */
fun Project.edgeIn(opening: Boolean): Transition? {
    val t = if (opening) this.opening else closing
    val c = (if (opening) clips.firstOrNull() else clips.lastOrNull()) ?: return null
    if (t.kind == TransitionKind.CUT || clips.none { it.hasVideo }) return null
    val room = if (clips.size == 1 && this.opening.kind != TransitionKind.CUT && closing.kind != TransitionKind.CUT) c.length() / 2 else c.length()
    val ms = (minOf(t.ms, room).coerceAtLeast(0) / 2) * 2
    return if (ms < 2) null else t.copy(ms = ms)
}

/** Clip [id]'s way in ([start]) or out: the join before or after it, or the video's opening or closing at its ends. */
fun Project.clipEdge(id: String, start: Boolean): Transition? {
    val i = clips.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return null
    return when {
        start && i == 0 -> opening
        start -> clips[i - 1].transition
        i == clips.lastIndex -> closing
        else -> clips[i].transition
    }
}

/** Sets clip [id]'s way in or out ([clipEdge]): the join's own transition (its sound and framing kept), or the video's opening or closing. */
fun Project.setClipEdge(id: String, start: Boolean, t: Transition): Project {
    val i = clips.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return this
    return when {
        start && i == 0 -> copy(opening = t)
        start -> setTransition(clips[i - 1].id, t)
        i == clips.lastIndex -> copy(closing = t)
        else -> setTransition(id, t)
    }
}

/** Where each clip starts on the timeline: right after the one before (a transition is centred on their cut). */
fun Project.clipStarts(): List<Long> {
    val out = ArrayList<Long>(clips.size)
    var t = 0L
    clips.forEach { c -> out += t; t += c.length() }
    return out
}

/**
 * How far clip [i] runs on into its file past its own start and end for the transitions beside it (timeline ms): half
 * of each, as much of it as the file has (before its start, after its end). The rest of a half, past the file's ends, is
 * its first or last frame held (and silence): [extension] minus this.
 */
fun Project.handles(i: Int): Pair<Long, Long> {
    val c = clips[i]
    val (before, after) = extension(i)
    return minOf(before, (c.inMs / c.speed).toLong()) to minOf(after, ((c.sourceMs - c.outMs) / c.speed).toLong())
}

/** How far clip [i] reaches past its own start and end for the transitions beside it: half of each (timeline ms). */
fun Project.extension(i: Int): Pair<Long, Long> = transitionAfter(i - 1).ms / 2 to transitionAfter(i).ms / 2

/** How long the whole edit is: its main track, or a sound running on past it. */
// (to the last of anything: its clips, its sounds, and what's over the video, which plays and exports on past the clips
// over black, the user, 2026-12-20: the video stopped where its clips did, text still to come)
fun Project.duration(): Long {
    val starts = clipStarts()
    val main = if (clips.isEmpty()) 0L else starts.last() + clips.last().length()
    return maxOf(main, audio.maxOfOrNull { it.endMs() } ?: 0L, overlays.maxOfOrNull { it.endMs } ?: 0L)
}

/** The clip playing at [t] (the later one inside a transition), or -1 past the end. */
fun Project.clipIndexAt(t: Long): Int {
    val starts = clipStarts()
    for (i in clips.indices.reversed()) if (t >= starts[i] && t < starts[i] + clips[i].length()) return i
    // (at the clips' own end: the edit can run on past them now, text or a sound, and there it's black, the audit)
    return if (clips.isNotEmpty() && t == starts.last() + clips.last().length()) clips.lastIndex else -1
}

private fun Project.mapClip(id: String, f: (Clip) -> Clip) = copy(clips = clips.map { if (it.id == id) f(it) else it })
private fun Project.mapAudio(id: String, f: (AudioClip) -> AudioClip) = copy(audio = audio.map { if (it.id == id) f(it) else it })

/** Adds [added] to the main track at [index] (the end by default). */
fun Project.insertClips(added: List<Clip>, index: Int = clips.size): Project {
    val i = index.coerceIn(0, clips.size)
    return copy(clips = clips.take(i) + added + clips.drop(i))
}

/** Every media file the project points at: its clips' (and an erased or enhanced photo's picture), its sounds' and its photo and video overlays'. */
fun Project.mediaUris(): List<String> = clips.map { it.uri } + clips.mapNotNull { it.base } + audio.map { it.uri } + overlays.filter { it.media }.map { it.uri } +
    // a found subject's mask (Select Subject) is a file too: kept while it's used, backed up, let go with the project
    (clips.flatMap { it.masks } + overlays.flatMap { it.masks }).mapNotNull { it.image }

/** The same project with each media file's uri passed through [f] (a backup's files found again on this phone, Relink). */
fun Project.mapUris(f: (String) -> String): Project = copy(
    clips = clips.map { it.copy(uri = f(it.uri), base = it.base?.let(f), masks = it.masks.mapImages(f)) }, audio = audio.map { it.copy(uri = f(it.uri)) },
    overlays = overlays.map { (if (it.media) it.copy(uri = f(it.uri)) else it).copy(masks = it.masks.mapImages(f)) },
)

private fun List<com.jlees.miedits.effects.Mask>.mapImages(f: (String) -> String) = map { m -> m.image?.let { m.copy(image = f(it)) } ?: m }

/**
 * A still of the frame at [t] ([still], a photo clip) held there: the clip under [t] split around it (or it goes at the
 * end, past the last clip).
 */
fun Project.freezeAt(t: Long, still: Clip, newId: String = UUID.randomUUID().toString()): Project {
    val split = splitAt(t, newId)
    val starts = split.clipStarts()
    // between the clips either side of t (the split's halves; or, too near a join to split, at that join)
    val i = split.clips.indices.count { starts[it] + split.clips[it].length() / 2 < t }
    return split.insertClips(listOf(still), i)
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
    c.copy(inMs = sourceIn.within(0, c.outMs - (MIN_CLIP_MS * c.speed).toLong()))
}

/** Moves clip [id]'s end in its file to [sourceOut], keeping it at least [MIN_CLIP_MS] long. */
fun Project.trimEnd(id: String, sourceOut: Long): Project = mapClip(id) { c ->
    c.copy(outMs = sourceOut.endWithin(c.inMs + (MIN_CLIP_MS * c.speed).toLong(), c.sourceMs))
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

// (never so fast it's shorter than [MIN_CLIP_MS]: a speed-up was the one way past it)
fun Project.setSpeed(id: String, speed: Float): Project = mapClip(id) {
    it.copy(speed = speedFor(speed, it.speed, it.outMs - it.inMs))
}
fun Project.setWarp(id: String, on: Boolean): Project = mapClip(id) { it.copy(warp = on) }
fun Project.setAudioWarp(id: String, on: Boolean): Project = mapAudio(id) { it.copy(warp = on) }

/** Any change to clip [id] (its look, a photo's crop or masks). */
fun Project.changeClip(id: String, f: Clip.() -> Clip): Project = mapClip(id) { it.f() }
fun Project.setTransition(id: String, t: Transition): Project = mapClip(id) { it.copy(transition = t) }
fun Project.setPitch(id: String, semitones: Int): Project = mapClip(id) { it.copy(pitch = semitones.coerceIn(-12, 12)) }
fun Project.setAudioPitch(id: String, semitones: Int): Project = mapAudio(id) { it.copy(pitch = semitones.coerceIn(-12, 12)) }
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
    // (not while its volume is keyframed: a sound on a lane has one volume, and the curve went without a word, the
    // audit 2026-12-20; the panel says to take them off first)
    if (!c.hasAudio || c.audioDetached || c.keys.varies(Prop.VOLUME)) return this
    // with everything that shapes its sound: its fades and its effects go with it (the clip itself goes silent)
    // (at the volume it plays at: keyframed, every keyframe holds one, its own field not what's heard; a clip muted on its
    // one keyframe came back at full volume, the audit 2026-12-20)
    val a = AudioClip(newId, c.uri, c.name, AudioKind.DETACHED, 0, clipStarts()[i], c.sourceMs, c.inMs, c.outMs, c.speed, c.volumeAt(c.inMs),
        c.fadeInMs, c.fadeOutMs, c.pitch, fx = c.fx, warp = c.warp)
    return mapClip(id) { it.copy(audioDetached = true) }.addAudio(a)
}

/**
 * Sound [id] moved to [start], onto [lane] (its own when null): where that lane has another kind of sound or one in the
 * way, onto a lane with room ([laneFor]): sounds never overlap (the audit, 2026-12-20: one dragged over another hid it).
 */
fun Project.moveAudio(id: String, start: Long, lane: Int? = null): Project {
    val a = audio.firstOrNull { it.id == id } ?: return this
    val s = start.coerceAtLeast(0); val to = (lane ?: a.lane).coerceAtLeast(0)
    val others = copy(audio = audio.filter { it.id != id })
    val fits = others.audio.none { it.lane == to && (it.kind != a.kind || (s < it.endMs() && it.startMs < s + a.length())) }
    val l = if (fits) to else others.laneFor(a.kind, s, a.length())
    return mapAudio(id) { it.copy(startMs = s, lane = l) }
}
fun Project.deleteAudio(id: String): Project = copy(audio = audio.filterNot { it.id == id })

/** A copy of sound [id] starting where it ends (on a lane of its kind with room there). */
fun Project.duplicateAudio(id: String, newId: String = UUID.randomUUID().toString()): Project {
    val a = audio.firstOrNull { it.id == id } ?: return this
    return addAudio(a.copy(id = newId, startMs = a.endMs()))
}
fun Project.setAudioVolume(id: String, volume: Float): Project = mapAudio(id) { it.copy(volume = volume.coerceIn(0f, 2f)) }
fun Project.setAudioSpeed(id: String, speed: Float): Project = mapAudio(id) {
    it.copy(speed = speedFor(speed, it.speed, it.outMs - it.inMs))
}.let { p -> p.audio.firstOrNull { it.id == id }?.let { a -> p.moveAudio(id, a.startMs) } ?: p } // (made longer over the next on its lane: onto a lane with room)
fun Project.setAudioFades(id: String, inMs: Long, outMs: Long): Project = mapAudio(id) { a ->
    val half = a.length() / 2
    a.copy(fadeInMs = inMs.coerceIn(0, half), fadeOutMs = outMs.coerceIn(0, half))
}
fun Project.trimAudioStart(id: String, sourceIn: Long): Project = mapAudio(id) { a ->
    // (never back over the sound before it on its lane)
    val before = audio.filter { it.lane == a.lane && it.id != a.id && it.endMs() <= a.startMs }.maxOfOrNull { it.endMs() } ?: 0L
    val earliest = maxOf(0L, a.inMs - ((a.startMs - before) * a.speed).toLong())
    val newIn = sourceIn.within(earliest, a.outMs - (MIN_CLIP_MS * a.speed).toLong())
    // the end stays where it was on the timeline: the start moves with the trim
    a.copy(inMs = newIn, startMs = (a.startMs + ((newIn - a.inMs) / a.speed).toLong()).coerceAtLeast(0))
}
fun Project.trimAudioEnd(id: String, sourceOut: Long): Project = mapAudio(id) { a ->
    // (never on over the sound after it on its lane: sounds on a lane never overlap, the audit 2026-12-20)
    val next = audio.filter { it.lane == a.lane && it.id != a.id && it.startMs >= a.endMs() }.minOfOrNull { it.startMs }
    val latest = next?.let { minOf(a.sourceMs, a.inMs + ((it - a.startMs) * a.speed).toLong()) } ?: a.sourceMs
    a.copy(outMs = sourceOut.endWithin(a.inMs + (MIN_CLIP_MS * a.speed).toLong(), latest))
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

/** Any change to sound [id] on a lane (its effects, ducking). */
fun Project.changeSound(id: String, f: AudioClip.() -> AudioClip): Project = copy(audio = audio.map { if (it.id == id) it.f() else it })

/**
 * A sound on a video's lane as a little audio project of its own, to edit in the audio editor (one clip: the sound's
 * cut, speed, volume, fades, pitch and effects).
 */
fun soundAsProject(s: AudioClip): Project = Project(
    "sound:${s.id}", s.name, Kind.AUDIO,
    clips = listOf(Clip(s.id, s.uri, s.name, s.sourceMs, s.inMs, s.outMs, s.speed, s.volume, fadeInMs = s.fadeInMs, fadeOutMs = s.fadeOutMs,
        pitch = s.pitch, hasVideo = false, hasAudio = true, fx = s.fx, warp = s.warp)),
    createdAt = 0,
)

/**
 * [s] replaced by what it became in the audio editor ([edited]): its clips laid one after another from where [s] started,
 * on its lane, keeping its kind and ducking. The whole edited sound's effects go on each piece that has none of its own.
 */
fun Project.withSoundEdited(s: AudioClip, edited: Project): Project {
    val starts = edited.clipStarts()
    val pieces = edited.clips.mapIndexed { i, c ->
        // the first piece keeps the sound's id; one moved later that still carries it (split, then reordered) gets its own
        AudioClip(if (i == 0) s.id else if (c.id == s.id) UUID.randomUUID().toString() else c.id, c.uri, c.name, s.kind, s.lane, s.startMs + starts[i], c.sourceMs, c.inMs, c.outMs, c.speed, c.volume,
            c.fadeInMs, c.fadeOutMs, c.pitch, fx = if (c.fx.isNone) edited.fx else c.fx, duck = s.duck, warp = c.warp)
    }
    // (on its lane where there's room, else one with room: a piece made longer there never covers its neighbour)
    return pieces.fold(copy(audio = audio.filterNot { it.id == s.id })) { p, a -> p.copy(audio = p.audio + a).moveAudio(a.id, a.startMs) }
}

/**
 * Every clip, sound and overlay pointing at [from] pointed at [to] ([info]: what the new file is). A video's or a
 * sound's cut is kept within the new file, at least [MIN_CLIP_MS] long where the file allows; a photo keeps its own.
 * Anything the new file can't stand in for (a photo for a video, a sound for a picture) is left as it was. Before
 * 2026-12-20 Relink offered no photos, and gave a photo a video's cut of a file 0 ms long (the audit). Pure.
 */
fun Project.relinked(from: String, to: String, info: com.jlees.miedits.media.MediaInfo): Project {
    val len = info.durationMs
    fun inOf(inMs: Long) = inMs.coerceIn(0, maxOf(0L, len - MIN_CLIP_MS))
    fun outOf(inMs: Long, outMs: Long) = outMs.coerceIn(minOf(inMs + MIN_CLIP_MS, len), maxOf(len, 0L))
    return copy(
        clips = clips.map { c ->
            when {
                c.uri != from -> c
                c.still -> if (!info.still) c else c.copy(uri = to, name = info.name, width = info.width, height = info.height)
                // (an audio project's clip, a sound, never relinked to a file without one: the audit 2026-12-20)
                info.still || (c.hasVideo && !info.hasVideo) || (!c.hasVideo && !info.hasAudio) || len <= 0 -> c
                else -> inOf(c.inMs).let { i -> c.copy(uri = to, name = info.name, sourceMs = len, inMs = i, outMs = outOf(i, c.outMs), width = info.width, height = info.height, hasAudio = info.hasAudio) }
            }
        },
        audio = audio.map { a ->
            if (a.uri != from || !info.hasAudio || len <= 0) a
            else inOf(a.inMs).let { i -> a.copy(uri = to, name = info.name, sourceMs = len, inMs = i, outMs = outOf(i, a.outMs)) }
        },
        overlays = overlays.map { o ->
            when {
                !o.media || o.uri != from -> o
                o.kind == OverlayKind.PHOTO -> if (!info.still) o else o.copy(uri = to, name = info.name, width = info.width, height = info.height)
                info.still || !info.hasVideo || len <= 0 -> o
                else -> o.copy(uri = to, name = info.name, sourceMs = len, inMs = inOf(o.inMs), width = info.width, height = info.height, hasAudio = info.hasAudio)
            }
        },
    )
}

/**
 * Whether a photo has any edit: Revert to Original has something to undo (the user, 2026-12-20: the original always
 * there to go back to, after the editor's history is gone too). Pure.
 */
val Clip.photoEdited get() = base != null || !look.isNone || !crop.isNone || masks.isNotEmpty() || place != Placement() || keys.isNotEmpty() || adjust != Adjust()

/**
 * The photo as it came in: every edit gone, an AI result ([Clip.base]) let go of, at its own file's size ([w]×[h], read
 * from [Clip.uri]: Enhance and Fill Border change it). [Clip.uri] is never changed by an edit, so it's always there. Pure.
 */
fun Clip.asOriginal(w: Int, h: Int) = copy(base = null, look = com.jlees.miedits.effects.Look(), crop = com.jlees.miedits.effects.Crop(),
    masks = emptyList(), place = Placement(), keys = emptyList(), adjust = Adjust(), width = w, height = h)
