// Backup and restore: one .mieditsdata file, a zip holding data.json ({settings, projects}) and media/ (the recordings
// and copies mi. Edits keeps itself, which projects use). Your own media files aren't in it: projects point at them,
// and on another phone a clip whose file isn't there shows as missing until it's relinked. No cloud, no account. Unknown
// keys are ignored, so an older app reads a newer backup.
package com.jlees.miedits.data

import android.content.Context
import android.net.Uri
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.mediaUris
import com.jlees.miedits.projects.mapUris
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ImportError(val title: String, message: String) : Exception(message)

/**
 * What a backup holds. [looks] (the saved-looks list) and [cubes] (imported tables) are read with it but only kept when
 * the restore is confirmed ([com.jlees.miedits.EditsViewModel.restore]): Cancel leaves your looks as they were.
 */
@Serializable
class Backup(
    val settings: Settings = Settings(), val projects: List<Project> = emptyList(),
    /** The home page's folders (the projects say which they're in). */
    val folders: List<com.jlees.miedits.projects.Folder> = emptyList(),
    @kotlinx.serialization.Transient val looks: String? = null,
    @kotlinx.serialization.Transient val cubes: Map<String, ByteArray> = emptyMap(),
    /** Projects this version can't read (a newer one's, kept as they were): carried into a backup made here untouched; read from one, how many are left out. */
    @kotlinx.serialization.Transient val unreadable: List<kotlinx.serialization.json.JsonElement> = emptyList(),
)

/**
 * A backup's data.json: its projects, those this version can't read among them as they were (left out, a backup made
 * after going back a version lost them without a word, the audit 2026-12-21).
 */
internal fun Backup.dataJson(): kotlinx.serialization.json.JsonObject {
    val o = json.encodeToJsonElement(Backup.serializer(), this) as kotlinx.serialization.json.JsonObject
    if (unreadable.isEmpty()) return o
    val ps = (o["projects"] as? kotlinx.serialization.json.JsonArray).orEmpty()
    return kotlinx.serialization.json.JsonObject(o + ("projects" to kotlinx.serialization.json.JsonArray(ps + unreadable)))
}

/**
 * The file [u] links to if it's one of mi. Edits' own media (in [ownDir] itself, its real path compared: a link with
 * ".." in it passed a plain "starts with" and could have put other private files in a backup; the privacy audit
 * 2026-12-21), else null.
 */
internal fun ownMedia(u: String, ownDir: File): File? {
    val path = Uri.parse(u).takeIf { it.scheme == "file" }?.path ?: return null
    val f = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
    return f.takeIf { it.parentFile == runCatching { ownDir.canonicalFile }.getOrNull() }
}

/** Every `file://` link anywhere in [e] (an unreadable project's media, found without knowing its shape). */
internal fun fileLinks(e: kotlinx.serialization.json.JsonElement): Set<String> = when (e) {
    is kotlinx.serialization.json.JsonArray -> e.flatMap { fileLinks(it) }.toSet()
    is kotlinx.serialization.json.JsonObject -> e.values.flatMap { fileLinks(it) }.toSet()
    is kotlinx.serialization.json.JsonPrimitive -> if (e.isString && e.content.startsWith("file://")) setOf(e.content) else emptySet()
    else -> emptySet()
}

/** A backup's settings in place of [current], except what belongs to this phone (the picked folder, what was asked). */
fun Settings.importedOver(current: Settings) = copy(
    saveFolder = current.saveFolder, saveTo = if (saveTo == SaveTo.FOLDER) current.saveTo else saveTo,
    audioFolder = current.audioFolder, audioSaveTo = if (audioSaveTo == SaveTo.FOLDER) current.audioSaveTo else audioSaveTo,
    photoFolder = current.photoFolder, photoSaveTo = if (photoSaveTo == SaveTo.FOLDER) current.photoSaveTo else photoSaveTo,
    notifyAsked = current.notifyAsked, lastUpdateCheck = current.lastUpdateCheck, lastSeenVersion = current.lastSeenVersion, walkthroughSeen = current.walkthroughSeen,
    // (a note seen on this phone stays seen: a backup from before it showed it again, the audit 2026-12-20)
    spotEditsNoted = current.spotEditsNoted || spotEditsNoted,
).sanitized().migrated()

/**
 * A file a restored project points at ([u]): its own media always in this phone's media folder ([dir]), found or not
 * (then it shows as missing, to Relink). A backup is a file from anywhere: kept as it was, a project in one could point
 * at any path on the phone, the app's own private files included (the audit 2026-12-20). Other links stay as they are.
 */
fun restoredUri(u: String, dir: File): String {
    val path = Uri.parse(u).takeIf { it.scheme == "file" }?.path ?: return u
    return Uri.fromFile(File(dir, File(path).name)).toString()
}

object DataTransfer {
    fun exportTo(ctx: Context, uri: Uri, backup: Backup) {
        ctx.contentResolver.openOutputStream(uri)?.use { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("data.json")); zip.write(backup.dataJson().toString().toByteArray()); zip.closeEntry()
                // mi. Edits' own files the projects use (recordings, copies)
                val own = MediaFiles.ownDir(ctx)
                (backup.projects.flatMap { it.mediaUris() } + backup.unreadable.flatMap { fileLinks(it) }).toSet()
                    .mapNotNull { u -> ownMedia(u, own) }
                    .filter { it.exists() }
                    .forEach { f -> zip.putNextEntry(ZipEntry("media/${f.name}")); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
                // your looks: the list, and each imported .cube file
                com.jlees.miedits.effects.Looks.files(ctx).filter { it.isFile }
                    .forEach { f -> zip.putNextEntry(ZipEntry("looks/${f.name}")); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
            }
        } ?: throw ImportError("Couldn't Save", "The file couldn't be opened.")
    }

    /**
     * Reads a .mieditsdata file. Its media go into mi. Edits' own folder straight away (their names are unique), and
     * the projects are pointed at them there.
     */
    fun import(ctx: Context, uri: Uri): Backup {
        var raw: ByteArray? = null
        var looks: String? = null
        val cubes = HashMap<String, ByteArray>()
        val dir = MediaFiles.ownDir(ctx)
        MediaFiles.startUnpacking()
        try { ctx.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name.substringAfterLast('/')
                    when {
                        e.name == "data.json" -> raw = java.io.ByteArrayOutputStream().also { zip.copyCapped(it, MAX_DATA) }.toByteArray()
                        // only plain names: never a path that could climb out of the media folder
                        e.name.startsWith("media/") && name.isNotEmpty() && !name.startsWith(".") && name == e.name.removePrefix("media/") -> {
                            // a file already here is the same one (own names are unique): never written over, so a backup
                            // that fails partway can't take a recording you have. New ones land whole or not at all.
                            val f = File(dir, name)
                            if (!f.exists()) {
                                val tmp = File(dir, ".$name.part")
                                runCatching { tmp.writeSynced { zip.copyCapped(it, MAX_MEDIA) }; if (!tmp.renameTo(f)) throw java.io.IOException("couldn't keep $name") }
                                    .onFailure { tmp.delete(); throw it }
                            }
                        }
                        // looks: the list and each imported table, kept for when the restore is confirmed
                        e.name.startsWith("looks/") && name.isNotEmpty() && !name.startsWith(".") && name == e.name.removePrefix("looks/") -> {
                            val bytes = java.io.ByteArrayOutputStream().also { zip.copyCapped(it, MAX_DATA) }.toByteArray()
                            if (name == "looks.json") looks = String(bytes)
                            else if (name.endsWith(".cube")) cubes[name] = bytes
                        }
                    }
                }
            }
        } } finally { MediaFiles.unpacking.decrementAndGet() }
        val data = raw ?: throw ImportError("Not a Backup", "Choose a file exported from mi. Edits.")
        val obj = runCatching { json.parseToJsonElement(String(data)).jsonObject }.getOrNull()
            ?: throw ImportError("Not a Backup", "This file doesn't hold mi. Edits data.")
        // (its projects read one by one and brought up to today's, as the projects file is: one it can't read never
        // stops the rest coming in)
        val b = runCatching { json.decodeFromJsonElement<Backup>(kotlinx.serialization.json.JsonObject(obj - "projects")) }.getOrNull() ?: throw ImportError("Not a Backup", "This file doesn't hold mi. Edits data.")
        val (read, cant) = com.jlees.miedits.projects.readProjects(obj["projects"])
        // its own media now live in this phone's folder
        val projects = read.map { p -> p.mapUris { restoredUri(it, dir) } }
        return Backup(b.settings.sanitized().migrated(), projects, b.folders, looks, cubes, unreadable = cant)
    }

    // a backup is a file from anywhere: what's in it is read only up to sizes no real one comes near
    private const val MAX_DATA = 64L shl 20    // 64 MB of projects
    private const val MAX_MEDIA = 4L shl 30    // 4 GB a recording or copy

    /** This entry into [out], "Not a Backup" past [max] bytes (a damaged or deliberately huge file). */
    private fun java.io.InputStream.copyCapped(out: java.io.OutputStream, max: Long) =
        copyCapped(out, max) { ImportError("Not a Backup", "This file is too big to be an mi. Edits backup.") }
}
