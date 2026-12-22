// App updates from GitHub releases: a quiet check at launch (at most every 12 hours), a manual check from
// Settings › About, and the offer to install a new version. An update replaces the app only: Android keeps its data
// (projects, recordings, settings), since it's the same app signed with the same key.
package com.jlees.miedits.update

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.Ask
import com.jlees.miedits.BuildConfig
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.ui.common.Notices
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class Updater(private val vm: EditsViewModel) {
    /** At launch: ask GitHub for a newer release and offer to install it. */
    fun checkQuietly() = vm.viewModelScope.launch {
        if (BuildConfig.DEBUG) return@launch // dev builds are a separate app; releases can't update them
        val now = System.currentTimeMillis()
        if (!Updates.dueForCheck(now, vm.settings.lastUpdateCheck) || downloading) return@launch
        val result = Updates.check(BuildConfig.VERSION_NAME)
        val release = result.getOrNull()
        if (release == null) {
            if (result.isSuccess) vm.updateSettings { copy(lastUpdateCheck = now) }
            return@launch
        }
        // never over a dialog that's open (a name being typed): after it
        snapshotFlow { vm.ask }.first { it == null }
        offer(release)
    }

    private var checking = false

    /** Settings › About: check now, and say so when there's nothing new. */
    fun checkNow() = vm.viewModelScope.launch {
        val current = BuildConfig.VERSION_NAME
        if (BuildConfig.DEBUG) {
            vm.ask = Ask.Alert("Development Build", "mi. Edits dev ($current) is a separate app for development and doesn't update from GitHub releases.")
            return@launch
        }
        // said at once (it can take a while on a slow connection), and a second tap meanwhile starts nothing
        if (checking) return@launch
        if (downloading) return@launch Notices.show("Already downloading the update")
        checking = true
        com.jlees.miedits.ui.common.Notices.show("Checking for updates…")
        try { check(current) } finally { checking = false }
    }

    private suspend fun check(current: String) {
        Updates.check(current)
            .onSuccess { release -> if (release != null) offer(release) else vm.ask = Ask.Alert("Up to Date", "mi. Edits $current is the latest version.") }
            .onFailure { vm.ask = Ask.Alert("Couldn't Check for Updates", "GitHub couldn't be reached. Check your connection and try again.") }
    }

    private fun offer(release: Release) {
        vm.ask = Ask.Alert(
            "Update Available",
            "mi. Edits ${release.version} is available (you have ${BuildConfig.VERSION_NAME}). Your projects and settings stay as they are.",
            confirm = "Install",
        ) { install(release) }
    }

    /** An update being downloaded: said in About, and not started again (a second one deleted the first's file). */
    var downloading by androidx.compose.runtime.mutableStateOf(false); private set

    private fun install(release: Release) = vm.viewModelScope.launch {
        if (downloading) return@launch Notices.show("Already downloading the update")
        downloading = true
        // (said for as long as it takes, not 2.5 s of a minute's download; the audit 2026-12-21)
        val note = Notices.working("Downloading update…")
        val app = vm.getApplication<Application>()
        try {
            val file = runCatching { Updates.download(app, release) }.getOrElse {
                return@launch run { vm.ask = Ask.Alert("Couldn't Update", "The update couldn't be downloaded. Check your connection and try again.") }
            }
            runCatching { handOver(app, file) }
                .onFailure { vm.ask = Ask.Alert("Couldn't Open the Installer", "The update downloaded, but Android's installer couldn't be opened. Try again from Settings › About.") }
        } finally { Notices.stop(note); downloading = false }
    }

    // ---- handing a downloaded update to Android's installer (here with the rest of installing it; Updates is the
    // network and its answers, the structure audit 2026-12-21)
    /** Whether mi. Edits is on screen (MainActivity resumed): Android blocks an app in the background opening a screen. */
    @Volatile var inFront = false
    /** An update downloaded while the app was away: handed to the installer when it's back ([onResumed]). */
    @Volatile var readyToInstall: java.io.File? = null; private set

    /**
     * [file] to Android's installer now if the app's on screen, else once it's back: started from the background,
     * Android dropped it without a word and Install did nothing (the audit 2026-12-21).
     */
    internal fun handOver(ctx: android.content.Context, file: java.io.File) {
        if (!inFront) { readyToInstall = file; return }
        readyToInstall = null
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** The app back on screen: an update that finished downloading meanwhile goes to the installer. */
    fun onResumed(ctx: android.content.Context) {
        inFront = true
        // (said first: the installer coming up with no word of why, as the app came back, puzzled; the audit 2026-12-21)
        readyToInstall?.takeIf { it.exists() }?.let { f -> Notices.show("Update downloaded", done = true); runCatching { handOver(ctx, f) } }
    }
}
