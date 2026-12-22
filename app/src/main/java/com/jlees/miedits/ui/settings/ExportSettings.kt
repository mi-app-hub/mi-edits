// Settings › Export: where finished exports are saved, for videos, audio and photos each (the gallery's mi. Edits
// folders, a picked folder, or asked).
package com.jlees.miedits.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.data.ExportKind
import com.jlees.miedits.data.SaveTo
import com.jlees.miedits.data.saveFolder
import com.jlees.miedits.data.saveTo
import com.jlees.miedits.data.withSaveTo
import com.jlees.miedits.ui.common.Notices

fun exportSection(vm: EditsViewModel) = SettingsSection("export", "Export", "ios_share", "How exports are saved", listOf(
    SettingsRow("Save Videos To", "save location folder gallery movies ask every time export destination video documents") { SaveToItem(vm, ExportKind.VIDEO) },
    SettingsRow("Save Audio To", "save location folder gallery music ask every time export destination audio sound") { SaveToItem(vm, ExportKind.AUDIO) },
    SettingsRow("Save Photos To", "save location folder gallery pictures ask every time export destination photo image frame") { SaveToItem(vm, ExportKind.PHOTO) },
    SettingsRow("Edited Copies Dated", "date timestamp time taken original exported gallery edit copy photo video metadata") {
        ChoiceItem("history", "Edited Copies Dated", "The date a photo or video edited from the Gallery is saved with", com.jlees.miedits.data.EditedDate.entries.map { it.name to it.label }, vm.settings.editedDate.name) { name ->
            vm.updateSettings { copy(editedDate = com.jlees.miedits.data.EditedDate.valueOf(name)) }
        }
    },
    SettingsRow("Delete After Export", "delete remove project after export saved finished clean up recently deleted auto automatic") {
        SwitchItem("delete", "Delete After Export", "Move a project to Recently Deleted once it's exported", vm.settings.deleteAfterExport) { on -> vm.updateSettings { copy(deleteAfterExport = on) } }
    },
))

/** Where one kind of export goes: the gallery, a folder you pick (the system's folder picker), or asked each time. */
@Composable
private fun SaveToItem(vm: EditsViewModel, kind: ExportKind) {
    val ctx = LocalContext.current
    val s = vm.settings
    val title = "Save ${kind.label} To"
    val icon = when (kind) { ExportKind.VIDEO -> "movie"; ExportKind.AUDIO -> "music_note"; ExportKind.PHOTO -> "photo" }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        // a folder whose app won't let it be kept: said, rather than a crash
        if (runCatching { ctx.contentResolver.takePersistableUriPermission(tree, flags) }.isFailure) return@rememberLauncherForActivityResult Notices.show("Couldn't use that folder", long = true)
        // the folder picked before, if nothing else uses it any more: let go (Android keeps only so many)
        val old = s.saveFolder(kind)
        vm.updateSettings { withSaveTo(kind, SaveTo.FOLDER, tree.toString()) }
        if (old != null && old != tree.toString() && ExportKind.entries.none { vm.settings.saveFolder(it) == old })
            runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags) }
    }
    // Android 8 and 9 always ask (saving to the gallery there needs a storage permission mi. Edits doesn't ask for)
    val oldAndroid = Build.VERSION.SDK_INT < 29
    val to = s.saveTo(kind)
    val subtitle = when {
        oldAndroid -> "You'll be asked where to save each one"
        to == SaveTo.GALLERY -> "${kind.where}, in a mi. Edits folder"
        to == SaveTo.FOLDER -> s.saveFolder(kind)?.let { folderName(it) } ?: "Pick a folder"
        else -> "You'll be asked where to save each one"
    }
    if (oldAndroid) Item(icon, title, subtitle)
    else ChoiceItem(icon, title, subtitle, SaveTo.entries.map { it.name to it.label }, to.name) { name ->
        when (SaveTo.valueOf(name)) {
            SaveTo.FOLDER -> picker.launch(s.saveFolder(kind)?.let { Uri.parse(it) })
            else -> vm.updateSettings { withSaveTo(kind, SaveTo.valueOf(name)) }
        }
    }
}

/** A picked folder's name, as its tree uri says it ("Download/Edits"). */
private fun folderName(tree: String): String = runCatching {
    DocumentsContract.getTreeDocumentId(Uri.parse(tree)).substringAfter(':').ifEmpty { "Internal storage" }
}.getOrDefault("Picked folder")
