// Plain decisions about projects: which show, what Recently Deleted lets go, names, and how times read. No Android here.
package com.jlees.miedits.projects

private const val DAY_MS = 86_400_000L

/** The projects the home page shows: not in Recently Deleted, newest edit first, matching [query] by name. */
fun visibleProjects(all: List<Project>, query: String): List<Project> {
    val q = query.trim()
    return all.filter { it.deletedAt == null && (q.isEmpty() || it.name.contains(q, ignoreCase = true)) }.sortedByDescending { it.editedAt }
}

/** Recently Deleted, most recently deleted first. */
fun trashed(all: List<Project>): List<Project> = all.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }

/** [all] without the projects in Recently Deleted longer than [keepDays]. */
fun purgeExpired(all: List<Project>, now: Long, keepDays: Int): List<Project> =
    all.filter { it.deletedAt == null || now - it.deletedAt < keepDays * DAY_MS }

/** How many of [all] a Recently Deleted period of [keepDays] would delete for good now. */
fun expiredCount(all: List<Project>, now: Long, keepDays: Int) = all.size - purgeExpired(all, now, keepDays).size

/** Days left before project [p] in Recently Deleted is gone for good (at least 1 while it's there). */
fun daysLeft(p: Project, now: Long, keepDays: Int): Int = (keepDays - ((now - (p.deletedAt ?: now)) / DAY_MS).toInt()).coerceAtLeast(1)

/** A new project's name: "Video 1", "Audio 3"…, the first number no project of that kind has. */
fun defaultName(kind: Kind, all: List<Project>): String {
    val word = if (kind == Kind.VIDEO) "Video" else "Audio"
    val taken = all.mapNotNull { p -> p.name.removePrefix("$word ").toIntOrNull()?.takeIf { p.name.startsWith("$word ") } }.toSet()
    return "$word ${generateSequence(1) { it + 1 }.first { it !in taken }}"
}

/** A length as a clock: "0:07", "3:25", "1:02:03". */
fun clock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** A position with tenths, for the playhead: "0:07.4". */
fun clockTenths(ms: Long): String = clock(ms) + "." + ((ms.coerceAtLeast(0) % 1000) / 100)
