package com.jlees.miedits

import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.data.Settings
import com.jlees.miedits.data.reset
import com.jlees.miedits.editor.Tool
import com.jlees.miedits.editor.TimelineRows
import com.jlees.miedits.editor.dropIndex
import com.jlees.miedits.editor.laneTarget
import com.jlees.miedits.editor.overlayRowTarget
import com.jlees.miedits.editor.toolAfterSelection
import com.jlees.miedits.effects.Crop
import com.jlees.miedits.effects.Looks
import com.jlees.miedits.effects.Mask
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.effects.maskStrength
import com.jlees.miedits.effects.maskWeight
import com.jlees.miedits.export.audioCodecArgs
import com.jlees.miedits.logic.withoutPaths
import com.jlees.miedits.photo.Models
import com.jlees.miedits.photo.aiResultApplies
import com.jlees.miedits.photo.fillRoom
import com.jlees.miedits.photo.withIsolated
import com.jlees.miedits.photo.withRatio
import com.jlees.miedits.photo.onWhite
import com.jlees.miedits.projects.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The structure audit of 2026-12-21: each rule now kept in one place, and the rules that had no test. */
@RunWith(RobolectricTestRunner::class)
class StructureAuditTest {
    private val root = File("src/main/java/com/jlees/miedits").takeIf { it.exists() } ?: File("app/src/main/java/com/jlees/miedits")
    private fun photo(crop: Crop = Crop(), place: Placement = Placement()) =
        Clip("p", "file:///p.jpg", "p", STILL_MAX_MS, still = true, hasAudio = false, width = 4000, height = 3000, crop = crop, place = place)

    // C1: Fill Border's room, one rule for the panel and the action: zoomed in only, there's none
    @Test fun fillBorderHasRoomOnlyWhenThePhotoLeavesSome() {
        assertFalse(fillRoom(photo(place = Placement(scale = 1.5f))))
        assertTrue(fillRoom(photo(place = Placement(scale = 0.8f))))
        assertTrue(fillRoom(photo(place = Placement(rotation = 5f))))
        assertFalse(fillRoom(photo()))
        assertFalse(File(root, "photo/PhotoEditorScreen.kt").readText().contains("room = c.crop.framed"))
    }

    // C2: old sliders are made a look as projects are read; nothing else works them out again
    @Test fun oldSlidersBecomeALookInOnePlace() {
        val users = root.walk().filter { it.extension == "kt" && it.readText().contains("adjust.toLook()") }.map { it.name }.toList()
        assertEquals(listOf("Upgrade.kt"), users)
    }

    // C3: the walkthrough's morph is the app's (its copy lost the guard against a spring's overshoot)
    @Test fun theWalkthroughUsesTheAppsMorphingPill() {
        assertFalse(File(root, "onboarding/Walkthrough.kt").readText().contains("fun GuideMorphPill"))
    }

    // C4: the timeline's rows, one geometry in dp and px
    @Test fun timelineRowsAgreeInDpAndPx() {
        val dp = TimelineRows(64f, mainKeys = true, layers = 2, ovKeys = true, lanes = 3)
        val px = TimelineRows(64f * 2.5f, mainKeys = true, layers = 2, ovKeys = true, lanes = 3, unit = 2.5f)
        assertEquals(dp.mainTop * 2.5f, px.mainTop, 1e-3f)
        assertEquals(dp.laneY(2) * 2.5f, px.laneY(2), 1e-3f)
        // rows in order, none overlapping
        assertTrue(dp.ovTop(1) + dp.ovLane <= dp.mainTop && dp.mainTop + dp.main <= dp.laneY(0) && dp.laneY(2) + dp.lane <= dp.height)
        assertEquals(TimelineRows(64f, false, 0, false, 0).height, 24f + 64f, 1e-3f) // the ruler and the main track alone
    }

    // C5: a drag and the screen reader move an overlay to the same row
    @Test fun anOverlayMovesToTheNextShownRow() {
        val layers = listOf(5, 2) // top first, sparse
        assertEquals(5, overlayRowTarget(layers, 2, -1, alone = false))   // up: joins row 5 (layer + 1 made a new row 3)
        assertEquals(6, overlayRowTarget(layers, 5, -1, alone = false))   // past the top: a new row above
        assertNull(overlayRowTarget(layers, 5, -1, alone = true))         // alone on the top row: no move
        assertEquals(-1, overlayRowTarget(layers, 2, 1, alone = false))   // past the bottom: under them all
        assertEquals(3, laneTarget(listOf(0, 3), 0, 1))                   // the next lane shown
        assertEquals(4, laneTarget(listOf(0, 3), 3, 1))                   // past the last: a new one
        assertEquals(0, laneTarget(listOf(0, 3), 0, -1))                  // above the first: stays
    }

    // C6: an AI result lands only on the picture it was made from; Isolate keeps a crop of its own
    @Test fun anAiResultAppliesOnlyToItsPicture() {
        val c = photo()
        assertTrue(aiResultApplies(c, c.copy(name = "renamed")))
        assertFalse(aiResultApplies(c, c.copy(base = "file:///other.png")))
        assertFalse(aiResultApplies(c, null))
        val box = Crop(left = 0.2f, right = 0.8f)
        assertEquals(box, c.withIsolated("file:///i.png", box).crop)
        val own = Crop(top = 0.1f)
        assertEquals(own, c.copy(crop = own).withIsolated("file:///i.png", box).crop)
        assertFalse(File(root, "photo/PhotoEditorScreen.kt").readText().contains("Retouch.erase("))
    }

    // C7: a spot edit's strength at a pixel: a painted one's brush, inverted once; a shape's weight
    @Test fun aSpotEditsStrengthIsWorkedOutOnce() {
        val brush = byteArrayOf(255.toByte(), 0)
        val painted = Mask("b", "Brush", MaskKind.BRUSH)
        assertEquals(1f, maskStrength(painted, brush, 0, 0f, 0f), 1e-4f)
        assertEquals(0f, maskStrength(painted.copy(invert = true), brush, 0, 0f, 0f), 1e-4f)
        assertEquals(1f, maskStrength(painted.copy(invert = true), brush, 1, 0f, 0f), 1e-4f)
        val oval = Mask("o", "Oval", MaskKind.RADIAL).copy(invert = true)
        assertEquals(maskWeight(oval, 0.9f, 0.5f), maskStrength(oval, null, 0, 0.9f, 0.5f), 1e-4f)
    }

    // C8: a model is up to date when the list names the one here
    @Test fun aModelIsUpToDateWhenTheListNamesIt() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val sha = "a".repeat(64); val newer = "b".repeat(64)
        fun list(s: String) = File(Models.dir(ctx), "models.json").writeText("""{"models":[{"id":"upscale","format":1,"file":"x.tflite","sha256":"$s","bytes":10}]}""")
        File(Models.dir(ctx), "upscale.json").writeText("""{"file":"x.tflite","sha256":"$sha","bytes":10}""")
        list(sha); assertTrue(Models.UPSCALE.upToDate(ctx))
        list(newer); assertFalse(Models.UPSCALE.upToDate(ctx))
    }

    // C9: Reset keeps what belongs to this phone and its history, nothing else
    @Test fun resetKeepsOnlyThePhonesOwnState() {
        val s = Settings(walkthroughSeen = true, spotEditsNoted = true, notifyAsked = true, lastUpdateCheck = 5, lastSeenVersion = 7, fontScale = 1.3f, highPerformance = false)
        val r = s.reset()
        assertEquals(Settings(walkthroughSeen = true, spotEditsNoted = true, notifyAsked = true, lastUpdateCheck = 5, lastSeenVersion = 7), r)
    }

    // C10: one codec table: an OGG export takes the mono fix too
    @Test fun exportAndConverterShareTheirAudioCodecs() {
        assertTrue(audioCodecArgs("ogg").containsAll(listOf("-ac", "2")))
        assertEquals(emptyList<String>(), audioCodecArgs("xyz"))
    }

    // C11: quick cuts are encoded as the preview copies are, at the export's sample rate
    @Test fun quickCutsShareThePreviewEncodeAndTheExportsRate() {
        val a = com.jlees.miedits.media.proxyArgs("in.mp4", "out.mp4"); val enc = com.jlees.miedits.media.PREVIEW_ENCODE
        assertEquals(enc + "out.mp4", a.takeLast(enc.size + 1))
        val src = File(root, "media/QuickCuts.kt").readText()
        assertFalse(src.contains("const val RATE")); assertFalse(src.contains("\"-c:v\", \"mpeg4\""))
    }

    // C12: sizes are the phone's own (Formatter), never worked out by hand
    @Test fun sizesAreFormattedByThePhone() {
        val hand = Regex("""/ 1_000_000\)?\}? ?MB|"%.1f MB"""")
        val found = root.walk().filter { it.extension == "kt" }.flatMap { f -> f.readLines().filter { hand.containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } }.toList()
        assertEquals(emptyList<String>(), found)
    }

    // C13: one filter takes paths, links, addresses and emails out of what an error says
    @Test fun errorsLoseTheirPathsOneWay() {
        assertEquals("Invalid data at for …", withoutPaths("Invalid data /data/x/a.mp3 at 0x7f3a for me@example.com"))
    }

    // T1: rules that change a project, now tested
    @Test fun aHeldClipLandsAmongTheOthersByTheirMiddles() {
        val p = Project("v", "V", Kind.VIDEO, clips = listOf(Clip("a", "file:///a.mp4", "a", 1000), Clip("b", "file:///b.mp4", "b", 1000), Clip("c", "file:///c.mp4", "c", 1000)), createdAt = 0)
        val xOf = { t: Long -> t.toFloat() } // 1 px a ms
        assertEquals(0, dropIndex(p, 2, 100f, xOf))   // c before a's middle: first
        assertEquals(1, dropIndex(p, 0, 1600f, xOf))  // a past b's middle, before c's: second
        assertEquals(2, dropIndex(p, 0, 2900f, xOf))  // a past every middle: last
    }

    @Test fun aRatioFitsThePhotoAsItsTurned() {
        val flat = withRatio(Crop(), 1f, 4000, 3000)
        assertEquals(0.75f, flat.right - flat.left, 1e-4f); assertEquals(1f, flat.bottom - flat.top, 1e-4f)
        val turned = withRatio(Crop(quarter = 1), 1f, 4000, 3000) // shown 3000 wide, 4000 tall
        assertEquals(1f, turned.right - turned.left, 1e-4f); assertEquals(0.75f, turned.bottom - turned.top, 1e-4f)
        assertEquals(Crop(), withRatio(Crop(), null, 4000, 3000)) // free: as it was
    }

    @Test fun aBackupsLookNamesStayInTheLooksFolder() {
        assertTrue(Looks.isPlainCubeName("abc.cube")); assertTrue(Looks.isPlainCubeName("x.CUBE"))
        for (bad in listOf("../x.cube", "a/b.cube", ".x.cube", "x.txt")) assertFalse(bad, Looks.isPlainCubeName(bad))
    }

    @Test fun aPanelAboutTheSelectionClosesWhenItGoes() {
        assertNull(toolAfterSelection(Tool.SPEED, "clip", null, selected = false))          // nothing selected
        assertNull(toolAfterSelection(Tool.SPEED, "clip", "overlay", selected = true))      // another kind
        assertEquals(Tool.TRANSITION, toolAfterSelection(Tool.TRANSITION, "clip", "transition", selected = true)) // the join beside it
        assertEquals(Tool.EFFECTS, toolAfterSelection(Tool.EFFECTS, null, null, selected = false)) // the whole sound's
        assertNull(toolAfterSelection(Tool.ADD, null, "clip", selected = true))             // Add closes once something's picked
        assertEquals(Tool.SPEED, toolAfterSelection(Tool.SPEED, "clip", "clip", selected = true))
        // Change Sticker isn't a clip's: it closes once a clip is picked (it stayed as Add a Sticker), stays on a sticker
        assertNull(toolAfterSelection(Tool.STICKER, "overlay:STICKER", "clip", selected = true))
        assertEquals(Tool.STICKER, toolAfterSelection(Tool.STICKER, null, "overlay:STICKER", selected = true))
    }

    // ponytail round: the shared pieces keep their old answers
    @Test fun theBoxRoundWhatsMarkedIsOneRule() {
        val a = ByteArray(16); a[1 * 4 + 2] = 200.toByte(); a[2 * 4 + 1] = 200.toByte() // (2,1) and (1,2) in a 4×4
        assertArrayEquals(intArrayOf(1, 1, 3, 3), com.jlees.miedits.photo.Retouch.alphaBox(a, 4, 4))
        assertNull(com.jlees.miedits.photo.Retouch.alphaBox(ByteArray(16), 4, 4))
        val c = com.jlees.miedits.photo.Retouch.keptCrop(a, 4, 4)!!
        assertEquals(0.23f, c.left, 1e-4f); assertEquals(0.77f, c.right, 1e-4f)
    }

    @Test fun aSheetOpensAsTheHomePillsDoes() {
        assertTrue(com.jlees.miedits.home.sheetOpens(0.2f, 0f))
        assertTrue(com.jlees.miedits.home.sheetOpens(0.05f, 900f))
        assertFalse(com.jlees.miedits.home.sheetOpens(0.1f, 100f))
        assertFalse(com.jlees.miedits.home.sheetOpens(0.01f, 900f))
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun seeThroughGoesWhiteNotBlack() {
        val b = android.graphics.Bitmap.createBitmap(2, 1, android.graphics.Bitmap.Config.ARGB_8888)
        b.setPixel(0, 0, 0x00000000); b.setPixel(1, 0, 0xFF0000FF.toInt())
        val out = b.onWhite()
        assertEquals(0xFFFFFFFF.toInt(), out.getPixel(0, 0)); assertEquals(0xFF0000FF.toInt(), out.getPixel(1, 0))
    }

    // ux-motion review: Settings goes back a level faster than it goes in; the shared tokens take a delay
    @Test fun goingBackIsFasterThanGoingIn() {
        val exit = com.jlees.miedits.ui.common.Motion.exit<Float>(400, delay = 300) as androidx.compose.animation.core.TweenSpec<Float>
        assertEquals(400, exit.durationMillis); assertEquals(300, exit.delay)
        val src = File(root, "ui/settings/SettingsView.kt").readText()
        assertTrue(src.contains("slideInHorizontally(Motion.enter(150))")); assertFalse(src.contains("tween(900"))
    }
}
