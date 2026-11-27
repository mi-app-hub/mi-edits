package com.jlees.miedits

import android.content.Intent
import android.net.Uri
import com.jlees.miedits.projects.ACTION_NEW_EDIT
import com.jlees.miedits.projects.Incoming
import com.jlees.miedits.projects.incoming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IncomingTest {
    private val own = "com.jlees.miedits.files"
    private val video = Uri.parse("content://media/external/video/media/7")

    @Test fun openedAndSharedFilesBecomeAProject() {
        assertEquals(Incoming.Files(listOf(video)), incoming(Intent.ACTION_VIEW, video, null, null, own))
        assertEquals(Incoming.Files(listOf(video)), incoming(Intent.ACTION_SEND, null, video, null, own))
        val song = Uri.parse("content://media/external/audio/media/3")
        assertEquals(Incoming.Files(listOf(video, song)), incoming(Intent.ACTION_SEND_MULTIPLE, null, null, listOf(video, song), own))
    }

    @Test fun onlyAnotherAppsContentIsTaken() {
        assertNull(incoming(Intent.ACTION_SEND, null, Uri.parse("file:///data/data/com.jlees.miedits/files/data/projects.json"), null, own))
        assertNull(incoming(Intent.ACTION_VIEW, Uri.parse("content://$own/updates/a.apk"), null, null, own))
        assertEquals(Incoming.Files(listOf(video)), incoming(Intent.ACTION_SEND_MULTIPLE, null, null, listOf(Uri.parse("file:///x.mp4"), video), own))
    }

    @Test fun theLauncherShortcutAsksForANewEdit() {
        assertEquals(Incoming.NewEdit, incoming(ACTION_NEW_EDIT, null, null, null, own))
        assertNull(incoming(Intent.ACTION_MAIN, null, null, null, own))
    }
}
