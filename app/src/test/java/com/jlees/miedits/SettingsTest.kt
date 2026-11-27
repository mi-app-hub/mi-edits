package com.jlees.miedits

import com.jlees.miedits.data.SaveTo
import com.jlees.miedits.data.SETTINGS_VERSION
import com.jlees.miedits.data.Settings
import com.jlees.miedits.data.migrated
import com.jlees.miedits.ui.settings.SettingsHeading
import com.jlees.miedits.ui.settings.SettingsRow
import com.jlees.miedits.ui.settings.SettingsSection
import com.jlees.miedits.ui.settings.searchSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    @Test fun valuesNoScreenCouldSetAreRepaired() {
        val s = Settings(cornerRadius = 5, fontScale = 3f, saveTo = SaveTo.FOLDER, saveFolder = null).sanitized()
        assertEquals(28, s.cornerRadius)
        assertEquals(1.2f, s.fontScale)
        assertEquals(SaveTo.GALLERY, s.saveTo) // a folder that was never picked
    }

    @Test fun currentSettingsNeedNoMigration() {
        val s = Settings(pureBlack = true)
        assertEquals(SETTINGS_VERSION, s.settingsVersion)
        assertEquals(s, s.migrated())
    }

    @Test fun aSavedUntilEmptiedKeepsTheLongest() {
        // "forever" (Until Emptied) was a choice before the standard's three: it becomes 90 Days, not the 30-day default
        val s = com.jlees.miedits.data.json.decodeFromString(Settings.serializer(), """{"keepDeleted":"forever"}""")
        assertEquals(com.jlees.miedits.data.KeepDeleted.QUARTER, s.keepDeleted)
    }

    @Test fun searchFindsRowsByTitleKeywordsAndSection() {
        val deleted = SettingsSection("deleted", "Recently Deleted", "delete", "", listOf(
            SettingsRow("Keep Deleted Projects", "recently deleted trash bin") {},
            SettingsRow("Empty Recently Deleted", "empty trash bin clear") {},
        ))
        val look = SettingsSection("look", "Look & Feel", "palette", "", listOf(
            SettingsHeading("Colors"), SettingsRow("Pure Black", "oled amoled black dark") {}, SettingsRow("Theme", "light dark") {},
        ))
        val groups = listOf(deleted, look)
        // an old name, in the keywords: "Trash" finds Recently Deleted's rows
        assertEquals(listOf("Keep Deleted Projects", "Empty Recently Deleted"), searchSettings(groups, "Trash").single().second.map { it.row.label })
        assertEquals(listOf("Pure Black"), searchSettings(groups, "oled").single().second.map { it.row.label })
        assertEquals(2, searchSettings(groups, "look & feel").single().second.size) // the section's title: all of it
        assertEquals(listOf("Pure Black", "Theme"), searchSettings(groups, "colors").single().second.map { it.row.label }) // a heading
        assertTrue(searchSettings(groups, "  ").isEmpty())
    }
}
