// The home-screen icon's look (Look & Feel › App Icon): the clapperboard on its near-black background (Dark) or a
// near-white one (Light). Android takes an app's home-screen icon from its launcher entry, so the manifest has one entry
// per look (AppIconDark, AppIconLight, both opening LaunchActivity), and the one picked is the one turned on. As mi. Notes'.
package com.jlees.miedits

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.jlees.miedits.data.AppIconStyle
import com.jlees.miedits.projects.ACTION_NEW_EDIT

/** The launcher entry (manifest activity-alias) that shows [style]'s icon. */
internal fun entryOf(ctx: Context, style: AppIconStyle) = ComponentName(ctx.packageName, MainActivity::class.java.name.substringBeforeLast('.') + when (style) {
    AppIconStyle.DARK -> ".AppIconDark"
    AppIconStyle.LIGHT -> ".AppIconLight"
})

/** The entry the launcher shows now: Dark until another has been turned on (the manifest's default). */
private fun shownEntry(ctx: Context): ComponentName {
    val light = entryOf(ctx, AppIconStyle.LIGHT)
    return if (ctx.packageManager.getComponentEnabledSetting(light) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) light else entryOf(ctx, AppIconStyle.DARK)
}

/**
 * Turns on [style]'s launcher entry and off the other's (nothing, if they already are). The new one goes on first, so
 * mi. Edits always has an icon. Run off the main thread.
 */
fun applyAppIcon(ctx: Context, style: AppIconStyle) {
    val pm = ctx.packageManager
    AppIconStyle.entries.sortedBy { it != style }.forEach { s ->
        val c = entryOf(ctx, s)
        val now = pm.getComponentEnabledSetting(c)
        val on = now == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || (now == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && s == AppIconStyle.DARK)
        if (on != (s == style)) {
            pm.setComponentEnabledSetting(c, if (s == style) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }
    // and the New Edit shortcut, under whichever entry is on (Android drops it with the entry it was under)
    ctx.addNewEditShortcut()
}

/** [style]'s icon colours: its background, and its foreground drawable (the clapperboard, its cuts in that background). */
fun appIconLook(style: AppIconStyle): Pair<Color, Int> = when (style) {
    AppIconStyle.DARK -> Color(0xFF0D0D0F) to R.drawable.ic_launcher_foreground
    AppIconStyle.LIGHT -> Color(0xFFF5F5F7) to R.drawable.ic_launcher_foreground_light
}

/**
 * An app icon as the home screen shows it, [size] across: [foreground] (a 108dp adaptive-icon layer) on [background],
 * cut to a circle. The layer's 72dp visible part fills the circle, so it's drawn at 1.5 times [size].
 */
@Composable
fun AppIconPreview(foreground: Int, background: Color, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        Image(painterResource(foreground), null, Modifier.requiredSize(size * 1.5f))
    }
}

/** "New Edit" on the app icon's long-press menu, opening what the home page's + does, under the entry the launcher shows. */
fun Context.addNewEditShortcut() {
    val sm = getSystemService(ShortcutManager::class.java) ?: return
    val on = shownEntry(this)
    runCatching {
        if (sm.dynamicShortcuts.any { it.id == "new_edit" && it.activity == on }) return
        sm.dynamicShortcuts = listOf(
            ShortcutInfo.Builder(this, "new_edit").setShortLabel("New Edit").setActivity(on)
                .setIcon(Icon.createWithResource(this, R.drawable.ic_shortcut_new_edit))
                .setIntent(Intent(this, MainActivity::class.java).setAction(ACTION_NEW_EDIT)).build(),
        )
    }
}

/** Where the launcher entries lead: straight on to MainActivity, in mi. Edits' own task. Android removes the task an
 *  entry opened when that entry is turned off, which would close mi. Edits the moment its icon is changed; this one's
 *  task is its own (manifest: taskAffinity "") and is gone as soon as it has handed on. */
class LaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
