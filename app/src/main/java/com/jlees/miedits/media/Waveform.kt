// A sound's waveform, for the audio editor and the timeline's sound lanes: the loudest point of every 10ms of the file,
// 0..1. ffmpeg decodes the file to low-rate mono samples on a pipe. Kept in memory per file, and on disk (the cache's
// waves/), so a file is decoded once: a picked file has to be copied for ffmpeg first, which for a long video is slow.
// ponytail: waves/ isn't capped (an hour of sound is 1.4 MB); Android clears the cache when space runs low.
package com.jlees.miedits.media

import android.content.Context
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import com.jlees.miedits.data.writeAtomically
import java.io.File

/** Peaks per second of a [Waveform]. */
const val PEAKS_PER_SECOND = 100
private const val RATE = 4000 // samples a second ffmpeg hands over: plenty for a picture of loudness

object Waveforms {
    private val cache = object : LruCache<String, FloatArray>(8 * 1024 * 1024) { override fun sizeOf(key: String, value: FloatArray) = value.size * 4 }
    /** The app out of sight: the waveforms let go (kept on disk). */
    fun trimMemory() = cache.evictAll()

    // one load per file at a time: the timeline, the overview and the level meter all ask for the same file at once,
    // and each used to copy and decode it again
    private val loading = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    /** The peaks of the file at [uri] (all of it), or null when it can't be read. */
    suspend fun load(ctx: Context, uri: String): FloatArray? {
        cache.get(uri)?.let { return it }
        return loading.getOrPut(uri) { kotlinx.coroutines.sync.Mutex() }.withLock { cache.get(uri) ?: read(ctx, uri) }
    }

    private suspend fun read(ctx: Context, uri: String): FloatArray? {
        return withContext(Dispatchers.IO) {
            val saved = diskFile(ctx, uri)
            (saved?.takeIf { it.exists() }?.let { f -> runCatching { f.inputStream().use(::readPeaks) }.getOrNull() }
                ?: decode(ctx, uri)?.also { peaks -> saved?.let { f -> runCatching { f.writeAtomically { writePeaks(it, peaks) } } } })
                ?.also { cache.put(uri, it) }
        }
    }

    private fun decode(ctx: Context, uri: String): FloatArray? = runCatching {
        Ffmpeg.Inputs(ctx).use { inputs ->
            val p = ProcessBuilder(Ffmpeg.binary(ctx), "-hide_banner", "-nostdin", "-loglevel", "error", "-i", inputs.path(uri), "-vn", "-ac", "1", "-ar", "$RATE", "-f", "s16le", "pipe:1")
                .redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
            try { peaks(p.inputStream) } finally { p.destroyForcibly() }
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** Where [uri]'s peaks are kept: named for the file and its size, so a different file at the same uri is read afresh. */
    private fun diskFile(ctx: Context, uri: String): File? {
        val size = MediaFiles.sizeOf(ctx, uri) ?: return null
        return File(File(ctx.cacheDir, "waves").apply { mkdirs() }, "${nameOf(uri)}-$size")
    }

    /** A file's waveform name: the start of its peaks file's (so it can be found to delete without the file itself). */
    internal fun nameOf(uri: String) = java.security.MessageDigest.getInstance("SHA-1").digest(uri.toByteArray()).joinToString("") { "%02x".format(it) }

    /** [uris]' peaks, in memory and on disk (Traces). */
    fun forget(ctx: Context, uris: Set<String>) {
        val names = uris.map(::nameOf)
        uris.forEach { cache.remove(it) }
        File(ctx.cacheDir, "waves").listFiles()?.filter { f -> names.any { f.name.startsWith(it) } }?.forEach { it.delete() }
    }

    internal fun writePeaks(out: java.io.OutputStream, peaks: FloatArray) {
        java.io.DataOutputStream(out.buffered()).run { writeInt(peaks.size); peaks.forEach(::writeFloat); flush() }
    }

    internal fun readPeaks(input: java.io.InputStream): FloatArray =
        java.io.DataInputStream(input.buffered()).run { FloatArray(readInt()) { readFloat() } }

    /** Little-endian 16-bit samples at [RATE] → the loudest of each 10ms, 0..1. */
    internal fun peaks(input: java.io.InputStream): FloatArray {
        val per = RATE / PEAKS_PER_SECOND
        val out = ArrayList<Float>(4096)
        val buf = ByteArray(per * 2 * 64)
        var count = 0; var max = 0; var low = -1
        input.buffered().use { s ->
            while (true) {
                val n = s.read(buf); if (n < 0) break
                for (i in 0 until n) {
                    if (low < 0) { low = buf[i].toInt() and 0xFF; continue }
                    val v = (buf[i].toInt() shl 8) or low; low = -1
                    val a = kotlin.math.abs(v.toShort().toInt())
                    if (a > max) max = a
                    if (++count == per) { out += max / 32768f; count = 0; max = 0 }
                }
            }
        }
        if (count > 0) out += max / 32768f
        return out.toFloatArray()
    }
}
