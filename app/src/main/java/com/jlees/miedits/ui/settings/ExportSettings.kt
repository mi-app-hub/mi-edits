// Settings › Export: where finished exports are saved (the gallery's mi. Edits folders, a picked folder, or asked).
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
import com.jlees.miedits.data.SaveTo

fun exportSection(vm: EditsViewModel) = SettingsSection("export", "Export", "ios_share", "How exports are saved", listOf(
    SettingsRow("Save To", "save location folder gallery movies music ask every time export destination") { SaveToItem(vm) },
))

/** Save To: the gallery, a folder you pick (the system's folder picker), or asked each time. */
@Composable
private fun SaveToItem(vm: EditsViewModel) {
    val ctx = LocalContext.current
    val s = vm.settings
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        vm.updateSettings { copy(saveTo = SaveTo.FOLDER, saveFolder = tree.toString()) }
    }
    // Android 8 and 9 always ask (saving to the gallery there needs a storage permission mi. Edits doesn't ask for)
    val oldAndroid = Build.VERSION.SDK_INT < 29
    val subtitle = when {
        oldAndroid -> "You'll be asked where to save each export"
        s.saveTo == SaveTo.GALLERY -> "Movies, Music or Pictures, in a mi. Edits folder"
        s.saveTo == SaveTo.FOLDER -> s.saveFolder?.let { folderName(it) } ?: "Pick a folder"
        else -> "You'll be asked where to save each export"
    }
    if (oldAndroid) Item("folder_open", "Save To", subtitle)
    else ChoiceItem("folder_open", "Save To", subtitle, SaveTo.entries.map { it.name to it.label }, s.saveTo.name) { name ->
        when (SaveTo.valueOf(name)) {
            SaveTo.FOLDER -> picker.launch(s.saveFolder?.let { Uri.parse(it) })
            else -> vm.updateSettings { copy(saveTo = SaveTo.valueOf(name)) }
        }
    }
}

/** A picked folder's name, as its tree uri says it ("Download/Edits"). */
private fun folderName(tree: String): String = runCatching {
    DocumentsContract.getTreeDocumentId(Uri.parse(tree)).substringAfter(':').ifEmpty { "Internal storage" }
}.getOrDefault("Picked folder")
