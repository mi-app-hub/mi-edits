// Media coming into the open project: files picked or recorded (clips on the main track, or sounds on lanes) and a
// missing file found again (Relink). The ViewModel's scope runs them, so a slow copy carries on if the editor closes.
package com.jlees.miedits.editor

import android.app.Application
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.Notices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Which editor files added for [into] go into: it, or the one now open on its project when it has closed and that
 * project's been opened again (a discarded take's Undo after reopening saved the old project over the edits made
 * since, the audit 2026-12-21); with no [into], the open one. Pure.
 */
internal fun addTarget(into: EditorState?, open: EditorState?): EditorState? = when {
    into == null -> open
    into.closed && open != null && open.project.id == into.project.id -> open
    else -> into
}

/**
 * Files picked (or recorded) for the open project: each is read (its length, picture and sound) and added as clips
 * on the main track after the playhead's clip (the end when nothing's there), or, with [asSound], as sounds of
 * [soundKind] at the playhead. A sound-only file picked for a video's main track goes on a music lane instead.
 * Files that aren't audio or video are skipped, and it says so.
 */
fun EditsViewModel.addMedia(uris: List<Uri>, asSound: Boolean = false, soundKind: AudioKind = AudioKind.MUSIC, at: Long? = null, into: EditorState? = null) {
    // [into]: that editor's project even if it has closed meanwhile (its edits still save), else only the open one
    val ed = addTarget(into, editor) ?: return
    if (uris.isEmpty()) return
    val types = uris.map { getApplication<Application>().contentResolver.getType(it) ?: it.toString().substringAfterLast('.', "?").take(5) }
    com.jlees.miedits.logic.Breadcrumbs.note("Added ${uris.size} file(s): ${types.joinToString()}")
    ed.adding = true
    // (a copy is in the own folder before the project points at it: cleaning waits meanwhile)
    MediaFiles.startUnpacking()
    // the import screen over the editor while they're copied in and read: nothing edited meanwhile (the user, 2026-12-17:
    // editing while a long video came in lagged)
    val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { try {
        val ctx = getApplication<Application>()
        if (uris.any { MediaFiles.inCloud(it.toString()) }) Notices.show("Downloading from the cloud…", long = true)
        val read = kotlinx.coroutines.runInterruptible(Dispatchers.IO) { uris.mapIndexedNotNull { i, uri -> keptCopy(ctx, uri) { f -> ed.importing?.done = (i + f) / uris.size } } }
        ed.adding = false; ed.importing = null
        if (into == null && editor !== ed) return@launch
        val skipped = uris.size - read.size
        // (a file of a kind it should open, that it can't: a bug to report; its kind, never its name)
        if (read.isEmpty()) return@launch com.jlees.miedits.logic.Problems.show(if (uris.size == 1) "Couldn't open that file" else "Couldn't open those files",
            "Adding ${uris.size} file(s) of type ${types.joinToString()}", "None of them could be copied in and read (no more details)")
        val video = ed.project.kind == Kind.VIDEO
        if (ed.project.kind == Kind.PHOTO) {
            // a photo project holds one photo: the first one picked
            val (uri, info) = read.firstOrNull { it.second.still } ?: run { Notices.show("Pick a photo"); return@launch }
            ed.edit { copy(clips = listOf(stillClip(uri, info))) }
            return@launch
        }
        // (a file with nothing to add said so: Sound from Video with a silent video did nothing at all, the audit 2026-12-20)
        val kept = read.filter { (_, info) -> addable(info, video, asSound) }
        val silent = read.size - kept.size
        // (none kept: some read, all silent, so there's always a note)
        if (kept.isEmpty()) return@launch addedNote(skipped, silent).let { Notices.show(it.orEmpty()) }
        val (sounds, clips) = kept.partition { (_, info) -> asSound || (video && !info.hasVideo) }
        ed.edit {
            var p = this
            if (clips.isNotEmpty()) p = p.insertClips(clips.map { (uri, info) ->
                if (info.still) stillClip(uri, info)
                else Clip(UUID.randomUUID().toString(), uri.toString(), info.name, info.durationMs, hasVideo = video && info.hasVideo,
                    hasAudio = info.hasAudio, width = info.width, height = info.height, fps = info.fps)
            }, insertIndex(ed))
            var at = at ?: ed.playhead
            sounds.forEach { (uri, info) ->
                p = p.addAudio(AudioClip(UUID.randomUUID().toString(), uri.toString(), info.name, if (asSound) soundKind else AudioKind.MUSIC, 0, at, info.durationMs))
                at += info.durationMs
            }
            p
        }
        addedNote(skipped, silent)?.let { Notices.show(it) }
    } finally { ed.adding = false; ed.importing = null; MediaFiles.unpacking.decrementAndGet() } }
    ed.importing = Importing(uris.size, job)
    job.start()
}

/**
 * What Add says of the files it left out: [unread] it couldn't read, [silent] with no sound to add (both reasons, the
 * audit 2026-12-20: one was dropped), or null when it left none out. Pure.
 */
internal fun addedNote(unread: Int, silent: Int): String? {
    fun files(n: Int) = if (n == 1) "1 file" else "$n files"
    return when {
        unread > 0 && silent > 0 -> "${files(unread)} couldn't be read and ${files(silent)} had no sound"
        unread > 0 -> "${files(unread)} couldn't be read"
        silent > 0 -> "${files(silent)} had no sound"
        else -> null
    }
}

/**
 * Whether a picked file ([info]) can go in: as a sound (on a lane, or a video's sound-only file) it needs sound; on an
 * audio project's main track, sound and not a photo; anything on a video's. Pure.
 */
internal fun addable(info: com.jlees.miedits.media.MediaInfo, video: Boolean, asSound: Boolean): Boolean =
    if (asSound || (video && !info.hasVideo)) info.hasAudio else video || (info.hasAudio && !info.still)

/** A photo as a clip: held for three seconds to begin with (up to an hour), silent. */
private fun stillClip(uri: Uri, info: com.jlees.miedits.media.MediaInfo) = Clip(
    UUID.randomUUID().toString(), uri.toString(), info.name, STILL_MAX_MS, outMs = STILL_DEFAULT_MS,
    hasVideo = true, hasAudio = false, width = info.width, height = info.height, still = true,
)

/**
 * A finished recording: a voiceover at [at] (where recording started) in a video, a new clip in an audio project. Into
 * [ed]'s project even when the editor closed as the take ended (its back arrow mid-take), so the take is never lost.
 */
fun EditsViewModel.addRecording(file: File, ed: EditorState, at: Long? = null) {
    addMedia(listOf(Uri.fromFile(file)), asSound = ed.project.kind == Kind.VIDEO, soundKind = AudioKind.VOICE, at = at, into = ed)
}

/** Where new clips go: after the clip at the playhead, or at the end. */
private fun insertIndex(ed: EditorState): Int {
    val p = ed.project
    if (p.clips.isEmpty() || ed.playhead >= p.duration()) return p.clips.size
    val i = p.clipIndexAt(ed.playhead)
    return if (i < 0) p.clips.size else i + 1
}

/**
 * A picked file as a project keeps it: always a copy in mi. Edits' own folder (the user, 2026-12-15: a link to the
 * phone's file, a photo picker's or Google Photos', could stop being readable, and the preview said it couldn't play a
 * clip), read for its details once copied; mi. Edits' own files (recordings) as they are. Null when it can't be read
 * or copied (storage full).
 */
internal fun keptCopy(ctx: Application, uri: Uri, onProgress: (Float) -> Unit = {}): Pair<Uri, com.jlees.miedits.media.MediaInfo>? {
    if (uri.scheme == "file") return MediaFiles.probe(ctx, uri)?.let { uri to it }
    val copy = MediaFiles.copyIn(ctx, uri, ext(ctx, uri), onProgress) ?: return null
    val info = MediaFiles.probe(ctx, copy) ?: run { copy.path?.let { java.io.File(it).delete() }; return null }
    // its own name ("Beach day"), not the copy's
    return copy to info.copy(name = MediaFiles.nameOf(ctx, uri))
}

internal fun ext(ctx: Application, uri: Uri): String =
    android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(ctx.contentResolver.getType(uri)) ?: "bin"

/**
 * A missing file found again ([to], picked): every clip and sound of the open project that used [from] now uses it,
 * keeping their cuts (within its length).
 */
fun EditsViewModel.relink(from: String, to: Uri) {
    val ed = editor ?: return
    // (a copy is in the own folder before the project points at it: cleaning waits meanwhile)
    MediaFiles.startUnpacking()
    viewModelScope.launch { try {
        val ctx = getApplication<Application>()
        val got = withContext(Dispatchers.IO) {
            val (kept, info) = keptCopy(ctx, to) ?: return@withContext null
            kept.toString() to info
        }
        val (uri, info) = got ?: return@launch Notices.show("Couldn't open that file")
        if (editor !== ed) return@launch
        val before = ed.project
        ed.edit { relinked(from, uri, info) }
        Notices.show(if (ed.project == before) "Pick a file of the same kind: a photo for a photo, a video for a video, a sound for a sound" else "Relinked", done = ed.project != before)
    } finally { MediaFiles.unpacking.decrementAndGet() } }
}

/** A photo or video picked to go over the picture (picture-in-picture), at the playhead, selected. */
fun EditsViewModel.addOverlayMedia(uri: Uri) {
    val ed = editor ?: return
    ed.adding = true
    // (a copy is in the own folder before the project points at it: cleaning waits meanwhile)
    MediaFiles.startUnpacking()
    val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { try {
        val ctx = getApplication<Application>()
        val read = kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
            keptCopy(ctx, uri) { f -> ed.importing?.done = f }?.takeIf { it.second.still || it.second.hasVideo }
        }
        ed.adding = false; ed.importing = null
        if (editor !== ed) return@launch
        val (kept, info) = read ?: return@launch Notices.show("Pick a photo or video")
        val id = UUID.randomUUID().toString()
        val o = if (info.still) Overlay(id, OverlayKind.PHOTO, ed.playhead, OVERLAY_DEFAULT_MS, uri = kept.toString(), name = info.name, width = info.width, height = info.height, size = 0.45f)
            else Overlay(id, OverlayKind.VIDEO, ed.playhead, info.durationMs, uri = kept.toString(), name = info.name, sourceMs = info.durationMs,
                width = info.width, height = info.height, hasAudio = info.hasAudio, size = 0.45f, x = 0.7f, y = 0.3f)
        ed.edit { addOverlay(o) }
        ed.selection = Selection.Overlay(id)
    } finally { ed.adding = false; ed.importing = null; MediaFiles.unpacking.decrementAndGet() } }
    ed.importing = Importing(1, job)
    job.start()
}

/** Captions from a subtitle file (.srt), along the bottom. */
fun EditsViewModel.addCaptionsFile(uri: Uri) {
    val ed = editor ?: return
    // (a copy is in the own folder before the project points at it: cleaning waits meanwhile)
    MediaFiles.startUnpacking()
    viewModelScope.launch { try {
        val ctx = getApplication<Application>()
        val captions = withContext(Dispatchers.IO) {
            runCatching { ctx.contentResolver.openInputStream(uri)?.use { parseSrt(it.readBytes().decodeToString()) } }.getOrNull().orEmpty()
        }
        if (editor !== ed) return@launch
        if (captions.isEmpty()) return@launch Notices.show("No captions found in that file")
        ed.edit { addCaptions(captions) }
        Notices.show(if (captions.size == 1) "1 caption added" else "${captions.size} captions added", done = true)
    } finally { MediaFiles.unpacking.decrementAndGet() } }
}
