// One open project being edited: the project as it is now, its undo and redo history (whole Projects: they're
// immutable, so keeping one costs only what changed), what's selected, where the playhead is, and which tool is open.
// Every edit saves the project at once (the store writes it to disk a moment later).
package com.jlees.miedits.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.duration
import com.jlees.miedits.projects.mapUris
import com.jlees.miedits.projects.mediaUris
import com.jlees.miedits.ui.common.Notices
import com.jlees.miedits.ui.common.Undo

/** A long job on the open project: [label] ("Reversing"), [progress] 0..1, [cancel] to stop it. */
class Busy(val label: String, val progress: Float, val cancel: () -> Unit)

/** What's selected on the timeline. */
sealed interface Selection {
    data class Clip(val id: String) : Selection
    data class Sound(val id: String) : Selection
    /** Text, a sticker or a picture over the video. */
    data class Overlay(val id: String) : Selection
    /** An audio project's region, timeline ms. */
    data class Region(val from: Long, val to: Long) : Selection
    /** The join after the clip [id]: its transition (the button in the gap), not the clip itself. */
    data class Join(val id: String) : Selection
    /**
     * The video's start or end ([start]: the first clip's way in from black; else the last one's out to black), or an
     * overlay's way in or out: the bubble at that edge of [id] (a clip or an overlay).
     */
    data class Edge(val id: String, val start: Boolean) : Selection
}

/** The panels that open above the editor Pill. */
enum class Tool { ADD, SPEED, VOLUME, FILTER, TRANSITION, MORE, EXPORT, EFFECTS, STYLE, MASK, STICKER, SETTINGS }

private const val HISTORY = 100

/** How far the timeline can zoom, dp per timeline ms: from 4dp a second out to 600dp a second in. */
const val MIN_ZOOM = 0.004f
const val MAX_ZOOM = 0.6f

/**
 * The zoom (dp per ms) that shows the whole of a [durationMs]-long project on a timeline [widthDp] wide without moving
 * the playhead: the playhead stays in the middle, so the farther end has to fit in half the width (with a little room).
 */
fun fitZoom(widthDp: Float, playhead: Long, durationMs: Long): Float {
    val farthest = maxOf(playhead, durationMs - playhead, 1L)
    return (widthDp / 2f * 0.92f / farthest).coerceIn(MIN_ZOOM, MAX_ZOOM)
}

/**
 * [forSound]: a video's sound opened in the audio editor; its pieces go back as sounds on a lane, which have no
 * crossfades or keyframes, so it offers neither (Done dropped them without a word, the audit 2026-12-20).
 */
class EditorState(initial: Project, val forSound: Boolean = false, private val save: (Project) -> Unit) {
    var project by mutableStateOf(initial); private set
    private val undos = ArrayDeque<Project>()
    private val redos = ArrayDeque<Project>()
    private var version by mutableIntStateOf(0) // the history changed: canUndo / canRedo re-read
    val canUndo get() = steps?.canUndo?.invoke() == true || version.let { undos.isNotEmpty() }
    val canRedo get() = steps?.canRedo?.invoke() == true || version.let { redos.isNotEmpty() }

    /**
     * A tool with its own steps while it's open (the photo editor's Erase and Isolate marking, a stroke at a time): Undo
     * and Redo (the buttons, the Pill's swipes) take its steps first, then the project's once it has none left (the
     * user, 2026-12-20: undo the drawing, not the edits, while drawing).
     */
    class Steps(val canUndo: () -> Boolean, val canRedo: () -> Boolean, val undo: () -> Unit, val redo: () -> Unit)
    var steps by mutableStateOf<Steps?>(null)

    var selection by mutableStateOf<Selection?>(null)
    var playhead by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    /** The playhead being dragged along the timeline, or gliding on after the finger (the preview's scrubbing player shows it). */
    var scrubbing by mutableStateOf(false)
    /** The preview has landed where the playhead is and can play from there (Play waits for it: PreviewView sets it). */
    var previewReady by mutableStateOf(true)
    /** Playing loops: the selected region, or the whole edit. */
    var loop by mutableStateOf(false)
    var tool by mutableStateOf<Tool?>(null)
    /** Something long on the open project (reversing a clip): what, how far (0..1), and how to stop it. Shown in the time row. */
    var busy by mutableStateOf<Busy?>(null)
    /** Media is being read in (probed, copied) after picking. */
    var adding by mutableStateOf(false)
    /** Files being imported (copied in and read): how far, 0..1, and how many; null when none is. Over the editor, it takes no edits. */
    var importing by mutableStateOf<Importing?>(null)
    /** A video over the video's Crop page is open: the preview shows its whole picture, cropped there by hand (OverlayLayer). */
    var overlayCropping by mutableStateOf(false)
    /** A clip's Framing sliders open (Adjust): the preview draws its framing live as they move, as two fingers' is. */
    var clipFraming by mutableStateOf(false)
    /** The timeline's zoom, dp per timeline ms (60dp a second to begin with), and its width (px) once laid out: kept
     *  here so the Pill's Fit and the audio editor's waveform overview can use them too. */
    var zoom by mutableFloatStateOf(0.06f)
    var timelineWidthPx by mutableIntStateOf(0)

    /** Zooms the timeline to show the whole project, the playhead where it is ([density]: px per dp). */
    fun zoomToFit(density: Float) {
        if (timelineWidthPx > 0) zoom = fitZoom(timelineWidthPx / density, playhead, project.duration())
    }

    /** A live change (a slider moving): the first one of a gesture is what Undo goes back to. */
    private var gestureBase by mutableStateOf<Project?>(null)
    /** A slider or handle is being held (a live change not yet ended): the preview waits to rebuild till it's let go. */
    val adjusting get() = gestureBase != null

    /** One edit, undoable as a whole. */
    fun edit(f: Project.() -> Project) {
        endGesture() // a drag that never finished (its touch was taken away) stays its own undo step
        val next = project.f()
        if (next == project) return
        val was = project; push(project); project = next; afterChange(was)
    }

    /** Part of a gesture (dragging a slider or a trim handle): undone in one go once [endGesture] is called. */
    fun live(f: Project.() -> Project) {
        val next = project.f()
        if (next == project) return
        if (gestureBase == null) gestureBase = project
        val was = project; project = next; afterChange(was, saveNow = false)
    }

    /**
     * As [live], [f] applied to the project as it was when the gesture began: a drag worked out afresh from where it
     * started at each move (an overlay dragged between rows put back what it had pushed aside as it went on).
     */
    fun liveFromStart(f: Project.() -> Project) {
        val next = (gestureBase ?: project).f()
        if (next == project) return
        if (gestureBase == null) gestureBase = project
        val was = project; project = next; afterChange(was, saveNow = false)
    }

    /**
     * The gesture under way undone as if it never happened: the project as it was when it began, nothing added to the
     * history (Crop's Straighten and Perspective's X: an edit back, then ended, left a step Undo brought the change back with).
     */
    fun cancelGesture() {
        val base = gestureBase ?: return
        gestureBase = null
        val was = project; project = base; afterChange(was)
    }

    fun endGesture() {
        val base = gestureBase ?: return
        gestureBase = null
        if (base != project) { push(base); save(project) }
    }

    /**
     * Every file the project points at passed through [f] (its links swapped for copies): in its history too, so Undo
     * never brings a link back. Not an edit: nothing to undo.
     */
    fun remapUris(f: (String) -> String) {
        project = project.mapUris(f)
        for (i in undos.indices) undos[i] = undos[i].mapUris(f)
        for (i in redos.indices) redos[i] = redos[i].mapUris(f)
        gestureBase = gestureBase?.mapUris(f)
        save(project)
    }

    /** Set when its editor closes: an Undo still showing in a notice then does nothing (the project may be open again
     *  in a newer editor, whose edits this one's old state would save over). */
    var closed = false

    /**
     * Every file its undo and redo history points at: kept by the media cleaner while it's open, or an Undo past an Erase
     * or Enhance found its picture deleted (a project deleted for good meanwhile ran the cleaner). Main thread.
     */
    fun historyUris(): Set<String> = (undos + redos + listOfNotNull(gestureBase, project)).flatMap { it.mediaUris() }.toSet()

    // which each Undo took back, a tool's step (true) or the project's (false): Redo brings them back the other way round
    // (it took a tool's first, whatever was undone last, the audit 2026-12-20)
    private val undoneFrom = ArrayDeque<Boolean>()

    fun undo() { steps?.takeIf { it.canUndo() }?.let { it.undo(); undoneFrom.addLast(true); return }; undoEdit() }
    fun redo() {
        val s = steps
        val fromTool = undoneFrom.lastOrNull() ?: (s?.canRedo() == true)
        if (fromTool && s != null && s.canRedo()) { undoneFrom.removeLastOrNull(); s.redo(); return }
        endGesture(); val p = redos.removeLastOrNull() ?: return
        undoneFrom.removeLastOrNull()
        val was = project; undos.addLast(project); project = p; version++; afterChange(was)
    }
    /** The project's own Undo, whatever tool is open ([deleteWithUndo]'s: its notice undoes the deletion). */
    fun undoEdit() { endGesture(); val p = undos.removeLastOrNull() ?: return; val was = project; redos.addLast(project); project = p; version++; undoneFrom.addLast(false); afterChange(was) }

    /**
     * A tool made a step of its own (a stroke marked): what was undone can't come back after it, the project's Redo
     * included (it brought an undone Erase back under new marks, the audit 2026-12-20).
     */
    fun clearRedo() { if (redos.isNotEmpty()) { redos.clear(); version++ }; undoneFrom.clear() }

    private fun push(p: Project) {
        undos.addLast(p); if (undos.size > HISTORY) undos.removeFirst()
        redos.clear(); undoneFrom.clear(); version++
    }

    /** Keeps the selection and playhead pointing at something that still exists. */
    private fun afterChange(was: Project, saveNow: Boolean = true) {
        selection.let { s -> keptSelection(s, was, project).let { if (it != s) selection = it } }
        playhead = playhead.coerceIn(0, project.duration())
        if (saveNow) save(project)
    }
}

/**
 * What's selected once [was] became [now]: the same thing while it's still there, else nothing. A clip's bubble is only
 * ever the video's start or end, which belongs to the project, so it moves to whichever clip is first or last now; an
 * overlay's way in or out that's gone goes with it (it moved onto the video's opening, the panel staying open on
 * something else, the audit 2026-12-20). Pure.
 */
internal fun keptSelection(s: Selection?, was: Project, now: Project): Selection? = when (s) {
    is Selection.Clip -> s.takeIf { now.clips.any { it.id == s.id } }
    is Selection.Join -> s.takeIf { now.clips.dropLast(1).any { it.id == s.id } }
    is Selection.Edge -> when {
        now.overlays.any { it.id == s.id } -> s
        was.overlays.any { it.id == s.id } -> null
        else -> (if (s.start) now.clips.firstOrNull() else now.clips.lastOrNull())?.id?.let { Selection.Edge(it, s.start) }
    }
    is Selection.Sound -> s.takeIf { now.audio.any { it.id == s.id } }
    is Selection.Overlay -> s.takeIf { now.overlays.any { it.id == s.id } }
    else -> s
}

/** A deletion ([f]) with Undo in a notice ([label]: "Clip deleted"); Undo only while nothing else has changed since. */
fun EditorState.deleteWithUndo(label: String, f: Project.() -> Project) {
    edit(f)
    val after = project
    Notices.current = Undo(label) { if (!closed && project == after) undoEdit() }
}

/** An import under way: [done] of 0..1 over all [count] files, and the job to cancel. */
class Importing(val count: Int, val job: kotlinx.coroutines.Job?) { var done by mutableStateOf(0f) }

/**
 * What kind of thing [s] is, as far as its tools go: a panel open on one kind closes when another is picked (a video
 * overlay's Speed left open on a text was empty, a photo's Adjust on a text showed looks it can't have; the audit,
 * 2026-12-20). A join and an end are both "transition": its panel follows from one to the other. Pure.
 */
fun selectionKind(p: com.jlees.miedits.projects.Project, s: Selection?): String? = when (s) {
    null -> null
    is Selection.Clip -> if (p.clips.firstOrNull { it.id == s.id }?.still == true) "photo" else "clip"
    is Selection.Overlay -> "overlay:" + (p.overlays.firstOrNull { it.id == s.id }?.kind?.name ?: "")
    is Selection.Join, is Selection.Edge -> "transition"
    else -> s::class.simpleName
}
