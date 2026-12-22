package com.jlees.miedits

import com.jlees.miedits.logic.Feedback
import com.jlees.miedits.logic.Problem
import com.jlees.miedits.logic.Problems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class ProblemsTest {
    @Test fun aReportCarriesNoFileNamesPathsOrAddresses() {
        val raw = """
            Error opening input file /data/user/0/com.jlees.miedits/files/media/3f1c5917c-805a-4375-9026-59d11b8829f9.mp4.
            java.io.FileNotFoundException: content://media/external/video/media/1234 (No such file)
            from someone@example.com at file:///sdcard/Movies/Beach%20day.mp4
            at com.jlees.miedits.export.ExportService.encodeAndSave(ExportService.kt:201)
        """.trimIndent()
        val s = Problems.scrub(raw)
        listOf("/data/user", "content://", "file://", "someone@example.com", "59d11b8829f9", "Beach").forEach { assertFalse("$it in $s", s.contains(it)) }
        // what helps find the bug stays: the error and where in the code
        assertTrue(s, s.contains("Error opening input file"))
        assertTrue(s, s.contains("FileNotFoundException"))
        assertTrue(s, s.contains("com.jlees.miedits.export.ExportService.encodeAndSave(ExportService.kt:201)"))
    }

    @Test fun reportingOpensTheBugFormFilledIn() {
        val p = Problem("Couldn't export", "Exporting", "Failed to configure output pad on Parsed_xfade_209", listOf("Opened export", "Exported: MP4 STANDARD"))
        val url = Feedback.problemReport("0.1.0", "Google Pixel 8, Android 16", p)
        assertTrue(url, url.startsWith("${Feedback.REPO}/issues/new?template=bug_report.yml"))
        val fields = url.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        assertEquals("Couldn't export", fields["title"])
        assertEquals("0.1.0", fields["version"])
        assertEquals("1. Opened export\n2. Exported: MP4 STANDARD", fields["steps"])
        assertEquals("Failed to configure output pad on Parsed_xfade_209", fields["error"])
        assertEquals("Google Pixel 8, Android 16", fields["phone"])
        // a long error is cut, so the link stays one a browser takes
        assertTrue(Feedback.problemReport("1", "x", p.copy(details = "e".repeat(20_000))).length < 8_000)
    }
}
