package com.jlees.miedits

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.jlees.miedits.projects.Incoming
import com.jlees.miedits.projects.incoming
import com.jlees.miedits.ui.App
import com.jlees.miedits.ui.common.Haptics
import com.jlees.miedits.ui.common.LocalHaptics

class MainActivity : ComponentActivity() {
    private val vm: EditsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // crashes written down to report at the next launch (logic/Problems.kt), and last time's shown now
        com.jlees.miedits.logic.CrashCatcher.install(this)
        com.jlees.miedits.logic.CrashCatcher.pending(this)?.let { com.jlees.miedits.logic.Problems.current = it }
        installSplashScreen().setKeepOnScreenCondition { !vm.ready }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        vm.start()
        // (reopened from Recents, the task's first intent comes again: a share or New Edit already handled)
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handle(intent)
        // one Haptics for the whole UI, following the Gesture Haptics setting
        val haptics = Haptics(window.decorView) { vm.settings.hapticFeedback }
        setContent {
            if (vm.ready) {
                // the launcher entry follows App Icon however it changed (the setting, Reset, Restore), off the main thread
                val icon = vm.settings.appIcon
                LaunchedEffect(icon) { withContext(Dispatchers.IO) { applyAppIcon(applicationContext, icon) } }
                CompositionLocalProvider(LocalHaptics provides haptics) { App(vm, this) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Files opened with or shared to mi. Edits become a new project; the launcher shortcut asks for a new edit. */
    private fun handle(i: Intent?) {
        i ?: return
        // another app's extras: reading one unpacks them all, and a class only that app knows throws (before Android 13);
        // a list may hold things that aren't uris. Either way: no files, rather than a crash
        @Suppress("DEPRECATION")
        val one = runCatching { i.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri }.getOrNull()
        @Suppress("DEPRECATION")
        val many = runCatching { i.getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM)?.filterIsInstance<Uri>() }.getOrNull()
        val got = incoming(i.action, i.data, one, many, "$packageName.files")
        when (got) {
            is Incoming.Files -> vm.receive(got.uris)
            Incoming.NewEdit -> vm.ask = Ask.NewEdit
            null -> {}
        }
    }

    override fun onStop() { vm.saveNow(); super.onStop() }

    // out of sight, the caches of pictures, thumbnails and waveforms let go (about 96 MB held for nothing made Android
    // close the app sooner; the speed audit, 2026-12-20): they're made again from disk when they're wanted
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            com.jlees.miedits.photo.PhotoRender.trimMemory(); com.jlees.miedits.media.MediaFiles.trimMemory(); com.jlees.miedits.media.Waveforms.trimMemory()
            com.jlees.miedits.gallery.Gallery.trimMemory()
        }
    }
    override fun onResume() { super.onResume(); com.jlees.miedits.ui.common.ReducedMotion.read(this); vm.updater.onResumed(this) }
    override fun onPause() { vm.updater.inFront = false; super.onPause() }
}
