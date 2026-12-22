package com.jlees.miedits

import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.projects.Kind
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The project menu changes a project the same way whether or not it's open in the editor. */
@RunWith(RobolectricTestRunner::class)
class ProjectMenuTest {
    @Test fun renamingTheOpenProjectSticksAfterTheNextEdit() {
        val vm = EditsViewModel(ApplicationProvider.getApplicationContext())
        vm.newProject(Kind.VIDEO)
        val id = vm.editor!!.project.id
        vm.rename(id, " Beach Day ")
        assertEquals("Beach Day", vm.editor!!.project.name) // the top bar shows it
        vm.editor!!.edit { copy(normalize = true) }          // and the editor's next save keeps it
        assertEquals("Beach Day", vm.projects[id]!!.name)
    }
}
