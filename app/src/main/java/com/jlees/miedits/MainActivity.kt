package com.jlees.miedits

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.jlees.miedits.projects.ACTION_NEW_EDIT
import com.jlees.miedits.projects.Incoming
import com.jlees.miedits.projects.incoming
import com.jlees.miedits.ui.App
import com.jlees.miedits.ui.common.Haptics
import com.jlees.miedits.ui.common.LocalHaptics

class MainActivity : ComponentActivity() {
    private val vm: EditsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { !vm.ready }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        vm.start()
        if (savedInstanceState == null) handle(intent)
        newEditShortcut()
        // one Haptics for the whole UI, following the Gesture Haptics setting
        val haptics = Haptics(window.decorView) { vm.settings.hapticFeedback }
        setContent { if (vm.ready) CompositionLocalProvider(LocalHaptics provides haptics) { App(vm, this) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Files opened with or shared to mi. Edits become a new project; the launcher shortcut asks for a new edit. */
    private fun handle(i: Intent?) {
        i ?: return
        @Suppress("DEPRECATION")
        val got = incoming(i.action, i.data, i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM), i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM), "$packageName.files")
        when (got) {
            is Incoming.Files -> vm.receive(got.uris)
            Incoming.NewEdit -> vm.ask = Ask.NewEdit
            null -> {}
        }
    }

    /** "New Edit" on the launcher icon's long-press menu, opening what the home page's + does. */
    private fun newEditShortcut() {
        val sm = getSystemService(ShortcutManager::class.java) ?: return
        runCatching {
            sm.dynamicShortcuts = listOf(
                ShortcutInfo.Builder(this, "new_edit").setShortLabel("New Edit")
                    .setIcon(Icon.createWithResource(this, R.drawable.ic_shortcut_new_edit))
                    .setIntent(Intent(this, MainActivity::class.java).setAction(ACTION_NEW_EDIT)).build(),
            )
        }
    }

    override fun onStop() { vm.saveNow(); super.onStop() }
}
