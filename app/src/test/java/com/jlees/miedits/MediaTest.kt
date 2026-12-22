package com.jlees.miedits

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.editor.composition
import com.jlees.miedits.editor.previewRuns
import com.jlees.miedits.editor.soundPieces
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

    @Test fun aVideoOnlyInTheCloudIsToldFromOneOnThePhone() {
        // the photo picker: the phone's own items, or a cloud app's (Google Photos)
        assertFalse(MediaFiles.inCloud("content://media/picker/0/com.android.providers.media.photopicker/media/1000000123"))
        assertTrue(MediaFiles.inCloud("content://media/picker/0/com.google.android.apps.photos.cloudpicker/media/AF1Qip"))
        assertTrue(MediaFiles.inCloud("content://media/picker_get_content/0/com.google.android.apps.photos.cloudpicker/media/x"))
        // Google Photos' own links: a MediaStore item inside (on the phone), or a media key (only in the cloud)
        assertFalse(MediaFiles.inCloud("content://com.google.android.apps.photos.contentprovider/-1/2/content%3A%2F%2Fmedia%2Fexternal%2Fvideo%2Fmedia%2F55/ORIGINAL/NONE/video%2Fmp4/1"))
        assertTrue(MediaFiles.inCloud("content://com.google.android.apps.photos.contentprovider/-1/2/mediakey%3A%2Flocal%253A1a2b/ORIGINAL/NONE/video%2Fmp4/1"))
        // the phone's own files and mi. Edits' own
        assertFalse(MediaFiles.inCloud("content://media/external/video/media/55"))
        assertFalse(MediaFiles.inCloud("file:///data/user/0/x/files/media/a.mp4"))
    }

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

    @Test fun aDamagedProjectsFileKeepsEveryRecording() {
        // projects.json can't be read: it's kept aside, the list comes back empty, and nothing may be cleaned away
        val data = File(ctx.filesDir, "damaged-test").apply { deleteRecursively(); mkdirs() }
        File(data, "projects.json").writeText("{ not json")
        val store = com.jlees.miedits.data.JsonStore(data)
        val loaded = com.jlees.miedits.projects.ProjectsStore(store).apply { load(30) }.projects
        val recording = File(MediaFiles.ownDir(ctx), "voice.m4a").apply { writeText("v") }
        MediaFiles.clean(ctx, loaded, store.hasKeptAside("projects"))
        assertTrue(store.keptAside)
        assertTrue(recording.exists())
        // and at the next launch too, while the kept-aside file is there (the first launch's flag is gone by then)
        val next = com.jlees.miedits.data.JsonStore(data)
        MediaFiles.clean(ctx, com.jlees.miedits.projects.ProjectsStore(next).apply { load(30) }.projects, next.hasKeptAside("projects"))
        assertTrue(recording.exists())
    }

    @Test fun onlyThumbnailsAreKeptInMemory() {
        assertTrue(MediaFiles.cacheable(false, 240))
        assertFalse(MediaFiles.cacheable(false, 1920)) // a full-size frame, used once, would push every thumbnail out
        assertFalse(MediaFiles.cacheable(true, 240))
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
        // every clip whole and in its place: a transition takes nothing off (it's centred on the cut)
        val t = Transition(TransitionKind.FADE_WHITE, 1000)
        val p = Project("p", "V", Kind.VIDEO, createdAt = 0, clips = listOf(
            Clip("a", "file:///a.mp4", "a", 4000, transition = t), Clip("b", "file:///b.mp4", "b", 6000, speed = 2f),
        )).addAudio(AudioClip("m", "file:///m.mp3", "m", AudioKind.MUSIC, 0, 500, 2000))
        val c = composition(p)!!
        assertEquals(4, c.sequences.size) // the main track's picture, its sound on two tracks (a transition), and one lane
        val main = c.sequences[0].editedMediaItems.sumOf { item ->
            val clip = item.mediaItem.clippingConfiguration
            ((clip.endPositionMs - clip.startPositionMs) / item.speedProvider.getSpeed(0)).toLong()
        }
        assertEquals(p.duration(), main)
        assertEquals(7000L, main)
    }

    @Test fun aSplitWithNoTransitionPlaysAsOnePiece() {
        // one shot split twice with cuts: one item over the whole stretch (no stop at each cut)
        val whole = Clip("w", "file:///w.mp4", "w", sourceMs = 9000, inMs = 1000, outMs = 8000)
        val p = Project("p", "V", Kind.VIDEO, clips = listOf(whole), createdAt = 0).splitAt(2000, "w2").splitAt(5000, "w3")
        assertEquals(listOf(listOf(0, 1, 2)), p.previewRuns())
        val items = composition(p)!!.sequences[0].editedMediaItems
        assertEquals(1, items.size)
        assertEquals(1000L, items[0].mediaItem.clippingConfiguration.startPositionMs)
        assertEquals(8000L, items[0].mediaItem.clippingConfiguration.endPositionMs)
        // a transition between them, or framed differently: still one piece (its transition blended inside it, its framing
        // read at each moment; a change of item mid-transition stalled and dropped the second half)
        val faded = p.copy(clips = p.clips.mapIndexed { i, c -> if (i == 0) c.copy(transition = Transition(TransitionKind.FADE, 500), place = Placement(scale = 2f)) else c })
        assertEquals(listOf(listOf(0, 1, 2)), faded.previewRuns())
        assertEquals(1, composition(faded)!!.sequences[0].editedMediaItems.size)
        // a different look, or a gap in the file: pieces of their own
        val graded = p.copy(clips = p.clips.mapIndexed { i, c -> if (i == 2) c.copy(look = com.jlees.miedits.effects.Look(exposure = 1f)) else c })
        assertEquals(listOf(listOf(0, 1), listOf(2)), graded.previewRuns())
        val trimmed = p.trimStart("w3", 6500)
        assertEquals(listOf(listOf(0, 1), listOf(2)), trimmed.previewRuns())
    }

    @Test fun aTransitionsSoundOverlapsAndFadesInThePreview() {
        // two clips cut from the middle of longer files (footage either side), an 800 ms transition between them
        fun two(sound: TransitionSound): Project = Project("p", "V", Kind.VIDEO, createdAt = 0, clips = listOf(
            Clip("a", "file:///a.mp4", "a", sourceMs = 10_000, inMs = 1000, outMs = 4000, transition = Transition(TransitionKind.DISSOLVE, 800, sound)),
            Clip("b", "file:///b.mp4", "b", sourceMs = 10_000, inMs = 2000, outMs = 6000)))
        val blend = two(TransitionSound.BLEND)
        val pieces = blend.soundPieces(blend.previewRuns())
        // the first runs on 400 ms past the cut and fades out over the whole 800; the next starts 400 ms early, fading in
        assertEquals(com.jlees.miedits.editor.SoundPiece(0, 1000, 4400, 0, 0, 800), pieces[0])
        assertEquals(com.jlees.miedits.editor.SoundPiece(1, 1600, 6000, 2600, 800, 0), pieces[1])
        // Keep First: the first clip's to the transition's end; the next's from there
        val first = two(TransitionSound.FIRST).let { it.soundPieces(it.previewRuns()) }
        assertEquals(4400L, first[0].toMs); assertEquals(3400L, first[1].atMs); assertEquals(2400L, first[1].fromMs)
        // Next Right Away: the first's ends as the transition starts; the next's starts there
        val next = two(TransitionSound.NEXT).let { it.soundPieces(it.previewRuns()) }
        assertEquals(3600L, next[0].toMs); assertEquals(2600L, next[1].atMs)
        // the picture plays silent and the sound from two tracks of its own (lanes still their own)
        val c = composition(blend)!!
        assertEquals(3, c.sequences.size)
        assertTrue(c.sequences[0].editedMediaItems.all { it.removeAudio })
    }
}
