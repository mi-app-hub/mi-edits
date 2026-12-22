package com.jlees.miedits

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.data.Backup
import com.jlees.miedits.data.Settings
import com.jlees.miedits.data.dataJson
import com.jlees.miedits.data.fileLinks
import com.jlees.miedits.data.json
import com.jlees.miedits.editor.EditorState
import com.jlees.miedits.editor.addTarget
import com.jlees.miedits.export.Exports
import com.jlees.miedits.photo.gpuVerdict
import com.jlees.miedits.photo.PhotoFormat
import com.jlees.miedits.photo.PhotoOptions
import com.jlees.miedits.photo.PhotoOptionsSaver
import com.jlees.miedits.photo.PhotoSize
import com.jlees.miedits.photo.awaitValue
import com.jlees.miedits.photo.mayForgetFound
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import com.jlees.miedits.update.Updates
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/** The bugs audit, 2026-12-21: each fix, failing without it. */
@RunWith(RobolectricTestRunner::class)
class BugsAuditTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    @org.junit.After fun reset() = resetSharedState()

    private fun started(): EditsViewModel {
        val vm = EditsViewModel(app); vm.start()
        repeat(200) { shadowOf(Looper.getMainLooper()).idle(); if (vm.ready) return vm; Thread.sleep(20) }
        error("never loaded")
    }
    private fun projectsFile() = File(app.filesDir, "data/projects.json")

    // left during the splash (before loading), nothing is written over the saved projects
    @Test fun leavingBeforeLoadingWritesNothing() {
        projectsFile().apply { parentFile!!.mkdirs(); writeText("""[{"id":"a","name":"Mine","kind":"video"}]""") }
        EditsViewModel(app).saveNow()
        assertTrue(projectsFile().readText().contains("Mine"))
    }

    // a cancelled export winding down never clears a newer one (its card, the editor's lock), nor shares its folder
    @Test fun aCancelledExportLeavesTheNextOneAlone() {
        val old = Exports.Job("p", "Old"); val new = Exports.Job("p", "New")
        Exports.current = new
        Exports.ended(old)
        assertSame(new, Exports.current)
        Exports.ended(new)
        assertNull(Exports.current)
        assertNotEquals(Exports.runDir(app.cacheDir), Exports.runDir(app.cacheDir))
        assertTrue(mainSrc("export/ExportService.kt").contains("if (job !== me)"))
    }

    // an editor opened inside the video's: what it's done is kept as the app is left
    @Test fun anEditorInsideAnotherKeepsItsEditsAsTheAppIsLeft() {
        val vm = started()
        val p = vm.projects.create(Kind.VIDEO, com.jlees.miedits.projects.Aspect.ORIGINAL, "Trip")
        vm.keepWhileAway(p.copy(name = "Trip edited"))!!.join()   // (its save's own thread, waited for: no polling)
        assertTrue(projectsFile().readText().contains("Trip edited"))
        // both of them (a photo over the video, a sound) do it when the app's left
        val screen = mainSrc("editor/EditorScreen.kt")
        assertEquals(2, Regex("""Event\.ON_STOP\) \{\s*sub\.endGesture\(\); away\.leaving""").findAll(screen).count())
    }

    // a first run's graphics-chip check that's cancelled gives no verdict (it said "bad", and was never tried again)
    @Test fun aCancelledGpuCheckIsTriedAgain() = runBlocking {
        assertNull(gpuVerdict { throw kotlinx.coroutines.CancellationException() })
        assertEquals("good", gpuVerdict { true })
        assertEquals("bad", gpuVerdict { false })
        assertEquals("bad", gpuVerdict { error("driver") })
    }

    // Delete After Export reaches the disk at once (the app closed with Back meanwhile never saved it)
    @Test fun deleteAfterExportIsSavedAtOnce() {
        val vm = started()
        vm.updateSettings { copy(deleteAfterExport = true) }
        val p = vm.projects.create(Kind.VIDEO, com.jlees.miedits.projects.Aspect.ORIGINAL, "Gone")
        vm.exported(p.id)
        vm.saveProjectsNow().join()   // (one write at a time: after this, the export's save has landed too)
        assertTrue(projectsFile().readText().contains("deletedAt"))
    }

    // what Find Objects found stays while an Erase runs on in the background
    @Test fun theFoundMaskStaysWhileAnEraseRuns() {
        assertTrue(mayForgetFound(erasing = false, erasingNow = false, aiRunning = false))
        assertFalse(mayForgetFound(erasing = false, erasingNow = false, aiRunning = true))
        assertFalse(mayForgetFound(erasing = true, erasingNow = false, aiRunning = false))
    }

    // the preview is built again exactly when what it's built from changes: a copy given up on (waiting) among it
    @Test fun aCopyGivenUpOnRebuildsThePreview() {
        val p = Project("a", "A", Kind.VIDEO, createdAt = 0)
        fun key(waiting: Set<String>) = com.jlees.miedits.editor.PreviewKey(p, null, emptyMap(), 1, emptyMap(), waiting)
        assertNotEquals(key(setOf("file:///x.mp4")), key(emptySet()))
        assertEquals(key(emptySet()), key(emptySet()))
    }

    // a discarded take's Undo after the project was opened again goes into the open editor, not the old one
    @Test fun aLateAddGoesToTheEditorOpenNow() {
        val p = Project("a", "A", Kind.VIDEO, createdAt = 0)
        val old = EditorState(p) {}; val now = EditorState(p) {}
        assertSame(old, addTarget(old, now))                  // still open: its own
        old.closed = true
        assertSame(now, addTarget(old, now))
        assertSame(old, addTarget(old, EditorState(Project("b", "B", Kind.VIDEO, createdAt = 0)) {}))  // another project open: the old one's still saves
        assertSame(now, addTarget(null, now))
    }

    // the photo export's choices survive the editor being made again under the Save dialog
    @Test fun photoExportChoicesAreKept() {
        val o = PhotoOptions(PhotoFormat.entries.last(), PhotoSize.entries.last(), 80, 123L)
        val scope = androidx.compose.runtime.saveable.SaverScope { true }
        val saved = with(PhotoOptionsSaver) { scope.save(o) }!!
        assertEquals(o, PhotoOptionsSaver.restore(saved))
        assertNull(with(PhotoOptionsSaver) { scope.save(null) })
    }

    // an update downloaded while the app was away waits for it to come back (Android blocked the installer), then says so
    // and goes to the installer
    @Test fun anUpdateWaitsForTheAppToBeBack() {
        val f = File(app.cacheDir, "updates/u.apk").apply { parentFile!!.mkdirs(); writeText("apk") }
        val u = EditsViewModel(app).updater
        u.handOver(app, f)                                   // away (not resumed)
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(f, u.readyToInstall)
        u.onResumed(app)                                     // back
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_VIEW, opened.action)
        assertEquals("application/vnd.android.package-archive", opened.type)
        assertNull(u.readyToInstall)
        assertEquals("Update downloaded", com.jlees.miedits.ui.common.Notices.current?.message)
    }

    // Find Objects waits for the photo being read rather than painting only
    @Test fun findObjectsWaitsForThePhoto() = runBlocking {
        // (asked a few times before it has one: no other thread, no race with a sleep)
        var asked = 0
        assertEquals("photo", awaitValue(2_000) { if (++asked >= 3) "photo" else null })
        assertEquals(3, asked)
        assertNull(awaitValue(100) { null as String? })
    }
}
