// Settings › Gestures: the optional gestures, by where they're done (the home Pill, the editor).
package com.jlees.miedits.ui.settings

import com.jlees.miedits.EditsViewModel

fun gesturesSection(vm: EditsViewModel) = SettingsSection("gestures", "Gestures", "vibration", "How gestures work throughout mi. Edits", listOf(
    SettingsHeading("Home Pill"),
    SettingsRow("Long Press to Search", "pill hold long press search find") {
        SwitchItem("search", "Long Press to Search", "Hold the Pill to search your projects", vm.settings.longPressSearch) { vm.updateSettings { copy(longPressSearch = it) } }
    },
    SettingsHeading("Editor"),
    SettingsRow("Two-Finger Undo", "two finger tap undo gesture") {
        SwitchItem("undo", "Two-Finger Undo", "Tap the timeline with two fingers to undo", vm.settings.twoFingerUndo) { vm.updateSettings { copy(twoFingerUndo = it) } }
    },
))
