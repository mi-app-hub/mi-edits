package com.jlees.miedits

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.data.Backup
import com.jlees.miedits.data.DataTransfer
import com.jlees.miedits.data.ImportError
import com.jlees.miedits.data.SaveTo
import com.jlees.miedits.data.Settings
import com.jlees.miedits.data.importedOver
import com.jlees.miedits.data.dataJson
import com.jlees.miedits.data.ownMedia
import org.junit.Assert.assertNull
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test fun projectsAndOwnRecordingsComeBack() {
        val rec = File(MediaFiles.ownDir(ctx), "Recording 1.m4a").apply { writeText("sound") }
        val picked = "content://media/external/video/media/7" // the user's own file: pointed at, not carried
        val p = Project("p1", "Video 1", Kind.VIDEO, clips = listOf(
            Clip("c1", Uri.fromFile(rec).toString(), "Recording 1", 1000),
            Clip("c2", picked, "Beach", 2000),
        ), createdAt = 1)
        val out = File(ctx.cacheDir, "b.mieditsdata")
        DataTransfer.exportTo(ctx, Uri.fromFile(out), Backup(Settings(fontScale = 1.1f), listOf(p)))

        rec.delete() // a fresh phone
        val b = DataTransfer.import(ctx, Uri.fromFile(out))
        assertEquals(1.1f, b.settings.fontScale)
        assertEquals(listOf("p1"), b.projects.map { it.id })
        assertTrue(rec.exists())
        assertEquals("sound", rec.readText())
        assertEquals(Uri.fromFile(rec).toString(), b.projects[0].clips[0].uri)
        assertEquals(picked, b.projects[0].clips[1].uri)
    }

    @Test fun anythingElseIsNotABackup() {
        val f = File(ctx.cacheDir, "x.zip").apply { writeText("hello") }
        val e = runCatching { DataTransfer.import(ctx, Uri.fromFile(f)) }.exceptionOrNull()
        assertTrue(e is ImportError)
    }

    @Test fun thisPhonesSettingsStay() {
        val mine = Settings(saveTo = SaveTo.FOLDER, saveFolder = "content://tree/x", notifyAsked = true)
        val theirs = Settings(saveTo = SaveTo.FOLDER, saveFolder = "content://tree/other", fontScale = 0.9f)
        val s = theirs.importedOver(mine)
        assertEquals("content://tree/x", s.saveFolder)
        assertEquals(true, s.notifyAsked)
        assertEquals(0.9f, s.fontScale)
    }

    /** A backup file holding [entries] (name to text). */
    private fun zip(vararg entries: Pair<String, String>): Uri {
        val f = File(ctx.cacheDir, "z${entries.hashCode()}.mieditsdata")
        ZipOutputStream(f.outputStream()).use { z -> entries.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return Uri.fromFile(f)
    }

    @Test fun aBackupCantWriteOutsideTheMediaFolder() {
        val dir = MediaFiles.ownDir(ctx)
        DataTransfer.import(ctx, zip("data.json" to "{}", "media/../../evil.txt" to "x", "media/sub/inner.txt" to "x", "media/.hidden" to "x"))
        assertFalse(File(dir.parentFile!!.parentFile, "evil.txt").exists())
        assertFalse(File(dir, "evil.txt").exists())
        assertFalse(File(dir, "inner.txt").exists())
        assertFalse(File(dir, ".hidden").exists())
    }

    @Test fun aFileAlreadyHereIsNeverWrittenOver() {
        val rec = File(MediaFiles.ownDir(ctx), "Recording 9.m4a").apply { writeText("mine") }
        DataTransfer.import(ctx, zip("data.json" to "{}", "media/Recording 9.m4a" to "theirs"))
        assertEquals("mine", rec.readText())
    }

    @Test fun looksWaitForTheRestoreToBeConfirmed() {
        val list = File(ctx.filesDir, "looks/looks.json")
        val before = list.takeIf { it.exists() }?.readText()
        val b = DataTransfer.import(ctx, zip("data.json" to "{}", "looks/looks.json" to "[]", "looks/abc.cube" to "LUT_3D_SIZE 2"))
        assertEquals("[]", b.looks)
        assertEquals(setOf("abc.cube"), b.cubes.keys)
        // nothing of yours changed yet: Cancel leaves your looks as they were
        assertEquals(before, list.takeIf { it.exists() }?.readText())
        assertFalse(File(ctx.filesDir, "looks/abc.cube").exists())
    }

    @Test fun aNoteSeenHereStaysSeenThroughARestore() {
        // a backup from before the Spot Edits note showed it again (the audit 2026-12-20)
        val s = Settings(spotEditsNoted = false).importedOver(Settings(spotEditsNoted = true))
        assertTrue(s.spotEditsNoted)
    }

    @Test fun aRestoredProjectsFilesStayInTheMediaFolder() {
        // a backup is a file from anywhere: a project in one pointed wherever it liked, the app's own private files too
        val dir = java.io.File("/data/user/0/app/files/media")
        assertEquals(android.net.Uri.fromFile(java.io.File(dir, "clip.mp4")).toString(), com.jlees.miedits.data.restoredUri("file:///other/phone/files/media/clip.mp4", dir))
        assertEquals(android.net.Uri.fromFile(java.io.File(dir, "projects.json")).toString(), com.jlees.miedits.data.restoredUri("file:///data/user/0/app/files/data/projects.json", dir))
        // other links (an old project's link to the phone's own file) as they were
        assertEquals("content://media/external/video/1", com.jlees.miedits.data.restoredUri("content://media/external/video/1", dir))
    }

    // a backup carries the projects this version can't read, and their media
    @Test fun aBackupKeepsProjectsItCantRead() {
        val newer = kotlinx.serialization.json.JsonObject(mapOf("id" to kotlinx.serialization.json.JsonPrimitive("n"), "kind" to kotlinx.serialization.json.JsonPrimitive("hologram"), "media" to kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("file:///data/x/media/a.mp4")))))
        val b = Backup(projects = listOf(Project("a", "A", Kind.VIDEO, createdAt = 0)), unreadable = listOf(newer))
        val ps = b.dataJson()["projects"] as kotlinx.serialization.json.JsonArray
        assertEquals(2, ps.size)
        assertTrue(newer in ps)
        assertEquals(setOf("file:///data/x/media/a.mp4"), com.jlees.miedits.data.fileLinks(newer))
    }

    // a backup takes only mi. Edits' own media: a link that climbs out with ".." is left out
    @Test fun aBackupTakesOnlyOwnMedia() {
        val files = java.nio.file.Files.createTempDirectory("files").toFile(); val own = File(files, "media").apply { mkdirs() }
        val mine = File(own, "a.mp4").apply { writeText("x") }
        File(files, "data").apply { mkdirs() }.resolve("settings.json").writeText("{}")   // (what a ".." would reach)
        assertEquals(mine.canonicalFile, ownMedia("file://${mine.path}", own))
        assertNull(ownMedia("file://${own.path}/../data/settings.json", own))
        assertNull(ownMedia("content://media/external/1", own))
    }
}
