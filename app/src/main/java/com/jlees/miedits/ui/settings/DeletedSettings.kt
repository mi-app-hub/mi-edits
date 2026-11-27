// Settings › Recently Deleted: how long deleted projects wait there, and emptying it.
package com.jlees.miedits.ui.settings

import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.projects.trashed

fun deletedSection(vm: EditsViewModel) = SettingsSection("deleted", "Recently Deleted", "delete", "How deleted projects are kept", listOf(
    SettingsRow("Keep Deleted Projects", "recently deleted trash bin days week month 90 keep how long") {
        ChoiceItem("history", "Keep Deleted Projects", "How long deleted projects stay in Recently Deleted", vm.settings.keepDeleted) { vm.setKeepDeleted(it) }
    },
    SettingsRow("Empty Recently Deleted", "empty trash bin clear delete forever") {
        val n = trashed(vm.projects.projects).size
        Item("delete", "Empty Recently Deleted", if (n == 0) "Nothing deleted" else if (n == 1) "1 project" else "$n projects", danger = true,
            onClick = if (n == 0) null else { { vm.emptyTrash() } })
    },
))
