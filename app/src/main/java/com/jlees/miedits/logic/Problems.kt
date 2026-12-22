// Bug reports (the user, 2026-12-17: "anytime we have some sort of error … a pop-up that catches that … and a button to
// open an issue"): whatever goes wrong where it shouldn't (a crash, an export that fails, the preview unable to play)
// becomes a Problem, shown in a pop-up (ui/Dialogs.kt's ProblemDialog) with its error and a Report button. Report opens
// the GitHub bug form (Feedback.problemReport) filled in: what failed, the last few things done (Breadcrumbs), the
// error, the version and the phone. Nothing is sent: the person sees the form and submits it themselves, and no file
// names, paths or addresses go in it (scrub). A crash can't show anything as it happens: it's written down
// (CrashCatcher) and shown at the next launch.
package com.jlees.miedits.logic

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * Something that went wrong: [title] what failed, [what] what was being done, [details] the error (scrubbed), [steps]
 * the last things done before it.
 */
data class Problem(val title: String, val what: String, val details: String, val steps: List<String> = Breadcrumbs.recent(), val crash: Boolean = false)

object Problems {
    /** The problem on screen, if any. */
    var current by mutableStateOf<Problem?>(null)

    /** Shows [title] (what failed) while [what] was being done, with [details] (the error). */
    fun show(title: String, what: String, details: String) { current = Problem(title, what, scrub(details)) }

    /** As [show], with [e]'s trace as the details. */
    fun show(title: String, what: String, e: Throwable) = show(title, what, traceOf(e))

    /** [t] and its causes, their top frames: enough to find where, short enough for a report's link. */
    fun traceOf(t: Throwable): String = t.stackTraceToString().lines().filter { it.isNotBlank() }.take(40).joinToString("\n")

    /**
     * [text] with nothing personal in it: file paths, content:// and file:// links, email addresses and long hex ids
     * (a file's name) each become "…". Pure, for its test.
     */
    fun scrub(text: String): String = text
        .replace(Regex("""\b[a-z]+://\S+"""), "…")
        .replace(Regex("""(?<![\w.])/(?:[\w.@%+-]+/)*[\w.@%+-]+"""), "…")
        .replace(Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), "…")
        .replace(Regex("""\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b"""), "…")
}

/**
 * An error's words with any path, link or memory address left out (and emails and ids, as [Problems.scrub]): what an
 * export's card and its details show. One filter for the export's errors and ffmpeg's lines (three copies had drifted,
 * the structure audit 2026-12-21).
 */
fun withoutPaths(text: String): String = Problems.scrub(
    text.split(' ').filterNot { it.trimStart('\'', '"').startsWith("/") || "://" in it || it.startsWith("0x") }.joinToString(" "))

/** The last few things done (a tool opened, an export started), for a report's "how to make it happen". No names. */
object Breadcrumbs {
    private val recent = ArrayDeque<String>()
    @Synchronized fun note(step: String) { recent.addLast(step); while (recent.size > 12) recent.removeFirst() }
    @Synchronized fun recent(): List<String> = recent.toList()
}

/**
 * Crashes written down as they happen (files/crash.txt: the trace and the steps before it), then passed on to Android
 * as before; [pending] shows the last one at the next launch, once.
 */
object CrashCatcher {
    private fun file(ctx: Context) = File(ctx.filesDir, "crash.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val before = Thread.getDefaultUncaughtExceptionHandler()
        if (before is Catcher) return
        Thread.setDefaultUncaughtExceptionHandler(Catcher(app, before))
    }

    private class Catcher(val app: Context, val before: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching {
                file(app).writeText(Breadcrumbs.recent().joinToString("\n") + "\n----\n" + Problems.scrub(Problems.traceOf(e)))
            }
            before?.uncaughtException(t, e)
        }
    }

    /** The crash from last time, if any (shown once: it's deleted as it's read). */
    fun pending(ctx: Context): Problem? {
        val f = file(ctx)
        if (!f.exists()) return null
        val text = runCatching { f.readText() }.getOrNull().also { f.delete() } ?: return null
        val (steps, trace) = text.split("\n----\n", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        return Problem("mi. Edits closed unexpectedly", "using mi. Edits", trace, steps.lines().filter { it.isNotBlank() }, crash = true)
    }
}
