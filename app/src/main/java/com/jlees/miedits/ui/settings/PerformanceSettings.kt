// Settings › Performance: High Performance (on by default, as mi. Weather's GPU Acceleration): the photo tools on the
// graphics chip where this phone's runs them right, and every core for them, exports and photo drawing. Off: two cores
// and no graphics chip, so the phone stays cooler and uses less battery, and things take longer (logic/Performance.kt).
package com.jlees.miedits.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.jlees.miedits.EditsViewModel

fun performanceSection(vm: EditsViewModel) = SettingsSection("performance", "Performance", "speed", "How much of the phone editing uses", listOf(
    SettingsRow("High Performance", "gpu graphics chip speed fast cores battery heat hot performance acceleration ai export") { HighPerformanceItem(vm) },
))

@Composable
private fun HighPerformanceItem(vm: EditsViewModel) {
    // (whether LiteRT can use this phone's graphics chip at all: asked once)
    val gpu = remember { runCatching { org.tensorflow.lite.gpu.CompatibilityList().use { it.isDelegateSupportedOnThisDevice } }.getOrDefault(false) }
    val what = if (gpu) "The graphics chip and every core for the photo tools, exports and edits: fastest. Off uses less battery and keeps the phone cooler"
        else "Every core for the photo tools, exports and edits: fastest. Off uses less battery and keeps the phone cooler"
    SwitchItem("speed", "High Performance", what, vm.settings.highPerformance) { on -> vm.updateSettings { copy(highPerformance = on) } }
}
