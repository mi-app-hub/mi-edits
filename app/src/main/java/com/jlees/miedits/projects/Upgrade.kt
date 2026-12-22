package com.jlees.miedits.projects

import com.jlees.miedits.data.json
import com.jlees.miedits.effects.toLook
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/*
 * Older saved projects brought up to today's as they're read, the projects file and a backup alike (the user,
 * 2026-12-20: "all projects transfer properly and are converted properly if things change under the hood"). Pure and
 * tested (FormatCompatTest): each step leaves a project already in today's shape as it is.
 */

/** Every top-level key 0.1.0 wrote (it wrote them all, defaults included): a project with none past these is 0.1.0's. */
private val V010_KEYS = setOf("id", "name", "kind", "aspect", "clips", "audio", "normalize", "createdAt", "editedAt", "deletedAt")

/**
 * The projects in [raw] (the saved list), each read on its own and [upgraded]: one this version can't read (a newer
 * version's, damaged) never takes the others with it; it's returned as it was, to be kept and written back untouched.
 */
fun readProjects(raw: JsonElement?, newId: () -> String = { UUID.randomUUID().toString() }): Pair<List<Project>, List<JsonElement>> {
    val items = (raw as? JsonArray) ?: return emptyList<Project>() to listOfNotNull(raw)
    val read = ArrayList<Project>(); val unreadable = ArrayList<JsonElement>()
    for (e in items) {
        val p = runCatching { json.decodeFromJsonElement(Project.serializer(), e) }.getOrNull()
        if (p == null || p.id.isBlank()) unreadable += e else read += upgraded(e as JsonObject, p, newId)
    }
    return read to unreadable
}

/** [p] (read from [raw]) as today's. */
fun upgraded(raw: JsonObject, p: Project, newId: () -> String = { UUID.randomUUID().toString() }): Project {
    var q = p
    if (raw.keys.all { it in V010_KEYS }) q = withCentredTransitions(q)
    return q.withLooks().withOwnIds(newId)
}

/**
 * A 0.1.0 project's sounds moved with the clips they sat under: 0.1.0 overlapped each clip with the one before by its
 * transition, today's sit end to end with the transition centred on the cut, so every clip after a transition starts
 * later by the transitions before it, and a sound left where it was drifts from its picture.
 */
internal fun withCentredTransitions(p: Project): Project {
    if (p.clips.isEmpty() || (0 until p.clips.lastIndex).all { p.transitionAfter(it).kind == TransitionKind.CUT }) return p
    val now = p.clipStarts()
    val then = ArrayList<Long>(p.clips.size).apply { var t = 0L; p.clips.forEachIndexed { i, c -> add(t); t += c.length() - p.transitionAfter(i).ms } }
    fun moved(at: Long): Long { val i = then.indexOfLast { it <= at }.coerceAtLeast(0); return at + now[i] - then[i] }
    return p.copy(audio = p.audio.map { it.copy(startMs = moved(it.startMs)) })
}

/** A clip's colour from the first version's sliders ([Adjust]) made the look they show as everywhere (preview, export). */
fun Project.withLooks(): Project =
    if (clips.none { it.look.isNone && !it.adjust.isNone }) this
    else copy(clips = clips.map { if (it.look.isNone && !it.adjust.isNone) it.copy(look = it.adjust.toLook(), adjust = Adjust()) else it })

/** Each clip, sound and overlay its own id (an edit to one reached all that shared it), and keyframes in order. */
internal fun Project.withOwnIds(newId: () -> String): Project {
    val seen = HashSet<String>()
    fun own(id: String) = if (seen.add(id)) id else generateSequence { newId() }.first { seen.add(it) }
    fun ordered(k: List<Keyframe>) = k.sortedBy { it.at }.fold(emptyList<Keyframe>()) { acc, x -> if (acc.lastOrNull()?.at == x.at) acc else acc + x }
    val c = clips.map { it.copy(id = own(it.id), keys = ordered(it.keys)) }
    val a = audio.map { it.copy(id = own(it.id)) }
    val o = overlays.map { it.copy(id = own(it.id), keys = ordered(it.keys)) }
    return if (c == clips && a == audio && o == overlays) this else copy(clips = c, audio = a, overlays = o)
}
