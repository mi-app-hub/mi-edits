package com.jlees.miedits

import java.io.File

/**
 * The app's own source file at [path] (under com/jlees/miedits), read whether the tests run from the app module or the
 * repo's root (three copies of this had no fallback and failed from the root; the structure audit 2026-12-21).
 */
internal fun mainSrc(path: String): String =
    (File("src/main/java/com/jlees/miedits").takeIf { it.exists() } ?: File("app/src/main/java/com/jlees/miedits")).resolve(path).readText()

/** What the app keeps in singletons, put back as a fresh app has it: a test that left it changed broke others by order. */
internal fun resetSharedState() {
    com.jlees.miedits.export.Exports.current = null
    com.jlees.miedits.media.Proxies.pending.clear()
    com.jlees.miedits.ui.common.Notices.current = null
    com.jlees.miedits.gallery.Gallery.trimMemory()
}
