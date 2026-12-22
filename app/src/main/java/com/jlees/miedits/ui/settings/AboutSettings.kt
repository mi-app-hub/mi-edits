// Settings › About: mi. Edits itself (its version and updates), then help and feedback (the walkthrough, the guide, the
// GitHub forms, and the other mi. apps folded under one row), then the fine print (privacy, source, credits).
package com.jlees.miedits.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jlees.miedits.R
import com.jlees.miedits.BuildConfig
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.ui.common.*
import com.jlees.miedits.update.REPO
import com.jlees.miedits.AppIconPreview
import com.jlees.miedits.logic.Feedback
import androidx.compose.ui.graphics.Color

private const val SOURCE_URL = "https://github.com/$REPO"
private const val GUIDE_URL = "https://mi-app-hub.github.io/mi-edits/user"
private const val PRIVACY_URL = "https://mi-app-hub.github.io/mi-edits/privacy"

fun aboutSection(vm: EditsViewModel) = SettingsSection("about", "About", "info", "Updates, help, feedback, credits", listOf(
    SettingsHeading("mi. Edits"),
    SettingsRow("Check for Updates", "version update upgrade new release") {
        Item("restart_alt", "Check for Updates", if (vm.updater.downloading) "Downloading update…" else "mi. Edits ${BuildConfig.VERSION_NAME}", onClick = { vm.updater.checkNow() })
    },
    SettingsHeading("Help & Feedback"),
    SettingsRow("Gesture Walkthrough", "help gestures intro tutorial tour guide") {
        Item("toolbar", "Gesture Walkthrough", "Try every swipe, step by step", onClick = { vm.sheet = com.jlees.miedits.Sheet.NONE; vm.updateSettings { copy(walkthroughSeen = false) } })
    },
    SettingsRow("User Guide", "help how to") { LinkItem("help", "User Guide", "Every gesture, tool and setting", GUIDE_URL) },
    // GitHub issue forms with the version filled in (mi-brand §10 Feedback); nothing is sent until it's submitted there
    SettingsRow("Report a Bug", "feedback issue bug report problem crash broken github") {
        LinkItem("bug_report", "Report a Bug", "Tell me what isn't working, on GitHub", Feedback.bugReport(BuildConfig.VERSION_NAME))
    },
    SettingsRow("Suggest a Feature", "feedback feature request idea suggestion github") {
        LinkItem("lightbulb", "Suggest a Feature", "Share an idea for mi. Edits, on GitHub", Feedback.featureRequest(BuildConfig.VERSION_NAME))
    },
    // the rest of the family (mi-brand: More mi. Apps), folded into one row; searching any of their names finds it
    SettingsRow("More mi. Apps", "more apps other apps mi family " + OTHER_APPS.joinToString(" ") { "${it.name} ${it.slug}" }) { OtherAppsItem() },
    SettingsHeading("Legal & Credits"),
    SettingsRow("Privacy Policy", "privacy data collection policy network") { LinkItem("shield", "Privacy Policy", "mi. Edits collects no personal data", PRIVACY_URL) },
    SettingsRow("Source Code", "github open source") { LinkItem("code", "Source Code", "github.com/$REPO", SOURCE_URL) },
    SettingsRow("Credits", "licenses open source attribution") { CreditsItem() },
))

/**
 * Another mi. app: [slug] names its repository and website (mi-app-hub.github.io/mi-<slug>, the family's pattern, there
 * or soon to be), [pkg] its package, [icon] a verbatim copy of its launcher foreground (res/drawable/ic_family_*.xml).
 */
private class MiApp(val name: String, val line: String, val slug: String, val pkg: String, val icon: Int) {
    val site get() = "https://mi-app-hub.github.io/mi-$slug/"
}

/** The other mi. apps, as the mi. brand standard lists them: every one, released or not yet. */
private val OTHER_APPS = listOf(
    MiApp("mi. Browser", "A simple, private browser built around one Pill", "browser", "com.jlees.mibrowser", R.drawable.ic_family_browser),
    MiApp("mi. Notes", "Notes in folders on one calm page", "notes", "com.jlees.minotes", R.drawable.ic_family_notes),
    MiApp("mi. Budget", "Your purchases, budgets and subscriptions, private on your phone", "budget", "com.jlees.mibudget", R.drawable.ic_family_budget),
    MiApp("mi. Sports", "Live scores for the teams, players and leagues you follow", "sports", "com.jlees.misports", R.drawable.ic_family_sports),
    MiApp("mi. Weather", "Every detail of the weather where you are, all inside the app", "weather", "com.jlees.miweather", R.drawable.ic_family_weather),
)

/**
 * The other mi. apps, tucked under one row: each with its own launcher icon (a verbatim copy of its foreground on the
 * icon's near-black circle), its name and one line. A tap opens it if it's installed (its package is in the manifest's
 * <queries>), else its website.
 */
@Composable
private fun OtherAppsItem() {
    val ctx = LocalContext.current
    val names = OTHER_APPS.map { it.name.removePrefix("mi. ") }
    ExpandItem("apps", "More mi. Apps", names.dropLast(1).joinToString(", ") + " and " + names.last()) {
        OTHER_APPS.forEach { a ->
            OptionRow(a.name, selected = false, leading = { AppIconPreview(a.icon, Color(0xFF0D0D0F), 36.dp) }, detail = a.line) {
                runCatching { ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(a.pkg) ?: Intent(Intent.ACTION_VIEW, Uri.parse(a.site))) }
            }
        }
    }
}

/** A row that opens a page in the phone's browser. */
@Composable
private fun LinkItem(icon: String, title: String, subtitle: String, url: String) {
    val ctx = LocalContext.current
    Item(icon, title, subtitle, onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } },
        trailing = { Sym("open_in_new", 20f, LocalUi.current.cs.onSurfaceVariant) })
}

@Composable
private fun CreditsItem() {
    val ui = LocalUi.current
    ExpandItem("info", "Credits", "Open-source projects mi. Edits is built with") {
        listOf(
            "Font" to "Google Sans Flex, SIL Open Font License",
            "Icons" to "Material Symbols, Apache License 2.0",
            "UI" to "Jetpack Compose & Material 3, Apache License 2.0",
            "Colors" to "MaterialKolor, MIT License",
            "Preview" to "AndroidX Media3, Apache License 2.0",
            "Export" to "FFmpeg, GNU LGPL 2.1",
            "Select Subject" to "MediaPipe MagicTouch model and LiteRT, Apache License 2.0",
            "Erase" to "MI-GAN model © 2024 Picsart AI Research, MIT License",
            "Enhance" to "Real-ESRGAN model © 2021 Xintao Wang, BSD 3-Clause License",
            "MP3" to "LAME, GNU LGPL 2",
            "WebM" to "libvpx © 2010 The WebM Project authors, BSD 3-Clause License",
            // ideas only: none of their code is in mi. Edits
            "Video Tools" to "Ideas from LibreCuts, MIT License",
            "Photo Tools" to "Ideas from LightCraft",
            "Converter" to "The idea of convert by p2r3",
        ).forEach { (what, who) ->
            Column(Modifier.fillMaxWidth().padding(start = 72.dp, end = 20.dp, top = 6.dp, bottom = 6.dp)) {
                Txt(what, 14f, ui.cs.onSurface, ui.semibold)
                Txt(who, 13f, ui.cs.onSurfaceVariant, ui.regular)
            }
        }
    }
}
