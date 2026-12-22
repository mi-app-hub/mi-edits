package com.jlees.miedits

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.jlees.miedits.editor.EditorPill
import com.jlees.miedits.editor.PillPanel
import com.jlees.miedits.editor.PillTool
import com.jlees.miedits.editor.ToolRowAtRest
import com.jlees.miedits.gallery.Gallery
import com.jlees.miedits.gallery.GalleryItem
import com.jlees.miedits.gallery.tileSpoken
import com.jlees.miedits.gallery.viewedAfterDelete
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.ClearableField
import com.jlees.miedits.ui.common.Notices
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The second usability audit, 2026-12-21: each fix, failing without it. */
@RunWith(RobolectricTestRunner::class)
class UsabilityAudit2Test {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun src(path: String) = mainSrc(path)
    @org.junit.After fun reset() = resetSharedState()
    private fun item(n: Int, video: Boolean = false) = GalleryItem(Uri.parse("content://media/$n"), "PXL_$n.jpg", video, if (video) 31_000 else 0, 0)

    // a search narrowed by a folder or Show says so; the menu named, not "⋮"
    @Test fun emptyPagesSayWhatsNarrowingThem() {
        assertNotNull(homeEmpty("trip", null, inFolder = true).hint)
        assertNotNull(homeEmpty("trip", Kind.PHOTO).hint)
        assertNull(homeEmpty("trip", null).hint)
    }

    // U8: deleting in the viewer moves on to the next one, the last at the end, and closes only when none are left
    @Test fun theViewerMovesOnAfterADelete() {
        val l = (0..3).map { item(it) }
        assertEquals(l.filter { it != l[1] } to 1, viewedAfterDelete(l, 1, listOf("content://media/1")))   // the next: was 2, now at 1
        assertEquals(l.dropLast(1) to 2, viewedAfterDelete(l, 3, listOf("content://media/3")))            // the end: the last
        assertNull(viewedAfterDelete(l.take(1), 0, listOf("content://media/0")))
    }

    // U2: on Android 11 and newer a delete goes to the phone's trash, and says so
    @Test fun aDeleteGoesToTheTrash() {
        assertEquals("Moved to your phone's trash", Gallery.deletedNotice(1, sdk = 34))
        assertEquals("Deleted from your phone", Gallery.deletedNotice(1, sdk = 29))
        assertTrue(src("gallery/Gallery.kt").contains("MediaStore.createTrashRequest("))
    }

    // a tile is read as what and when, not a file name
    @Test fun aTileSaysWhatAndWhen() {
        val s = tileSpoken(item(1, video = true))
        assertTrue(s, s.startsWith("Video, ") && s.endsWith("0:31") && "PXL" !in s)
    }

    // U5: a suggested name is selected as the field opens, so typing replaces it ("Folder 2Trip")
    @Test fun aSuggestedNameIsReplacedByTyping() {
        var text by mutableStateOf("Folder 2")
        compose.setContent { ClearableField(text, { text = it }, selectAll = true) }
        compose.onNode(hasSetTextAction()).performTextInput("Trip")
        compose.waitForIdle()
        assertEquals("Trip", text)
    }

    // A4: a plain Pill tool isn't read as "not selected" (a toggle); an open one is selected
    @Test fun plainToolsArentToggles() {
        compose.setContent { Box { EditorPill(listOf(PillTool("content_cut", "Split") {}, PillTool("tune", "Adjust", on = true) {}), 0f, null, onClose = {}, onCloseRelease = {}) } }
        compose.onNodeWithContentDescription("Split").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        compose.onNodeWithContentDescription("Adjust").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        // and the Pill's swipes are offered on its tools, where TalkBack lands
        compose.onNodeWithContentDescription("Split").assert(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.CustomActions))
    }

    // U6: the stand-in Pill's tools are a picture only: a tap does nothing, and screen readers don't find them
    @Test fun theStandInPillTakesNoTaps() {
        var taps = 0
        compose.setContent { Box(Modifier.height(70.dp)) { ToolRowAtRest(listOf(PillTool("delete", "Delete") { taps++ })) } }
        assertEquals(0, compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Delete"))).fetchSemanticsNodes().size)
        compose.onRoot().performClick()
        compose.waitForIdle()
        assertEquals(0, taps)
    }

    // U7: a Pill panel's handle closes it with a plain tap (it took only a drag)
    @Test fun aPanelsHandleClosesWithATap() {
        var closed = false
        compose.setContent { Column { PillPanel(onClose = { closed = true }) { Spacer(Modifier.height(100.dp)) } } }
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertTrue(closed)
    }

    // U3: a download's notice stays while it goes on, and goes when it's done
    @Test fun aWorkingNoticeStaysTillStopped() {
        val n = Notices.working("Downloading update…")
        assertSame(n, Notices.current)
        // stopping it never takes away a newer notice that's come meanwhile
        Notices.show("Saved Trip")
        Notices.stop(n); assertEquals("Saved Trip", Notices.current?.message)
        val m = Notices.working("Downloading update…"); Notices.stop(m); assertNull(Notices.current)
        assertTrue(src("update/Updater.kt").contains("if (downloading) return@launch"))
    }

    // what the viewer, the export card, the menu and Photo Tools now do (layout and semantics, read from the code)
    @Test fun theRestIsInPlace() {
        val viewer = src("gallery/GalleryViewer.kt")
        assertTrue(viewer.contains("paneTitle = item.name")); assertTrue(viewer.contains("onClick(SHOW_HIDE)"))
        assertTrue(viewer.contains("if (failed) CantShow()")); assertTrue(viewer.contains("override fun onPlayerError"))
        assertTrue(viewer.contains("stateDescription = "))
        assertFalse(viewer.contains("Color.White.copy(alpha = 0.75f)"))
        val card = src("editor/ExportProgress.kt")
        assertEquals(3, Regex("""Modifier\.asHeading\(\), maxLines = 1, shrinkTo""").findAll(card).count())
        assertTrue(src("home/HomePill.kt").contains("if (!vm.homeGallery) {"))
        assertTrue(src("ui/settings/PhotoToolsSettings.kt").contains("read == null -> null"))
        assertTrue(src("editor/EditorPill.kt").contains("max = if (crowded) 62.dp else TOOL_SLOT"))
        assertFalse(Regex("\"(Record voiceover|Add text|Project settings|Clear selection)\"").containsMatchIn(src("editor/EditorPill.kt")))
    }
}
