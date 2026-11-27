package com.jlees.miedits

import com.jlees.miedits.update.Updates
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test fun versionsCompareByNumberNotText() {
        assertTrue(Updates.isNewer("v1.10.0", "1.9.3"))
        assertTrue(Updates.isNewer("1.0.1", "1.0.0"))
        assertFalse(Updates.isNewer("v1.0.0", "1.0.0"))
        assertFalse(Updates.isNewer("1.0.0-beta", "1.0.0"))
        assertFalse(Updates.isNewer("0.9", "1.0.0-dev"))
    }

    @Test fun launchCheckWaitsTwelveHoursAfterNothingNew() {
        val h = 3_600_000L
        assertFalse(Updates.dueForCheck(now = 11 * h, lastNothingNew = 0))
        assertTrue(Updates.dueForCheck(now = 12 * h, lastNothingNew = 0))
    }

}
