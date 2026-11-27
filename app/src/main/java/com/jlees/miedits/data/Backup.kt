// Backup and restore: one .mieditsdata file, a zip holding data.json ({settings, projects}) and media/ (the recordings
// and copies mi. Edits keeps itself, which projects use). Your own media files aren't in it: projects point at them,
// and on another phone a clip whose file isn't there shows as missing until it's relinked. No cloud, no account. Unknown
// keys are ignored, so an older app reads a newer backup.
package com.jlees.miedits.data

import android.content.Context
import android.net.Uri
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.Project
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ImportError(val title: String, message: String) : Exception(message)

@Serializable
class Backup(val settings: Settings = Settings(), val projects: List<Project> = emptyList())

/** A backup's settings in place of [current], except what belongs to this phone (the picked folder, what was asked). */
fun Settings.importedOver(current: Settings) = copy(
    saveFolder = current.saveFolder, saveTo = if (saveTo == SaveTo.FOLDER) current.saveTo else saveTo,
    notifyAsked = current.notifyAsked, lastUpdateCheck = current.lastUpdateCheck, lastSeenVersion = current.lastSeenVersion, walkthroughSeen = current.walkthroughSeen, editorTourSeen = current.editorTourSeen,
).sanitized().migrated()

object DataTransfer {
    fun exportTo(ctx: Context, uri: Uri, backup: Backup) {
        ctx.contentResolver.openOutputStream(uri)?.use { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("data.json")); zip.write(json.encodeToJsonElement(backup).toString().toByteArray()); zip.closeEntry()
                // mi. Edits' own files the projects use (recordings, copies)
                val own = MediaFiles.ownDir(ctx).path
                backup.projects.flatMap { p -> p.clips.map { it.uri } + p.audio.map { it.uri } }.toSet()
                    .mapNotNull { u -> Uri.parse(u).takeIf { it.scheme == "file" }?.path?.takeIf { it.startsWith(own) }?.let(::File) }
                    .filter { it.exists() }
                    .forEach { f -> zip.putNextEntry(ZipEntry("media/${f.name}")); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
            }
        } ?: throw ImportError("Couldn't Save", "The file couldn't be opened.")
    }

    /**
     * Reads a .mieditsdata file. Its media go into mi. Edits' own folder straight away (their names are unique), and
     * the projects are pointed at them there.
     */
    fun import(ctx: Context, uri: Uri): Backup {
        var raw: ByteArray? = null
        val dir = MediaFiles.ownDir(ctx)
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name.substringAfterLast('/')
                    when {
                        e.name == "data.json" -> raw = java.io.ByteArrayOutputStream().also { zip.copyCapped(it, MAX_DATA) }.toByteArray()
                        // only plain names: never a path that could climb out of the media folder
                        e.name.startsWith("media/") && name.isNotEmpty() && !name.startsWith(".") && name == e.name.removePrefix("media/") -> {
                            val f = File(dir, name)
                            runCatching { f.writeSynced { zip.copyCapped(it, MAX_MEDIA) } }.onFailure { f.delete(); throw it }
                        }
                    }
                }
            }
        }
        val data = raw ?: throw ImportError("Not a Backup", "Choose a file exported from mi. Edits.")
        val obj = runCatching { json.parseToJsonElement(String(data)).jsonObject }.getOrNull()
            ?: throw ImportError("Not a Backup", "This file doesn't hold mi. Edits data.")
        val b = runCatching { json.decodeFromJsonElement<Backup>(obj) }.getOrNull() ?: throw ImportError("Not a Backup", "This file doesn't hold mi. Edits data.")
        // its own media now live in this phone's folder
        fun local(u: String): String {
            val path = Uri.parse(u).takeIf { it.scheme == "file" }?.path ?: return u
            val here = File(dir, File(path).name)
            return if (here.exists()) Uri.fromFile(here).toString() else u
        }
        val projects = b.projects.filter { it.id.isNotBlank() }.map { p ->
            p.copy(clips = p.clips.map { it.copy(uri = local(it.uri)) }, audio = p.audio.map { it.copy(uri = local(it.uri)) })
        }
        return Backup(b.settings.sanitized().migrated(), projects)
    }

    // a backup is a file from anywhere: what's in it is read only up to sizes no real one comes near
    private const val MAX_DATA = 64L shl 20    // 64 MB of projects
    private const val MAX_MEDIA = 4L shl 30    // 4 GB a recording or copy

    /** Copies this entry to [out], stopping with "Not a Backup" past [max] bytes (a damaged or deliberately huge file). */
    private fun java.io.InputStream.copyCapped(out: java.io.OutputStream, max: Long) {
        val buf = ByteArray(64 * 1024); var total = 0L
        while (true) {
            val n = read(buf); if (n < 0) break
            total += n
            if (total > max) throw ImportError("Not a Backup", "This file is too big to be an mi. Edits backup.")
            out.write(buf, 0, n)
        }
    }
}
