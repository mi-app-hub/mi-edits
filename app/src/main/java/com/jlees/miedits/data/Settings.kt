// The user's settings (saved as settings.json) and the choices they offer. Each choice is an enum saved under a fixed
// text value (@SerialName), so settings load unchanged across versions; an unknown value falls back to the default
// (Store's Json has coerceInputValues).
package com.jlees.miedits.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A choice shown in Settings: its label there. */
interface Choice { val label: String }

@Serializable enum class ThemeMode(override val label: String) : Choice {
    @SerialName("light") LIGHT("Light"), @SerialName("dark") DARK("Dark"), @SerialName("system") SYSTEM("System")
}

/** Look & Feel › List Style: each row its own rounded card, or one table of rows. */
@Serializable enum class ListStyle(override val label: String) : Choice { @SerialName("cards") CARDS("Cards"), @SerialName("table") TABLE("Table") }

@Serializable enum class Spacing(override val label: String) : Choice {
    @SerialName("compact") COMPACT("Compact"), @SerialName("normal") NORMAL("Normal"), @SerialName("airy") AIRY("Airy")
}

/** The typeface for mi's own text: Google Sans Flex, its rounded variant, or the phone's own font. */
@Serializable enum class AppFont(override val label: String) : Choice {
    @SerialName("sans_flex") STANDARD("Standard"), @SerialName("rounded") ROUNDED("Rounded"), @SerialName("system") SYSTEM("System")
}

/** How the home page shows projects: a grid of thumbnails, or list rows. */
@Serializable enum class ProjectsLayout(override val label: String) : Choice {
    @SerialName("grid") GRID("Grid"), @SerialName("list") LIST("List")
}

/** Where long text pans (Look & Feel › Pan Overflowed Text); everywhere else it ends in "…". */
@Serializable enum class PanArea(override val label: String, val icon: String) : Choice {
    @SerialName("settings") SETTINGS("Settings", "settings"),
    @SerialName("projects") PROJECTS("Projects", "movie"),
    @SerialName("trash") DELETED("Recently Deleted", "delete"),
}

/**
 * How long Recently Deleted keeps a project before it's gone for good: the mi. standard's three. A saved "forever" (Until
 * Emptied, from before the standard's choices) reads as the longest, never cut down to the default.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable enum class KeepDeleted(override val label: String, val days: Int) : Choice {
    @SerialName("week") WEEK("1 Week", 7),
    @SerialName("month") MONTH("30 Days", 30),
    @SerialName("quarter") @kotlinx.serialization.json.JsonNames("forever") QUARTER("90 Days", 90),
}

/** Where exports are saved: the gallery's mi. Edits folders, a folder you picked, or asked each time. */
@Serializable enum class SaveTo(override val label: String) : Choice {
    @SerialName("gallery") GALLERY("Gallery"), @SerialName("folder") FOLDER("Folder"), @SerialName("ask") ASK("Ask Every Time"),
}

@Serializable
data class Settings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    /** Dark theme on true black (OLED screens): backgrounds black, cards a hair lighter. */
    val pureBlack: Boolean = false,
    /** mi. Edits' magenta by default, its icon's colour. */
    val accentColor: String = com.jlees.miedits.logic.EDITS_MAGENTA,
    val hapticFeedback: Boolean = true,
    val cornerRadius: Int = 28, // 0 | 12 | 28
    val uiPadding: Spacing = Spacing.NORMAL,
    val listStyle: ListStyle = ListStyle.TABLE,
    /** Look & Feel › Pan Overflowed Text, and where: Settings to begin with. */
    val panLongText: Boolean = false,
    val panAreas: Set<PanArea> = setOf(PanArea.SETTINGS),
    val fontScale: Float = 1f,
    val font: AppFont = AppFont.STANDARD,
    val showStatusBar: Boolean = true,
    val rotateScreen: Boolean = true,
    // ---- Projects
    val layout: ProjectsLayout = ProjectsLayout.GRID,
    /** Media added to a project is copied into the app instead of pointing at the original file. */
    val copyMedia: Boolean = false,
    /** Settings › Recently Deleted › Keep Deleted Projects. */
    val keepDeleted: KeepDeleted = KeepDeleted.MONTH,
    // ---- Export
    val saveTo: SaveTo = SaveTo.GALLERY,
    /** The folder picked for Save To › Folder (a tree URI); this phone's only, so not carried over by a backup. */
    val saveFolder: String? = null,
    // ---- Gestures
    /** Holding the home Pill opens search. */
    val longPressSearch: Boolean = true,
    /** A two-finger tap in an editor undoes. */
    val twoFingerUndo: Boolean = true,
    /** Not a setting you see: when the automatic update check last found nothing new (ms); see update/Updates. */
    val lastUpdateCheck: Long = 0,
    /** Not a setting you see: the version code whose What's New was last shown (update/WhatsNew; 0: none yet). */
    val lastSeenVersion: Int = 0,
    /** Not a setting you see: Android 13+ was asked (once) to let exports show their progress notification. */
    val notifyAsked: Boolean = false,
    /** Not a setting you see: the video editor's timeline height (dp), as its divider was last dragged; 0 the default. */
    val editorTimelineDp: Int = 0,
    /** Not a setting you see: the walkthrough was shown (or skipped). */
    val walkthroughSeen: Boolean = false,
    /** Not a setting you see: the editor's part of the walkthrough was shown (or skipped). */
    val editorTourSeen: Boolean = false,
    /** Bumped when a default changes for existing installs; see [migrated]. */
    val settingsVersion: Int = SETTINGS_VERSION,
) {
    /** Load-time repair of values no screen could set (a hand-edited or damaged file). */
    fun sanitized() = copy(
        cornerRadius = cornerRadius.takeIf { it in listOf(0, 12, 28) } ?: 28,
        fontScale = fontScale.coerceIn(0.8f, 1.2f),
        saveTo = if (saveTo == SaveTo.FOLDER && saveFolder == null) SaveTo.GALLERY else saveTo,
    )
}

/** Whether long text pans in [area] (Pan Overflowed Text on, and that place picked). */
fun Settings.pans(area: PanArea) = panLongText && area in panAreas

/** The settings' version now; saved settings below it go through [migrated]. */
const val SETTINGS_VERSION = 1

/** Defaults changed for existing installs, one step per version (none yet). */
fun Settings.migrated(): Settings = this
