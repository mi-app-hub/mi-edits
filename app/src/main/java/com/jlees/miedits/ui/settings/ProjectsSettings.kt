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
        SettingsRow("Opens To", "home start first page default projects gallery open") { ChoiceItem("apps", "Opens To", "The page the home shows first", s.homeView) { set { copy(homeView = it) } } },
        SettingsRow("Layout", "grid list cards rows view thumbnails") { ChoiceItem("grid_view", "Layout", null, s.layout) { set { copy(layout = it) } } },
        SettingsRow("Gallery Grid", "gallery grid size columns tiles thumbnails small medium large pinch") {
            ChoiceItem("image", "Gallery Grid", "How big the Gallery's photos are. Pinching the Gallery changes it too", s.galleryGrid) { set { copy(galleryGrid = it) } }
        },
        SettingsHeading("Media"),
        // (what was Copy Media, always on since 2026-12-15, was left an empty row that search still found: its words are here)
        SettingsRow("Kept Media", "storage space size copies copy recordings files media folder import original moved deleted missing relink") { KeptMediaItem() },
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
