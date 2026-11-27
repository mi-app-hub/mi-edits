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

    // all projects in one small file, written at most every second while editing (leaving the app writes it at once)
    val saver = Saver(1000, { projects }) { store.write("projects", ListSerializer(Project.serializer()), it) }

    /** Off the main thread at start. Projects in Recently Deleted longer than [keepDays] are let go here. */
    fun load(keepDays: Int, now: Long = System.currentTimeMillis()) {
        projects = purgeExpired(store.read("projects", ListSerializer(Project.serializer())).orEmpty(), now, keepDays)
    }

    operator fun get(id: String?) = projects.firstOrNull { it.id == id }

    /** A new, empty project at the top. */
    fun create(kind: Kind, aspect: Aspect, name: String, now: Long = System.currentTimeMillis()): Project {
        val p = Project(UUID.randomUUID().toString(), name, kind, aspect, createdAt = now)
        projects = listOf(p) + projects
        return p
    }

    /** Saves an edit: the project as it now is, edited now, moved to the top. Nothing when it hasn't changed. */
    fun save(p: Project, now: Long = System.currentTimeMillis()) {
        val old = get(p.id) ?: return
        if (old == p) return
        projects = listOf(p.copy(editedAt = now)) + projects.filterNot { it.id == p.id }
    }

    fun rename(id: String, name: String) = update(id) { it.copy(name = name.trim()) }

    fun trash(id: String, now: Long = System.currentTimeMillis()) = update(id) { it.copy(deletedAt = now) }
    fun restore(id: String) = update(id) { it.copy(deletedAt = null) }
    /** Gone for good (its own media files are cleaned up after: MediaFiles.clean). */
    fun deleteForever(id: String) { projects = projects.filterNot { it.id == id } }
    fun emptyTrash() { projects = projects.filter { it.deletedAt == null } }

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
    fun purge(keepDays: Int, now: Long = System.currentTimeMillis()) { projects = purgeExpired(projects, now, keepDays) }

    private fun update(id: String, f: (Project) -> Project) { projects = projects.map { if (it.id == id) f(it) else it } }
}
