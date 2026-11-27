// One open project being edited: the project as it is now, its undo and redo history (whole Projects: they're
// immutable, so keeping one costs only what changed), what's selected, where the playhead is, and which tool is open.
// Every edit saves the project at once (the store writes it to disk a moment later).
package com.jlees.miedits.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.duration
import com.jlees.miedits.ui.common.Notices
import com.jlees.miedits.ui.common.Undo

/** What's selected on the timeline. */
sealed interface Selection {
    data class Clip(val id: String) : Selection
    data class Sound(val id: String) : Selection
    /** An audio project's region, timeline ms. */
    data class Region(val from: Long, val to: Long) : Selection
}

/** The panels that open above the editor Pill. */
enum class Tool { ADD, SPEED, VOLUME, FILTER, TRANSITION, FADES, PITCH, MORE, PROJECT, EXPORT }

private const val HISTORY = 100

class EditorState(initial: Project, private val save: (Project) -> Unit) {
    var project by mutableStateOf(initial); private set
    private val undos = ArrayDeque<Project>()
    private val redos = ArrayDeque<Project>()
    private var version by mutableIntStateOf(0) // the history changed: canUndo / canRedo re-read
    val canUndo get() = version.let { undos.isNotEmpty() }
    val canRedo get() = version.let { redos.isNotEmpty() }

    var selection by mutableStateOf<Selection?>(null)
    var playhead by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var tool by mutableStateOf<Tool?>(null)
    /** Media is being read in (probed, copied) after picking. */
    var adding by mutableStateOf(false)
    /** The walkthrough's signals: the timeline was dragged through, and pinched to zoom, at least once. */
    var scrubbed by mutableStateOf(false)
    var zoomed by mutableStateOf(false)
    /** Where the timeline's main track is (window px), for the walkthrough's fingertip. */
    var trackBounds by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)

    /** A live change (a slider moving): the first one of a gesture is what Undo goes back to. */
    private var gestureBase: Project? = null

    /** One edit, undoable as a whole. */
    fun edit(f: Project.() -> Project) {
        endGesture() // a drag that never finished (its touch was taken away) stays its own undo step
        val next = project.f()
        if (next == project) return
        push(project); project = next; afterChange()
    }

    /** Part of a gesture (dragging a slider or a trim handle): undone in one go once [endGesture] is called. */
    fun live(f: Project.() -> Project) {
        val next = project.f()
        if (next == project) return
        if (gestureBase == null) gestureBase = project
        project = next; afterChange(saveNow = false)
    }

    fun endGesture() {
        val base = gestureBase ?: return
        gestureBase = null
        if (base != project) { push(base); save(project) }
    }

    fun undo() { endGesture(); val p = undos.removeLastOrNull() ?: return; redos.addLast(project); project = p; version++; afterChange() }
    fun redo() { endGesture(); val p = redos.removeLastOrNull() ?: return; undos.addLast(project); project = p; version++; afterChange() }

    private fun push(p: Project) {
        undos.addLast(p); if (undos.size > HISTORY) undos.removeFirst()
        redos.clear(); version++
    }

    /** Keeps the selection and playhead pointing at something that still exists. */
    private fun afterChange(saveNow: Boolean = true) {
        when (val s = selection) {
            is Selection.Clip -> if (project.clips.none { it.id == s.id }) selection = null
            is Selection.Sound -> if (project.audio.none { it.id == s.id }) selection = null
            else -> {}
        }
        playhead = playhead.coerceIn(0, project.duration())
        if (saveNow) save(project)
    }
}

/** A deletion ([f]) with Undo in a notice ([label]: "Clip deleted"); Undo only while nothing else has changed since. */
fun EditorState.deleteWithUndo(label: String, f: Project.() -> Project) {
    edit(f)
    val after = project
    Notices.current = Undo(label) { if (project == after) undo() }
}
