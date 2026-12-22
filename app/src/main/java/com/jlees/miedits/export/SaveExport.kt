// Saving a finished file where the person chose: the gallery (Movies, Music or Pictures, in "mi. Edits"), a folder they
// picked, or a file they named. Used by video and audio exports (ExportService), photo exports and conversions. When
// saving fails part-way, what was started is removed (no empty file in the folder, no hidden one in the gallery).
package com.jlees.miedits.export

import com.jlees.miedits.data.saveTo as saveToFor
import com.jlees.miedits.data.saveFolder as folderFor
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.jlees.miedits.BuildConfig
import java.io.File

/** [takenAt]: the date (ms) the gallery files it under, when it isn't now (an edited copy keeping its original's). */
fun Context.saveExport(file: File, mime: String, to: Destination, takenAt: Long? = null): Uri? {
    var made: Uri? = null
    return runCatching { saveTo(file, mime, to, takenAt) { made = it } }.onFailure {
        if (BuildConfig.DEBUG) android.util.Log.w("mi-edits", "save failed", it)
        made?.let { t -> runCatching { if (to == Destination.Gallery) contentResolver.delete(t, null, null) else DocumentsContract.deleteDocument(contentResolver, t) } }
    }.getOrNull()
}

/**
 * Nothing was saved (the export or conversion failed, or was cancelled, before it got here): a file the person named
 * was already made, empty, by Android's Save dialog, and goes too.
 */
fun Context.discardUnsaved(to: Destination) { if (to is Destination.File) runCatching { DocumentsContract.deleteDocument(contentResolver, to.uri) } }

private fun Context.saveTo(file: File, mime: String, to: Destination, takenAt: Long?, onMade: (Uri) -> Unit): Uri {
    // (never an empty file: one was published to Movies as a video with nothing in it, which no app could show or play,
    // the Gallery audit 2026-12-21; nothing is made, and the export says it couldn't save)
    check(file.length() > 0) { "nothing to save" }
    val target: Uri = when (to) {
        is Destination.File -> to.uri
        is Destination.Folder -> DocumentsContract.createDocument(contentResolver, DocumentsContract.buildDocumentUriUsingTree(to.tree, DocumentsContract.getTreeDocumentId(to.tree)), mime, file.name)!!
        Destination.Gallery -> {
            // Android 10+: the shared Movies, Music, Pictures or Downloads folder, in "mi. Edits", without any permission.
            // (Android 8 and 9 never get here: they're asked where to save, see EditsViewModel.destination)
            if (android.os.Build.VERSION.SDK_INT < 29) throw IllegalStateException("the gallery needs Android 10")
            val (collection, folder) = when {
                mime.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
                mime.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
                mime.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
                // documents, data and archives (conversions): Downloads
                else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/mi. Edits")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                takenAt?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
            }
            contentResolver.insert(collection, values)!!
        }
    }
    onMade(target)
    contentResolver.openOutputStream(target, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
    if (to == Destination.Gallery) contentResolver.update(target, ContentValues().apply {
        put(MediaStore.MediaColumns.IS_PENDING, 0)
        takenAt?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
    }, null, null)
    return target
}

/**
 * Where an export of [kind] goes, as Settings say: the gallery, the folder picked, or null to ask (Android's Save
 * dialog). Android 8 and 9 always ask: saving to the gallery there needs a storage permission mi. Edits doesn't ask
 * for. A rule, here with saving (it was the view model's, untested; the structure audit 2026-12-21). Pure.
 */
fun destinationFor(s: com.jlees.miedits.data.Settings, kind: com.jlees.miedits.data.ExportKind, sdk: Int = android.os.Build.VERSION.SDK_INT): Destination? = when {
    s.saveToFor(kind) == com.jlees.miedits.data.SaveTo.ASK || sdk < 29 -> null
    s.saveToFor(kind) == com.jlees.miedits.data.SaveTo.FOLDER -> s.folderFor(kind)?.let { Destination.Folder(android.net.Uri.parse(it)) }
    else -> Destination.Gallery
}

/** The date [p]'s export carries: its Gallery original's (Edited Copies Dated › When Taken), or null for now. Pure. */
fun exportDateOf(s: com.jlees.miedits.data.Settings, p: com.jlees.miedits.projects.Project): Long? =
    p.originalTakenAt?.takeIf { s.editedDate == com.jlees.miedits.data.EditedDate.TAKEN }
