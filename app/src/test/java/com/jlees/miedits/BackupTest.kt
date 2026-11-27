package com.jlees.miedits

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.data.Backup
import com.jlees.miedits.data.DataTransfer
import com.jlees.miedits.data.ImportError
import com.jlees.miedits.data.SaveTo
import com.jlees.miedits.data.Settings
import com.jlees.miedits.data.importedOver
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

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
}
