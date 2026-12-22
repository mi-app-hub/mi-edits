// Settings › Photo Tools: the models the photo tools run on the phone (Select Subject, Erase, Isolate, Enhance, Fill
// Border, Find Objects; photo/Models.kt). Each one:
// whether it's here and how big, with Download, Update or Delete; then a check for newer ones now, and Delete All.
// Uninstalling mi. Edits (or Wipe All Data) deletes them too: they're only in its private storage, never backed up.
package com.jlees.miedits.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import android.text.format.Formatter
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.Ask
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.photo.AiModel
import com.jlees.miedits.photo.Models
import com.jlees.miedits.photo.downloadModels
import com.jlees.miedits.ui.common.LocalUi
import com.jlees.miedits.ui.common.Notices
import com.jlees.miedits.ui.common.Txt
import kotlinx.coroutines.launch

// (every tool that runs a model is found here: Isolate, Fill Border and Find Objects use these too; the usability audit 2026-12-21)
fun photoToolsSection(vm: EditsViewModel) = SettingsSection("models", "Photo Tools", "auto_awesome", "Select Subject, Erase, Enhance, Fill Border",
    listOf(SettingsHeading("Models")) +
    Models.ALL.map { m -> SettingsRow(m.tool, "model download delete ai photo ${m.tool.lowercase()} isolate fill border find objects storage") { ModelItem(vm, m) } } + listOf(
        SettingsHeading("Manage"),
        SettingsRow("Check Models", "update check models newer") { CheckItem(vm) },
        SettingsRow("Delete All Models", "delete remove models storage space free") { DeleteAllItem(vm) },
    ),
)


@Composable
private fun ModelItem(vm: EditsViewModel, m: AiModel) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    // (read off the main thread, once per change: its files and the models list were read and parsed at every
    // recomposition, a dozen times a refresh; the speed audit 2026-12-21. What was read last shows meanwhile)
    // (nothing said till it's read: "Not downloaded" and Download showed for a moment on a model that's here)
    val read by androidx.compose.runtime.produceState(seenRows[m.id], Models.changed) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { modelRow(ctx, m) }.also { seenRows[m.id] = it }
    }
    val row = read ?: ModelRow()
    val here = row.here
    val update = row.update
    val coming = m.id in Models.downloading
    val subtitle = when {
        read == null -> null
        coming -> "Downloading…"
        update -> "Newer model available · ${Formatter.formatShortFileSize(ctx, row.bytes)}"
        here -> "On this phone · ${Formatter.formatShortFileSize(ctx, row.onPhone)}"
        row.bytes > 0 -> "Not downloaded · ${Formatter.formatShortFileSize(ctx, row.bytes)}"
        else -> "Not downloaded"
    }
    val action = when { update -> "Update"; here -> "Delete"; else -> "Download" }
    fun act() = when {
        coming -> {}
        update || !here -> vm.downloadModels(ctx, m.tool, listOf(m), update = update)
        else -> vm.ask = Ask.Alert(
            "Delete the ${m.tool} Model?",
            "It frees ${Formatter.formatShortFileSize(ctx, row.onPhone)}. ${m.tool} downloads it again the next time you use it.",
            "Delete", destructive = true,
        ) { m.delete(ctx); Notices.show("${m.tool}'s model deleted", done = true) }
    }
    Item(m.icon, m.tool, subtitle, onClick = { if (read != null) act() }, trailing = {
        if (!coming && read != null) com.jlees.miedits.ui.common.SoftButton(onClick = ::act) { Txt(action, 14f, if (action == "Delete") ui.cs.error else ui.cs.primary, ui.semibold) }
    })
}

@Composable
private fun CheckItem(vm: EditsViewModel) {
    val ctx = LocalContext.current
    Item("history", "Check Models", "Looks at mi. Edits' GitHub for better versions of the models you have", onClick = {
        vm.viewModelScope.launch {
            Notices.show("Checking…")
            if (Models.fetch(ctx) == null) return@launch Notices.show("Couldn't check. Check your connection and try again")
            val newer = Models.ALL.filter { it.ready(ctx) && !it.upToDate(ctx) }
            Notices.show(if (Models.ALL.none { it.ready(ctx) }) "None are downloaded yet: each comes the first time you use its tool" else if (newer.isEmpty()) "Your models are up to date" else "Newer models for ${newer.joinToString(", ") { it.tool }}: tap Update", done = newer.isEmpty())
        }
    })
}

@Composable
private fun DeleteAllItem(vm: EditsViewModel) {
    val ctx = LocalContext.current
    val read by androidx.compose.runtime.produceState(seenRows.takeIf { it.size == Models.ALL.size }?.values?.sumOf { it.onPhone }, Models.changed) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Models.ALL.sumOf { it.onPhone(ctx) } }
    }
    val total = read ?: 0L
    Item("delete_forever", "Delete All Models", if (read == null) null else if (total > 0) "Frees ${Formatter.formatShortFileSize(ctx, total)}; each downloads again when you next use its tool" else "None are on this phone", danger = true,
        onClick = if (total == 0L) null else ({
            vm.ask = Ask.Alert("Delete All Models?", "This frees ${Formatter.formatShortFileSize(ctx, total)}. Each downloads again the next time you use its tool.", "Delete All", destructive = true) {
                Models.ALL.filter { it.id !in Models.downloading }.forEach { it.delete(ctx) } // (one coming finishes)
                Notices.show("Models deleted", done = true)
            }
        }))
}

/** What a model's row shows: on the phone, a newer one offered, its download's size, what it takes up here. */
internal data class ModelRow(val here: Boolean = false, val update: Boolean = false, val bytes: Long = 0, val onPhone: Long = 0)
internal fun modelRow(ctx: android.content.Context, m: AiModel): ModelRow {
    val here = m.ready(ctx)
    return ModelRow(here, here && !m.upToDate(ctx), m.bytes(ctx), m.onPhone(ctx))
}
/** The rows as last read, shown at once when the page opens again while they're read afresh. */
private val seenRows = HashMap<String, ModelRow>()
