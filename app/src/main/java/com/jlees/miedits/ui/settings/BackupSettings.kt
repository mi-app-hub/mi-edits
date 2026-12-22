// Settings › Backup & Reset: projects, recordings and settings to one .mieditsdata file and back, the default settings, or
// everything wiped.
package com.jlees.miedits.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.data.DataTransfer
import com.jlees.miedits.data.ImportError
import com.jlees.miedits.ui.common.Notices
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

fun backupSection(vm: EditsViewModel) = SettingsSection("data", "Backup & Reset", "save", "Back up, restore, reset", listOf(
    SettingsHeading("Backup"),
    SettingsRow("Back Up", "export backup save file projects recordings settings") { BackupItem(vm) },
    SettingsRow("Restore", "import restore load backup file") { RestoreItem(vm) },
    SettingsHeading("Reset"),
    SettingsRow("Reset All Settings", "defaults reset settings") {
        Item("restart_alt", "Reset All Settings", "Back to defaults; your projects are kept", danger = true, onClick = {
            vm.ask = Ask.Alert("Reset All Settings?", "Every setting goes back to its default. Your projects stay as they are.", "Reset", destructive = true) { vm.resetSettings() }
        })
    },
    SettingsRow("Wipe All Data", "erase delete everything wipe") { WipeItem(vm) },
))

@Composable
private fun WipeItem(vm: EditsViewModel) {
    val activity = androidx.activity.compose.LocalActivity.current
    Item("delete", "Wipe All Data", "Delete every project, recording and setting", danger = true, onClick = {
        vm.ask = Ask.Alert(
            "Wipe mi. Edits?",
            "Every project, recording and setting will be deleted for good, and mi. Edits will start again as if just installed. Your own media files stay where they are. This can't be undone.",
            "Wipe App", destructive = true,
        ) { activity?.let { vm.wipeAll(it) } }
    })
}

@Composable
private fun BackupItem(vm: EditsViewModel) {
    val ctx = LocalContext.current
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val b = vm.backup()
        // (in the app's scope, a notice first: leaving Settings or turning the phone mid-way lost it without a word)
        Notices.show("Backing up…")
        vm.viewModelScope.launch {
            val err = withContext(Dispatchers.IO) { runCatching { DataTransfer.exportTo(ctx.applicationContext, uri, b) }.exceptionOrNull() }
            Notices.show(if (err == null) "Saved backup" else "Couldn't save the backup", done = err == null)
        }
    }
    Item("upload", "Back Up", "Save your projects, recordings and settings to a file", onClick = { saver.launch("mi-edits-${LocalDate.now()}.mieditsdata") })
}

@Composable
private fun RestoreItem(vm: EditsViewModel) {
    val ctx = LocalContext.current
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        Notices.show("Reading the backup…")
        vm.viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { DataTransfer.import(ctx.applicationContext, uri) } }
                .onSuccess { b ->
                    val n = b.projects.size
                    // its media are unpacked already: cancelling lets them go again
                    vm.ask = Ask.Alert("Restore Backup?", "This replaces your settings and adds ${if (n == 1) "1 project" else "$n projects"}. Projects you already have stay as they are.", "Restore", onCancel = { vm.cleanMedia() }) { vm.restore(b) }
                }
                .onFailure { e -> vm.ask = Ask.Alert((e as? ImportError)?.title ?: "Couldn't Restore", (e as? ImportError)?.message ?: "This file couldn't be read.") }
        }
    }
    Item("download", "Restore", "Add the projects and settings from a backup file", onClick = { opener.launch(arrayOf("*/*")) })
}
