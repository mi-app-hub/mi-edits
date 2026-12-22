// Runs the bundled ffmpeg (built by ffmpeg/build.sh, shipped as libffmpeg.so) as its own process. Picked files are
// content:// uris, which ffmpeg can't open by name, and can't reach any other way either: a file the system's
// MediaProvider serves can only be read through the handle it gave this app (reopening it by path checks storage
// permission, which mi. Edits doesn't have), and Android closes open handles when it starts a process. So each picked
// file is copied into the cache for the run, and the copies go as soon as it ends.
// ponytail: copying costs a few seconds and the file's size in space for a long video; running ffmpeg inside the app
// (a JNI library, reading the handle through ffmpeg's fd: protocol) would skip it.
package com.jlees.miedits.media

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** How an ffmpeg run ended: [ok], or the last lines it printed (for the log, never shown as the main message). */
data class FfmpegResult(val ok: Boolean, val log: String)

/** How long a run may go without moving on before it's taken to have hung (a slow phone's 4K export still moves). */
private const val STALL_MS = 120_000L
/** …and before its first output (a slow phone's first frames of a 4K clip come well within this). */
private const val FIRST_OUTPUT_MS = 45_000L
/** Added to a stopped run's log ([failureMessage] says it). */
const val STALLED = "mi. Edits: stopped, no progress for 2 minutes"


object Ffmpeg {
    internal fun binary(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so").path

    /** The files of one run, gone when it ends. [path] turns a uri into a path ffmpeg can open. */
    /** ([onCopied]: how many bytes have been read in so far, all told, as they come.) */
    class Inputs(private val ctx: Context, private val onCopied: (Long) -> Unit = {}) : AutoCloseable {
        private var copied = 0L
        /** The file being read in now: closed by [abort], which a blocked read (a cloud file downloading) only ends by. */
        @Volatile private var reading: java.io.InputStream? = null
        @Volatile private var aborted = false

        /** Opening a file a cloud app downloads first (a Google Photos video not on the phone): [abort] cancels it. */
        private val signal = android.os.CancellationSignal()
        /** Since when the file being read in has given nothing yet (it's downloading), else 0. */
        @Volatile var waitingSince = 0L; private set

        /** Stops reading in, at once: the open or read in progress fails (Cancel). */
        fun abort() { aborted = true; runCatching { signal.cancel() }; runCatching { reading?.close() } }
        private val dir = File(ctx.cacheDir, "ffmpeg-in/${java.util.UUID.randomUUID()}").apply { mkdirs() }
        private val copies = HashMap<String, String>()
        fun path(uri: String): String {
            val u = Uri.parse(uri)
            if (u.scheme == "file") return u.path!!
            return copies.getOrPut(uri) {
                val f = File(dir, "${copies.size}")
                if (aborted) throw InterruptedException()
                // (what openInputStream does, with a way to cancel the provider's download)
                waitingSince = System.currentTimeMillis()
                ctx.contentResolver.openAssetFileDescriptor(u, "r", signal)!!.createInputStream().also { reading = it }.use { input ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val n = input.read(buf); waitingSince = 0L; if (n < 0) break
                            out.write(buf, 0, n)
                            copied += n; onCopied(copied)
                            if (Thread.interrupted()) throw InterruptedException() // cancelled (runInterruptible)
                        }
                    }
                }
                f.path
            }
        }
        override fun close() { dir.deleteRecursively() }
    }

    /**
     * The log of the last run that failed (not background work), for a bug report's details (logic/Problems.kt).
     * ponytail: one at a time; two foreground runs failing together would leave the later one's.
     */
    @Volatile var lastFailure: String? = null

    /**
     * Runs ffmpeg with [args] (no "ffmpeg" in front). [totalMs] is how long the output will be, for [onProgress] (0..1).
     * Cancelling the coroutine stops ffmpeg.
     */
    suspend fun run(ctx: Context, args: List<String>, totalMs: Long, background: Boolean = false, onProgress: (Float) -> Unit = {}): FfmpegResult = withContext(Dispatchers.IO) {
        // High Performance off: two threads for its filters and its encoder (the output's, just before it: always last),
        // so an export keeps the phone cooler; on, ffmpeg takes every core it wants. [background] work (preview copies,
        // quick cuts) always two, at a lower priority: a long video's copy took every core and the editor lagged while
        // it was made (the user, 2026-12-17)
        val lean = (background || !com.jlees.miedits.logic.Performance.high) && args.isNotEmpty()
        val nice = if (background && java.io.File("/system/bin/nice").canExecute()) listOf("/system/bin/nice", "-n", "10") else emptyList()
        val cmd = nice + listOf(binary(ctx), "-hide_banner", "-nostdin", "-y", "-progress", "pipe:1", "-nostats") +
            (if (lean) leanArgs(args) else args)
        val p = ProcessBuilder(cmd).redirectErrorStream(false).start()
        val log = StringBuilder()
        // its messages, kept to the last few thousand characters
        // (cancelling closes the stream under it: that read ends in an exception, which a bare thread would crash the app with)
        val errReader = Thread {
            runCatching { p.errorStream.bufferedReader().forEachLine { synchronized(log) { log.append(it).append('\n'); if (log.length > 8000) log.delete(0, log.length - 6000) } } }
        }.apply { isDaemon = true; start() }
        // Cancel stops ffmpeg at once, not at its next progress line. Always forcibly (SIGKILL): a plain destroy() is a
        // SIGTERM, which ffmpeg only takes as "finish up", and one blocked in a hung hardware encoder never did (a Pixel,
        // 2026-12-14: the watchdog and Cancel both left it running at 0% for good)
        // (a child of this run: cancelled the moment it is, while the read below is still blocked)
        val stop = launch { try { kotlinx.coroutines.awaitCancellation() } finally { if (p.isAlive) p.destroyForcibly() } }
        // a run that's stopped moving on (its place in the output the same for STALL_MS) is stopped, and says so: an
        // export that hangs would otherwise sit at its percentage for good
        var advancedAt = android.os.SystemClock.uptimeMillis(); var lastUs = -1L; var stalled = false
        // (moving on is its place in the output; the file's growth was watched for the phone's encoders, which nothing
        // uses since 2026-12-19: ffmpeg's own never stops its time while it works)
        val watch = launch(Dispatchers.Default) {
            while (p.isAlive) {
                kotlinx.coroutines.delay(5_000)
                if (android.os.SystemClock.uptimeMillis() - advancedAt > (if (lastUs > 0) STALL_MS else FIRST_OUTPUT_MS)) { stalled = true; p.destroyForcibly(); break }
            }
        }
        try {
            // (stopped by Cancel, the read ends in an exception: the cancellation below is what's reported)
            runCatching { p.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!currentCoroutineContext().isActive) break
                    if (line.startsWith("out_time_us=")) line.substringAfter('=').toLongOrNull()?.let { us ->
                        if (us > lastUs) { lastUs = us; advancedAt = android.os.SystemClock.uptimeMillis() }
                        if (totalMs > 0) onProgress((us / 1000f / totalMs).coerceIn(0f, 1f))
                    }
                }
            } }
            currentCoroutineContext().ensureActive()
            val code = p.waitFor()
            errReader.join(500)
            FfmpegResult(code == 0 && !stalled, synchronized(log) { log.toString() } + if (stalled) "\n$STALLED" else "")
                .also { if (!it.ok && !background) lastFailure = it.log }
        } catch (e: kotlinx.coroutines.CancellationException) {
            p.destroyForcibly()
            throw e
        } finally {
            stop.cancel(); watch.cancel()
            if (p.isAlive) p.destroyForcibly()
        }
    }
}

/**
 * [args] on two threads: its filters, its encoder (before the output) and each input's decoder (before its -i). Only
 * the encoder was held to two: each decoder took every core, and a 4K preview copy made while editing heated the phone
 * (the speed audit, 2026-12-20). Pure.
 */
internal fun leanArgs(args: List<String>): List<String> =
    listOf("-filter_threads", "2", "-filter_complex_threads", "2") +
        args.dropLast(1).flatMap { if (it == "-i") listOf("-threads", "2", "-i") else listOf(it) } + listOf("-threads", "2", args.last())
