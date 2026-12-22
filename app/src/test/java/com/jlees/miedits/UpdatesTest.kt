package com.jlees.miedits

import com.jlees.miedits.data.copyCapped
import com.jlees.miedits.data.readCapped
import com.jlees.miedits.update.Updates
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.jlees.miedits.export.privateAs

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // (org.json is Android's)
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

    @Test fun onlyAnApkServedByGitHubIsTaken() {
        fun release(tag: String, vararg urls: String) = """{"tag_name":"$tag","assets":[${urls.joinToString(",") { "{\"browser_download_url\":\"$it\"}" }}]}"""
        val ok = Updates.pickRelease(release("v1.2.0", "https://github.com/mi-app-hub/mi-edits/releases/download/v1.2.0/mi-edits-1.2.0.apk"), "1.1.0")
        assertTrue(ok != null && ok.version == "1.2.0")
        assertTrue(Updates.pickRelease(release("v1.2.0", "https://evil.example/mi-edits.apk"), "1.1.0") == null)
        assertTrue(Updates.pickRelease(release("v1.2.0", "https://github.com/x/notes.txt"), "1.1.0") == null)
        assertTrue(Updates.pickRelease(release("v1.0.0", "https://github.com/x/a.apk"), "1.1.0") == null)
    }

    @Test fun answersFromTheNetworkAreReadOnlyUpToACap() {
        // GitHub's answers (a release, the models' list) were read whole, however big (the privacy audit 2026-12-20)
        val small = java.io.ByteArrayInputStream(ByteArray(100) { 1 })
        assertEquals(100, small.readCapped(1000).size)
        val big = java.io.ByteArrayInputStream(ByteArray(5000))
        assertTrue(runCatching { big.readCapped(1000) }.exceptionOrNull() is java.io.IOException)
    }

    @Test fun aFailedUpdateDownloadLeavesNothing() {
        // an over-cap or broken download left its part in the cache, up to 512 MB (the audit 2026-12-20)
        val f = java.io.File.createTempFile("update", ".apk")
        assertTrue(runCatching { Updates.savedWhole(java.io.ByteArrayInputStream(ByteArray(5000)), f, 1000) }.isFailure)
        assertFalse(f.exists())
        Updates.savedWhole(java.io.ByteArrayInputStream(ByteArray(500)), f, 1000)
        assertEquals(500L, f.length()); f.delete()
    }

    @Test fun aCappedCopySaysWhatItsCallerWants() {
        // a backup's entries share this cap and say "Not a Backup" past it
        val err = runCatching { java.io.ByteArrayInputStream(ByteArray(5000)).copyCapped(java.io.ByteArrayOutputStream(), 1000) { IllegalStateException("too big") } }.exceptionOrNull()
        assertTrue(err is IllegalStateException)
    }

    @Test fun anExportsNoticeSaysNoNameOnTheLockScreen() {
        // "Exporting Mom's 60th" showed on the lock screen; there it says only what's happening
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        ctx.getSystemService(android.app.NotificationManager::class.java).createNotificationChannel(android.app.NotificationChannel("c", "c", android.app.NotificationManager.IMPORTANCE_LOW))
        val n = android.app.Notification.Builder(ctx, "c").setContentTitle("Exporting Mom's 60th").privateAs(ctx, "c", com.jlees.miedits.R.drawable.sym_check, "Exporting a project").build()
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("Exporting a project", n.publicVersion.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString())
    }
}
