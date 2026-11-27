// Settings › Projects: how projects show on the home page, and where their media lives (copied in, and how much).
package com.jlees.miedits.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.data.Settings
import com.jlees.miedits.media.MediaFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun projectsSection(vm: EditsViewModel): SettingsSection {
    val s = vm.settings
    fun set(f: Settings.() -> Settings) = vm.updateSettings(f)
    return SettingsSection("projects", "Projects", "movie", "How projects appear and keep their media", listOf(
        SettingsHeading("Home"),
        SettingsRow("Layout", "grid list cards rows view thumbnails") { ChoiceItem("grid_view", "Layout", null, s.layout) { set { copy(layout = it) } } },
        SettingsHeading("Media"),
        SettingsRow("Copy Media", "copy files import storage space original moved deleted missing relink") {
            SwitchItem("content_copy", "Copy Media", "Keep a copy of every added file, so projects work even if the original is moved", s.copyMedia) { set { copy(copyMedia = it) } }
        },
        SettingsRow("Kept Media", "storage space size copies recordings files media folder") { KeptMediaItem() },
    ))
}

/** How much space mi. Edits' own copies and recordings take (they go when no project uses them any more). */
@Composable
private fun KeptMediaItem() {
    val ctx = LocalContext.current
    val bytes by produceState<Long?>(null) { value = withContext(Dispatchers.IO) { MediaFiles.ownSize(ctx) } }
    val what = when (val b = bytes) {
        null -> "Copies and recordings"
        0L -> "No copies or recordings yet"
        else -> "Copies and recordings use ${android.text.format.Formatter.formatShortFileSize(ctx, b)}"
    }
    Item("folder", "Kept Media", what)
}
