package com.jlees.miedits

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.jlees.miedits.editor.EditorPill
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.data.ExportKind
import com.jlees.miedits.data.SaveTo
import com.jlees.miedits.data.Settings
import com.jlees.miedits.export.Destination
import com.jlees.miedits.export.destinationFor
import com.jlees.miedits.export.exportDateOf
import com.jlees.miedits.gallery.rememberPendingDelete
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.common.placedIn
import com.jlees.miedits.ui.common.windowBounds
import com.jlees.miedits.ui.grownAt
import com.jlees.miedits.ui.opennessFor
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The second structure audit, 2026-12-21: the rules it moved or made one, tested for what they do. */
@RunWith(RobolectricTestRunner::class)
class StructureAudit2Test {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    @After fun reset() = resetSharedState()

    // the editor's growing is one rule: a swipe up moves its bottom edge with the finger (as the viewer's picture does)
    @Test fun theEditorFollowsTheFinger() {
        val page = androidx.compose.ui.unit.IntSize(1080, 2400)
        val card = androidx.compose.ui.geometry.Rect(40f, 600f, 520f, 1080f)
        assertEquals(2400f, grownAt(1080f, 2400f, card, 1f).bottom, 0.5f)
        assertEquals(card.bottom, grownAt(1080f, 2400f, card, 0f).bottom, 0.5f)
        for (dy in listOf(-200f, -700f)) {
            val g = opennessFor(2400f + dy, card, page)
            assertEquals(2400f + dy, grownAt(1080f, 2400f, card, g).bottom, 1f)
        }
    }

    // when, briefly: from the clocks' own place, seen from a given now
    @Test fun shortDateSaysWhenBriefly() {
        val now = java.util.Calendar.getInstance().apply { set(2026, 11, 21, 15, 0) }.timeInMillis
        assertEquals("Yesterday", shortDate(now - 86_400_000L, now))
        // (a weekday's name, this week, uses a pattern only Android's own formatter reads: not checked on the JVM)
        assertTrue(shortDate(now - 60 * 86_400_000L, now).any { it.isDigit() })    // a date
    }

    // one New Folder dialog: the first free name offered, then the folder made and shown
    @Test fun oneNewFolderDialog() {
        val vm = EditsViewModel(app)
        vm.askNewFolder()
        val ask = vm.ask as Ask.Name
        assertEquals("Folder 1", ask.initial)
        ask.onSave("Trip")
        val f = vm.projects.folders.single()
        assertEquals("Trip", f.name); assertEquals(f.id, vm.homeFolder)
    }

    // where an export goes, and its date, as Settings say
    @Test fun whereAnExportGoes() {
        assertEquals(Destination.Gallery, destinationFor(Settings(saveTo = SaveTo.GALLERY), ExportKind.VIDEO, sdk = 34))
        assertNull(destinationFor(Settings(saveTo = SaveTo.ASK), ExportKind.VIDEO, sdk = 34))
        assertNull(destinationFor(Settings(saveTo = SaveTo.GALLERY), ExportKind.VIDEO, sdk = 28))   // Android 8 and 9 always ask
        val p = Project("a", "A", Kind.VIDEO, createdAt = 0, originalTakenAt = 123L)
        assertEquals(123L, exportDateOf(Settings(editedDate = com.jlees.miedits.data.EditedDate.TAKEN), p))
        assertNull(exportDateOf(Settings(editedDate = com.jlees.miedits.data.EditedDate.EXPORTED), p))
    }

    // a photo over the video takes back its look, crop and spot edits from the photo editor; nothing else
    @Test fun aPhotoOverlaysEditsComeBack() {
        val o = Overlay("o", OverlayKind.PHOTO, 0, 1000, uri = "file:///p.jpg")
        val p = Project("a", "A", Kind.VIDEO, createdAt = 0, overlays = listOf(o))
        val edited = o.asClip().copy(look = com.jlees.miedits.effects.Look(exposure = 0.5f))
        assertEquals(0.5f, p.withOverlayPhotoEdited("o", edited).overlays.single().look.exposure, 0f)
        assertSame(p, p.withOverlayPhotoEdited("o", null))
    }

    // the overlays on each row, in time order: one rule for drawing and for bubbles
    @Test fun overlayRowsAreInTimeOrder() {
        val p = Project("a", "A", Kind.VIDEO, createdAt = 0, overlays = listOf(
            Overlay("b", OverlayKind.TEXT, 2000, 500, text = "b"), Overlay("a", OverlayKind.TEXT, 0, 500, text = "a"), Overlay("c", OverlayKind.TEXT, 0, 500, text = "c", layer = 1)))
        assertEquals(mapOf(0 to listOf("a", "b"), 1 to listOf("c")), p.overlayRows().mapValues { (_, r) -> r.map { it.id } })
    }

    // a card's or tile's place: there while it's laid out, gone once it isn't (never an old place)
    @Test fun placesComeAndGo() {
        val places = HashMap<String, androidx.compose.ui.layout.LayoutCoordinates>()
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) Box(Modifier.size(10.dp).placedIn(places, "p") { false }) }
        compose.waitForIdle()
        assertNotNull(places["p"].windowBounds())
        shown = false
        compose.waitForIdle()
        assertNull(places["p"])
    }

    // what a delete asked Android about outlives the app being made again behind its question
    @Test fun aPendingDeleteOutlivesRecreation() {
        val restore = StateRestorationTester(compose)
        var pending: androidx.compose.runtime.MutableState<ArrayList<String>>? = null
        restore.setContent { pending = rememberPendingDelete() }
        compose.runOnIdle { pending!!.value = arrayListOf("content://media/1") }
        pending = null
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle { assertEquals(listOf("content://media/1"), pending!!.value) }
    }

    // ---- the changes audit, 2026-12-22

    // after a delete the viewer goes on from the one showing (swiped to), not from where it opened
    @Test fun aDeleteMovesOnFromThePhotoShowing() {
        val items = (0..4).map { com.jlees.miedits.gallery.GalleryItem(android.net.Uri.parse("content://media/$it"), "$it", false, 0, 0) }
        val v = com.jlees.miedits.gallery.ViewerState()
        v.viewing = items to 0; v.viewingUri = "content://media/2"   // opened on 0, swiped to 2
        v.afterDelete(listOf("content://media/2"))
        val (list, at) = v.viewing!!
        assertEquals("content://media/3", list[at].uri.toString())
    }

    // while recording, a swipe down on the Pill does nothing, so the recorder it pulled down springs back whole
    @Test fun aSwipeDownWhileRecordingSpringsBack() {
        assertNull(com.jlees.miedits.editor.swipeDownFor(recording = true) {})
        assertNotNull(com.jlees.miedits.editor.swipeDownFor(recording = false) {})
        var pull: androidx.compose.runtime.MutableFloatState? = null
        compose.setContent {
            androidx.compose.foundation.layout.Box {
                run {
                    EditorPill(listOf(com.jlees.miedits.editor.PillTool("mic", "Record", on = true) {}), 0f, null, onClose = {}, onCloseRelease = {}, panelKey = "recorder",
                        onSwipeDown = null, panel = { pull = com.jlees.miedits.editor.LocalPanelPull.current; androidx.compose.foundation.layout.Spacer(Modifier.size(100.dp)) })
                }
            }
        }
        compose.onNodeWithContentDescription("Record").performTouchInput { swipeDown(startY = centerY, endY = centerY + 300f, durationMillis = 300) }
        compose.waitForIdle()
        assertEquals(0f, pull!!.floatValue, 1f)
    }

    // an editor inside the video's: kept as the app's left, and set right on Done (an undone edit came back)
    @Test fun keptWhileAwayIsSetRightOnDone() {
        val saved = ArrayList<Project>()
        val away = com.jlees.miedits.editor.KeptAway { saved += it }
        val p = Project("a", "A", Kind.VIDEO, createdAt = 0); val edited = p.copy(name = "with a look")
        away.leaving(p, edited)                     // left with an edit: kept
        away.done(p)                                // back, undone, Done: the project as it is now, saved over it
        assertEquals(listOf(edited, p), saved)
        away.leaving(p, p); away.done(p)            // nothing kept: nothing saved
        assertEquals(2, saved.size)
    }
}
