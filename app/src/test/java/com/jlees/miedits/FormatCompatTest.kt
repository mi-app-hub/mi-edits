package com.jlees.miedits

import com.jlees.miedits.data.json
import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.TransitionKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** The saved project format is a contract: older and newer versions of mi. Edits read each other's projects. */
class FormatCompatTest {
    /** A project as the first version saved it: none of the fields added since. */
    private val old = """{"id":"p","name":"Video 1","kind":"video","createdAt":1,
        "clips":[{"id":"c","uri":"file:///a.mp4","name":"a","sourceMs":4000}],
        "audio":[{"id":"s","uri":"file:///m.mp3","name":"m","kind":"music","lane":0,"startMs":0,"sourceMs":2000}]}"""

    /** A project from a later version: fields and choices this version doesn't know. */
    private val newer = """{"id":"p","name":"Video 1","kind":"video","aspect":"21:9","createdAt":1,"stickers":[{"x":1}],
        "clips":[{"id":"c","uri":"file:///a.mp4","name":"a","sourceMs":4000,"transition":{"kind":"wipe","ms":300},"lut":"film"}]}"""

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

    @Test fun whatThisVersionWritesItReadsBack() {
        val p = json.decodeFromString(Project.serializer(), old)
        assertEquals(p, json.decodeFromString(Project.serializer(), json.encodeToString(Project.serializer(), p)))
    }
}
