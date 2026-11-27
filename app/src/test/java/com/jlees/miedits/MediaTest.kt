package com.jlees.miedits

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.editor.composition
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.media.Waveforms
import com.jlees.miedits.projects.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** mi. Edits' own media files, waveforms and the preview's composition. */
@RunWith(RobolectricTestRunner::class)
class MediaTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test fun cleaningKeepsWhatAnyProjectUses() {
        val dir = MediaFiles.ownDir(ctx)
        val live = File(dir, "live.m4a").apply { writeText("a") }
        val trashed = File(dir, "trashed.m4a").apply { writeText("b") }
        val orphan = File(dir, "orphan.m4a").apply { writeText("c") }
        val projects = listOf(
            Project("1", "A", Kind.AUDIO, clips = listOf(Clip("c", Uri.fromFile(live).toString(), "live", 1000)), createdAt = 0),
            Project("2", "B", Kind.VIDEO, audio = listOf(AudioClip("s", Uri.fromFile(trashed).toString(), "t", AudioKind.VOICE, 0, 0, 1000)), createdAt = 0, deletedAt = 5),
        )
        MediaFiles.clean(ctx, projects)
        assertTrue(live.exists()); assertTrue(trashed.exists()); assertFalse(orphan.exists())
    }

    @Test fun peaksAreTheLoudestOfEach10ms() {
        // 40 samples (10ms at 4000/s) of quiet, then 40 with one loud one, handed over a byte at a time
        val samples = ShortArray(80) { if (it == 50) (-16384).toShort() else 100 }
        val bytes = ByteArray(samples.size * 2).also { b -> samples.forEachIndexed { i, v -> b[2 * i] = v.toByte(); b[2 * i + 1] = (v.toInt() shr 8).toByte() } }
        val slow = object : java.io.InputStream() {
            var i = 0
            override fun read() = if (i < bytes.size) bytes[i++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int { val c = read(); if (c < 0) return -1; b[off] = c.toByte(); return 1 }
        }
        val peaks = Waveforms.peaks(slow)
        assertEquals(2, peaks.size)
        assertEquals(100 / 32768f, peaks[0], 1e-6f); assertEquals(0.5f, peaks[1], 1e-6f)
    }

    @Test fun peaksSurviveTheDisk() {
        val peaks = floatArrayOf(0f, 0.25f, 1f)
        val out = java.io.ByteArrayOutputStream().also { Waveforms.writePeaks(it, peaks) }
        assertArrayEquals(peaks, Waveforms.readPeaks(out.toByteArray().inputStream()), 0f)
    }

    @Test fun thePreviewRunsAsLongAsTheTimeline() {
        val t = Transition(TransitionKind.FADE_WHITE, 1000)
        val p = Project("p", "V", Kind.VIDEO, createdAt = 0, clips = listOf(
            Clip("a", "file:///a.mp4", "a", 4000, transition = t), Clip("b", "file:///b.mp4", "b", 6000, speed = 2f),
        )).addAudio(AudioClip("m", "file:///m.mp3", "m", AudioKind.MUSIC, 0, 500, 2000))
        val c = composition(p)!!
        assertEquals(2, c.sequences.size) // the main track and one lane
        val main = c.sequences[0].editedMediaItems.sumOf { item ->
            val clip = item.mediaItem.clippingConfiguration
            ((clip.endPositionMs - clip.startPositionMs) / item.speedProvider.getSpeed(0)).toLong()
        }
        assertEquals(p.clipStarts().last() + p.clips.last().length(), main)
    }
}
