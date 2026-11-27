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
