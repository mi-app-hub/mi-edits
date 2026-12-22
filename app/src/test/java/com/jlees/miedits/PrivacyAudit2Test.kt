package com.jlees.miedits

import com.jlees.miedits.editor.exportReport
import com.jlees.miedits.export.Exports
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The second privacy audit, 2026-12-21: each fix, failing without it. */
@RunWith(RobolectricTestRunner::class)
class PrivacyAudit2Test {
    @get:Rule val tmp = TemporaryFolder()

    // a failed export's bug report never carries the project's name (its card's message does)
    @Test fun anExportReportNeverNamesTheProject() {
        for (f in listOf(Exports.Failed("p", "Couldn't save Trip to Rome.mp4", null), Exports.Failed("p", "Couldn't export Trip to Rome", null),
                         Exports.Failed("p", "Couldn't export Trip to Rome: Invalid data", "Invalid data found when processing input"))) {
            val r = exportReport(f)
            assertFalse(r.details, "Rome" in r.details || "Rome" in r.title || "Rome" in r.what)
        }
        // and every way an export fails has details of its own, without the name
        val src = mainSrc("export/ExportService.kt")
        assertTrue(src.contains("?: \"The export stopped without saying why\""))
        assertTrue(src.contains("if (saved == null) failDetails = "))
    }
}
