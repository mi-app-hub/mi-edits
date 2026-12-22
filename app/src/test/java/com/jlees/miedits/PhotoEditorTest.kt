package com.jlees.miedits

import com.jlees.miedits.effects.Crop
import com.jlees.miedits.effects.flippedAsSeen
import com.jlees.miedits.effects.rotatedClockwise
import com.jlees.miedits.effects.Mask
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.photo.AiPage
import com.jlees.miedits.photo.SPOT_STARTS
import com.jlees.miedits.photo.aiPages
import com.jlees.miedits.photo.photoFacts
import com.jlees.miedits.projects.Clip
import com.jlees.miedits.editor.deleteWithUndo
import com.jlees.miedits.projects.asOriginal
import com.jlees.miedits.projects.photoEdited
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.launch

/** The photo editor made as the others (the user, 2026-12-20): every AI tool in one panel, Looks in Adjust, its facts. */
class PhotoEditorTest {
    @Test fun everyAiToolIsInTheAiPanel() {
        // a photo project's every one; a photo on a video's timeline only Erase (Enhance and Fill Border work on a photo
        // project's own photo); a photo over the video none
        assertEquals(listOf(AiPage.ERASE, AiPage.ISOLATE, AiPage.ENHANCE, AiPage.FILL), aiPages(inVideo = false, overlay = false))
        assertEquals(listOf(AiPage.ERASE), aiPages(inVideo = true, overlay = false))
        assertTrue(aiPages(inVideo = true, overlay = true).isEmpty())
        // selecting a subject is a spot edit: Spot Edits' (in AI it moved you there, the user, 2026-12-20)
        assertEquals(2, SPOT_STARTS.count { it.kind == MaskKind.SUBJECT })
    }

    @Test fun theEraseBarIsCloseModesAndDoneOrErase() {
        fun captions(painted: Boolean, busy: Boolean = false) = com.jlees.miedits.photo.eraseTools(painted, busy, find = true, {}, {}, {}, {}).map { it.caption }
        // nothing marked: Done closes it
        assertEquals(listOf("Close", "Find Objects", "Paint Only", "Done"), captions(painted = false))
        // something marked: Done is Erase (and while erasing, dimmed)
        assertEquals("Erase", captions(painted = true).last())
        assertFalse(com.jlees.miedits.photo.eraseTools(true, true, true, {}, {}, {}, {}).last().enabled)
        // Find Objects is on by default (the mode chosen is the one lit)
        assertTrue(com.jlees.miedits.photo.eraseTools(false, false, true, {}, {}, {}, {})[1].on)
    }

    @Test fun anEnhancedPhotoStaysEnhancedThroughEraseAndFill() {
        // Enhance won't run on its own output (it paints it): an Erase or Fill of an enhanced photo keeps the mark, which
        // it lost before (named "Erased …", Enhance ran over its own output again)
        val enhanced = "file:///data/files/media/Enhanced 1a2b3c4d.jpg"
        assertTrue(com.jlees.miedits.photo.Retouch.isEnhanced(enhanced))
        assertEquals("Enhanced Erased", com.jlees.miedits.photo.Retouch.carried("Erased", enhanced))
        assertEquals("Filled", com.jlees.miedits.photo.Retouch.carried("Filled", "file:///data/files/media/IMG_1.jpg"))
        assertTrue(com.jlees.miedits.photo.Retouch.isEnhanced("file:///x/" + com.jlees.miedits.photo.Retouch.carried("Erased", enhanced) + " 9.jpg"))
    }

    @Test fun aPhotoAtAGlance() {
        val c = Clip("p", "file:///p.jpg", "p", 3000, width = 4000, height = 3000, still = true)
        assertEquals("4000×3000", photoFacts(c))
        // cropped: the size it'll be saved at; spot edits counted
        val cropped = c.copy(crop = Crop(left = 0f, top = 0f, right = 0.5f, bottom = 1f), masks = listOf(Mask("m", "Sky", MaskKind.LINEAR), Mask("n", "Oval", MaskKind.RADIAL)))
        assertEquals("2000×3000 · 2 spot edits", photoFacts(cropped))
    }

    @Test fun onlySpotEditsThatChangeSomethingKeepFillBorderFromRunning() {
        // an untouched Background selection changes nothing: it blocked Fill Border, "spot edits" no one had made
        val empty = Mask("b", "Background", MaskKind.SUBJECT, invert = true)
        val sky = Mask("s", "Sky", MaskKind.LINEAR, look = com.jlees.miedits.effects.Look(exposure = -0.5f))
        assertTrue(com.jlees.miedits.photo.fillBlockers(listOf(empty)).isEmpty())
        // one that changes something would be left behind as the photo moves: named (hidden too: it'd show out of place)
        assertEquals(listOf("Sky"), com.jlees.miedits.photo.fillBlockers(listOf(empty, sky.copy(on = false))).map { it.name })
    }

    @Test fun aPhotoCanAlwaysGoBackToItsOriginal() {
        val c = Clip("p", "file:///p.jpg", "p", 3000, width = 4000, height = 3000, still = true)
        assertFalse(c.photoEdited)
        // enhanced (bigger), cropped, a look, a spot edit, framed: every one of them goes, and its size is its file's again
        val edited = c.copy(base = "file:///media/Enhanced 1.jpg", width = 8000, height = 6000, crop = Crop(left = 0.1f),
            look = com.jlees.miedits.effects.Look(exposure = 0.5f), masks = listOf(Mask("m", "Sky", MaskKind.LINEAR)),
            place = com.jlees.miedits.projects.Placement(scale = 0.8f))
        assertTrue(edited.photoEdited)
        val back = edited.asOriginal(4000, 3000)
        assertEquals(c, back)
        assertEquals("file:///p.jpg", back.picture)
    }

    @Test fun filesTheOpenPhotosUndoNeedsAreKept() {
        // an Erase's picture undone is only in the history: the cleaner (a project deleted for good meanwhile) deleted it,
        // and Redo, or Undo back past it, found nothing
        val c = Clip("p", "file:///p.jpg", "p", 3000, width = 4000, height = 3000, still = true)
        val ed = com.jlees.miedits.editor.EditorState(com.jlees.miedits.projects.Project(id = "x", name = "x", kind = com.jlees.miedits.projects.Kind.PHOTO, createdAt = 0, editedAt = 0, clips = listOf(c))) {}
        ed.edit { copy(clips = clips.map { it.copy(base = "file:///media/Erased 1.jpg") }) }
        ed.undo()
        assertTrue("file:///media/Erased 1.jpg" in ed.historyUris())
        assertTrue("file:///p.jpg" in ed.historyUris())
    }

    @Test fun aSpotEditIsPlacedWithTheSmallBar() {
        // as Erase's (the user, 2026-12-20: in the panel the brush and hints left the photo tiny): Close, its modes, Done
        fun captions(kind: MaskKind) = com.jlees.miedits.photo.spotTools(kind, rubbing = false, inverted = false, {}, {}, {}, {}).map { it.caption }
        assertEquals(listOf("Close", "Add", "Remove", "Done"), captions(MaskKind.BRUSH))
        assertEquals(listOf("Close", "Add", "Remove", "Done"), captions(MaskKind.SUBJECT))
        assertEquals(listOf("Close", "Invert", "Done"), captions(MaskKind.RADIAL))
        // the mode in use is the one lit; Done is never the filled action
        val t = com.jlees.miedits.photo.spotTools(MaskKind.BRUSH, rubbing = true, inverted = false, {}, {}, {}, {})
        assertTrue(t[2].on); assertFalse(t[1].on); assertFalse(t.last().on)
    }

    @Test fun halfWrittenPicturesAreCleanedButNothingUsed() {
        // an AI result is written hidden and renamed once whole (an empty "Erased" file was kept as the picture and
        // the photo never showed); one a stopped app left half-written goes at the next clean
        val m = com.jlees.miedits.media.MediaFiles
        assertTrue(m.cleanable(".Erased 1a2b.jpg.part", used = false))
        assertFalse(m.cleanable("rocket.jpg", used = true))
        assertTrue(m.cleanable("Erased 1a2b.jpg", used = false))
        assertFalse(m.cleanable(".nomedia", used = false))
    }

    @Test fun isolateIsErasesBarWithItsOwnAction() {
        fun captions(painted: Boolean) = com.jlees.miedits.photo.eraseTools(painted, false, true, {}, {}, {}, {}, isolate = true).map { it.caption }
        assertEquals(listOf("Close", "Find Objects", "Paint Only", "Done"), captions(false))
        assertEquals("Isolate", captions(true).last())
        // only the plain spot edits: selections and shapes, none with a look of its own (the presets went, the user, 2026-12-20)
        assertEquals(listOf("Select Subject", "Select Background", "Gradient", "Oval", "Brush"), SPOT_STARTS.map { it.label })
        assertTrue(SPOT_STARTS.all { it.make("x", 1f).look.isNone })
    }

    @Test fun anIsolatedSubjectIsCroppedRoundWithRoom() {
        // a 100×50 picture kept from x 20..39, y 10..29: the crop round it, 2% of room each side, never past the edges
        val w = 100; val h = 50
        val a = ByteArray(w * h) { i -> if (i % w in 20..39 && i / w in 10..29) -1 else 0 }
        val c = com.jlees.miedits.photo.Retouch.keptCrop(a, w, h)!!
        assertEquals(0.18f, c.left, 1e-4f); assertEquals(0.18f, c.top, 1e-4f)
        assertEquals(0.42f, c.right, 1e-4f); assertEquals(0.62f, c.bottom, 1e-4f)
        assertNull(com.jlees.miedits.photo.Retouch.keptCrop(ByteArray(w * h), w, h))
        val edge = ByteArray(w * h) { i -> if (i % w == 0) -1 else 0 }
        assertEquals(0f, com.jlees.miedits.photo.Retouch.keptCrop(edge, w, h)!!.left, 0f)
    }

    @Test fun theAisMarkingIsAnOutlineOverAFaintFill() {
        // marked: a 10×10 block in a 20×20 picture; its edge solid in the accent, inside it faint, outside nothing
        // (it was the spot edits' red tint all over, the user, 2026-12-20)
        val w = 20; val h = 20; val pink = 0xE83E8C
        val wts = FloatArray(w * h) { i -> if (i % w in 5..14 && i / w in 5..14) 1f else 0f }
        val px = com.jlees.miedits.photo.markPixels(wts, w, h, pink, edge = 1)
        fun at(x: Int, y: Int) = px[y * w + x]
        assertEquals(0xFF shl 24 or pink, at(5, 10))            // its edge
        assertEquals(pink, at(10, 10) and 0xFFFFFF)             // inside: the accent,
        assertTrue((at(10, 10) ushr 24) in 1..40)               // very faint
        assertEquals(0, at(2, 2))                               // outside: nothing
    }

    @Test fun eachStrokeAddsToWhatsMarkedAndUndoesOneAtATime() {
        // drawing again after something was found started it afresh (the earlier find vanished); now each stroke adds
        val st = { x: Float -> com.jlees.miedits.effects.Stroke(listOf(x), listOf(0.5f), 0.05f, 0f, false) }
        val base = Mask("erase", "Erase", MaskKind.BRUSH)
        val h = com.jlees.miedits.photo.MarkHistory()
        val one = listOf(st(0.1f))
        h.commit(h.now.after(one, "found-1.png"))
        // a second stroke that finds nothing is kept as painted, beside what was found
        val two = one + st(0.5f)
        h.commit(h.now.after(two, null))
        assertEquals("found-1.png", h.now.found); assertEquals(listOf(st(0.5f)), h.now.painted)
        // a third, still being looked at, shows with them
        val m = h.now.mask(base, listOf(st(0.9f)))
        assertEquals("found-1.png", m.image); assertEquals(listOf(st(0.5f), st(0.9f)), m.strokes)
        // Undo a stroke at a time, Redo back
        assertEquals(one, h.undo()!!.strokes)
        assertEquals(emptyList<Any>(), h.undo()!!.strokes)
        assertNull(h.undo())
        assertEquals(one, h.redo()!!.strokes)
    }

    @Test fun theEditorsUndoTakesAToolsStepsFirst() {
        // while marking, Undo undoes the drawing, then the photo's edits once there's none left (the user, 2026-12-20)
        val c = Clip("p", "file:///p.jpg", "p", 3000, width = 4000, height = 3000, still = true)
        val ed = com.jlees.miedits.editor.EditorState(com.jlees.miedits.projects.Project(id = "x", name = "x", kind = com.jlees.miedits.projects.Kind.PHOTO, createdAt = 0, editedAt = 0, clips = listOf(c))) {}
        ed.edit { copy(name = "y") }
        var strokes = 2
        ed.steps = com.jlees.miedits.editor.EditorState.Steps({ strokes > 0 }, { false }, { strokes-- }, {})
        ed.undo(); ed.undo()
        assertEquals(0, strokes); assertEquals("y", ed.project.name)
        assertTrue(ed.canUndo)
        ed.undo()
        assertEquals("x", ed.project.name)
    }

    @Test fun theOriginalIsZoomedAsThePhotoOnlyWhenItsTheSameShape() {
        // Compare shows the photo's own file: zoomed as the edited one when they're the same shape (an Erase, a look),
        // whole when a crop, Fill Border or Isolate changed it (and a half-size copy is still the same shape)
        assertTrue(com.jlees.miedits.photo.sameShape(4000, 3000, 1024, 768))
        assertFalse(com.jlees.miedits.photo.sameShape(4000, 3000, 84, 295))
        assertFalse(com.jlees.miedits.photo.sameShape(0, 0, 10, 10))
    }

    @Test fun perspectiveTurnsAndMirrorsWithThePhoto() {
        // (Crop's Rotate and Mirror, as Google Photos'): the corners go with the picture, four turns or two mirrors put it back
        val k = listOf(0.1f, 0.05f, 0.9f, 0f, 1f, 1f, 0f, 0.95f)
        val c = Crop(keystone = k, left = 0.1f, right = 0.8f)
        var r = c; repeat(4) { r = r.rotatedClockwise() }
        assertEquals(c.keystone.map { Math.round(it * 1000) }, r.keystone.map { Math.round(it * 1000) })
        assertEquals(c.quarter, r.quarter); assertEquals(c.left, r.left, 1e-5f); assertEquals(c.right, r.right, 1e-5f); assertEquals(c.top, r.top, 1e-5f)
        // one turn: the old bottom-left corner (0, 0.95) is the new top-left, at 1 - 0.95, 0
        val once = c.rotatedClockwise()
        assertEquals(0.05f, once.keystone[0], 1e-4f); assertEquals(0f, once.keystone[1], 1e-4f)
        // mirrored: the top-left takes the top-right's place, across
        val m = c.flippedAsSeen()
        assertEquals(1f - 0.9f, m.keystone[0], 1e-4f); assertEquals(0f, m.keystone[1], 1e-4f)
        assertEquals(k, m.flippedAsSeen().keystone.map { Math.round(it * 1e4f) / 1e4f })
    }

    @Test fun aPerspectiveCornerStaysOnThePhotoAndNeverFolds() {
        val none = com.jlees.miedits.effects.KEYSTONE_NONE
        // pulled in: kept
        val pulled = com.jlees.miedits.effects.movedCorner(emptyList(), 0, 0.2f, 0.1f)
        assertEquals(0.2f, pulled[0], 1e-6f); assertEquals(0.1f, pulled[1], 1e-6f)
        // pushed past the photo: held at its edge; past its neighbour: held a tenth short of it
        assertEquals(0f, com.jlees.miedits.effects.movedCorner(emptyList(), 0, -0.5f, 0f).let { if (it.isEmpty()) 0f else it[0] }, 0f)
        assertEquals(0.9f, com.jlees.miedits.effects.movedCorner(emptyList(), 0, 2f, 0f)[0], 1e-6f)
        // back where it started: no perspective at all
        assertTrue(com.jlees.miedits.effects.movedCorner(pulled, 0, -0.2f, -0.1f).isEmpty())
        assertEquals(8, none.size)
        // its bar: Cancel, Reset (only once something's moved), Done
        val t = com.jlees.miedits.photo.perspectiveTools(false, {}, {}, {})
        assertEquals(listOf("Cancel", "Reset", "Done"), t.map { it.caption }); assertFalse(t[1].enabled)
    }

    @Test fun aCropSavedBeforePerspectiveReadsAsNone() {
        // (a field added with a default: older projects read on as they were)
        val old = com.jlees.miedits.data.json.decodeFromString(Crop.serializer(), """{"quarter":1,"left":0.1}""")
        assertTrue(old.keystone.isEmpty()); assertEquals(1, old.quarter)
        val k = Crop(keystone = listOf(0.1f, 0f, 1f, 0f, 1f, 1f, 0f, 1f))
        assertEquals(k, com.jlees.miedits.data.json.decodeFromString(Crop.serializer(), com.jlees.miedits.data.json.encodeToString(Crop.serializer(), k)))
    }

    @Test fun theBorderIsTheSliderAndTheShapesAlone() {
        // no fingers on the photo any more (the user, 2026-12-20): Fill Border's hint says what to use instead of a pinch
        val hint = com.jlees.miedits.photo.fillHint(emptyList(), room = false)!!
        assertFalse(hint.contains("inch")); assertTrue(hint.contains("border"))
        assertNull(com.jlees.miedits.photo.fillHint(emptyList(), room = true))
        assertTrue(com.jlees.miedits.photo.fillHint(listOf("Sky"), room = true)!!.contains("Sky"))
    }

    @Test fun noPerspectiveCornerOpensPast180() {
        // the top-left dragged in past the line from top-right to bottom-left (0.8, 0.8): it would open past 180° and
        // fold the picture; it stops convex instead, every corner under the most
        val k = com.jlees.miedits.effects.movedCorner(emptyList(), 0, 0.8f, 0.8f)
        assertTrue(com.jlees.miedits.effects.convexCorners(k))
        assertTrue(k[0] + k[1] < 1f) // short of the diagonal
        // one step at a time, the same
        var step = emptyList<Float>(); repeat(40) { step = com.jlees.miedits.effects.movedCorner(step, 0, 0.03f, 0.03f) }
        assertTrue(com.jlees.miedits.effects.convexCorners(step))
        // a shape with a corner bent past 180° isn't convex; the whole picture is
        assertFalse(com.jlees.miedits.effects.convexCorners(listOf(0.7f, 0.7f, 1f, 0f, 1f, 1f, 0f, 1f)))
        assertTrue(com.jlees.miedits.effects.convexCorners(com.jlees.miedits.effects.KEYSTONE_NONE))
        // an ordinary pull stays as dragged
        val pulled = com.jlees.miedits.effects.movedCorner(emptyList(), 1, -0.2f, 0.1f)
        assertEquals(0.8f, pulled[2], 1e-5f); assertEquals(0.1f, pulled[3], 1e-5f)
    }

    @Test fun spotEditsSaysItsAdvancedOnce() {
        // the first time it opens on an install, a note; never again once shown (and not for any other tool)
        val fresh = com.jlees.miedits.data.Settings()
        assertTrue(com.jlees.miedits.photo.spotEditsNoteDue(true, fresh))
        assertFalse(com.jlees.miedits.photo.spotEditsNoteDue(false, fresh))
        assertFalse(com.jlees.miedits.photo.spotEditsNoteDue(true, fresh.copy(spotEditsNoted = true)))
        // a settings file from before the note reads as not shown yet
        assertFalse(com.jlees.miedits.data.json.decodeFromString(com.jlees.miedits.data.Settings.serializer(), "{}").spotEditsNoted)
        assertTrue(com.jlees.miedits.photo.SPOT_EDITS_NOTE.contains("advanced"))
        // one developer: "I", not "we"
        assertFalse(Regex("\\bwe\\b|we're", RegexOption.IGNORE_CASE).containsMatchIn(com.jlees.miedits.photo.SPOT_EDITS_NOTE))
    }

    // ---- the photo editor audit's fixes (2026-12-20)

    @Test fun aNewStrokeKeepsTheOnesBeforeIt() {
        // the first move of a stroke came before the mask was drawn again, and "the last stroke" then was the one before:
        // every new stroke took the previous one away. A stroke is laid onto the strokes there as it began
        val st = { x: Float -> com.jlees.miedits.effects.Stroke(listOf(x), listOf(0.5f), 0.05f, 0f, false) }
        val before = listOf(st(0.1f))
        val grown = com.jlees.miedits.effects.Stroke(listOf(0.5f, 0.6f), listOf(0.5f, 0.5f), 0.05f, 0f, false)
        assertEquals(listOf(st(0.1f), grown), com.jlees.miedits.photo.withStroke(before, grown))
    }

    @Test fun aCancelledJobLeavesNothingBusy() = kotlinx.coroutines.runBlocking {
        // Cancel ends AI work in a CancellationException: the busy flag set before it was left set for good (Erase greyed
        // out till the photo was opened again)
        var busy = false
        val job = launch { com.jlees.miedits.photo.AiWork.whileBusy({ busy = it }) { kotlinx.coroutines.delay(60_000) } }
        kotlinx.coroutines.delay(50); assertTrue(busy)
        job.cancel(); job.join()
        assertFalse(busy)
    }

    @Test fun twoAiJobsEachEndOnlyThemselves() = kotlinx.coroutines.runBlocking {
        // the first to end cleared the other's too: its Cancel and the cleaner's hold went while it still ran
        val w = com.jlees.miedits.photo.AiWork
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        val a = launch { w.run("a", "Enhancing", false) { first.await() } }
        kotlinx.coroutines.delay(20)
        val b = launch { w.run("a", "Erasing", false) { kotlinx.coroutines.delay(60_000) } }
        kotlinx.coroutines.delay(20)
        first.complete(Unit); a.join()
        assertEquals("a", w.clip); assertEquals("Erasing", w.label)
        b.cancel(); b.join()
        assertNull(w.clip)
    }

    @Test fun cancellingAGesturePutsItBackWithNothingToUndo() {
        // Crop's X: the mode's one gesture undone as if it never was (set back by an edit, then ended, it left a step
        // that Undo brought the straightening back with)
        val c = Clip("p", "file:///p.jpg", "p", 3000, width = 4000, height = 3000, still = true)
        val ed = com.jlees.miedits.editor.EditorState(com.jlees.miedits.projects.Project(id = "x", name = "x", kind = com.jlees.miedits.projects.Kind.PHOTO, createdAt = 0, editedAt = 0, clips = listOf(c))) {}
        ed.live { copy(clips = clips.map { it.copy(crop = Crop(straighten = 8f)) }) }
        ed.live { copy(clips = clips.map { it.copy(crop = Crop(straighten = 12f)) }) }
        ed.cancelGesture()
        assertEquals(0f, ed.project.clips[0].crop.straighten, 0f)
        assertFalse(ed.canUndo)
    }

    @Test fun aChosenShapeHoldsWhenThePhotoCantFollow() {
        // 9:16 on a wide photo is already the full height: dragging its right side out widened it while the chip said 9:16
        val tw = 4000; val th = 3000; val want = 9f / 16f
        val start = Crop(left = 0.33f, right = 0.33f + 3000f * want / 4000f, top = 0f, bottom = 1f)
        val dragged = com.jlees.miedits.photo.draggedCrop(start, 7, 0.2f, 0f, want, tw, th)
        assertEquals(want, (dragged.right - dragged.left) * tw / ((dragged.bottom - dragged.top) * th), 1e-3f)
        // a free crop still goes where it's dragged
        assertEquals(0.53f + 3000f * want / 4000f - 0.2f, com.jlees.miedits.photo.draggedCrop(start, 7, 0.2f, 0f, null, tw, th).right - 0.2f + 0.2f - 0f, 0.3f)
        // the top edge on a tall shape: the width follows, held to the photo
        val tall = com.jlees.miedits.photo.draggedCrop(start, 6, 0f, -0.3f, want, tw, th)
        assertEquals(want, (tall.right - tall.left) * tw / ((tall.bottom - tall.top) * th), 1e-3f)
    }

    @Test fun rotatingTurnsTheRatioChip() {
        // 16:9 turned is 9:16; 4:5 turned (5:4) isn't a chip, so Free; Original and 1:1 stay
        val names = com.jlees.miedits.photo.CROP_RATIOS.map { it.first }
        fun turned(n: String) = names[com.jlees.miedits.photo.turnedRatio(names.indexOf(n))]
        assertEquals("9:16", turned("16:9")); assertEquals("16:9", turned("9:16"))
        assertEquals("Free", turned("4:5")); assertEquals("Original", turned("Original")); assertEquals("1:1", turned("1:1"))
    }

    @Test fun screenReadersCanDoWhatTheHandlesDo() {
        val c = Crop(left = 0.2f, right = 0.6f, top = 0.2f, bottom = 0.8f)
        // smaller and bigger keep its shape; moved, it stays on the photo
        val ratio = { k: Crop -> (k.right - k.left) / (k.bottom - k.top) }
        assertEquals(ratio(c), ratio(com.jlees.miedits.photo.nudgedCrop(c, com.jlees.miedits.photo.CropNudge.BIGGER, null, 100, 100)), 1e-4f)
        assertEquals(ratio(c), ratio(com.jlees.miedits.photo.nudgedCrop(c, com.jlees.miedits.photo.CropNudge.SMALLER, null, 100, 100)), 1e-4f)
        val far = (1..30).fold(c) { k, _ -> com.jlees.miedits.photo.nudgedCrop(k, com.jlees.miedits.photo.CropNudge.LEFT, null, 100, 100) }
        assertEquals(0f, far.left, 1e-5f)
        val huge = (1..30).fold(c) { k, _ -> com.jlees.miedits.photo.nudgedCrop(k, com.jlees.miedits.photo.CropNudge.BIGGER, null, 100, 100) }
        assertTrue(huge.left >= -1e-5f && huge.right <= 1f + 1e-5f && huge.top >= -1e-5f && huge.bottom <= 1f + 1e-5f)
        // smaller never grows a tiny frame
        val tiny = Crop(left = 0.5f, right = 0.56f, top = 0.5f, bottom = 0.56f)
        assertTrue(com.jlees.miedits.photo.nudgedCrop(tiny, com.jlees.miedits.photo.CropNudge.SMALLER, null, 100, 100).let { it.right - it.left } <= 0.0600001f)
        // a perspective corner pulled in stays convex, however often
        val k = (1..60).fold(emptyList<Float>()) { kk, _ -> com.jlees.miedits.photo.nudgedCorner(kk, 0, 1f) }
        assertTrue(com.jlees.miedits.effects.convexCorners(k))
        // an oval grows; a gradient only moves
        val oval = Mask("o", "Oval", MaskKind.RADIAL, rx = 0.2f, ry = 0.2f)
        assertEquals(0.22f, com.jlees.miedits.photo.nudgedMask(oval, com.jlees.miedits.photo.MaskNudge.BIGGER).rx, 1e-5f)
        assertEquals(4, com.jlees.miedits.photo.maskNudges(MaskKind.LINEAR).size)
    }

    @Test fun closeWaitsWhileErasing() {
        // Close took away what was found while Erase was still reading it
        val t = com.jlees.miedits.photo.eraseTools(true, true, true, {}, {}, {}, {}, running = true)
        assertFalse(t.first().enabled)
        assertTrue(com.jlees.miedits.photo.eraseTools(true, true, true, {}, {}, {}, {}).first().enabled)
    }

    @Test fun onlyTheModelsHereNowKeepTheirGraphicsChipCopies() {
        val keep = listOf("erase-0123456789abcdef", "select-fedcba9876543210")
        assertFalse(com.jlees.miedits.photo.Models.staleGpuCopy("erase-0123456789abcdef_gpu.bin", keep))
        assertTrue(com.jlees.miedits.photo.Models.staleGpuCopy("erase_hq-0123456789abcdef.bin", keep))
        assertTrue(com.jlees.miedits.photo.Models.staleGpuCopy("erase-aaaaaaaaaaaaaaaa.bin", keep))
    }

    @Test fun anIsolatedPhotoIsSeeThrough() {
        assertTrue(com.jlees.miedits.photo.Retouch.anySeeThrough(intArrayOf(0xFF000000.toInt(), 0x00FFFFFF)))
        assertFalse(com.jlees.miedits.photo.Retouch.anySeeThrough(intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt())))
    }

    // ---- the changes audit's fixes (2026-12-20)

    private fun photoEditor(): com.jlees.miedits.editor.EditorState {
        val c = Clip("p", "file:///p.jpg", "p", 3000, width = 4000, height = 3000, still = true)
        return com.jlees.miedits.editor.EditorState(com.jlees.miedits.projects.Project(id = "x", name = "x", kind = com.jlees.miedits.projects.Kind.PHOTO, createdAt = 0, editedAt = 0, clips = listOf(c))) {}
    }

    @Test fun redoBringsBackWhatWasUndoneLastFirst() {
        // a stroke undone, then the photo's edit: Redo brings the edit back first (it took the stroke's first), and a
        // new stroke leaves the photo's old Redo behind (it brought an undone Erase back under new marks)
        val ed = photoEditor()
        ed.edit { copy(name = "erased") }
        var strokes = 1; var redoable = 0
        ed.steps = com.jlees.miedits.editor.EditorState.Steps({ strokes > 0 }, { redoable > 0 }, { strokes--; redoable++ }, { strokes++; redoable-- })
        ed.undo(); ed.undo()
        assertEquals(0, strokes); assertEquals("x", ed.project.name)
        ed.redo()
        assertEquals("erased", ed.project.name); assertEquals(0, strokes)
        ed.redo()
        assertEquals(1, strokes)
        // undone again, then a new stroke: nothing of the photo's to redo
        ed.undo(); ed.undo()
        ed.clearRedo(); redoable = 0
        assertFalse(ed.canRedo)
    }

    @Test fun aDeletionsUndoSkipsTheDrawingsSteps() {
        // a deleted thing's notice undoes the deletion, never a marked stroke that happens to be open
        val ed = photoEditor()
        var strokes = 3
        ed.steps = com.jlees.miedits.editor.EditorState.Steps({ strokes > 0 }, { false }, { strokes-- }, {})
        ed.deleteWithUndo("Deleted") { copy(name = "gone") }
        (com.jlees.miedits.ui.common.Notices.current as com.jlees.miedits.ui.common.Undo).undo()
        assertEquals("x", ed.project.name); assertEquals(3, strokes)
    }

    @Test fun theEraseActionIsFilledNotSelected() {
        // read as "selected" by a screen reader: it's an action, drawn filled
        val last = com.jlees.miedits.photo.eraseTools(true, false, true, {}, {}, {}, {}).last()
        assertTrue(last.filled); assertFalse(last.on)
    }

    @Test fun thePrivacyPagesSayTheModelsRealSizes() {
        // they said 6 to 22 MB after the models changed (the audit 2026-12-20): what models.json lists, in whole MB
        val sizes = Regex("\"bytes\":\\s*(\\d+)").findAll(java.io.File("../models/models.json").readText()).map { (it.groupValues[1].toLong() + 500_000) / 1_000_000 }.toList()
        val said = "${sizes.min()} to ${sizes.max()} MB"
        for (f in listOf("../PRIVACY.md", "../README.md", "../docs/src/app/privacy/page.tsx")) assertTrue("$f says $said", java.io.File(f).readText().contains(said))
    }

    @Test fun thePrivacyPagesNameEveryToolThatDownloadsAModel() {
        // Isolate and Fill Border download models too, and the policy named only three (the privacy audit 2026-12-20)
        val tools = com.jlees.miedits.photo.AiPage.entries.map { it.label } + "Select Subject"
        for (f in listOf("../PRIVACY.md", "../docs/src/app/privacy/page.tsx")) {
            val text = java.io.File(f).readText().replace(Regex("\\s+"), " ")
            for (t in tools) assertTrue("$f names $t", text.contains(t))
        }
    }
}
