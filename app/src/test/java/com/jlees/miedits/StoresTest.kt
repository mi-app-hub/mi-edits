package com.jlees.miedits

import com.jlees.miedits.data.JsonStore
import com.jlees.miedits.data.Saver
import com.jlees.miedits.data.Settings
import com.jlees.miedits.data.writeAtomically
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The store keeps saved data safe: a damaged file is kept aside, a failed write leaves the old file. */
class StoresTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun savedSettingsComeBack() {
        val store = JsonStore(tmp.root)
        store.write("settings", Settings.serializer(), Settings(cornerRadius = 12))
        assertEquals(12, JsonStore(tmp.root).read("settings", Settings.serializer())!!.cornerRadius)
    }

    @Test fun aDamagedFileIsKeptAsideNotOverwritten() {
        File(tmp.root, "settings.json").writeText("{ not json")
        val store = JsonStore(tmp.root)
        assertNull(store.read("settings", Settings.serializer()))
        assertTrue(store.keptAside)
        assertFalse(File(tmp.root, "settings.json").exists())
        assertEquals(1, tmp.root.listFiles()!!.count { it.name.startsWith("settings.json.broken-") })
    }

    @Test fun aFailedWriteLeavesTheOldFile() {
        val f = File(tmp.root, "data.json").apply { writeText("old") }
        val failed = runCatching { f.writeAtomically { it.write("ne".toByteArray()); throw IOException("disk full") } }
        assertTrue(failed.isFailure)
        assertEquals("old", f.readText())
        assertFalse(File(tmp.root, "data.json.tmp").exists())
    }

    @Test fun leavingWritesOnlyWhatChanged() {
        var value = Settings()
        val writes = ArrayList<Settings>()
        val saver = Saver(0, { value }) { writes += it; true }
        saver.writeNow(); saver.writeNow()
        assertEquals(1, writes.size) // the second time nothing had changed
        value = value.copy(pureBlack = true)
        saver.writeNow()
        assertEquals(2, writes.size)
    }
}
