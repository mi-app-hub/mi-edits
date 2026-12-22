// Accent seed colours. Colour schemes are generated from the accent seed (Material 3).
package com.jlees.miedits.logic

/** accentColor value meaning "use wallpaper colours" (Material You dynamic colour, Android 12+). */
const val DYNAMIC_ACCENT = "dynamic"

const val GRAY_ACCENT = "#8E8E93"
/** mi. Edits' own colour, its icon's magenta: the default accent. */
const val EDITS_MAGENTA = "#E83E8C"
val ACCENTS = listOf(
    GRAY_ACCENT, // gray (monochrome scheme)
    "#3D9BFF",   // blue: mi. Browser's sky blue
    "#34C759",   // green
    "#FF3B30",   // red
    "#FF9500",   // orange
    "#FFCC00",   // yellow
    "#AF52DE",   // purple
    EDITS_MAGENTA, // magenta: mi. Edits'
)

/** "#RRGGBB" → ARGB long, mi. Edits' magenta when invalid. */
fun hexColor(hex: String?): Long = hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000 or it } ?: 0xFFE83E8C

/**
 * A plain name for [argb] ("Blue", "Light Gray"), so a screen reader can tell swatches apart; by hue, or by lightness
 * for the near-greys.
 */
fun colorName(argb: Long): String {
    val r = ((argb shr 16) and 0xFF) / 255f; val g = ((argb shr 8) and 0xFF) / 255f; val b = (argb and 0xFF) / 255f
    val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
    if (d < 0.12f || (max > 0f && d / max < 0.15f)) return when {
        max > 0.92f -> "White"; max > 0.65f -> "Light Gray"; max > 0.3f -> "Gray"; max > 0.12f -> "Dark Gray"; else -> "Black"
    }
    val h = when (max) {
        r -> 60f * (((g - b) / d) % 6f)
        g -> 60f * ((b - r) / d + 2f)
        else -> 60f * ((r - g) / d + 4f)
    }.let { if (it < 0f) it + 360f else it }
    return when {
        h < 15f || h >= 345f -> "Red"; h < 40f -> "Orange"; h < 70f -> "Yellow"; h < 160f -> "Green"
        h < 195f -> "Teal"; h < 255f -> "Blue"; h < 290f -> "Purple"; else -> "Pink"
    }
}
