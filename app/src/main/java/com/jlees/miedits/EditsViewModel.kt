// Holds the stores and the app-wide UI state (which project is open, which sheet, which dialog), and coordinates
// between them. Project changes themselves are ProjectsStore's (and the open editor's EditorState); this decides when
// they happen (with Undo, mostly).
package com.jlees.miedits

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.data.JsonStore
import com.jlees.miedits.data.KeepDeleted
import com.jlees.miedits.data.SaveTo
import com.jlees.miedits.data.Saver
import com.jlees.miedits.data.Settings
import com.jlees.miedits.data.migrated
import com.jlees.miedits.data.importedOver
import com.jlees.miedits.editor.EditorState
import com.jlees.miedits.editor.addMedia
import com.jlees.miedits.export.Destination
import com.jlees.miedits.export.ExportOptions
import com.jlees.miedits.export.Exports
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.ProjectsStore
import com.jlees.miedits.projects.defaultName
import com.jlees.miedits.projects.expiredCount
import com.jlees.miedits.ui.common.Notices
import com.jlees.miedits.ui.common.Undo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The full-screen sheets over the home page. */
enum class Sheet { NONE, SETTINGS, DELETED }

/** The dialogs mi. Edits asks with. */
sealed interface Ask {
    /** + on the home page: a video or an audio edit. */
    data object NewEdit : Ask
    data class RenameProject(val id: String) : Ask
    /** [onCancel]: Cancel, Back or a tap outside (anything but [confirm]). */
    data class Alert(val title: String, val message: String, val confirm: String? = null, val destructive: Boolean = false, val cancel: String = "Cancel", val onCancel: () -> Unit = {}, val onConfirm: () -> Unit = {}) : Ask
}

class EditsViewModel(app: Application) : AndroidViewModel(app) {
    private val store = JsonStore(File(app.filesDir, "data"))
    val projects = ProjectsStore(store)

    var settings by mutableStateOf(Settings()); private set
    private val settingsSaver = Saver(300, { settings }) { store.write("settings", Settings.serializer(), it) }
    var ready by mutableStateOf(false); private set

    var query by mutableStateOf("")
    var sheet by mutableStateOf(Sheet.NONE)
    var settingsSearch by mutableStateOf("")
    var ask by mutableStateOf<Ask?>(null)
    /** The open project's editor, or null on the home page. */
    var editor by mutableStateOf<EditorState?>(null); private set
    /** A new project waiting for its first media: the editor opens its picker straight away. */
    var pickOnOpen by mutableStateOf(false)
    /** Where the home bar's Pill is (window px): the sheets' search Pills grow out of it. */
    var barPill: Rect? = null
    /** What the open project was opened from (window px: its card, or the bar's +): the editor grows out of it. */
    var openFrom: Rect? = null

    val updater = com.jlees.miedits.update.Updater(this)
    val whatsNew = com.jlees.miedits.update.WhatsNew(this)

    private var started = false

    /** Loads everything (once per process: the ViewModel outlives a rotation). */
    fun start() {
        if (started) return
        started = true
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                settings = store.read("settings", Settings.serializer())?.sanitized()?.migrated() ?: Settings()
                projects.load(settings.keepDeleted.days)
                // before anything new can arrive (a file opened with mi. Edits): own media no project uses any more go
                MediaFiles.clean(getApplication(), projects.projects)
                val cache = getApplication<Application>().cacheDir
                // an update downloaded last time has been installed (or given up on) by now: its APK needn't stay
                File(cache, "updates").deleteRecursively()
                // copies of picked files and half-made exports from a run the app was killed in (never one that's running)
                if (Exports.current == null) { File(cache, "ffmpeg-in").deleteRecursively(); File(cache, "exports").deleteRecursively() }
            }
            listOf(projects.saver, settingsSaver).forEach { it.launchIn(viewModelScope) }
            ready = true
            pendingFiles?.let { pendingFiles = null; receive(it) }
            whatsNew.checkAtLaunch()
            updater.checkQuietly()
            if (store.keptAside) Notices.show("Couldn't read some saved data. It was kept aside", long = true)
        }
    }

    fun updateSettings(f: Settings.() -> Settings) {
        val before = settings.keepDeleted
        settings = settings.f()
        if (settings.keepDeleted != before) projects.purge(settings.keepDeleted.days)
    }

    // ---- projects

    /** A new project, opened; its picker opens straight away. */
    fun newProject(kind: Kind, aspect: Aspect = Aspect.ORIGINAL) {
        val p = projects.create(kind, aspect, defaultName(kind, projects.projects))
        pickOnOpen = true
        open(p.id, barPill)
    }

    /** Files opened or shared from another app, waiting for the projects to load. */
    private var pendingFiles: List<Uri>? = null

    /**
     * Files another app opened with or shared to mi. Edits: a new project made of them, opened in front of whatever
     * was showing. A video when any of them has a picture (in its own shape), else an audio project. Each is copied
     * in: another app's permission to read it lasts only until mi. Edits closes.
     */
    fun receive(uris: List<Uri>) {
        if (!ready) { pendingFiles = uris; return }
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val infos = withContext(Dispatchers.IO) { uris.mapNotNull { MediaFiles.probe(ctx, it) } }
            if (infos.isEmpty()) { Notices.show(if (uris.size == 1) "Couldn't open that file" else "Couldn't open those files"); return@launch }
            val kind = if (infos.any { it.hasVideo }) Kind.VIDEO else Kind.AUDIO
            closeEditor(); ask = null
            val p = projects.create(kind, Aspect.ORIGINAL, defaultName(kind, projects.projects))
            open(p.id)
            addMedia(uris, copyIn = true)
        }
    }

    fun open(id: String, from: Rect? = null) {
        val p = projects[id] ?: return
        openFrom = from
        sheet = Sheet.NONE
        editor = EditorState(p) { projects.save(it) }
    }

    fun closeEditor() { editor?.endGesture(); editor = null; pickOnOpen = false }

    /** To Recently Deleted, with Undo. */
    fun trash(id: String) {
        val p = projects[id] ?: return
        val index = projects.projects.indexOf(p)
        if (editor?.project?.id == id) closeEditor()
        projects.trash(id)
        Notices.current = Undo("Project deleted") { projects.put(p, index) }
    }

    fun restore(id: String) { projects.restore(id); Notices.show("Restored", done = true) }

    fun deleteForever(id: String) { projects.deleteForever(id); cleanMedia() }

    fun emptyTrash() {
        ask = Ask.Alert("Empty Recently Deleted?", "Every project in Recently Deleted will be deleted for good. Your media files stay where they are. This can't be undone.", "Empty", destructive = true) {
            projects.emptyTrash(); cleanMedia()
        }
    }

    /** Settings › Recently Deleted › Keep Deleted Projects: at once, or after asking when it would delete projects. */
    fun setKeepDeleted(keep: KeepDeleted) {
        val n = expiredCount(projects.projects, System.currentTimeMillis(), keep.days)
        if (n == 0) return updateSettings { copy(keepDeleted = keep) }
        val what = if (n == 1) "1 project" else "$n projects"
        ask = Ask.Alert("Delete Older Projects?", "$what in Recently Deleted longer than ${keep.label.lowercase()} will be deleted for good. This can't be undone.", "Delete", destructive = true) {
            updateSettings { copy(keepDeleted = keep) }
        }
    }

    /** Deletes mi. Edits' own media files no project uses any more (see MediaFiles.clean). */
    fun cleanMedia() = viewModelScope.launch(Dispatchers.IO) { MediaFiles.clean(getApplication(), projects.projects) }

    // ---- export

    /**
     * Where an export of the open project goes, from Settings › Export: null means ask (the editor shows the Save
     * dialog, then calls [export] with the file). Android 8 and 9 always ask: saving to the gallery there needs a
     * storage permission mi. Edits doesn't ask for.
     */
    fun destination(): Destination? = when {
        settings.saveTo == SaveTo.ASK || Build.VERSION.SDK_INT < 29 -> null
        settings.saveTo == SaveTo.FOLDER -> settings.saveFolder?.let { Destination.Folder(Uri.parse(it)) }
        else -> Destination.Gallery
    }

    fun export(o: ExportOptions, to: Destination) {
        val p = editor?.project ?: return
        Exports.start(getApplication(), p, o, to)
    }

    // ---- backup

    fun backup() = com.jlees.miedits.data.Backup(settings, projects.projects)

    /** A backup read back: its projects are added to yours (one you already have stays as it is); its settings replace yours. */
    fun restore(b: com.jlees.miedits.data.Backup) {
        val added = projects.addAll(b.projects)
        settings = b.settings.importedOver(settings)
        projects.purge(settings.keepDeleted.days)
        Notices.show(if (added == 1) "Restored 1 project" else "Restored $added projects", done = true)
    }

    // ---- reset

    /** Back to the defaults; the hidden state (the walkthrough seen) stays. */
    fun resetSettings() {
        settings = Settings(walkthroughSeen = settings.walkthroughSeen, editorTourSeen = settings.editorTourSeen, notifyAsked = settings.notifyAsked, lastUpdateCheck = settings.lastUpdateCheck, lastSeenVersion = settings.lastSeenVersion)
        projects.purge(settings.keepDeleted.days)
        Notices.show("Settings reset", done = true)
    }

    /**
     * Wipe All Data: every project, copy, recording and setting is deleted (never your own media files), and the app
     * starts again fresh. It quits at once after deleting, so nothing in memory can be saved back.
     */
    fun wipeAll(activity: android.app.Activity) {
        val app = getApplication<Application>()
        app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            activity.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
        Runtime.getRuntime().exit(0)
    }

    /** Leaving the app: whatever changed since it was last on disk. */
    fun saveNow() { editor?.endGesture(); listOf(projects.saver, settingsSaver).forEach { it.writeNow() } }
}
