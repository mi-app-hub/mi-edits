package com.jlees.miedits

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.editor.endBubbles
import com.jlees.miedits.editor.thumbsToDrop
import com.jlees.miedits.gallery.Gallery
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.media.Proxies
import com.jlees.miedits.photo.PhotoRender
import com.jlees.miedits.projects.*
import com.jlees.miedits.ui.homeCovered
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The second speed audit, 2026-12-21: each fix, failing without it. */
@RunWith(RobolectricTestRunner::class)
class SpeedAudit2Test {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun src(path: String) = mainSrc(path)
    @org.junit.After fun reset() = resetSharedState()

    private val keyed = Project("p", "P", Kind.VIDEO, createdAt = 0,
        clips = listOf(
            Clip("a", "file:///a.mp4", "a", 9000, outMs = 4000, keys = listOf(Keyframe(1000, mapOf(Prop.SCALE to 1f)), Keyframe(3000, mapOf(Prop.SCALE to 2f)))),
            Clip("b", "file:///b.mp4", "b", 9000, outMs = 3000),
            Clip("c", "file:///c.mp4", "c", 9000, inMs = 1000, outMs = 5000, speed = 2f, keys = listOf(Keyframe(2000, mapOf(Prop.X to 0.2f)))),
        ),
        overlays = listOf(Overlay("o", OverlayKind.TEXT, 1000, 4000, text = "Hi").toggleKey(1500)))

    // keyframe diamonds: every item's times worked out once per project, as each item's own would be
    @Test fun keyframeTimesAreWorkedOutOnceAlike() {
        val all = keyed.allKeyMoments()
        assertEquals(setOf("a", "c", "o"), all.keys)
        // where they are on the timeline: a's at its own moments; c's (after a and b, 7 s in, from 1 s into its file at 2×) at 7.5 s
        assertEquals(listOf(1000L, 3000L), all["a"]); assertEquals(listOf(7500L), all["c"])
        // and the timeline draws from them, one diamond moved to each (no path made per diamond, per frame)
        assertTrue(src("editor/TimelineView.kt").contains("drawKeys(keyTimes[c.id]"))
        assertEquals(2, Regex("""= Path\(\)""").findAll(src("editor/TimelineDraw.kt")).count()) // the reused ones
    }

    // labels drawn at every frame come from memory, the same words
    @Test fun timelineLabelsAreTheSame() {
        assertEquals(clock(83_000), com.jlees.miedits.editor.clockLabel(83_000))
        assertEquals("1.5×", com.jlees.miedits.editor.speedLabel(1.5f))
        assertSame(com.jlees.miedits.editor.speedLabel(1.5f), com.jlees.miedits.editor.speedLabel(1.5f))
    }

    // the overlay rows handed in give the same bubbles as grouping them there
    @Test fun endBubblesFromRowsKeptAreTheSame() {
        val p = keyed.copy(overlays = listOf(Overlay("o1", OverlayKind.TEXT, 0, 1000, text = "a"), Overlay("o2", OverlayKind.TEXT, 3000, 4000, text = "b", layer = 1)))
        val xOf = { t: Long, _: Boolean -> t / 10f }
        val rows = p.overlayRows().values
        assertEquals(endBubbles(p, p.clipStarts(), xOf, 0f, { 10f }, 1f).map { it.id to it.start },
            endBubbles(p, p.clipStarts(), xOf, 0f, { 10f }, 1f, rows = rows).map { it.id to it.start })
    }

    // closing a project stops its preview copies and quick cuts (they ran on for minutes)
    @Test fun closingAProjectStopsItsCopies() {
        Proxies.pending["file:///x.mp4"] = 0.3f
        EditsViewModel(app).closeEditor()
        assertTrue(Proxies.pending.isEmpty())
    }

    // a Select Subject mask is read once (it was read at every draw)
    @Test fun aFoundMaskIsReadOnce() {
        val f = File(app.cacheDir, "mask-${System.nanoTime()}.png")
        Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, f.outputStream())
        val one = PhotoRender.foundMask(f.path)
        assertNotNull(one)
        assertSame(one, PhotoRender.foundMask(f.path))
        assertTrue(src("photo/PhotoRender.kt").contains("?.let { foundMask(it) }"))
    }

    // nothing on the home page is drawn or moved while an editor or the viewer covers it
    @Test fun theCoveredHomePageIsLeftStill() {
        assertTrue(homeCovered(editor = true, editorOpen = 1f, viewer = false, viewerOpen = 0f))
        assertTrue(homeCovered(editor = false, editorOpen = 0f, viewer = true, viewerOpen = 1f))
        assertFalse(homeCovered(editor = true, editorOpen = 0.5f, viewer = false, viewerOpen = 0f))
        val appSrc = src("ui/App.kt")
        assertTrue(appSrc.contains("LocalPan provides (s.pans(PanArea.PROJECTS) && !homeHidden)"))
        assertTrue(appSrc.contains("LocalCoverHold provides"))
        assertTrue(src("home/HomeScreen.kt").contains("snapshotFlow { hold(p.id) }.first { !it }"))
    }

    // the timeline drops pictures of files no clip or overlay uses any more, and a gone clip's photo
    @Test fun unusedTimelinePicturesGo() {
        val drop = thumbsToDrop(listOf("file:///a.mp4", "file:///gone.mp4", "file:///o.png", "still:x#1", "still:y#0"), keyed.copy(overlays = listOf(Overlay("o", OverlayKind.PHOTO, 0, 1000, uri = "file:///o.png"))),
            stillKeys = listOf("still:x#1"), shown = mapOf("y" to "still:y#0"))
        assertEquals(setOf("file:///gone.mp4", "still:y#0"), drop)   // y isn't a clip any more; o's picture and a's frames stay
    }

    // a closed editor's and viewer's layout and tools aren't held on to
    @Test fun aClosedEditorIsLetGo() {
        val vm = EditsViewModel(app)
        vm.editorPill.tools = listOf(com.jlees.miedits.editor.PillTool("x", "X") {}); vm.editorPill.at = { androidx.compose.ui.geometry.Rect.Zero }
        vm.gallery.pill.tools = listOf(com.jlees.miedits.editor.PillTool("y", "Y") {})
        vm.editorPill.forget(); vm.gallery.pill.forget()
        assertTrue(vm.editorPill.tools.isEmpty() && vm.gallery.pill.tools.isEmpty())
        assertNull(vm.editorPill.at()); assertNull(vm.editorPill.page); assertNull(vm.gallery.pill.page)
        assertEquals(2, Regex("""onDispose \{ vm\.(editorPill|gallery\.pill)\.forget\(\) }""").findAll(src("ui/App.kt")).count())
    }

    // work kept off the main thread: preview copies' file checks, Photo Tools' rows
    @Test fun fileWorkIsOffTheMainThread() {
        val preview = src("editor/Preview.kt")
        assertTrue(preview.contains("withContext(kotlinx.coroutines.Dispatchers.IO) { com.jlees.miedits.media.Proxies.ensure"))
        assertTrue(preview.contains("withContext(kotlinx.coroutines.Dispatchers.IO) { com.jlees.miedits.media.QuickCuts.ensure"))
        val tools = src("ui/settings/PhotoToolsSettings.kt")
        assertFalse(tools.substringBefore("internal fun modelRow").contains("m.ready(ctx)"))
    }

    // Android 8.0: the full-size frame a thumbnail is made from is let go at once
    @Test fun aScaledFramesOriginalIsLetGo() {
        val big = Bitmap.createBitmap(1000, 500, Bitmap.Config.ARGB_8888)
        val small = MediaFiles.scaled(big, 100)
        assertEquals(100, small.width)
        assertTrue(big.isRecycled)
        val tiny = Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888)
        assertSame(tiny, MediaFiles.scaled(tiny, 100)); assertFalse(tiny.isRecycled)
    }

    // a Pill opened over another's isn't built again at every frame of its opening
    @Test fun thePillsMorphIsReadWhereItsDrawn() {
        val pill = src("editor/EditorPill.kt")
        assertFalse(pill.contains("val m = if (target != null)"))
        assertTrue(pill.contains("if (barShown)"))
    }

    // out of sight, the Gallery's list is let go
    @Test fun theGalleryListGoesWhenOutOfSight() {
        Gallery.trimMemory()
        assertNull(Gallery.last)
        assertTrue(src("MainActivity.kt").contains("Gallery.trimMemory()"))
    }
}
