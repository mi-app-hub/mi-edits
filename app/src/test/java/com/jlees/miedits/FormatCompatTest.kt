package com.jlees.miedits

import com.jlees.miedits.data.json
import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.TransitionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.jlees.miedits.projects.*
import com.jlees.miedits.media.MediaInfo
import com.jlees.miedits.export.ExportOptions
import com.jlees.miedits.export.exportPlan
import org.junit.Test

/** The saved project format is a contract: older and newer versions of mi. Edits read each other's projects. */
class FormatCompatTest {
    /** A project as the first version saved it: none of the fields added since. */
    private val old = """{"id":"p","name":"Video 1","kind":"video","createdAt":1,
        "clips":[{"id":"c","uri":"file:///a.mp4","name":"a","sourceMs":4000}],
        "audio":[{"id":"s","uri":"file:///m.mp3","name":"m","kind":"music","lane":0,"startMs":0,"sourceMs":2000}]}"""

    /** A project from a later version: fields and choices this version doesn't know. */
    private val newer = """{"id":"p","name":"Video 1","kind":"video","aspect":"21:9","createdAt":1,"stickers":[{"x":1}],
        "clips":[{"id":"c","uri":"file:///a.mp4","name":"a","sourceMs":4000,"transition":{"kind":"spiral","ms":300},"lut":"film"}]}"""

    @Test fun anOlderProjectReadsWithTheDefaults() {
        val p = json.decodeFromString(Project.serializer(), old)
        assertEquals(4000L, p.clips[0].outMs)
        assertEquals(0, p.clips[0].pitch)
        assertEquals(0, p.audio[0].pitch)
        assertEquals(false, p.normalize)
    }

    @Test fun aNewerProjectReadsSkippingWhatItDoesntKnow() {
        val p = json.decodeFromString(Project.serializer(), newer)
        assertEquals(Aspect.PORTRAIT, p.aspect) // an unknown shape falls back to the default
        assertEquals(TransitionKind.CUT, p.clips[0].transition.kind) // so does an unknown transition, keeping its length
        assertEquals(300L, p.clips[0].transition.ms)
    }

    /** A project saved before 2026-12-20's changes: short clips allowed (0.1 s), overlays animated with one length, no
     *  opening or closing, no mirroring of overlays, no detached sound, a keyframed overlay, a smoothly joined clip. */
    private val yesterday = """{"id":"y","name":"Old","kind":"video","createdAt":1,
        "clips":[{"id":"a","uri":"file:///a.mp4","name":"a","sourceMs":4000,"outMs":2000,"linkNext":true,
                  "keys":[{"at":500,"values":{"scale":1.5,"rotation":10}}],"transition":{"kind":"fade","ms":400}},
                 {"id":"b","uri":"file:///b.mp4","name":"b","sourceMs":4000,"inMs":1000,"outMs":1150},
                 {"id":"c","uri":"file:///c.mp4","name":"c","sourceMs":4000,"outMs":3000}],
        "overlays":[{"id":"t","kind":"text","startMs":0,"lengthMs":1500,"text":"Hi","animIn":"fade","animOut":"zoom"},
                    {"id":"v","kind":"video","startMs":1000,"lengthMs":9000,"uri":"file:///v.mp4","sourceMs":9000,
                     "keys":[{"at":0,"values":{"x":0.2,"rotation":170}},{"at":2000,"values":{"x":0.8,"rotation":-170}}]},
                    {"id":"ph","kind":"photo","startMs":0,"lengthMs":180,"uri":"file:///p.jpg"}]}"""

    @Test fun yesterdaysProjectWorksWithTodaysRules() {
        val p = json.decodeFromString(Project.serializer(), yesterday)
        // no opening or closing appears, no overlay is mirrored, detached or re-timed
        assertEquals(TransitionKind.CUT, p.opening.kind); assertEquals(TransitionKind.CUT, p.closing.kind)
        assertEquals(null, p.edgeIn(true)); assertEquals(null, p.edgeIn(false))
        assertTrue(p.overlays.none { it.crop.flipH || it.audioDetached })
        assertEquals(ANIM_MS, p.overlays[0].animMs(true)); assertEquals(ANIM_MS, p.overlays[0].animMs(false))
        // its keyframed turns stay as saved (now that any number of turns is kept, nothing is brought round)
        assertEquals(listOf(170f, -170f), p.overlays[1].keys.map { it.values[Prop.ROTATION] })
        // the edit lasts till the video over it ends (10 s), past its clips
        assertEquals(10_000L, p.duration())
        // a clip shorter than today's least (0.15 s) is kept as it is, by Repair too; a split or speed-up never makes
        // it shorter, and nothing throws on it
        assertEquals(150L, p.clips[1].length())
        val facts = mapOf("file:///a.mp4" to info(4000), "file:///b.mp4" to info(4000), "file:///c.mp4" to info(4000),
            "file:///v.mp4" to info(9000), "file:///p.jpg" to MediaInfo("p", 0, true, false, 100, 100, 0f, still = true))
        val r = repaired(p, { facts[it] }) { "new" }
        assertEquals(listOf("a", "b", "c"), r.project.clips.map { it.id })
        assertEquals(180L, r.project.overlays.first { it.id == "ph" }.lengthMs)
        assertEquals(p.clips, p.splitAt(2100, "x").clips) // inside the short clip: no split
        assertTrue(p.setSpeed("b", 4f).clips[1].length() >= 150L)
        assertTrue(p.trimStart("b", 1100).clips[1].length() >= 150L)
        assertTrue(p.trimEnd("b", 1050).clips[1].length() >= 150L)
        // the framing sliders on the joined clip change only what they set
        val shown = p.clipPlaceAt("a", 1500)!!
        assertEquals(shown.rotation, p.placeClipAt("a", 1500) { it.copy(scale = 3f) }.clipPlaceAt("a", 1500)!!.rotation, 0.01f)
        // it exports: the joined keyframes, its fade, and no opening or closing black
        val plan = exportPlan(p.copy(overlays = emptyList()), ExportOptions(), { it }, "o.mp4")
        val graph = plan.args[plan.args.indexOf("-filter_complex") + 1]
        assertTrue(graph, graph.contains("xfade") && !graph.contains("[ob]") && !graph.contains("[cb]"))
    }

    private fun info(ms: Long) = MediaInfo("f", ms, true, true, 1920, 1080, 30f)

    @Test fun whatThisVersionWritesItReadsBack() {
        val p = json.decodeFromString(Project.serializer(), old)
        assertEquals(p, json.decodeFromString(Project.serializer(), json.encodeToString(Project.serializer(), p)))
    }
}
