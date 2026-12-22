// Every project, live and in Recently Deleted, saved as projects.json. Projects only point at media; deleting one never touches
// the files it uses (except copies and recordings mi. Edits made itself, which MediaFiles cleans up).
package com.jlees.miedits.projects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jlees.miedits.data.JsonStore
import com.jlees.miedits.data.Saver
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

class ProjectsStore(private val store: JsonStore) {
    /** Newest first. */
    var projects by mutableStateOf<List<Project>>(emptyList()); private set

    /** The home page's folders, in the order they were made (their own small file, `folders`). */
    var folders by mutableStateOf<List<Folder>>(emptyList()); private set
    val folderSaver = Saver(300, { folders }) { store.write("folders", ListSerializer(Folder.serializer()), it) }

    /** Saved projects this version can't read (a newer version's): kept as they were and written back with the rest;
     *  while there are any, nothing in the media folder is cleaned (their files are theirs: EditsViewModel). */
    var unreadable: List<kotlinx.serialization.json.JsonElement> = emptyList(); private set

    // all projects in one small file, written at most every second while editing (leaving the app writes it at once)
    // (each project encoded again only when it's changed: projects are never changed in place, so one that's the same
    // object is the same; all of them encoded at every save, a long list's worth each second while editing, the speed
    // audit 2026-12-20)
    private var encoded = java.util.IdentityHashMap<Project, kotlinx.serialization.json.JsonElement>()
    val saver = Saver(1000, { projects }) { ps ->
        val now = java.util.IdentityHashMap<Project, kotlinx.serialization.json.JsonElement>()
        val items = synchronized(this) { ps.map { pr -> (encoded[pr] ?: com.jlees.miedits.data.json.encodeToJsonElement(Project.serializer(), pr)).also { now[pr] = it } }.also { encoded = now } }
        store.write("projects", kotlinx.serialization.json.JsonElement.serializer(), kotlinx.serialization.json.JsonArray(items + unreadable))
    }

    /**
     * Off the main thread at start. Projects in Recently Deleted longer than [keepDays] are let go here: returned. Each
     * project is read on its own and brought up to today's ([readProjects]): one that can't be read never hides the rest.
     */
    fun load(keepDays: Int, now: Long = System.currentTimeMillis()): List<Project> {
        folders = store.read("folders", ListSerializer(Folder.serializer())).orEmpty()
        val (all, cant) = readProjects(store.read("projects", kotlinx.serialization.json.JsonElement.serializer()))
        unreadable = cant
        projects = purgeExpired(all, now, keepDays)
        return all - projects.toSet()
    }

    operator fun get(id: String?) = projects.firstOrNull { it.id == id }

    /** A new, empty project at the top. */
    fun create(kind: Kind, aspect: Aspect, name: String, now: Long = System.currentTimeMillis(), originalTakenAt: Long? = null, folder: String? = null): Project {
        val p = Project(UUID.randomUUID().toString(), name, kind, aspect, originalTakenAt = originalTakenAt, folder = folder, createdAt = now)
        projects = listOf(p) + projects
        return p
    }

    /** [p] added at the top (a duplicate). */
    fun add(p: Project) { projects = listOf(p) + projects.filterNot { it.id == p.id } }

    /** Saves an edit: the project as it now is, edited now, moved to the top. Nothing when it hasn't changed. */
    fun save(p: Project, now: Long = System.currentTimeMillis()) {
        val old = get(p.id) ?: return
        // (its folder is the store's: moved from the open editor's menu, its next edit or Undo put it back, the audit 2026-12-21)
        val p = p.copy(folder = old.folder)
        if (old == p) return
        projects = listOf(p.copy(editedAt = now)) + projects.filterNot { it.id == p.id }
    }

    fun trash(id: String, now: Long = System.currentTimeMillis()) = update(id) { it.copy(deletedAt = now) }
    fun restore(id: String) = update(id) { it.copy(deletedAt = null) }
    /** Gone for good (its own media files are cleaned up after: MediaFiles.clean); what went, returned (Traces). */
    fun deleteForever(id: String): List<Project> { val gone = projects.filter { it.id == id }; projects = projects - gone.toSet(); return gone }
    fun emptyTrash(): List<Project> { val gone = projects.filter { it.deletedAt != null }; projects = projects - gone.toSet(); return gone }

    /** A backup's projects added to yours; one you already have (same id) stays as it is. Returns how many were added. */
    fun addAll(added: List<Project>): Int {
        val have = projects.map { it.id }.toSet()
        val new = added.filter { it.id !in have }
        projects = (projects + new).sortedByDescending { it.editedAt }
        return new.size
    }

    /** Puts a project back exactly as it was, at [index] (Undo). */
    fun put(p: Project, index: Int) {
        val rest = projects.filterNot { it.id == p.id }
        projects = rest.take(index.coerceIn(0, rest.size)) + p + rest.drop(index.coerceIn(0, rest.size))
    }

    /** Lets go of projects in Recently Deleted longer than [keepDays] (Keep Deleted Projects was shortened). */
    fun purge(keepDays: Int, now: Long = System.currentTimeMillis()): List<Project> {
        val before = projects; projects = purgeExpired(projects, now, keepDays); return before - projects.toSet()
    }

    // ---- folders (as mi. Notes' are: a name each; a project in none is in All Projects only)

    fun folder(id: String?) = folders.firstOrNull { it.id == id }

    /** A new folder named [name], after the others. */
    fun newFolder(name: String): Folder = Folder(UUID.randomUUID().toString(), folderName(name, folders)).also { folders = folders + it }

    fun renameFolder(id: String, name: String) {
        if (name.isNotBlank()) folders = folders.map { if (it.id == id) it.copy(name = folderName(name, folders.filter { o -> o.id != id })) else it }
    }

    /** Folder [id] gone, its projects kept (in no folder now). What it was, to put back (Undo): [restoreFolder]. */
    fun deleteFolder(id: String): FolderGone? {
        val f = folder(id) ?: return null
        val gone = FolderGone(f, folders.indexOf(f), projects.filter { it.folder == id }.map { it.id }.toSet())
        folders = folders - f
        projects = projects.map { if (it.folder == id) it.copy(folder = null) else it }
        return gone
    }

    /** A deleted folder back where it was, with the projects that were in it (those still in none). */
    fun restoreFolder(g: FolderGone) {
        if (folder(g.folder.id) == null) folders = folders.toMutableList().apply { add(g.index.coerceIn(0, size), g.folder) }
        projects = projects.map { if (it.id in g.projects && it.folder == null) it.copy(folder = g.folder.id) else it }
    }

    /** Project [id] into [folder] (null: none). Not an edit: it keeps its place in the list. */
    fun move(id: String, folder: String?) = update(id) { it.copy(folder = folder) }

    /** A backup's folders added to yours (one you have already, by id, stays as it is; a name you have, numbered). */
    fun addFolders(added: List<Folder>) {
        added.forEach { f -> if (folder(f.id) == null) folders = folders + f.copy(name = folderName(f.name, folders)) }
    }

    private fun update(id: String, f: (Project) -> Project) { projects = projects.map { if (it.id == id) f(it) else it } }
}

/** A deleted folder: it, where it was in the list, and the projects that were in it (for Undo). */
data class FolderGone(val folder: Folder, val index: Int, val projects: Set<String>)
