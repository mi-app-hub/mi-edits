// Plain decisions about projects: which show, what Recently Deleted lets go, names, and how times read. No Android here.
package com.jlees.miedits.projects

private const val DAY_MS = 86_400_000L

/**
 * The projects the home page shows: not in Recently Deleted, newest edit first, matching [query] by name, of [kind]
 * (null: every kind) and in [folder] (null: All Projects, every one wherever it is).
 */
fun visibleProjects(all: List<Project>, query: String, kind: Kind? = null, folder: String? = null): List<Project> {
    val q = query.trim()
    return all.filter { it.deletedAt == null && (kind == null || it.kind == kind) && (folder == null || it.folder == folder) && (q.isEmpty() || it.name.contains(q, ignoreCase = true)) }
        .sortedByDescending { it.editedAt }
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
    val word = kind.label
    val taken = all.mapNotNull { p -> p.name.removePrefix("$word ").toIntOrNull()?.takeIf { p.name.startsWith("$word ") } }.toSet()
    return "$word ${generateSequence(1) { it + 1 }.first { it !in taken }}"
}

/**
 * [p] as a project of its own: named "Trip (Copy)" (then "(Copy 2)"…, the first no project has), every clip, sound and
 * overlay with an id of its own, made and edited [now]. Its media is shared: files in mi. Edits' folder never change, and
 * a file is only cleaned away once no project uses it. Pure.
 */
fun duplicateOf(p: Project, all: List<Project>, now: Long, newId: () -> String = { java.util.UUID.randomUUID().toString() }): Project {
    val names = all.map { it.name }.toSet()
    val name = generateSequence(1) { it + 1 }.map { n -> if (n == 1) "${p.name} (Copy)" else "${p.name} (Copy $n)" }.first { it !in names }
    return p.copy(id = newId(), name = name, createdAt = now, editedAt = now, deletedAt = null,
        clips = p.clips.map { it.copy(id = newId()) }, audio = p.audio.map { it.copy(id = newId()) }, overlays = p.overlays.map { it.copy(id = newId()) })
}

/** A length as a clock: "0:07", "3:25", "1:02:03". */
fun clock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    // (Latin digits whatever the language, as the tenths after the point are)
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(java.util.Locale.US, "%d:%02d", m, sec)
}

/** A position with tenths, for the playhead: "0:07.4". */
fun clockTenths(ms: Long): String = clock(ms) + "." + ((ms.coerceAtLeast(0) % 1000) / 100)

/**
 * What deleting a project for good takes with it, said wherever that's asked: the phone's own photos and videos stay,
 * mi. Edits' copies and recordings go (it said "your media files stay", and a voiceover went, the usability audit 2026-12-21).
 */
const val GONE_FOR_GOOD_MEDIA = "Photos and videos on your phone stay where they are; the copies and recordings kept in mi. Edits go too."

/**
 * A folder's name: trimmed, the first free "Folder N" when blank, and numbered when another has it ("Trip 2"), so no two chips or Move to
 * Folder rows look alike (the audit 2026-12-21).
 */
fun folderName(name: String, others: List<Folder>): String {
    // (blank: the same name the field offers, "Folder N"; it said "Folder" while offering "Folder 1")
    val base = name.trim().ifEmpty { return newFolderName(others) }
    fun free(n: String) = others.none { it.name.equals(n, ignoreCase = true) }
    return if (free(base)) base else generateSequence(2) { it + 1 }.map { "$base $it" }.first(::free)
}

/** What a new folder is called till it's named: the first "Folder N" none has ("Folder 2" came again after Folder 1 went). */
fun newFolderName(folders: List<Folder>) = "Folder ${generateSequence(1) { it + 1 }.first { n -> folders.none { it.name.equals("Folder $n", ignoreCase = true) } }}"

/** What an empty page says: its icon, why it's empty, and what to do next (null: nothing to add). */
data class Empty(val icon: String, val title: String, val hint: String? = null)

/**
 * The home page with no project to show: a search, a kind chip (it said "No Edits Yet" with ten videos under the Photo
 * chip, the usability audit 2026-12-21), or truly none, then pointing at the +.
 */
fun homeEmpty(query: String, kind: Kind?, inFolder: Boolean = false): Empty = when {
    // (a search narrowed by a folder or Show says so: a project elsewhere was taken for none; the usability audit 2026-12-21)
    query.isNotBlank() -> Empty("search", "No Matches", when {
        inFolder -> "Searching this folder only. Choose All Projects to search them all"
        kind != null -> "Searching ${kind.label.lowercase()} projects only. Choose Show › All in the menu to search them all"
        else -> null
    })
    // (Show is in the menu now, out of sight: how to see the rest; the menu by its name, not "⋮", which is read "vertical ellipsis")
    kind != null -> Empty(kind.icon, if (inFolder) "No ${kind.label} Projects in This Folder" else "No ${kind.label} Projects", "Choose Show › All in the menu to see the rest")
    // (a folder with nothing in it yet: how one gets there)
    inFolder -> Empty("folder", "Nothing in This Folder", "Hold a project and choose Move to Folder, or tap + to start one here")
    else -> Empty("movie", "No Edits Yet", "Tap + to start one")
}

/**
 * What moving a project says: the folder it went into, or, taken out of one, the folder it left ("No Folder" named a
 * place there isn't; the page's chip is All Projects; the usability audit 2026-12-21). Pure.
 */
fun movedNotice(to: String?, from: String?): String = when {
    to != null -> "Moved to $to"
    from != null -> "Moved out of $from"
    else -> "Moved to All Projects"
}

/** How many projects (not deleted) each folder holds, by its id; null: all of them (All Projects). Pure. */
fun folderCounts(all: List<Project>): Map<String?, Int> {
    val live = all.filter { it.deletedAt == null }
    return live.groupingBy { it.folder }.eachCount().filterKeys { it != null } + (null to live.size)
}

/**
 * When something happened, briefly: the time today, Yesterday, the weekday this week, else the date (in the phone's own
 * order), seen from [now]. (Here with the clocks: the Gallery and the project menu use it too, the structure audit
 * 2026-12-21.)
 */
fun shortDate(ms: Long, now: Long = System.currentTimeMillis()): String {
    val today = java.util.Calendar.getInstance().apply { timeInMillis = now }; val then = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    val yesterday = (today.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
    fun same(a: java.util.Calendar, b: java.util.Calendar) = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
    fun pattern(skeleton: String) = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), skeleton), java.util.Locale.getDefault()).format(java.util.Date(ms))
    return when {
        same(today, then) -> java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(ms))
        same(yesterday, then) -> "Yesterday"
        now - ms in 0 until 6 * 86_400_000L -> pattern("EEEE")
        today.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) -> pattern("MMMd")
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(ms))
    }
}
