package com.jlees.miedits

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.editor.ActionStrip
import com.jlees.miedits.editor.EditorPill
import com.jlees.miedits.editor.PillTool
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.jlees.miedits.editor.PanelAction
import com.jlees.miedits.editor.PanelHeader
import com.jlees.miedits.editor.backLabel
import com.jlees.miedits.editor.discardedTake
import com.jlees.miedits.effects.Mask
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.gallery.galleryEmpty
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.photo.BrushSettings
import com.jlees.miedits.photo.aiSweep
import com.jlees.miedits.photo.maskSpoken
import com.jlees.miedits.photo.tapMark
import com.jlees.miedits.projects.*
import com.jlees.miedits.export.saveExport
import com.jlees.miedits.ui.common.Notices
import com.jlees.miedits.ui.common.SheetMenuItem
import com.jlees.miedits.ui.common.SheetSearchPill
import com.jlees.miedits.ui.settings.searchSettings
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** The usability audit of 2026-12-21: each fix, failing without it. */
@RunWith(RobolectricTestRunner::class)
class UsabilityAuditTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val root = File("src/main/java/com/jlees/miedits").takeIf { it.exists() } ?: File("app/src/main/java/com/jlees/miedits")

    // U1: Discard mid-take sets the take aside behind an Undo, never straight to deletion
    @Test fun aDiscardedTakeCanBeUndone() {
        assertNull(discardedTake(null) {})
        val f = File.createTempFile("take", ".m4a")
        var kept: File? = null
        val undo = discardedTake(f) { kept = it }!!
        assertEquals("Recording discarded", undo.message); assertEquals("Undo", undo.action)
        assertTrue(f.exists()) // nothing deleted yet
        undo.undo(); assertEquals(f, kept)
        // gone meanwhile (the cleaner took it): Undo adds nothing missing
        kept = null; f.delete(); undo.undo(); assertNull(kept)
        assertFalse("the recorder doesn't tick on plain taps", File(root, "editor/Recorder.kt").readText().contains("haptics"))
    }

    // U2: an answer that came at once means Android didn't ask: the app's settings, not a dead end
    @Test fun aPermissionAndroidStoppedAskingForIsSpotted() {
        assertTrue(MediaFiles.answeredUnasked(askedAt = 1000, now = 1300))
        assertFalse(MediaFiles.answeredUnasked(askedAt = 1000, now = 4000))
    }

    // U4: the Export panel's button over another project's export names what it stops
    @Test fun theExportPanelsCancelSaysItStopsTheExport() {
        assertEquals("Cancel Export", com.jlees.miedits.editor.CANCEL_EXPORT)
    }

    // U5: deleting for good says what really goes: the copies and recordings kept in mi. Edits
    @Test fun deletingForGoodSaysRecordingsGo() {
        assertTrue(GONE_FOR_GOOD_MEDIA.contains("recordings"))
        for (f in listOf("deleted/RecentlyDeletedView.kt", "EditsViewModel.kt")) assertFalse(f, File(root, f).readText().contains("Your media files stay"))
    }

    // U6: no empty Copy Media row; its words find Kept Media
    @Test fun searchFindsKeptMediaNotAnEmptyRow() {
        val vm = EditsViewModel(ApplicationProvider.getApplicationContext())
        val section = com.jlees.miedits.ui.settings.projectsSection(vm)
        assertFalse(section.rows.any { it.label == "Copy Media" })
        assertEquals(listOf("Kept Media"), searchSettings(listOf(section), "relink").single().second.map { it.row.label })
    }

    // U3: portrait only (the user, 2026-12-21: the editors aren't laid out sideways, "not support it"); no Rotate Screen
    @Test fun theAppStaysUpright() {
        val manifest = File(root, "../../../../AndroidManifest.xml").readText()
        assertTrue(Regex("""android:name="\.MainActivity"[^>]*android:screenOrientation="portrait"""").containsMatchIn(manifest))
        val vm = EditsViewModel(ApplicationProvider.getApplicationContext())
        assertTrue(searchSettings(listOf(com.jlees.miedits.ui.settings.lookAndFeelSection(vm)), "rotate").isEmpty())
    }

    // U7: an empty page says why, and what to do
    @Test fun emptyPagesSayWhyAndWhatNext() {
        assertEquals(Empty("photo", "No Photo Projects", "Choose Show › All in the menu to see the rest"), homeEmpty("", Kind.PHOTO))
        assertEquals("Tap + to start one", homeEmpty("", null).hint)
        assertEquals("No Matches", homeEmpty("beach", Kind.VIDEO).title)
        assertEquals("No Videos", galleryEmpty("", true).title)
        assertEquals("No Photos", galleryEmpty("", false).title)
        assertEquals("No Photos or Videos", galleryEmpty("", null).title)
    }

    // U8: Back closes a sheet's ⋮ menu first, not the sheet
    @Test fun backClosesTheSheetMenuFirst() {
        var sheetBack = 0
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.addCallback(object : androidx.activity.OnBackPressedCallback(true) { override fun handleOnBackPressed() { sheetBack++ } }) }
        compose.setContent { Box { SheetSearchPill("", {}, menu = { close -> SheetMenuItem("restore", "Restore All") { close() } }) } }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onAllNodesWithText("Restore All").assertCountEquals(1)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onAllNodesWithText("Restore All").assertCountEquals(0)
        assertEquals(0, sheetBack)
    }

    // U10: a repair from the home page can be undone
    @Test fun aRepairFromHomeCanBeUndone() {
        val vm = EditsViewModel(ApplicationProvider.getApplicationContext())
        val p = Project("r", "R", Kind.VIDEO, clips = listOf(Clip("a", "file:///nowhere/a.mp4", "a", 4000), Clip("b", "file:///nowhere/b.mp4", "b", 50)), createdAt = 0)
        vm.projects.add(p)
        val job = vm.repair("r")
        val until = System.currentTimeMillis() + 10_000
        while (!job.isCompleted && System.currentTimeMillis() < until) { ShadowLooper.idleMainLooper(); Thread.sleep(10) }
        assertEquals(1, vm.projects["r"]!!.clips.size) // the empty clip went
        val undo = Notices.current!!
        assertEquals("Undo", undo.action)
        undo.undo()
        assertEquals(2, vm.projects["r"]!!.clips.size)
    }

    // U9: your own look can be deleted with a visible tile, and a hold is named
    @Test fun aSavedLookHasAVisibleDelete() {
        val src = File(root, "effects/LooksPage.kt").readText()
        assertTrue(src.contains("onLongClickLabel"))
        assertTrue(src.contains("ActionTile(\"delete\""))
    }

    // A1: the tile that's on is said to be chosen
    @Test fun theOnTileIsSelectedForScreenReaders() {
        compose.setContent { ActionStrip(listOf(PanelAction("block", "None") {}, PanelAction("blur_on", "Fade", on = true) {}, PanelAction("swipe", "Wipe") {})) }
        compose.onNodeWithContentDescription("Fade").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithContentDescription("Wipe").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
    }

    // A2: panel titles are headings
    @Test fun panelTitlesAreHeadings() {
        compose.setContent { Column { PanelHeader("Export") } }
        compose.onNodeWithText("Export").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    // A3: at the largest text a slider's name wraps rather than being cut to "Hi…"
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE) // (real text measuring)
    @Test fun aSlidersNameWrapsAtTheLargestText() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                com.jlees.miedits.effects.LookSlider("Red Luminance", 0f, -1f..1f) {}
            }
        }
        val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText("Red Luminance").fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
        assertFalse("cut off", layout.single().hasVisualOverflow)
    }

    // A4: a brush is described as one, and Erase's marking can be done without a brush
    @Test fun markingIsDescribedAndReachableWithoutABrush() {
        val erase = Mask("e", "Erase", MaskKind.BRUSH)
        assertEquals("Erase: brush over or tap what to mark", maskSpoken(erase, ai = true))
        assertFalse(maskSpoken(Mask("b", "Brush", MaskKind.BRUSH), ai = false).contains("handles"))
        val marked = tapMark(erase, 0.5f, 0.5f, BrushSettings())
        assertEquals(listOf(0.5f), marked.strokes.single().x)
    }

    // A5: the AI's sweep holds still with Remove animations
    @Test fun theAiSweepHoldsStillWithoutAnimations() {
        assertEquals(aiSweep(0.3f, still = true), aiSweep(1.7f, still = true))
        assertNotEquals(aiSweep(0.3f, still = false), aiSweep(1.7f, still = false))
    }

    // A6: the Pill's spoken Back says where it goes
    @Test fun thePillsBackSaysWhereItGoes() {
        assertEquals("Back to the video", backLabel(fromHome = false))
        assertEquals("Back to projects", backLabel(fromHome = true))
    }

    // W2, D1: the maker's voice is "I"; a dialog's one main action is filled
    @Test fun copySaysIAndMainActionsAreFilled() {
        val sources = root.walk().filter { it.extension == "kt" }.toList()
        val we = Regex(""""[^"\n]*\b(we|We|us|our|Our)\b[^"\n]*"""")
        val found = sources.flatMap { f -> f.readLines().filter { l -> !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//") && we.containsMatchIn(l) }.map { "${f.name}: ${it.trim()}" } }
        assertEquals(emptyList<String>(), found)
        val unfilled = Regex("""DialogAction\("(Got It|Set|Done)"\)""")
        assertEquals(emptyList<String>(), sources.flatMap { f -> f.readLines().filter { unfilled.containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } })
    }

    // a panel swiped down past the close point stays down as it goes (the user, 2026-12-21: it flickered back up, then
    // animated down)
    @Test fun aPanelSwipedClosedStaysDown() {
        val pull = androidx.compose.runtime.mutableFloatStateOf(0f)
        var closed = false
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(com.jlees.miedits.editor.LocalPanelPull provides pull) {
                Column { com.jlees.miedits.editor.PillPanel(onClose = { closed = true }) { androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(androidx.compose.ui.unit.Dp(200f))) } }
            }
        }
        compose.onNodeWithContentDescription("Close").performTouchInput { swipeDown(startY = top, endY = top + 400f, durationMillis = 300) }
        compose.waitForIdle()
        assertTrue(closed)
        assertTrue("let go where it was, not jumped back to the top", pull.floatValue > 100f)
    }

    // the Gallery's video controls go with the bars, and step aside for Info (the user, 2026-12-21: they stayed)
    @Test fun aGalleryVideosControlsHideWithTheBars() {
        assertTrue(com.jlees.miedits.gallery.videoControlsShown(chrome = true, info = false))
        assertFalse(com.jlees.miedits.gallery.videoControlsShown(chrome = false, info = false))
        assertFalse(com.jlees.miedits.gallery.videoControlsShown(chrome = true, info = true))
        assertTrue(File(root, "gallery/GalleryViewer.kt").readText().contains("AnimatedVisibility(controls"))
    }

    // an empty export is never saved (one was published to Movies as a video with nothing in it: a blank tile in the Gallery)
    @Test fun anEmptyFileIsNeverSaved() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val out = File.createTempFile("out", ".mp4")
        val empty = File.createTempFile("export", ".mp4")
        val to = com.jlees.miedits.export.Destination.File(android.net.Uri.fromFile(out))
        assertNull(ctx.saveExport(empty, "video/mp4", to))
        empty.writeBytes(ByteArray(10) { 1 })
        assertNotNull(ctx.saveExport(empty, "video/mp4", to))
        assertEquals(10L, out.length())
    }

    // the Gallery's viewer has the Pill (the user, 2026-12-21): Info as a panel in it, Edit, New Video, Delete
    @Test fun theGalleryViewersPillHoldsItsActions() {
        val tools = com.jlees.miedits.gallery.viewerTools(info = true, {}, {}, {}, {})
        assertEquals(listOf("Info", "Edit", "New Video", "Delete"), tools.map { it.label })
        assertTrue(tools.first().on)
        assertFalse(File(root, "gallery/GalleryViewer.kt").readText().contains("ViewerButton"))
    }

    // only the picture flies to its tile (the user, 2026-12-21: the whole screen did, its name bar and all)
    @Test fun aGalleryPictureLandsInItsTile() {
        val tile = androidx.compose.ui.geometry.Rect(100f, 900f, 400f, 1200f)
        val open = com.jlees.miedits.gallery.landingAt(1080f, 2400f, 16f / 9f, tile, 1f, 18f)
        assertEquals(1f, open.scale, 1e-4f); assertEquals(0f, open.x, 1e-3f); assertEquals(androidx.compose.ui.geometry.Rect(0f, 0f, 1080f, 2400f), open.clip)
        val shut = com.jlees.miedits.gallery.landingAt(1080f, 2400f, 16f / 9f, tile, 0f, 18f)
        // what's shown (the clip, moved and scaled) is exactly the tile
        assertEquals(tile.left, shut.clip.left * shut.scale + shut.x, 0.5f); assertEquals(tile.right, shut.clip.right * shut.scale + shut.x, 0.5f)
        assertEquals(tile.top, shut.clip.top * shut.scale + shut.y, 0.5f); assertEquals(tile.bottom, shut.clip.bottom * shut.scale + shut.y, 0.5f)
        // and the picture covers it (a wide one cut at its sides, as the tile shows it): its height fills the tile's
        assertEquals(tile.height, 1080f / (16f / 9f) * shut.scale, 0.5f)
        assertEquals(0f, com.jlees.miedits.gallery.barsIn(0.4f), 0f); assertEquals(1f, com.jlees.miedits.gallery.barsIn(1f), 0f)
        // a tile not laid out (nothing wide) or a shape not known yet: never NaN or infinity on screen
        val none = com.jlees.miedits.gallery.landingAt(1080f, 2400f, 0f, androidx.compose.ui.geometry.Rect.Zero, 0.1f, 18f)
        assertTrue(listOf(none.scale, none.x, none.y, none.radius, none.clip.bottom).all { it.isFinite() })
    }

    // a swipe up on the viewer's Pill moves the picture with the finger (worked out as an editor's page, a third as far)
    @Test fun theGalleryPictureFollowsTheFinger() {
        val w = 1080f; val h = 2400f; val tile = androidx.compose.ui.geometry.Rect(40f, 300f, 380f, 640f)
        for (aspect in listOf(4f / 3f, 3f / 4f)) {
            val rest = com.jlees.miedits.gallery.landingAt(w, h, aspect, tile, 1f, 0f).bottom
            for (dy in listOf(-200f, -400f)) {
                val g = com.jlees.miedits.gallery.viewerOpennessFor(dy, w, h, aspect, tile)
                assertEquals("$aspect, $dy", rest + dy, com.jlees.miedits.gallery.landingAt(w, h, aspect, tile, g, 0f).bottom, 2f)
            }
        }
        // a tile below the picture: by the finger over a tenth of the screen, still closing as it goes up
        val low = androidx.compose.ui.geometry.Rect(40f, 2000f, 380f, 2340f)
        assertEquals(0.5f, com.jlees.miedits.gallery.viewerOpennessFor(-120f, w, h, 1f, low), 0.01f)
        // one a little above it (most of a screenful of tiles): still with the finger
        val near = androidx.compose.ui.geometry.Rect(390f, 918f, 700f, 1235f)
        val rest = com.jlees.miedits.gallery.landingAt(w, h, 16f / 9f, near, 1f, 0f).bottom
        val g = com.jlees.miedits.gallery.viewerOpennessFor(-150f, w, h, 16f / 9f, near)
        assertEquals(rest - 150f, com.jlees.miedits.gallery.landingAt(w, h, 16f / 9f, near, g, 0f).bottom, 2f)
    }

    // a panel that hands over to another (the photo editor's spot brush to Spot Edits) opens whole, not cut by the pull
    @Test fun aPanelHandedOverOpensWhole() {
        var key by androidx.compose.runtime.mutableStateOf("a")
        var pull: androidx.compose.runtime.MutableFloatState? = null
        compose.setContent {
            Box {
                EditorPill(listOf(PillTool("info", "Info") {}), 0f, null, onClose = {}, onCloseRelease = {}, panelKey = key,
                    panel = { pull = com.jlees.miedits.editor.LocalPanelPull.current; androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(androidx.compose.ui.unit.Dp(100f))) })
            }
        }
        compose.waitForIdle()
        pull!!.floatValue = 200f
        key = "b"
        compose.waitForIdle()
        assertEquals(0f, pull!!.floatValue, 0f)
    }

    // a Pill that's hidden (the morphing one stands in while it opens or closes) takes no taps or drags
    @Test fun aHiddenPillTakesNothing() {
        var hidden by androidx.compose.runtime.mutableStateOf(true)
        var taps = 0
        compose.setContent {
            Box { EditorPill(listOf(PillTool("edit", "Edit") { taps++ }), 0f, null, onClose = {}, onCloseRelease = {}, hidden = { hidden }) }
        }
        compose.onNodeWithContentDescription("Edit").performClick()
        compose.waitForIdle()
        assertEquals(0, taps)
        hidden = false
        compose.onNodeWithContentDescription("Edit").performClick()
        compose.waitForIdle()
        assertEquals(1, taps)
    }
}
