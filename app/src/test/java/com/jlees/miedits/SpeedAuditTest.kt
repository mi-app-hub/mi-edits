package com.jlees.miedits

import com.jlees.miedits.data.JsonStore
import com.jlees.miedits.data.json
import com.jlees.miedits.projects.*
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The speed audit of 2026-12-20: each fix, failing without it. */
class SpeedAuditTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun leanRunsHoldEveryDecoderToTwoThreadsToo() {
        val args = listOf("-ss", "1", "-i", "a.mp4", "-i", "b.mp4", "-c:v", "mpeg4", "out.mp4")
        val lean = com.jlees.miedits.media.leanArgs(args)
        // before each input, and before the output (the encoder)
        assertEquals(listOf("-threads", "2", "-i", "a.mp4"), lean.subList(lean.indexOf("a.mp4") - 3, lean.indexOf("a.mp4") + 1))
        assertEquals(listOf("-threads", "2", "-i", "b.mp4"), lean.subList(lean.indexOf("b.mp4") - 3, lean.indexOf("b.mp4") + 1))
        assertEquals(listOf("-threads", "2", "out.mp4"), lean.takeLast(3))
        assertEquals(3, lean.count { it == "-threads" })
    }

    @Test fun theTimelinesSearchFindsWhatTheScanDid() {
        val r = java.util.Random(7)
        repeat(200) {
            val a = FloatArray(r.nextInt(12) + 1).also { var v = 0f; for (i in it.indices) { v += if (r.nextBoolean()) 0f else r.nextFloat() * 10; it[i] = v } }
            repeat(20) {
                val v = r.nextFloat() * 70 - 5
                for (strict in listOf(true, false)) {
                    var j = 0; for (k in a.indices) if (if (strict) a[k] < v else a[k] <= v) j = k
                    assertEquals("${a.toList()} $v $strict", j, com.jlees.miedits.editor.lastUpTo(a, v, strict))
                }
            }
        }
    }

    @Test fun savingEncodesOnlyWhatChangedAndWritesTheSame() {
        val s = ProjectsStore(JsonStore(tmp.root))
        val ids = (1..3).map { s.create(Kind.VIDEO, Aspect.PORTRAIT, "V$it", now = it.toLong()).id }
        s.saver.writeNow()
        s.save(s[ids[1]]!!.copy(name = "Edited"), now = 9)
        s.saver.writeNow()
        val onDisk = json.decodeFromString(ListSerializer(Project.serializer()), java.io.File(tmp.root, "projects.json").readText())
        assertEquals(s.projects, onDisk)
    }

    @Test fun aVolumeCurveIsReadOnceEachTenMilliseconds() {
        var asked = 0
        val e = com.jlees.miedits.editor.Envelope { us -> asked++; us / 1_000_000f }
        val gains = (0 until 48_000).map { e.getGainFactorAtSamplePosition(it.toLong(), 48_000) }
        assertEquals(100, asked) // a second of samples, read 100 times
        assertEquals(0.5f, gains[24_000], 0.01f)
    }
}
