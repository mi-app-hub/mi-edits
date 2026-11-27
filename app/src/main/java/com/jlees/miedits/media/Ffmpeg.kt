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
import kotlinx.coroutines.withContext
import java.io.File

/** How an ffmpeg run ended: [ok], or the last lines it printed (for the log, never shown as the main message). */
data class FfmpegResult(val ok: Boolean, val log: String)

object Ffmpeg {
    internal fun binary(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so").path

    /** The files of one run, gone when it ends. [path] turns a uri into a path ffmpeg can open. */
    class Inputs(private val ctx: Context) : AutoCloseable {
        private val dir = File(ctx.cacheDir, "ffmpeg-in/${java.util.UUID.randomUUID()}").apply { mkdirs() }
        private val copies = HashMap<String, String>()
        fun path(uri: String): String {
            val u = Uri.parse(uri)
            if (u.scheme == "file") return u.path!!
            return copies.getOrPut(uri) {
                val f = File(dir, "${copies.size}")
                ctx.contentResolver.openInputStream(u)!!.use { input ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n)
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
     * Runs ffmpeg with [args] (no "ffmpeg" in front). [totalMs] is how long the output will be, for [onProgress] (0..1).
     * Cancelling the coroutine stops ffmpeg.
     */
    suspend fun run(ctx: Context, args: List<String>, totalMs: Long, onProgress: (Float) -> Unit = {}): FfmpegResult = withContext(Dispatchers.IO) {
        val cmd = listOf(binary(ctx), "-hide_banner", "-nostdin", "-y", "-progress", "pipe:1", "-nostats") + args
        val p = ProcessBuilder(cmd).redirectErrorStream(false).start()
        val log = StringBuilder()
        // its messages, kept to the last few thousand characters
        val errReader = Thread { p.errorStream.bufferedReader().forEachLine { synchronized(log) { log.append(it).append('\n'); if (log.length > 8000) log.delete(0, log.length - 6000) } } }.apply { start() }
        try {
            p.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!currentCoroutineContext().isActive) break
                    if (line.startsWith("out_time_us=")) line.substringAfter('=').toLongOrNull()?.let { us ->
                        if (totalMs > 0) onProgress((us / 1000f / totalMs).coerceIn(0f, 1f))
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            val code = p.waitFor()
            errReader.join(500)
            FfmpegResult(code == 0, synchronized(log) { log.toString() })
        } catch (e: kotlinx.coroutines.CancellationException) {
            p.destroy()
            throw e
        } finally {
            if (p.isAlive) p.destroy()
        }
    }
}
