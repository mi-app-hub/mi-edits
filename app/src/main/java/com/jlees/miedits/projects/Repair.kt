// Repair Project (the project's Settings): a project made over several versions can hold what an older one got wrong,
// facts about its files that are out of date, a cut past a file's end, an item sharing another's id. Each file is read
// again and the project is made to agree with it and with today's rules; what changed is said. Pure, tested
// (RulesTest); the media's thumbnails, waveforms and preview copies are made again by EditsViewModel.repair.
package com.jlees.miedits.projects

import com.jlees.miedits.media.MediaInfo
import java.util.UUID

/** A repaired project, and what was changed in words ("2 clips' lengths", "1 empty clip removed"); [missing]: files gone. */
data class Repaired(val project: Project, val changes: List<String>, val missing: Int)

/**
 * [p] made consistent: each file's facts as [facts] reads them now (null: the file can't be read, kept as it is and
 * counted missing), each cut within its file, nothing shorter than it can be, speeds within reach, ids unique,
 * keyframes in order. [newId] for an id given twice.
 */
fun repaired(p: Project, facts: (String) -> MediaInfo?, newId: () -> String = { UUID.randomUUID().toString() }): Repaired {
    var lengths = 0; var cuts = 0; var empty = 0; var ids = 0; var keys = 0; var other = 0
    val missing = HashSet<String>()
    val seen = HashSet<String>()
    fun uniqueId(id: String): String = if (seen.add(id)) id else newId().also { ids++; seen.add(it) }
    fun ordered(k: List<Keyframe>): List<Keyframe> {
        val fixed = k.sortedBy { it.at }.fold(emptyList<Keyframe>()) { acc, x -> if (acc.lastOrNull()?.at == x.at) acc else acc + x }
        if (fixed != k) keys++
        return fixed
    }

    val clips = p.clips.mapNotNull { c0 ->
        var c = c0.copy(id = uniqueId(c0.id))
        val info = facts(c.uri)
        if (info == null) missing += c.uri
        else if (!c.still && !info.still) {
            val now = c.copy(sourceMs = if (info.durationMs > 0) info.durationMs else c.sourceMs, hasVideo = p.kind == Kind.VIDEO && info.hasVideo, hasAudio = info.hasAudio,
                width = if (info.width > 0) info.width else c.width, height = if (info.height > 0) info.height else c.height, fps = if (info.fps > 0f) info.fps else c.fps)
            if (now.sourceMs != c.sourceMs) lengths++ else if (now != c) other++
            c = now
        }
        val speed = c.speed.coerceIn(MIN_SPEED, MAX_SPEED)
        val inMs = c.inMs.coerceIn(0, c.sourceMs); val outMs = c.outMs.coerceIn(inMs, c.sourceMs)
        if (inMs != c.inMs || outMs != c.outMs || speed != c.speed) cuts++
        c = c.copy(inMs = inMs, outMs = outMs, speed = speed, keys = ordered(c.keys), transition = c.transition.copy(ms = c.transition.ms.coerceAtLeast(0)))
        if ((c.outMs - c.inMs) / c.speed < GONE_MS) { empty++; null } else c
    }
    val audio = p.audio.mapNotNull { s0 ->
        var s = s0.copy(id = uniqueId(s0.id), startMs = s0.startMs.coerceAtLeast(0), lane = s0.lane.coerceAtLeast(0))
        val info = facts(s.uri)
        if (info == null) missing += s.uri
        else if (info.durationMs > 0 && info.durationMs != s.sourceMs) { s = s.copy(sourceMs = info.durationMs); lengths++ }
        val speed = s.speed.coerceIn(MIN_SPEED, MAX_SPEED)
        val inMs = s.inMs.coerceIn(0, s.sourceMs); val outMs = s.outMs.coerceIn(inMs, s.sourceMs)
        if (inMs != s.inMs || outMs != s.outMs || speed != s.speed || s != s0.copy(id = s.id, sourceMs = s.sourceMs)) cuts++
        s = s.copy(inMs = inMs, outMs = outMs, speed = speed)
        if ((s.outMs - s.inMs) / s.speed < GONE_MS) { empty++; null } else s
    }
    val overlays = p.overlays.map { o0 ->
        var o = o0.copy(id = uniqueId(o0.id), startMs = o0.startMs.coerceAtLeast(0), lengthMs = o0.lengthMs.coerceAtLeast(GONE_MS), layer = o0.layer.coerceAtLeast(0))
        if (o.media) {
            val info = facts(o.uri)
            if (info == null) missing += o.uri
            else if (o.kind == OverlayKind.VIDEO) {
                val now = o.copy(sourceMs = if (info.durationMs > 0) info.durationMs else o.sourceMs, hasAudio = info.hasAudio,
                    width = if (info.width > 0) info.width else o.width, height = if (info.height > 0) info.height else o.height)
                if (now.sourceMs != o.sourceMs) lengths++ else if (now != o) other++
                o = now.copy(inMs = now.inMs.coerceIn(0, now.sourceMs), speed = now.speed.coerceIn(MIN_SPEED, MAX_SPEED))
            }
        }
        if (o != o0.copy(id = o.id) && o.sourceMs == o0.sourceMs) cuts++
        o.copy(keys = ordered(o.keys))
    }
    fun n(k: Int, one: String, many: String) = if (k == 1) "1 $one" else "$k $many"
    val changes = listOfNotNull(
        if (lengths > 0) n(lengths, "file's length updated", "files' lengths updated") else null,
        if (other > 0) n(other, "file's details updated", "files' details updated") else null,
        if (cuts > 0) n(cuts, "cut put back within its file", "cuts put back within their files") else null,
        if (empty > 0) n(empty, "empty clip removed", "empty clips removed") else null,
        if (ids > 0) n(ids, "item given its own id", "items given their own ids") else null,
        if (keys > 0) n(keys, "set of keyframes put in order", "sets of keyframes put in order") else null,
    )
    return Repaired(p.copy(clips = clips, audio = audio, overlays = overlays), changes, missing.size)
}
