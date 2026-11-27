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
 * Files picked (or recorded) for the open project: each is read (its length, picture and sound) and added as clips
 * on the main track after the playhead's clip (the end when nothing's there), or, with [asSound], as sounds of
 * [soundKind] at the playhead. A sound-only file picked for a video's main track goes on a music lane instead.
 * Files that aren't audio or video are skipped, and it says so.
 */
fun EditsViewModel.addMedia(uris: List<Uri>, asSound: Boolean = false, soundKind: AudioKind = AudioKind.MUSIC, copyIn: Boolean = false) {
    val ed = editor ?: return
    if (uris.isEmpty()) return
    ed.adding = true
    viewModelScope.launch {
        val ctx = getApplication<Application>()
        val copy = settings.copyMedia || copyIn
        val read = withContext(Dispatchers.IO) {
            uris.mapNotNull { uri ->
                val info = MediaFiles.probe(ctx, uri) ?: return@mapNotNull null
                // mi. Edits' own files (recordings) are never copied; picked ones are, when Copy Media is on
                val kept = if (copy && uri.scheme != "file") MediaFiles.copyIn(ctx, uri, ext(ctx, uri)) ?: return@mapNotNull null else uri.also { MediaFiles.keep(ctx, it) }
                kept to info
            }
        }
        ed.adding = false
        if (editor !== ed) return@launch
        val skipped = uris.size - read.size
        if (read.isEmpty()) { Notices.show(if (uris.size == 1) "Couldn't open that file" else "Couldn't open those files"); return@launch }
        val video = ed.project.kind == Kind.VIDEO
        val (sounds, clips) = read.partition { (_, info) -> asSound || (video && !info.hasVideo) }
        ed.edit {
            var p = this
            if (clips.isNotEmpty()) p = p.insertClips(clips.filter { video || it.second.hasAudio }.map { (uri, info) ->
                Clip(UUID.randomUUID().toString(), uri.toString(), info.name, info.durationMs, hasVideo = video && info.hasVideo,
                    hasAudio = info.hasAudio, width = info.width, height = info.height, fps = info.fps)
            }, insertIndex(ed))
            var at = ed.playhead
            sounds.filter { it.second.hasAudio }.forEach { (uri, info) ->
                p = p.addAudio(AudioClip(UUID.randomUUID().toString(), uri.toString(), info.name, if (asSound) soundKind else AudioKind.MUSIC, 0, at, info.durationMs))
                at += info.durationMs
            }
            p
        }
        if (skipped > 0) Notices.show(if (skipped == 1) "1 file couldn't be added" else "$skipped files couldn't be added")
    }
}

/** A finished recording: a voiceover at the playhead in a video, a new clip in an audio project. */
fun EditsViewModel.addRecording(file: File) {
    val video = editor?.project?.kind == Kind.VIDEO
    addMedia(listOf(Uri.fromFile(file)), asSound = video, soundKind = AudioKind.VOICE)
}

/** Where new clips go: after the clip at the playhead, or at the end. */
private fun insertIndex(ed: EditorState): Int {
    val p = ed.project
    if (p.clips.isEmpty() || ed.playhead >= p.duration()) return p.clips.size
    val i = p.clipIndexAt(ed.playhead)
    return if (i < 0) p.clips.size else i + 1
}

private fun ext(ctx: Application, uri: Uri): String =
    android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(ctx.contentResolver.getType(uri)) ?: "bin"

/**
 * A missing file found again ([to], picked): every clip and sound of the open project that used [from] now uses it,
 * keeping their cuts (within its length).
 */
fun EditsViewModel.relink(from: String, to: Uri) {
    val ed = editor ?: return
    viewModelScope.launch {
        val ctx = getApplication<Application>()
        val got = withContext(Dispatchers.IO) {
            val info = MediaFiles.probe(ctx, to) ?: return@withContext null
            val kept = if (settings.copyMedia) MediaFiles.copyIn(ctx, to, ext(ctx, to)) ?: return@withContext null else to.also { MediaFiles.keep(ctx, it) }
            kept.toString() to info
        }
        val (uri, info) = got ?: return@launch Notices.show("Couldn't open that file")
        if (editor !== ed) return@launch
        val len = info.durationMs
        ed.edit {
            copy(
                clips = clips.map { c -> if (c.uri != from) c else c.copy(uri = uri, name = info.name, sourceMs = len, inMs = c.inMs.coerceAtMost(len - 100), outMs = c.outMs.coerceIn(c.inMs.coerceAtMost(len - 100) + 100, len), width = info.width, height = info.height) },
                audio = audio.map { a -> if (a.uri != from) a else a.copy(uri = uri, name = info.name, sourceMs = len, inMs = a.inMs.coerceAtMost(len - 100), outMs = a.outMs.coerceIn(a.inMs.coerceAtMost(len - 100) + 100, len)) },
            )
        }
        Notices.show("Relinked", done = true)
    }
}
