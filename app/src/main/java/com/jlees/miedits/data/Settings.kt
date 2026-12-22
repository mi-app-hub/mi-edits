// The user's settings (saved as settings.json) and the choices they offer. Each choice is an enum saved under a fixed
// text value (@SerialName), so settings load unchanged across versions; an unknown value falls back to the default
// (Store's Json has coerceInputValues).
package com.jlees.miedits.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer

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

/** Which page the home opens on. */
@Serializable enum class HomeView(override val label: String) : Choice {
    @SerialName("projects") PROJECTS("Projects"), @SerialName("gallery") GALLERY("Gallery")
}

/** How big the Gallery's tiles are: [columns] across. */
@Serializable enum class GalleryGrid(override val label: String, val columns: Int) : Choice {
    @SerialName("large") LARGE("Large", 3), @SerialName("medium") MEDIUM("Medium", 4), @SerialName("small") SMALL("Small", 5)
}

/** How a photo or video edited from the Gallery is dated when it's exported: as the original was taken, or then. */
@Serializable enum class EditedDate(override val label: String) : Choice {
    @SerialName("taken") TAKEN("When Taken"), @SerialName("exported") EXPORTED("When Exported")
}

/** Where long text pans (Look & Feel › Pan Overflowed Text); everywhere else it ends in "…". */
@Serializable enum class PanArea(override val label: String, val icon: String) : Choice {
    @SerialName("settings") SETTINGS("Settings", "settings"),
    @SerialName("projects") PROJECTS("Projects", "movie"),
    @SerialName("trash") DELETED("Recently Deleted", "delete"),
}

/**
 * [Settings.panAreas], read leniently: a place a newer version added is left out, never the whole settings file (every
 * setting reset) or a newer backup ("Not a Backup") lost over it (coerceInputValues doesn't reach into a set; the
 * audit 2026-12-21).
 */
internal object PanAreas : kotlinx.serialization.KSerializer<Set<PanArea>> {
    private val names = kotlinx.serialization.builtins.ListSerializer(String.serializer())
    private fun nameOf(a: PanArea) = PanArea.serializer().descriptor.getElementName(a.ordinal)
    override val descriptor = names.descriptor
    override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: Set<PanArea>) = names.serialize(encoder, value.map(::nameOf))
    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder) =
        names.deserialize(decoder).mapNotNull { n: String -> PanArea.entries.firstOrNull { nameOf(it) == n } }.toSet()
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

/** What an export is, for where it's saved (Settings › Export has a Save To for each). */
enum class ExportKind(val label: String, val where: String) {
    VIDEO("Videos", "Movies"), AUDIO("Audio", "Music"), PHOTO("Photos", "Pictures"),
}

/** How mi. Edits' icon looks on the home screen: the family's near-black, or a light grey (Look & Feel › App Icon). */
@Serializable enum class AppIconStyle(override val label: String) : Choice { @SerialName("dark") DARK("Dark"), @SerialName("light") LIGHT("Light") }

@Serializable
data class Settings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    /** Dark theme on true black (OLED screens): backgrounds black, cards a hair lighter. */
    val pureBlack: Boolean = false,
    /** mi. Edits' magenta by default, its icon's colour. */
    val accentColor: String = com.jlees.miedits.logic.EDITS_MAGENTA,
    /** The launcher icon's look; MainActivity switches the launcher entry to match. */
    val appIcon: AppIconStyle = AppIconStyle.DARK,
    val hapticFeedback: Boolean = true,
    val cornerRadius: Int = 28, // 0 | 12 | 28
    val uiPadding: Spacing = Spacing.NORMAL,
    val listStyle: ListStyle = ListStyle.TABLE,
    /** Look & Feel › Pan Overflowed Text, and where: Settings to begin with. */
    val panLongText: Boolean = false,
    @kotlinx.serialization.Serializable(with = PanAreas::class) val panAreas: Set<PanArea> = setOf(PanArea.SETTINGS),
    val fontScale: Float = 1f,
    val font: AppFont = AppFont.STANDARD,
    val showStatusBar: Boolean = true,
    // ---- Projects
    val layout: ProjectsLayout = ProjectsLayout.GRID,
    /** Settings › Projects › Opens To: the home's first page. */
    val homeView: HomeView = HomeView.PROJECTS,
    /** Settings › Projects › Gallery Grid (pinching the Gallery changes it too). */
    val galleryGrid: GalleryGrid = GalleryGrid.LARGE,
    /** Settings › Recently Deleted › Keep Deleted Projects. */
    val keepDeleted: KeepDeleted = KeepDeleted.MONTH,
    // ---- Export
    val saveTo: SaveTo = SaveTo.GALLERY,
    /** The folder picked for Save To › Folder (a tree URI); this phone's only, so not carried over by a backup. */
    val saveFolder: String? = null,
    /** Where audio and photos go; null: wherever videos go (as everything did before each had its own). */
    val audioSaveTo: SaveTo? = null,
    val audioFolder: String? = null,
    val photoSaveTo: SaveTo? = null,
    val photoFolder: String? = null,
    /** Settings › Export › Edited Copies Dated (only projects made from a Gallery item have an original date). */
    val editedDate: EditedDate = EditedDate.TAKEN,
    // ---- Gestures
    /** Holding the home Pill opens search. */
    val longPressSearch: Boolean = true,
    /** A two-finger tap in an editor undoes. */
    val twoFingerUndo: Boolean = true,
    /** Settings › Performance: the graphics chip and every core for the heavy work (logic/Performance.kt). */
    val highPerformance: Boolean = true,
    /** Settings › Export › Delete After Export: a project goes to Recently Deleted once it's exported (EditsViewModel.exported). */
    val deleteAfterExport: Boolean = false,
    /** Not a setting you see: when the automatic update check last found nothing new (ms); see update/Updates. */
    val lastUpdateCheck: Long = 0,
    /** Not a setting you see: the version code whose What's New was last shown (update/WhatsNew; 0: none yet). */
    val lastSeenVersion: Int = 0,
    /** Not a setting you see: Android 13+ was asked (once) to let exports show their progress notification. */
    val notifyAsked: Boolean = false,
    /** Not a setting you see: the video editor's timeline height (dp), as its divider was last dragged; 0 the default. */
    val editorTimelineDp: Int = 0,
    /** Not a setting you see: the audio editor's overview height (dp), as its divider was last dragged; 0 the default. */
    val audioOverviewDp: Int = 0,
    /** Not a setting you see: the walkthrough was shown (or skipped). */
    val walkthroughSeen: Boolean = false,
    /** Not a setting you see: Spot Edits' note (an advanced part, being made friendlier) was shown, the first time it opened. */
    val spotEditsNoted: Boolean = false,
    /** Bumped when a default changes for existing installs; see [migrated]. */
    val settingsVersion: Int = SETTINGS_VERSION,
) {
    /** Load-time repair of values no screen could set (a hand-edited or damaged file). */
    fun sanitized() = copy(
        cornerRadius = cornerRadius.takeIf { it in listOf(0, 12, 28) } ?: 28,
        fontScale = fontScale.coerceIn(0.8f, 1.2f),
        saveTo = if (saveTo == SaveTo.FOLDER && saveFolder == null) SaveTo.GALLERY else saveTo,
        audioSaveTo = audioSaveTo.takeUnless { it == SaveTo.FOLDER && audioFolder == null },
        photoSaveTo = photoSaveTo.takeUnless { it == SaveTo.FOLDER && photoFolder == null },
    )
}

/** Where a [kind] of export goes, and the folder for Save To › Folder. */
fun Settings.saveTo(kind: ExportKind): SaveTo = when (kind) { ExportKind.VIDEO -> saveTo; ExportKind.AUDIO -> audioSaveTo ?: saveTo; ExportKind.PHOTO -> photoSaveTo ?: saveTo }
fun Settings.saveFolder(kind: ExportKind): String? = when {
    kind == ExportKind.AUDIO && audioSaveTo != null -> audioFolder
    kind == ExportKind.PHOTO && photoSaveTo != null -> photoFolder
    else -> saveFolder
}
/** [kind]'s Save To set to [to] (and [folder], for a folder). */
fun Settings.withSaveTo(kind: ExportKind, to: SaveTo, folder: String? = saveFolder(kind)): Settings = when (kind) {
    ExportKind.VIDEO -> copy(saveTo = to, saveFolder = folder)
    ExportKind.AUDIO -> copy(audioSaveTo = to, audioFolder = folder)
    ExportKind.PHOTO -> copy(photoSaveTo = to, photoFolder = folder)
}

/** Whether long text pans in [area] (Pan Overflowed Text on, and that place picked). */
fun Settings.pans(area: PanArea) = panLongText && area in panAreas

/**
 * Settings › Reset: back to the defaults, keeping the state you never see that belongs to this phone and its history
 * (what was shown and asked, when updates were checked). A rule of its own, tested (it was inline in the view model,
 * the structure audit 2026-12-21); a new hidden field that should outlive Reset goes here.
 */
fun Settings.reset() = Settings(
    walkthroughSeen = walkthroughSeen, spotEditsNoted = spotEditsNoted, notifyAsked = notifyAsked,
    lastUpdateCheck = lastUpdateCheck, lastSeenVersion = lastSeenVersion,
)

/** The settings' version now; saved settings below it go through [migrated]. */
const val SETTINGS_VERSION = 1

/** Defaults changed for existing installs, one step per version (none yet). */
fun Settings.migrated(): Settings = this
