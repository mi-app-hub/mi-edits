package com.jlees.miedits

import com.jlees.miedits.data.JsonStore
import com.jlees.miedits.projects.Aspect
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.ProjectsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Projects through their life: made, edited, deleted, restored, backed up and saved. */
class ProjectsStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = 86_400_000L

    @Test fun aProjectsLife() {
        val s = ProjectsStore(JsonStore(tmp.root))
        val a = s.create(Kind.VIDEO, Aspect.PORTRAIT, "Video 1", now = 1)
        val b = s.create(Kind.AUDIO, Aspect.PORTRAIT, "Audio 1", now = 2)
        assertEquals(listOf(b.id, a.id), s.projects.map { it.id })
        // an edit moves it to the top; no change, nothing happens
        s.save(a.copy(name = "Beach"), now = 5)
        assertEquals(listOf(a.id, b.id), s.projects.map { it.id })
        assertEquals(5, s[a.id]!!.editedAt)
        s.save(s[a.id]!!, now = 9)
        assertEquals(5, s[a.id]!!.editedAt)
        // deleted, then restored
        s.trash(b.id, now = 6); assertEquals(6L, s[b.id]!!.deletedAt)
        s.restore(b.id); assertNull(s[b.id]!!.deletedAt)
        // Empty Recently Deleted takes only what's in it
        s.trash(b.id, now = 7); s.emptyTrash()
        assertEquals(listOf(a.id), s.projects.map { it.id })
    }

    @Test fun undoPutsItBackWhereItWas() {
        val s = ProjectsStore(JsonStore(tmp.root))
        val ids = (1..3).map { s.create(Kind.VIDEO, Aspect.PORTRAIT, "V$it", now = it.toLong()).id }.reversed()
        val middle = s[ids[1]]!!
        s.deleteForever(middle.id)
        s.put(middle, 1)
        assertEquals(ids, s.projects.map { it.id })
    }

    @Test fun aBackupAddsOnlyWhatsNew() {
        val s = ProjectsStore(JsonStore(tmp.root))
        val mine = s.create(Kind.VIDEO, Aspect.PORTRAIT, "Mine", now = 1)
        val added = s.addAll(listOf(mine.copy(name = "Theirs"), Project("new", "New", Kind.VIDEO, createdAt = 0, editedAt = 3)))
        assertEquals(1, added)
        assertEquals("Mine", s[mine.id]!!.name)
        assertEquals(listOf("new", mine.id), s.projects.map { it.id })
    }

    @Test fun savedAndLoadedLettingOldDeletionsGo() {
        val s = ProjectsStore(JsonStore(tmp.root))
        val old = s.create(Kind.VIDEO, Aspect.PORTRAIT, "Old", now = 0)
        val kept = s.create(Kind.VIDEO, Aspect.PORTRAIT, "Kept", now = 0)
        s.trash(old.id, now = 0)
        s.saver.writeNow()
        val again = ProjectsStore(JsonStore(tmp.root)).apply { load(keepDays = 30, now = 31 * day) }
        assertEquals(listOf(kept.id), again.projects.map { it.id })
    }
}
