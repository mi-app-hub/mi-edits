package com.jlees.miedits

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.media.Traces
import com.jlees.miedits.media.Waveforms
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

/** A project deleted for good leaves nothing of itself in the app (the user, 2026-12-09). */
@RunWith(RobolectricTestRunner::class)
class TracesTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun photo(name: String): String {
        val f = File(MediaFiles.ownDir(ctx), name)
        f.outputStream().use { Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366CC.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return Uri.fromFile(f).toString()
    }
    private fun project(id: String, uri: String) = Project(id, id, Kind.PHOTO, clips = listOf(Clip("c$id", uri, "p", 5000, still = true, hasAudio = false, width = 64, height = 48)), createdAt = 0)
    private fun dir(name: String) = File(ctx.cacheDir, name).listFiles()?.size ?: 0
    private fun wave(uri: String) = File(File(ctx.cacheDir, "waves").apply { mkdirs() }, "${Waveforms.nameOf(uri)}-1234").apply { writeText("peaks") }

    @Test fun aProjectDeletedForGoodLeavesNoTrace() {
        File(ctx.cacheDir, "covers").deleteRecursively(); File(ctx.cacheDir, "stills").deleteRecursively()
        val secret = project("secret", photo("secret.jpg")); val other = project("other", photo("other.jpg"))
        // (made as the app makes them: a cover each, a photo drawn for a video)
        listOf(secret, other).forEach { p -> MediaFiles.coverFile(ctx, p)!!.writeText("cover") }
        // and a cover from before an edit of the secret photo (another look: another cover)
        MediaFiles.coverFile(ctx, secret.copy(clips = secret.clips.map { it.copy(look = com.jlees.miedits.effects.Look(exposure = 1f)) }))!!.writeText("old cover")
        assertEquals(3, dir("covers"))
        File(File(ctx.cacheDir, "stills").apply { mkdirs() }, "drawn-480.jpg").writeText("drawn")
        val secretWave = wave(secret.clips[0].uri); val otherWave = wave(other.clips[0].uri)
        assertTrue(dir("stills") > 0)

        Traces.forgetProjects(ctx, gone = listOf(secret), kept = listOf(other))
        // its cover, its drawn photo and its waveform are gone; the other project's cover and waveform stay
        assertEquals(1, dir("covers"))
        assertEquals(0, dir("stills"))
        assertFalse(secretWave.exists()); assertTrue(otherWave.exists())
        // and nothing is held in memory: the next cover is drawn again, not handed back from before
        assertEquals(null, MediaFiles.coverNow(secret))
    }

    @Test fun aFileAnotherProjectStillUsesKeepsItsWaveform() {
        val shared = photo("shared.jpg")
        val w = wave(shared)
        Traces.forgetProjects(ctx, gone = listOf(project("a", shared)), kept = listOf(project("b", shared)))
        assertTrue(w.exists())
    }
}
