// Edits that make a new picture or file from the open video: a freeze frame (the playhead's frame held as a photo), a
// clip played backwards (a reversed copy in mi. Edits' own folder; the original is never changed), and a snapshot of
// the frame saved to the gallery. The ViewModel's scope runs them, off the main thread.
package com.jlees.miedits.editor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.data.writeAtomically
import com.jlees.miedits.effects.toLook
import com.jlees.miedits.export.Destination
import com.jlees.miedits.export.reversePlan
import com.jlees.miedits.export.discardUnsaved
import com.jlees.miedits.export.saveExport
import com.jlees.miedits.media.Ffmpeg
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.Notices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Where the playhead is in the clip under it: the clip, and the moment of its file. */
private fun EditorState.frameAtPlayhead(): Pair<Clip, Long>? {
    val p = project
    val i = p.clipIndexAt(playhead).takeIf { it >= 0 } ?: return null
    val c = p.clips[i]
    return c to p.clipKeyTime(c.id, playhead)
}

/** [uri]'s frame at [atMs] (its file's time) as a JPEG of mi. Edits' own, whole or not at all, and the picture; null when it can't be read. */
private suspend fun frameFile(ctx: Application, uri: String, atMs: Long): Pair<File, Bitmap>? = withContext(Dispatchers.IO) {
    val b = MediaFiles.frame(ctx, uri, atMs, 3840, exact = true) ?: return@withContext null
    val f = File(MediaFiles.ownDir(ctx), "Frame ${UUID.randomUUID().toString().take(8)}.jpg")
    runCatching { f.writeAtomically { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }; f to b }.getOrNull()
}

/** The playhead's frame held for three seconds, as a photo with the clip's look, the clip split around it. */
fun EditsViewModel.freezeFrame() {
    val ed = editor ?: return
    // a video over the video: its own frame, as a photo over the video where it was (the user, 2026-12-19: its More as
    // a clip's)
    (ed.selection as? Selection.Overlay)?.let { s -> ed.project.overlays.firstOrNull { it.id == s.id && it.kind == OverlayKind.VIDEO } }?.let { return freezeOverlay(it) }
    val (c, at) = ed.frameAtPlayhead()?.takeIf { it.first.hasVideo } ?: return Notices.show("Move the playhead onto a clip")
    if (c.still) return Notices.show("That's a photo already: make it longer instead")
    val t = ed.playhead
    ed.adding = true
    viewModelScope.launch {
        val ctx = getApplication<Application>()
        val file = frameFile(ctx, c.uri, at)
        ed.adding = false
        if (editor !== ed) return@launch
        val (f, b) = file ?: return@launch Notices.show("Couldn't take that frame")
        val still = Clip(UUID.randomUUID().toString(), Uri.fromFile(f).toString(), "${c.name} frame", STILL_MAX_MS, outMs = STILL_DEFAULT_MS,
            hasAudio = false, width = b.width, height = b.height, still = true, look = c.look,
            crop = com.jlees.miedits.effects.Crop(flipH = c.crop.flipH), // a mirrored clip's frame stays mirrored
            // (framed as it was at that moment: zoomed or turned, it jumped back unframed, the audit 2026-12-20)
            place = ed.project.clipPlaceAt(c.id, t) ?: c.place)
        ed.edit { freezeAt(t, still) }
        ed.selection = Selection.Clip(still.id)
        Notices.show("Frame frozen", done = true)
    }
}

/** Video overlay [o]'s frame at the playhead held for three seconds as a photo over the video, where the video was. */
private fun EditsViewModel.freezeOverlay(o: Overlay) {
    val ed = editor ?: return
    val t = ed.playhead
    if (!o.on(t)) return Notices.show("Move the playhead onto it")
    ed.adding = true
    viewModelScope.launch {
        val ctx = getApplication<Application>()
        val file = frameFile(ctx, o.uri, o.sourceAt(t))
        ed.adding = false
        if (editor !== ed) return@launch
        val (f, b) = file ?: return@launch Notices.show("Couldn't take that frame")
        // where it is then (its keyframes read there), how it looks, its crop and mirroring, its shape and green screen
        val at = o.at(t)
        val photo = Overlay(UUID.randomUUID().toString(), OverlayKind.PHOTO, t, STILL_DEFAULT_MS, layer = o.layer, uri = Uri.fromFile(f).toString(),
            // (a photo mirrors before it crops, a video after: mirrored, its kept part is the other side's edges)
            name = "${o.name} frame", width = b.width, height = b.height, look = o.look,
            crop = if (o.crop.flipH) o.crop.copy(left = 1f - o.crop.right, right = 1f - o.crop.left) else o.crop, key = o.key, keyStrength = o.keyStrength,
            x = at.x, y = at.y, size = at.size, rotation = at.rotation, opacity = at.opacity, shape = o.shape)
        val before = ed.project
        ed.edit { freezeOverlayAt(o.id, t, photo) }
        // (gone or moved off the playhead while its frame was read: nothing frozen)
        if (ed.project == before) return@launch Notices.show("Couldn't freeze that frame")
        ed.selection = Selection.Overlay(photo.id)
        Notices.show("Frame frozen", done = true)
    }
}

/**
 * Keyframes at moments of a file's [from]..[from]+[len] moved to the same picture in its reversed copy (0..[len], played
 * the other way): each at len - (its moment - from), in order again. Pure.
 */
internal fun reversedKeys(keys: List<Keyframe>, from: Long, len: Long): List<Keyframe> =
    keys.map { it.copy(at = (len - (it.at - from)).coerceIn(0, len)) }.sortedBy { it.at }

/** Clip [id] played backwards: its cut reversed into a new file, which the clip then uses (its sound reversed too). */
fun EditsViewModel.reverseClip(id: String) {
    val ed = editor ?: return
    // a video over the video: its stretch reversed the same way, which it then plays
    val o = ed.project.overlays.firstOrNull { it.id == id && it.kind == OverlayKind.VIDEO }
    // a sound: its stretch reversed, sound alone (the user, 2026-12-20)
    val snd = ed.project.audio.firstOrNull { it.id == id }
    val c = ed.project.clips.firstOrNull { it.id == id }
        ?: o?.let { Clip(it.id, it.uri, it.name, it.sourceMs, it.inMs, it.inMs + it.sourceLength, hasVideo = true, hasAudio = it.hasAudio) }
        ?: snd?.let { Clip(it.id, it.uri, it.name, it.sourceMs, it.inMs, it.outMs, hasVideo = false, hasAudio = true) } ?: return
    if (c.still) return
    if (ed.busy != null) return Notices.show("Wait for the clip being reversed")
    // its progress shows in the time row, with Cancel (ffmpeg stops, and the half-made file goes)
    var job: kotlinx.coroutines.Job? = null
    fun progress(f: Float) { ed.busy = com.jlees.miedits.editor.Busy("Reversing", f.coerceIn(0f, 1f)) { job?.cancel() } }
    progress(0f)
    job = viewModelScope.launch {
        val ctx = getApplication<Application>()
        var made: File? = null
        val out = try {
            withContext(Dispatchers.IO) {
                val dir = File(ctx.cacheDir, "reverse/${UUID.randomUUID()}").apply { mkdirs() }
                try {
                    Ffmpeg.Inputs(ctx).use { inputs ->
                        val f = File(MediaFiles.ownDir(ctx), "${c.name.substringBeforeLast('.')} reversed ${UUID.randomUUID().toString().take(6)}.${if (c.hasVideo) "mp4" else "m4a"}").also { made = it }
                        val list = File(dir, "pieces.txt")
                        // (copying a long picked video can take a while: Cancel stops it mid-copy, as an export's does)
                        val input = kotlinx.coroutines.runInterruptible { inputs.path(c.uri) }
                        Ffmpeg.lastFailure = null
                        val plan = reversePlan(input, c.inMs, c.outMs - c.inMs, c.hasVideo, c.hasAudio, dir.path, list.path, f.path)
                        list.writeText(plan.list)
                        val n = plan.pieces.size
                        val ok = plan.pieces.withIndex().all { (k, args) ->
                            Ffmpeg.run(ctx, args, com.jlees.miedits.export.REVERSE_PIECE_MS) { p -> progress((k + p) / (n + 1)) }.ok.also { if (it) progress((k + 1f) / (n + 1)) }
                        } && Ffmpeg.run(ctx, plan.join, 0).ok
                        if (ok && f.length() > 0) f else { f.delete(); null }
                    }
                } finally { dir.deleteRecursively() }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            made?.delete(); ed.busy = null; Notices.show("Stopped reversing"); throw e
        } catch (e: Exception) { made?.delete(); Ffmpeg.lastFailure = com.jlees.miedits.logic.Problems.traceOf(e); null }
        ed.busy = null
        if (editor !== ed) { out?.delete(); return@launch }
        if (out == null) return@launch com.jlees.miedits.logic.Problems.show("Couldn't reverse that clip", "Reversing a clip ${c.length() / 1000}s long (a shorter part may work)",
            Ffmpeg.lastFailure?.let { com.jlees.miedits.export.whyFailed(it, count = 8, max = 1500) } ?: "ffmpeg said nothing more")
        // trimmed, cut or swapped while it ran: the reversed copy is of the old part, so it isn't put in over the change
        val len = c.outMs - c.inMs
        if (o != null) {
            val nowO = ed.project.overlays.firstOrNull { it.id == id }
            if (nowO == null || nowO.uri != o.uri || nowO.inMs != o.inMs || nowO.sourceLength != o.sourceLength) { out.delete(); return@launch Notices.show("The video changed while it was reversing. Reverse it again", long = true) }
            ed.edit { changeOverlay(id) { copy(uri = Uri.fromFile(out).toString(), name = "${o.name} reversed", sourceMs = len, inMs = 0, keys = reversedKeys(keys, o.inMs, len)) } }
            return@launch Notices.show("Reversed", done = true)
        }
        if (snd != null) {
            val nowS = ed.project.audio.firstOrNull { it.id == id }
            if (nowS == null || nowS.uri != snd.uri || nowS.inMs != snd.inMs || nowS.outMs != snd.outMs) { out.delete(); return@launch Notices.show("The sound changed while it was reversing. Reverse it again", long = true) }
            ed.edit { changeSound(id) { copy(uri = Uri.fromFile(out).toString(), name = "${snd.name} reversed", sourceMs = len, inMs = 0, outMs = len) } }
            return@launch Notices.show("Reversed", done = true)
        }
        val now = ed.project.clips.firstOrNull { it.id == id }
        if (now == null || now.uri != c.uri || now.inMs != c.inMs || now.outMs != c.outMs) { out.delete(); return@launch Notices.show("The clip changed while it was reversing. Reverse it again", long = true) }
        ed.edit { changeClip(id) { copy(uri = Uri.fromFile(out).toString(), name = "${c.name} reversed", sourceMs = len, inMs = 0, outMs = len, keys = reversedKeys(keys, c.inMs, len)) } }
        Notices.show("Reversed", done = true)
    }
}

/**
 * Where Save Frame puts a frame without asking: where photos go, the gallery when that's "ask" (a frame is saved in one
 * tap). Null on Android 8 and 9, where saving to the gallery needs a permission: they're asked where.
 */
fun EditsViewModel.frameDestination(): Destination? = destination(com.jlees.miedits.data.ExportKind.PHOTO)
    ?: if (android.os.Build.VERSION.SDK_INT >= 29) Destination.Gallery else null

/** The frame at the playhead, with its look and what's over it, saved as a JPEG to [to] (by default, [frameDestination]). */
fun EditsViewModel.saveFrame(to: Destination? = frameDestination()) {
    to ?: return
    val ed = editor ?: return
    val p = ed.project; val t = ed.playhead
    if (p.clips.isEmpty()) return Notices.show("Add a clip first")
    viewModelScope.launch {
        val ctx = getApplication<Application>()
        val saved = withContext(Dispatchers.IO) {
            val b = com.jlees.miedits.overlay.Snapshot.of(ctx, p, t) ?: return@withContext null
            val f = File(ctx.cacheDir, "${com.jlees.miedits.export.safeName(p.name)} ${clock(t).replace(':', '.')}.jpg")
            runCatching { f.writeAtomically { b.compress(Bitmap.CompressFormat.JPEG, 95, it) } }.getOrNull() ?: return@withContext null
            ctx.saveExport(f, "image/jpeg", to).also { f.delete() }
        }
        if (saved == null) withContext(Dispatchers.IO) { ctx.discardUnsaved(to) }
        Notices.show(if (saved != null) "Frame saved" else "Couldn't save that frame", done = saved != null)
    }
}
