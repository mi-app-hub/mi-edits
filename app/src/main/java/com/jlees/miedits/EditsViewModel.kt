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
import com.jlees.miedits.ui.common.windowBounds
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.data.JsonStore
import com.jlees.miedits.data.KeepDeleted
import com.jlees.miedits.data.SaveTo
import com.jlees.miedits.data.reset
import com.jlees.miedits.data.saveTo
import com.jlees.miedits.data.saveFolder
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
import com.jlees.miedits.media.Traces
import com.jlees.miedits.projects.mediaUris
import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.movedNotice
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.ProjectsStore
import com.jlees.miedits.projects.defaultName
import com.jlees.miedits.projects.expiredCount
import com.jlees.miedits.projects.trashed
import com.jlees.miedits.ui.common.Notices
import com.jlees.miedits.ui.common.Undo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The full-screen sheets over the home page. */
enum class Sheet { NONE, SETTINGS, DELETED, CONVERT }

/** The dialogs mi. Edits asks with. */
sealed interface Ask {
    /** + on the home page: a video, audio or photo edit. */
    data object NewEdit : Ask
    data class RenameProject(val id: String) : Ask
    /** Project [id]'s folder chosen: none, one of them, or a new one. */
    data class MoveToFolder(val id: String) : Ask
    /** A folder renamed or deleted (held on its chip, or the home ⋮ while it's showing). */
    data class FolderMenu(val id: String) : Ask
    /** A name asked for (a look you're saving): [title] over a field starting at [initial]. */
    data class Name(val title: String, val initial: String, val save: String = "Save", val placeholder: String = "Name", val multiline: Boolean = false, val onSave: (String) -> Unit) : Ask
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
    /**
     * The open editor's Pill: where it is now (window px, read each frame: the Pill that morphs to and from the home bar's
     * goes from it, and an editor opened over the video editor comes in over it), its page, and its tools.
     */
    val editorPill = com.jlees.miedits.editor.PillPlace()
    /** How far open the editor is (0 its card, 1 the screen), read each frame: the Pills hide and show by it. */
    var editorOpen: () -> Float = { 0f }
    /** Where each project's card (or row) is (window px): the editor grows out of it and shrinks back into it. */
    val cardPlaces = HashMap<String, androidx.compose.ui.layout.LayoutCoordinates>()
    /** Where project [id]'s card is now (window px), while it's on screen. */
    fun cardBounds(id: String): Rect? = cardPlaces[id].windowBounds()
    /** The project out of its card (opening, open or closing): its card hides meanwhile, as mi. Notes' does. */
    var shownProject by mutableStateOf<String?>(null)
    /** What the open project was opened from (window px: its card, or the bar's +): the editor grows out of it. */
    var openFrom: Rect? = null
    /** The project whose menu is open (a held card, or the editor's ⋮), and what it grows from (window px). */
    var menuFor by mutableStateOf<String?>(null)
    var menuFrom: Rect? = null

    fun openMenu(id: String, from: Rect?) { menuFrom = from; menuFor = id }

    /** The Gallery's viewer, its tiles' places, its Photos or Videos choice (gallery/GalleryViewer.kt's [ViewerState]). */
    val gallery = com.jlees.miedits.gallery.ViewerState()
    /** How far out of home an editor or the viewer is (0..1): the home bar's Pill and edge buttons hide by it. */
    fun outOfHome() = maxOf(editorOpen(), gallery.open())

    /** The converter's file, choice and running conversion (kept while its page is closed). */
    val convert = com.jlees.miedits.convert.ConvertState()

    /** Which page the home shows: your projects, or the phone's gallery. */
    var homeGallery by mutableStateOf(false)
    /** The home page's projects of one kind only (null: all). */
    var homeKind by mutableStateOf<com.jlees.miedits.projects.Kind?>(null)
    /** The folder the projects page shows (null: All Projects). */
    var homeFolder by mutableStateOf<String?>(null)

    // ---- folders (the user, 2026-12-21: projects sorted into folders, as mi. Notes' notes are)

    /** A new folder, shown at once. */
    /**
     * Asks for a new folder's name (the first free "Folder N" offered, selected), then makes it: [then] with it, by
     * default showing it. One dialog for every way in (written three times before; the structure audit 2026-12-21).
     */
    fun askNewFolder(then: (com.jlees.miedits.projects.Folder) -> Unit = { homeFolder = it.id; homeGallery = false }) {
        ask = Ask.Name("New Folder", com.jlees.miedits.projects.newFolderName(projects.folders), save = "Create") { then(projects.newFolder(it)) }
    }

    /** Folder [id] gone, its projects back in All Projects only (not deleted), with Undo. */
    fun deleteFolder(id: String) {
        val gone = projects.deleteFolder(id) ?: return
        if (homeFolder == id) homeFolder = null
        Notices.current = Undo("Folder deleted") { projects.restoreFolder(gone) }
    }

    /** Project [id] into [folder] (null: none), said with Undo. */
    fun moveTo(id: String, folder: String?) {
        val was = (projects[id] ?: return).folder
        if (was == folder) return
        projects.move(id, folder)
        Notices.current = Undo(movedNotice(projects.folder(folder)?.name, projects.folder(was)?.name)) { projects.move(id, was) }
    }

    /**
     * A photo or video from the gallery, to edit straight away: a project made from it (named after the file, kept in
     * Projects so it can be changed again), opened growing out of its tile ([from]). The original is never changed.
     */
    fun quickEdit(item: com.jlees.miedits.gallery.GalleryItem, from: Rect?) {
        val kind = if (item.video) Kind.VIDEO else Kind.PHOTO
        val p = projects.create(kind, Aspect.ORIGINAL, item.name.substringBeforeLast('.').ifBlank { defaultName(kind, projects.projects) },
            originalTakenAt = item.takenAt.takeIf { it > 0 })
        open(p.id, from)
        addMedia(listOf(item.uri))
    }

    /** A new video project (its usual name) starting with [item] from the Gallery, opened to add more to. */
    fun newVideoWith(item: com.jlees.miedits.gallery.GalleryItem, from: Rect?) {
        val p = projects.create(Kind.VIDEO, Aspect.ORIGINAL, defaultName(Kind.VIDEO, projects.projects))
        open(p.id, from)
        addMedia(listOf(item.uri))
    }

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
                homeGallery = settings.homeView == com.jlees.miedits.data.HomeView.GALLERY
                // (projects let go after their time in Recently Deleted leave nothing behind)
                Traces.forgetProjects(getApplication(), projects.load(settings.keepDeleted.days), projects.projects)
                // your own looks (saved and imported), for photos and clips
                com.jlees.miedits.effects.Looks.load(getApplication())
                // models the app no longer has (High Quality Erase) off the phone
                runCatching { com.jlees.miedits.photo.Models.dropRetired(getApplication()) }
                // before anything new can arrive (a file opened with mi. Edits): own media no project uses any more go
                MediaFiles.clean(getApplication(), projects.projects, storeDamaged)
                val cache = getApplication<Application>().cacheDir
                // an update downloaded last time has been installed (or given up on) by now: its APK needn't stay
                File(cache, "updates").deleteRecursively()
                // copies of picked files and half-made exports from a run the app was killed in (never one that's running)
                if (Exports.current == null) { File(cache, "ffmpeg-in").deleteRecursively(); File(cache, "exports").deleteRecursively() }
                // conversions, reverses and photo saves a killed run left half-done (nothing is running yet at launch)
                com.jlees.miedits.convert.Converter.dir(getApplication()).deleteRecursively()
                File(cache, "reverse").deleteRecursively(); File(cache, "photo-exports").deleteRecursively()
                // photos drawn for videos: made again when wanted, so old ones go and the folder stays small
                com.jlees.miedits.photo.PhotoRender.trimStills(getApplication())
            }
            listOf(projects.saver, projects.folderSaver, settingsSaver).forEach { it.launchIn(viewModelScope) }
            com.jlees.miedits.export.Exports.onSaved = ::exported
            androidx.compose.runtime.snapshotFlow { settings.highPerformance }.let { f -> viewModelScope.launch { f.collect { com.jlees.miedits.logic.Performance.high = it } } }
            ready = true
            pendingFiles?.let { pendingFiles = null; receive(it) }
            whatsNew.checkAtLaunch()
            updater.checkQuietly()
            if (store.keptAside) Notices.show("Couldn't read some saved data. It was kept aside", long = true)
            else if (projects.unreadable.isNotEmpty()) Notices.show(projects.unreadable.size.let { n -> if (n == 1) "1 project needs a newer mi. Edits. It's kept as it is" else "$n projects need a newer mi. Edits. They're kept as they are" }, long = true)
        }
    }

    fun updateSettings(f: Settings.() -> Settings) {
        val before = settings.keepDeleted
        settings = settings.f()
        if (settings.keepDeleted != before) letGo(projects.purge(settings.keepDeleted.days))
    }

    // ---- projects

    /** A new project, opened; its picker opens straight away. */
    fun newProject(kind: Kind) {
        // (made in the folder showing, as a note is in mi. Notes)
        val p = projects.create(kind, Aspect.ORIGINAL, defaultName(kind, projects.projects), folder = homeFolder.takeIf { !homeGallery })
        pickOnOpen = true
        open(p.id, barPill)
    }

    /** A copy of project [id], at the top of the list (its media shared, not copied again). */
    fun duplicate(id: String) {
        val p = projects.get(id) ?: return
        val copy = com.jlees.miedits.projects.duplicateOf(p, projects.projects, System.currentTimeMillis())
        projects.add(copy)
        Notices.show("Made ${copy.name}", done = true)
    }

    /**
     * Repair Project: every file read again and the project made to agree with it (projects/Repair.kt), its thumbnails,
     * waveforms and preview copies made again; an open project's repair is one edit (Undo takes it back).
     */
    fun repair(id: String) = viewModelScope.launch {
        val p = projects.get(id) ?: return@launch
        val app = getApplication<Application>()
        Notices.show("Repairing ${p.name}…")
        val uris = p.mediaUris().distinct()
        val infos = withContext(Dispatchers.IO) { uris.associateWith { u -> if (MediaFiles.reachable(app, u)) MediaFiles.probe(app, Uri.parse(u)) else null } }
        val r = com.jlees.miedits.projects.repaired(p, { infos[it] })
        // what's drawn from its files, drawn again (thumbnails, waveforms, photos with their edits, preview copies)
        withContext(Dispatchers.IO) { Traces.forgetFiles(app, uris.toSet(), releaseAccess = false) }
        withContext(Dispatchers.IO) { com.jlees.miedits.media.Proxies.ensure(app, r.project.clips.filter { it.hasVideo && !it.still }.map { it.uri }.distinct()) }
        val open = editor?.takeIf { it.project.id == id }
        // (an open one repaired as it is now: from the copy read before the files were, edits made meanwhile went, the audit 2026-12-20)
        val said = buildString {
            append(if (r.changes.isEmpty()) "${p.name} looks fine" else "Repaired: " + r.changes.joinToString(", "))
            if (r.missing > 0) append(if (r.missing == 1) ". 1 file is missing: Relink it from its clip's More" else ". ${r.missing} files are missing: Relink them from their clips' More")
            append(". Its previews are being made again")
        }
        when {
            r.project == p -> Notices.show(said, long = true)
            // open, it's an edit (Undo in the editor); from the home page, Undo here puts it back as it was, unless it's
            // been changed since (the usability audit 2026-12-21: a file misread for a moment, and no way back)
            open != null -> { open.edit { com.jlees.miedits.projects.repaired(this, { infos[it] }).project }; Notices.show(said, long = true) }
            else -> { projects.save(r.project); val saved = projects[id]; Notices.current = Undo(said, ms = 6000) { if (projects[id] == saved) projects.save(p) } }
        }
    }

    /** Files opened or shared from another app, waiting for the projects to load. */
    private var pendingFiles: List<Uri>? = null

    /**
     * Files another app opened with or shared to mi. Edits: a new project made of them, opened in front of whatever
     * was showing. One photo: a photo project; else a video when any of them has a picture (in its own shape), else an
     * audio project. Each is copied
     * in: another app's permission to read it lasts only until mi. Edits closes.
     */
    fun receive(uris: List<Uri>) {
        if (!ready) { pendingFiles = uris; return }
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val infos = withContext(Dispatchers.IO) { uris.mapNotNull { MediaFiles.probe(ctx, it) } }
            if (infos.isEmpty()) { Notices.show(if (uris.size == 1) "Couldn't open that file" else "Couldn't open those files"); return@launch }
            // one photo becomes a photo project; photos with others (or several photos) a video
            val kind = when { infos.size == 1 && infos[0].still -> Kind.PHOTO; infos.any { it.hasVideo } -> Kind.VIDEO; else -> Kind.AUDIO }
            closeEditor(); ask = null
            val p = projects.create(kind, Aspect.ORIGINAL, defaultName(kind, projects.projects))
            open(p.id)
            addMedia(uris)
        }
    }

    fun open(id: String, from: Rect? = null) {
        val p = projects[id] ?: return
        openFrom = from
        sheet = Sheet.NONE; menuFor = null // (an old project's menu left open never sits over this one)
        // one opened over another (the launcher's New Edit): the old one is closed, so its Undo can't save over this
        editor?.let { it.endGesture(); it.closed = true }
        editor = EditorState(p) { projects.save(it) }.also { copyInLinks(it) }
    }

    /**
     * A project made before media was always copied in: the files it links to (on the phone, through a picker) copied
     * into mi. Edits' own folder now, and its links swapped for them, so it plays as one made today does. Ones that can't
     * be read stay as they are (Relink finds them).
     */
    private fun copyInLinks(ed: EditorState) {
        val links = ed.project.mediaUris().filter { it.startsWith("content:") }.distinct()
        if (links.isEmpty()) return
        val ctx = getApplication<Application>()
        ed.adding = true
        // (the copies are in the own folder before the project points at them: cleaning waits meanwhile)
        MediaFiles.startUnpacking()
        viewModelScope.launch {
            try {
                val copies = withContext(Dispatchers.IO) {
                    links.mapNotNull { u -> val uri = android.net.Uri.parse(u)
                        runCatching { MediaFiles.copyIn(ctx, uri, com.jlees.miedits.editor.ext(ctx, uri)) }.getOrNull()?.let { u to it.toString() } }.toMap()
                }
                if (copies.isNotEmpty() && !ed.closed) ed.remapUris { copies[it] ?: it }
            } finally { ed.adding = false; MediaFiles.unpacking.decrementAndGet() }
        }
    }

    fun closeEditor() {
        editor?.let { it.endGesture(); it.closed = true }; editor = null; pickOnOpen = false
        // (its preview copies and quick cuts aren't wanted any more: made again when it's opened)
        com.jlees.miedits.media.Proxies.stop(); com.jlees.miedits.media.QuickCuts.stop()
    }

    /**
     * A change to a project from its menu (its shape, its loudness): through the open editor when it's that project, so
     * Undo there takes it back; else straight to the store.
     */
    fun changeProject(id: String, f: Project.() -> Project) {
        val ed = editor
        if (ed?.project?.id == id) ed.edit(f) else projects[id]?.let { projects.save(it.f()) }
    }

    /** Through [changeProject]: renaming the store's copy alone was undone by the open editor's next save. */
    fun rename(id: String, name: String) = changeProject(id) { copy(name = name.trim()) }

    /**
     * A project's export saved: with Settings › Export › Delete After Export on, it goes to Recently Deleted (its Undo
     * brings it back), closed if it's open. A photo inside a video's editor is part of that video, never deleted alone.
     */
    fun exported(id: String) {
        if (!settings.deleteAfterExport || id.startsWith("overlay:")) return
        val name = projects[id]?.name ?: return
        trash(id, "Saved $name, and moved to Recently Deleted")
        // (on disk at once, off the main thread and not on this model's scope: the app closed with Back while it exported,
        // that scope's gone and nothing would save this store again; the audit 2026-12-21)
        saveProjectsNow()
    }

    /**
     * [p], the open project with what an editor opened inside its editor has done (a photo over the video, a sound),
     * kept as the app is left: that editor's edits go into the project only when it closes, and a phone short of memory
     * that killed the app in the background lost them all (the audit 2026-12-21). Not an edit: closing takes them in.
     */
    fun keepWhileAway(p: Project): Thread? { if (!ready) return null; projects.save(p); return saveProjectsNow() }

    /** To Recently Deleted, with Undo ([said]: what the notice says). */
    fun trash(id: String, said: String = "Project deleted") {
        val p = projects[id]?.takeIf { it.deletedAt == null } ?: return // (already on its way: its Undo stays the first one)
        val index = projects.projects.indexOf(p)
        if (editor?.project?.id == id) closeEditor()
        // (Enhance, which runs on after the editor's closed, stops: its project's gone)
        com.jlees.miedits.photo.AiWork.stopFor(p.clips.map { it.id })
        projects.trash(id)
        Notices.current = Undo(said) { projects.put(p, index) }
    }

    fun restore(id: String) { projects.restore(id); Notices.show("Restored", done = true) }

    fun restoreAll() { trashed(projects.projects).forEach { projects.restore(it.id) }; Notices.show("Restored all", done = true) }

    fun deleteForever(id: String) = letGo(projects.deleteForever(id))

    /**
     * Projects deleted for good: nothing of them stays (Traces: covers, drawn photos, waveforms, pictures in memory, the
     * permission to read their files), then their own copies and recordings (MediaFiles.clean).
     */
    private fun letGo(gone: List<Project>) {
        val keep = editor?.historyUris().orEmpty()
        viewModelScope.launch(Dispatchers.IO) {
            com.jlees.miedits.photo.AiWork.stopFor(gone.flatMap { p -> p.clips.map { it.id } })
            Traces.forgetProjects(getApplication(), gone, projects.projects)
            MediaFiles.clean(getApplication(), projects.projects, storeDamaged, keep)
        }
    }

    /** Photos and videos deleted from the phone (the Gallery): nothing of them stays in the app either. */
    fun forgetDeletedFromPhone(uris: List<String>) = viewModelScope.launch(Dispatchers.IO) {
        val used = projects.projects.flatMap { it.mediaUris() }.toSet()
        // (a project still using one keeps its permission: the project shows it as missing, and Relink can find it again)
        Traces.forgetFiles(getApplication(), uris.toSet() - used, releaseAccess = true)
        Traces.forgetFiles(getApplication(), uris.toSet().intersect(used), releaseAccess = false)
    }

    fun emptyTrash() {
        ask = Ask.Alert("Empty Recently Deleted?", "Every project in Recently Deleted will be deleted for good. ${com.jlees.miedits.projects.GONE_FOR_GOOD_MEDIA} This can't be undone.", "Empty", destructive = true) {
            letGo(projects.emptyTrash())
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
    fun cleanMedia() = letGo(emptyList())

    /** The projects file was damaged and kept aside, or holds projects this version can't read: the cleaner keeps everything then. */
    private val storeDamaged get() = store.hasKeptAside("projects") || projects.unreadable.isNotEmpty()

    // ---- export

    /**
     * Where an export of the open project goes, from Settings › Export: null means ask (the editor shows the Save
     * dialog, then calls [export] with the file). Android 8 and 9 always ask: saving to the gallery there needs a
     * storage permission mi. Edits doesn't ask for.
     */
    fun destination(kind: com.jlees.miedits.data.ExportKind): Destination? = com.jlees.miedits.export.destinationFor(settings, kind)

    /** The date [p]'s export carries: its Gallery original's (Edited Copies Dated › When Taken), or null for now. */
    fun exportDate(p: com.jlees.miedits.projects.Project): Long? = com.jlees.miedits.export.exportDateOf(settings, p)

    fun export(o: ExportOptions, to: Destination) {
        val p = editor?.project ?: return
        Exports.start(getApplication(), p, o.copy(datedAt = exportDate(p)), to)
    }

    // ---- backup

    fun backup() = com.jlees.miedits.data.Backup(settings, projects.projects, projects.folders, unreadable = projects.unreadable)

    /** A backup read back: its projects are added to yours (one you already have stays as it is); its settings replace yours. */
    fun restore(b: com.jlees.miedits.data.Backup) {
        // the backup's looks: merged into yours (by id), its imported tables kept beside them
        // (the tables written off the main thread: each can be megabytes; the list after them, here)
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { b.cubes.forEach { (name, bytes) -> com.jlees.miedits.effects.Looks.keepCube(ctx, name, bytes) } }
            b.looks?.let { com.jlees.miedits.effects.Looks.merge(ctx, it) }
        }
        projects.addFolders(b.folders)
        val added = projects.addAll(b.projects)
        settings = b.settings.importedOver(settings)
        letGo(projects.purge(settings.keepDeleted.days))
        Notices.show((if (added == 1) "Restored 1 project" else "Restored $added projects") +
            (if (b.unreadable.isNotEmpty()) ". ${b.unreadable.size} more ${if (b.unreadable.size == 1) "needs" else "need"} a newer mi. Edits" else ""), done = b.unreadable.isEmpty(), long = b.unreadable.isNotEmpty())
    }

    // ---- reset

    /** Back to the defaults; the hidden state (the walkthrough seen) stays. */
    fun resetSettings() {
        settings = settings.reset()
        letGo(projects.purge(settings.keepDeleted.days))
        Notices.show("Settings reset", done = true)
    }

    /**
     * Wipe All Data: every project, copy, recording and setting is deleted (never your own media files), and the app
     * starts again fresh. It quits at once after deleting, so nothing in memory can be saved back.
     */
    fun wipeAll(activity: android.app.Activity) {
        val app = getApplication<Application>()
        // gigabytes of copies can take a while: off the main thread (which would freeze), then straight on to the restart
        Notices.show("Wiping mi. Edits…")
        viewModelScope.launch(Dispatchers.IO) {
            app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
            app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
                activity.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }
            Runtime.getRuntime().exit(0)
        }
    }

    /**
     * The projects on disk now, off the main thread and not on this model's scope (which goes with the screen: the app
     * closed with Back, nothing else would save them); the thread, to wait for in a test.
     */
    internal fun saveProjectsNow(): Thread = kotlin.concurrent.thread(name = "save") { projects.saver.writeNow() }

    /** Leaving the app: whatever changed since it was last on disk. */
    fun saveNow() {
        // (not before everything's loaded: left during the splash, the empty list and default settings were written over
        // the real ones, and the launch's cleaner then deleted every recording and copy, the audit 2026-12-21)
        if (!ready) return
        editor?.endGesture(); listOf(projects.saver, projects.folderSaver, settingsSaver).forEach { it.writeNow() }
    }
}
