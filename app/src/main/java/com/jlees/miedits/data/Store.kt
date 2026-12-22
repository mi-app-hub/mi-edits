// JSON-file persistence (one file per key in app-private storage).
package com.jlees.miedits.data

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import kotlinx.serialization.json.encodeToStream

val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true; isLenient = true }

/** One JSON file per key in app-private storage, written atomically. */
class JsonStore(private val dir: File) {
    init { dir.mkdirs() }

    /** A file was there but couldn't be read, and was kept aside as "<key>.json.broken-<time>" (the app says so). */
    @Volatile var keptAside = false

    /**
     * Whether [key]'s file was ever kept aside and is still there (this launch or an earlier one): while it is, what it
     * points at (a project's recordings) mustn't be cleaned away, or the file could never be recovered whole.
     */
    fun hasKeptAside(key: String) = dir.list()?.any { it.startsWith("$key.json.broken-") } == true

    /**
     * The value saved under [key], or null when there's none. A file that's there but can't be read (damaged, or written
     * by something this version can't make sense of) is moved aside rather than left for the next save to overwrite: the
     * app starts without it, and the file stays in the data folder for a later version, or a person, to recover.
     */
    fun <T> read(key: String, s: KSerializer<T>): T? {
        val f = File(dir, "$key.json")
        if (!f.exists()) return null
        return try { json.decodeFromString(s, f.readText()) } catch (_: Exception) {
            f.renameTo(File(dir, "$key.json.broken-${System.currentTimeMillis()}"))
            keptAside = true
            null
        }
    }

    /**
     * A failed write (storage full) keeps the last good file; the next change tries again. Written as a stream, never as
     * one string, so big values (years of projects) don't need twice their size in memory.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Synchronized
    fun <T> write(key: String, s: KSerializer<T>, value: T): Boolean =
        try { File(dir, "$key.json").writeAtomically { json.encodeToStream(s, value, it) }; true } catch (_: IOException) { false }

}

/**
 * One stored file, owned by the store whose state it saves: written [delayMs] after that state changes (off the main
 * thread) once [launchIn] runs, or right away by [writeNow] (the app is closing). The wait isn't restarted by further
 * changes: state that keeps changing (a slider being dragged) is still written every [delayMs], not only once it stops.
 */
class Saver<T>(private val delayMs: Long, private val read: () -> T, private val write: (T) -> Boolean) {
    /** The value on disk: the one loaded, then the last one written. State is immutable, so the same object is unchanged. */
    @Volatile private var written: Any? = null

    /**
     * Writes the state now if it changed since it was last on disk (leaving the app does this every time). One write at
     * a time, of the state as it is at that moment: a delayed write that read the state earlier can never land after
     * (and over) a newer one written meanwhile.
     */
    // (a write that failed, the phone full, isn't counted as on disk: the next change or leaving the app tries again)
    @Synchronized fun writeNow() { val v = read(); if (v !== written && write(v)) written = v }

    fun launchIn(scope: CoroutineScope) = scope.launch {
        written = read()
        snapshotFlow(read).drop(1).conflate().collect { delay(delayMs); withContext(Dispatchers.IO) { writeNow() } }
    }
}

/**
 * Replaces this file whole: written beside it (".tmp") and synced, then renamed over it, so it's always the old file or
 * the new one. A failed write leaves the old file and throws.
 */
fun File.writeAtomically(write: (java.io.OutputStream) -> Unit) {
    val tmp = File(path + ".tmp")
    try {
        tmp.writeSynced(write)
        if (!tmp.renameTo(this)) throw IOException("couldn't replace $name") // the old file stays; the next save tries again
    } catch (e: IOException) { tmp.delete(); throw e }
}

/**
 * Writes this file and waits until its bytes are on disk before returning: a phone switched off (or an app killed)
 * right after leaves the whole file or none of it, never an empty one that a rename then puts in place of good data.
 */
fun File.writeSynced(write: (java.io.OutputStream) -> Unit) = java.io.FileOutputStream(this).use { fos ->
    val out = fos.buffered()
    write(out)
    out.flush()
    fos.fd.sync()
}

/**
 * All of this stream, stopping with an error past [max] bytes (an answer from the network, a backup's entry: never read
 * unbounded). Here with the other file helpers (they lived in the updater, and the backup reached into it for them).
 */
fun java.io.InputStream.readCapped(max: Int): ByteArray =
    java.io.ByteArrayOutputStream().also { copyCapped(it, max.toLong()) }.toByteArray()

/** This stream into [out], stopping with [tooBig] past [max] bytes. */
fun java.io.InputStream.copyCapped(out: java.io.OutputStream, max: Long, tooBig: () -> Exception = { java.io.IOException("more than $max bytes") }) {
    val buf = ByteArray(64 * 1024); var total = 0L
    while (true) {
        val n = read(buf); if (n < 0) break
        total += n; if (total > max) throw tooBig()
        out.write(buf, 0, n)
    }
}
