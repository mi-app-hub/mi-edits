package com.jlees.miedits

import com.jlees.miedits.data.JsonStore
import com.jlees.miedits.data.json
import com.jlees.miedits.projects.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Folders of projects on the home page (the user, 2026-12-21, as mi. Notes' are of notes). */
@RunWith(RobolectricTestRunner::class)
class FoldersTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun p(id: String, folder: String? = null, kind: Kind = Kind.VIDEO, at: Long = 0) = Project(id, id, kind, folder = folder, createdAt = at)

    @Test fun aFolderShowsItsProjectsAndAllProjectsShowsEvery() {
        val all = listOf(p("a", "f1", at = 3), p("b", at = 2), p("c", "f2", Kind.PHOTO, at = 1))
        assertEquals(listOf("a", "b", "c"), visibleProjects(all, "", folder = null).map { it.id })
        assertEquals(listOf("a"), visibleProjects(all, "", folder = "f1").map { it.id })
        assertEquals(listOf("c"), visibleProjects(all, "", kind = Kind.PHOTO).map { it.id }) // Show (the ⋮ menu) still filters
        assertEquals("Nothing in This Folder", homeEmpty("", null, inFolder = true).title)
    }

    @Test fun deletingAFolderKeepsItsProjectsAndUndoPutsItBack() {
        val s = ProjectsStore(JsonStore(tmp.root))
        val f = s.newFolder(" Trip ")
        assertEquals("Trip", f.name)
        val a = s.create(Kind.VIDEO, Aspect.ORIGINAL, "A", folder = f.id)
        s.create(Kind.VIDEO, Aspect.ORIGINAL, "B")
        val gone = s.deleteFolder(f.id)!!
        assertTrue(s.folders.isEmpty())
        assertEquals(2, s.projects.size)                       // nothing deleted
        assertNull(s[a.id]!!.folder)
        s.restoreFolder(gone)
        assertEquals(listOf(f), s.folders)
        assertEquals(f.id, s[a.id]!!.folder)
    }

    @Test fun movingIsntAnEditAndFoldersAreSaved() {
        val s = ProjectsStore(JsonStore(tmp.root))
        val a = s.create(Kind.VIDEO, Aspect.ORIGINAL, "A", now = 5)
        val f = s.newFolder("Work")
        s.move(a.id, f.id)
        assertEquals(5L, s[a.id]!!.editedAt)                   // keeps its place in the list
        s.renameFolder(f.id, "Jobs")
        s.folderSaver.writeNow(); s.saver.writeNow()
        val again = ProjectsStore(JsonStore(tmp.root)).apply { load(30) }
        assertEquals(listOf("Jobs"), again.folders.map { it.name })
        assertEquals(f.id, again[a.id]!!.folder)
    }

    // moved from the open editor's menu: its next edit (or Undo) saves the editor's copy, which kept the old folder
    @Test fun anEditorsSaveKeepsTheFolderItWasMovedTo() {
        val s = ProjectsStore(JsonStore(tmp.root))
        val a = s.create(Kind.VIDEO, Aspect.ORIGINAL, "A")
        val f = s.newFolder("Work")
        val editorsCopy = s[a.id]!!
        s.move(a.id, f.id)
        s.save(editorsCopy.copy(name = "A edited"))
        assertEquals(f.id, s[a.id]!!.folder)
        assertEquals("A edited", s[a.id]!!.name)
    }

    // no two folders alike: a new one's suggested name, and names typed or restored
    @Test fun folderNamesNeverRepeat() {
        val s = ProjectsStore(JsonStore(tmp.root))
        assertEquals("Folder 1", newFolderName(s.folders))
        val one = s.newFolder("Folder 1"); s.newFolder("Folder 2")
        s.deleteFolder(one.id)
        assertEquals("Folder 1", newFolderName(s.folders))            // it said Folder 2 again
        s.newFolder("Folder 1")
        assertEquals("Folder 3", newFolderName(s.folders))
        val trip = s.newFolder("Trip")
        assertEquals("Trip 2", s.newFolder(" Trip ").name)
        assertEquals("Folder 3", s.newFolder("  ").name)              // blank: the name the field offers
        s.renameFolder(trip.id, "Trip")                                // its own name is fine
        assertEquals("Trip", s.folder(trip.id)!!.name)
        s.renameFolder(trip.id, "Folder 2")
        assertEquals("Folder 2 2", s.folder(trip.id)!!.name)
        s.addFolders(listOf(Folder("other", "Folder 1"), Folder("blank", " ")))
        assertEquals("Folder 1 2", s.folder("other")!!.name)
        assertEquals("Folder 4", s.folder("blank")!!.name)            // blank: the first free Folder N
    }

    // Show (in ⋮, out of sight) says how to see the rest, in a folder too
    @Test fun anEmptyShowSaysHowToSeeTheRest() {
        val e = homeEmpty("", Kind.PHOTO, inFolder = true)
        assertEquals("No Photo Projects in This Folder", e.title)
        assertNotNull(e.hint)
        assertNotNull(homeEmpty("", Kind.PHOTO).hint)
    }

    @Test fun aBackupCarriesItsFolders() {
        val b = com.jlees.miedits.data.Backup(projects = listOf(p("a", "f1")), folders = listOf(Folder("f1", "Trip")))
        val back = json.decodeFromJsonElement(com.jlees.miedits.data.Backup.serializer(), json.encodeToJsonElement(com.jlees.miedits.data.Backup.serializer(), b))
        assertEquals(listOf(Folder("f1", "Trip")), back.folders)
        // an older backup (no folders) reads as none
        assertTrue(json.decodeFromString(com.jlees.miedits.data.Backup.serializer(), "{}").folders.isEmpty())
        val s = ProjectsStore(JsonStore(tmp.root)); s.addFolders(back.folders); s.addFolders(back.folders)
        assertEquals(1, s.folders.size)
    }

    // W1: moving says where it went, or what it left; never "No Folder", a place there isn't
    @Test fun movingSaysARealPlace() {
        assertEquals("Moved to Trip", movedNotice("Trip", null))
        assertEquals("Moved out of Trip", movedNotice(null, "Trip"))
        assertEquals("Moved to All Projects", movedNotice(null, null))
        assertFalse(mainSrc("ui/Dialogs.kt").contains("\"No Folder\""))
    }

    // the chips say how many each folder holds (not counting Recently Deleted)
    @Test fun folderChipsCountTheirProjects() {
        val all = listOf(Project("a", "A", Kind.VIDEO, folder = "f", createdAt = 0), Project("b", "B", Kind.VIDEO, createdAt = 0),
            Project("c", "C", Kind.VIDEO, folder = "f", createdAt = 0, deletedAt = 5))
        val n = folderCounts(all)
        assertEquals(2, n[null]); assertEquals(1, n["f"])
    }
}
