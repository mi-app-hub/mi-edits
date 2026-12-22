package com.jlees.miedits

import android.app.Application
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import androidx.test.core.app.ApplicationProvider
import com.jlees.miedits.data.AppIconStyle
import com.jlees.miedits.data.Settings
import com.jlees.miedits.data.json
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** App Icon: exactly the chosen look's launcher entry is on, and the choice is saved by its stable name. */
@RunWith(RobolectricTestRunner::class)
class AppIconTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private fun state(s: AppIconStyle) = ctx.packageManager.getComponentEnabledSetting(entryOf(ctx, s))

    @Test fun switchingTurnsOnOnlyTheChosenEntry() {
        applyAppIcon(ctx, AppIconStyle.LIGHT)
        assertEquals(COMPONENT_ENABLED_STATE_ENABLED, state(AppIconStyle.LIGHT))
        assertEquals(COMPONENT_ENABLED_STATE_DISABLED, state(AppIconStyle.DARK))
        applyAppIcon(ctx, AppIconStyle.DARK)
        assertEquals(COMPONENT_ENABLED_STATE_ENABLED, state(AppIconStyle.DARK))
        assertEquals(COMPONENT_ENABLED_STATE_DISABLED, state(AppIconStyle.LIGHT))
    }

    @Test fun savedByName() {
        assertEquals(AppIconStyle.LIGHT, json.decodeFromString(Settings.serializer(), """{"appIcon":"light"}""").appIcon)
        assertEquals(AppIconStyle.DARK, json.decodeFromString(Settings.serializer(), """{"appIcon":"sepia"}""").appIcon) // unknown: the default
    }
}
