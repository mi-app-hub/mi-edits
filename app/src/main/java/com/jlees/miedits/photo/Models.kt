// The photo editor's on-phone models (Select Subject, Erase, Enhance), run with LiteRT. None ship in the app (the user,
// 2026-12-09): each is downloaded the first time its tool is used and you say yes, from this project's GitHub (the
// "models" release, the one place mi. Edits connects to besides updates), and kept only if its SHA-256 matches.
// Which file each one is lives in that release's models.json (models/models.json here), not in the app: a model can be
// replaced without an app update. Using a tool checks the list at most once a day (in the background); a newer model
// is offered the next time, and the one you have keeps working until you say yes. Each entry has a format: the inputs
// and outputs the app's code expects. A model that needs other code gets a new format (and the app a new number), so
// older apps keep the entry they understand. Publishing: models/README.md.
package com.jlees.miedits.photo

import com.jlees.miedits.data.readCapped

import android.content.Context
import com.jlees.miedits.update.REPO
import com.jlees.miedits.update.Updates
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import com.jlees.miedits.logic.Performance
import kotlinx.coroutines.asCoroutineDispatcher
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.gpu.GpuDelegateFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** One model's place in models.json: the file in the release, its fingerprint and size. */
data class ModelFile(val file: String, val sha256: String, val bytes: Long)

/** A model a photo tool ([tool], as its button says it, [icon] its symbol) runs: models.json's entry for [id] at [format]. */
class AiModel(val tool: String, val id: String, val format: Int, val icon: String) {
    private fun local(ctx: Context) = File(Models.dir(ctx), "$id.tflite")
    /** What the model on the phone was downloaded as (its models.json entry). */
    private fun stored(ctx: Context): ModelFile? = runCatching { Models.entry(JSONObject(File(Models.dir(ctx), "$id.json").readText())) }.getOrNull()

    /** The name its graphics-chip copy is kept under (cache/gpu): this model at this version, or null when it isn't here. */
    fun gpuToken(ctx: Context): String? = stored(ctx)?.sha256?.let { "$id-${it.take(16)}" }

    /** It's on the phone, whole: the tool can run without downloading. */
    fun ready(ctx: Context) = stored(ctx)?.let { local(ctx).length() == it.bytes } == true

    /** How much room it takes on the phone (0 when it isn't there). */
    fun onPhone(ctx: Context) = local(ctx).length()

    /** Deleted from the phone (Settings › Photo Tools): downloaded again the next time its tool is used. */
    fun delete(ctx: Context) {
        listOf("$id.tflite", "$id.json", "$id.declined", "$id.part", "$id.gpu").forEach { File(Models.dir(ctx), it).delete() }
        Models.changed++
    }

    /** What models.json (as last read) says this model is now, or null when it doesn't list one for this app. */
    fun listed(ctx: Context): ModelFile? = Models.cached(ctx)?.let { Models.find(it, id, format) }

    /** The one here is what the list says now (a declined update still counts as one ready to have); true with no list. */
    fun upToDate(ctx: Context): Boolean = listed(ctx)?.let { it.sha256 == stored(ctx)?.sha256 } ?: true

    /** A newer model is listed than the one here, and wasn't turned down. */
    fun updateOffered(ctx: Context): Boolean {
        val now = listed(ctx) ?: return false
        return ready(ctx) && now.sha256 != stored(ctx)?.sha256 && now.sha256 != Models.declined(ctx, id)
    }

    /** "Not Now" to [listed]'s model: not offered again (until another one is listed). */
    fun decline(ctx: Context) { listed(ctx)?.let { Models.decline(ctx, id, it.sha256) } }

    /** How big its download is, from the list (0 until it's been read). */
    fun bytes(ctx: Context) = listed(ctx)?.bytes ?: 0L

    /**
     * Downloads what models.json lists for it now ([onProgress] 0..1 as it comes), keeping it only once it's whole and
     * its fingerprint matches (the one on the phone is replaced only then); whether it's ready and current. Off the main
     * thread; cancelling stops it and leaves nothing behind.
     */
    suspend fun download(ctx: Context, onProgress: (Float) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val want = Models.fetch(ctx)?.let { Models.find(it, id, format) } ?: return@withContext false
        val dir = Models.dir(ctx)
        val part = File(dir, "$id.part")
        runCatching {
            Updates.github(Models.BASE + want.file, readTimeoutMs = 30_000, api = false) { conn ->
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                conn.inputStream.use { input -> part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var total = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); digest.update(buf, 0, n); total += n
                        if (total > want.bytes) error("too big")
                        onProgress(total.toFloat() / want.bytes)
                    }
                } }
                check(digest.digest().joinToString("") { "%02x".format(it) } == want.sha256) { "not the model" }
                check(part.length() == want.bytes)
                check(part.renameTo(local(ctx)))
                File(dir, "$id.json").writeText(JSONObject().put("file", want.file).put("sha256", want.sha256).put("bytes", want.bytes).toString())
            }
        }.onFailure { part.delete() }
        Models.changed++
        ready(ctx) && stored(ctx)?.sha256 == want.sha256
    }

    private fun mapped(ctx: Context) = FileInputStream(local(ctx)).channel.use { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) as ByteBuffer }

    /**
     * The model on the processor, read in place, for one job (made for it and closed after: a model's working memory
     * isn't held while you edit): [threads] of its cores, through XNNPACK.
     */
    fun cpu(ctx: Context, threads: Int = Performance.cores.coerceAtMost(4)) =
        Loaded(Interpreter(mapped(ctx), Interpreter.Options().setNumThreads(threads)), null)

    /**
     * The model on the graphics chip, or null when it can't be (this phone's isn't one LiteRT can use, or it failed to
     * load). [many]: it'll run many times (Enhance's pieces), else once. Made, run and closed on [Models.gpuThread] only.
     * Its compiled form is kept in the cache, so the next time it loads quicker.
     */
    internal fun openGpu(ctx: Context, many: Boolean): Loaded? = runCatching {
        val opts = CompatibilityList().use { cl -> if (cl.isDelegateSupportedOnThisDevice) cl.bestOptionsForThisDevice else null } ?: return null
        opts.setInferencePreference(if (many) GpuDelegateFactory.Options.INFERENCE_PREFERENCE_SUSTAINED_SPEED else GpuDelegateFactory.Options.INFERENCE_PREFERENCE_FAST_SINGLE_ANSWER)
        gpuToken(ctx)?.let { token -> opts.setSerializationParams(File(ctx.cacheDir, "gpu").apply { mkdirs() }.path, token) }
        val d = GpuDelegate(opts)
        try { Loaded(Interpreter(mapped(ctx), Interpreter.Options().addDelegate(d)), d) } catch (e: Throwable) { d.close(); throw e }
    }.getOrNull()

    private fun verdictFile(ctx: Context) = File(Models.dir(ctx), "$id.gpu")

    /**
     * Whether this model runs on this phone's graphics chip: true (it gave the processor's answer, faster), false (it
     * didn't, or it couldn't), null (not tried yet). Kept per model file: a new model is tried again. A try the app
     * didn't live through (a graphics driver can take an app down with it, where nothing can catch it) counts as false.
     */
    fun gpuGood(ctx: Context): Boolean? {
        val sha = stored(ctx)?.sha256 ?: return false
        val (what, of) = runCatching { verdictFile(ctx).readText().trim().split(' ', limit = 2) }.getOrNull()?.takeIf { it.size == 2 } ?: return null
        return if (of != sha) null else what == "good"
    }

    /** Whether to run on the graphics chip now: High Performance on, and found right and faster here. */
    fun useGpu(ctx: Context) = Performance.high && gpuGood(ctx) == true

    /**
     * The first time this model runs on this phone with High Performance on: [input] run on the processor ([cpuThreads]
     * of it) and on the graphics chip, their answers compared (within [tolerance] on average) and timed. The graphics chip
     * is used from then on only when it gave the same answer, faster. Marked as being tried first, so a driver that takes
     * the app down is never tried again.
     */
    suspend fun checkGpu(ctx: Context, input: ByteBuffer, outBytes: Int, cpuThreads: Int, tolerance: Float = 0.03f) {
        if (!Performance.high || gpuGood(ctx) != null) return
        val sha = stored(ctx)?.sha256 ?: return
        fun mark(what: String) = runCatching { verdictFile(ctx).writeText("$what $sha") }
        mark("trying")
        val verdict = gpuVerdict {
            val onCpu = ByteBuffer.allocateDirect(outBytes).order(ByteOrder.nativeOrder())
            val cpuMs = cpu(ctx, cpuThreads).use { m -> m.run(input, onCpu); timed { m.run(input, onCpu) } }
            val onGpu = ByteBuffer.allocateDirect(outBytes).order(ByteOrder.nativeOrder())
            // (timed on its second run: the first sets it up)
            val gpuMs = withContext(Models.gpuThread) { openGpu(ctx, many = false)?.use { m -> m.run(input, onGpu); timed { m.run(input, onGpu) } } }
            gpuMs != null && gpuMs < cpuMs * 0.8f && same(onCpu, onGpu, tolerance)
        }
        // (cancelled part way, a second stroke during the first Find Objects: no verdict, tried again next time)
        if (verdict == null) { runCatching { verdictFile(ctx).delete() }; kotlin.coroutines.coroutineContext.ensureActive(); return }
        mark(verdict)
    }

    /** This model found wrong on the graphics chip after all (it failed partway): the processor from now on. */
    fun gpuFailed(ctx: Context) { stored(ctx)?.sha256?.let { sha -> runCatching { verdictFile(ctx).writeText("bad $sha") } } }

    /**
     * [input] through the model into [output], once: on the graphics chip where it's this phone's better choice (tried
     * the first time: [checkGpu]), else the processor. Any failure on the graphics chip falls back to the processor.
     */
    suspend fun runOnce(ctx: Context, input: ByteBuffer, output: ByteBuffer) {
        checkGpu(ctx, input, output.capacity(), Performance.cores.coerceAtMost(4))
        if (useGpu(ctx)) {
            val ran = withContext(Models.gpuThread) { runCatching { openGpu(ctx, many = false)?.use { it.run(input, output); true } }.getOrNull() == true }
            if (ran) return
            gpuFailed(ctx)
        }
        cpu(ctx).use { it.run(input, output) }
    }
}

/** A model loaded to run, on the processor or (with [gpu]) the graphics chip: [run] it, then close it. */
class Loaded internal constructor(private val interpreter: Interpreter, private val gpu: GpuDelegate?) : java.io.Closeable {
    val onGpu get() = gpu != null
    fun run(input: ByteBuffer, output: ByteBuffer) { input.rewind(); output.rewind(); interpreter.run(input, output) }
    override fun close() { runCatching { interpreter.close() }; runCatching { gpu?.close() } }
}

private inline fun timed(f: () -> Unit): Long { val t = System.nanoTime(); f(); return (System.nanoTime() - t) / 1_000_000 }

/** Two answers (floats) the same, within [tolerance] on average, with nothing missing (NaN) in either. Pure, for its test. */
internal fun same(a: ByteBuffer, b: ByteBuffer, tolerance: Float): Boolean {
    val fa = a.duplicate().order(ByteOrder.nativeOrder()).apply { rewind() }.asFloatBuffer(); val fb = b.duplicate().order(ByteOrder.nativeOrder()).apply { rewind() }.asFloatBuffer()
    if (fa.remaining() != fb.remaining() || fa.remaining() == 0) return false
    var sum = 0.0
    while (fa.hasRemaining()) { val x = fa.get(); val y = fb.get(); if (x.isNaN() || y.isNaN()) return false; sum += kotlin.math.abs(x - y) }
    return sum / fb.limit() < tolerance
}

object Models {
    /** The "models" release's files (a prerelease without an APK: the update check never takes it for a version). */
    const val BASE = "https://github.com/$REPO/releases/download/models/"
    /** The list, at most this old before a tool's use reads it again. */
    private const val MAX_AGE_MS = 24 * 3_600_000L

    /** MediaPipe's MagicTouch (Apache 2.0): what's at a tap, or brushed over. photo/Segmenter.kt. */
    val SELECT = AiModel("Select Subject", "select", format = 1, icon = "auto_awesome")
    /**
     * Picsart's MI-GAN, 512 px (MIT): Erase and Fill Border (about a second, 16 MB). photo/Retouch.kt. (Big-LaMa was a
     * High Quality choice for a day: hardly better and 13 times as slow, the user, 2026-12-20; [dropRetired] clears it.)
     */
    val ERASE = AiModel("Erase", "erase", format = 1, icon = "ink_eraser")
    /** Real-ESRGAN General x4v3 (BSD 3-Clause): Enhance, 128 px at a time (its id is the list's, from when it was Upscale). photo/Retouch.kt. */
    val UPSCALE = AiModel("Enhance", "upscale", format = 1, icon = "deblur")
    val ALL = listOf(SELECT, ERASE, UPSCALE)

    /**
     * Files of models the app no longer has (High Quality Erase's 197 MB) taken off the phone: every file in the models'
     * folder is one model's (`<id>.tflite`, `.json`, `.gpu`…) or the list (`models.json`). Off the main thread.
     */
    fun dropRetired(ctx: Context) {
        val ids = ALL.map { it.id }.toSet()
        dir(ctx).listFiles()?.forEach { if (retired(it.name, ids)) it.delete() }
        // and the graphics chip's copies of any model but those here now, as they are now (a retired model's, an old
        // version's: they stayed till Android cleared the cache, the audit 2026-12-20)
        val keep = ALL.mapNotNull { it.gpuToken(ctx) }
        File(ctx.cacheDir, "gpu").listFiles()?.forEach { if (staleGpuCopy(it.name, keep)) it.delete() }
    }

    /** Whether a file of cache/gpu named [name] is no copy of a model in [keep] (their tokens, [AiModel.gpuToken]). Pure. */
    internal fun staleGpuCopy(name: String, keep: List<String>) = keep.none { name.startsWith(it) }

    /** Whether a file of the models' folder named [name] belongs to no model in [ids] (and isn't the list). Pure. */
    internal fun retired(name: String, ids: Set<String>) = name != "models.json" && name.substringBefore('.') !in ids

    /** One model runs at a time: each takes the phone's cores (and a few hundred MB at most). */
    val running = Mutex()
    /** The one thread the graphics chip's models are made, run and closed on (its driver expects one). */
    val gpuThread = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "mi-gpu").apply { isDaemon = true } }.asCoroutineDispatcher()

    /** Bumped when a model is downloaded or deleted, or the list read: Settings › Photo Tools shows the change. */
    var changed by androidx.compose.runtime.mutableIntStateOf(0)
    /** The models being downloaded now (by id): one never downloads twice at once, nor is deleted mid-download. */
    val downloading = androidx.compose.runtime.mutableStateListOf<String>()

    /** Where the models and the list are kept: mi. Edits' private storage (Wipe All Data removes them). */
    fun dir(ctx: Context) = File(ctx.filesDir, "models").apply { mkdirs() }
    private fun listFile(ctx: Context) = File(dir(ctx), "models.json")

    /** models.json's entry for [id] at [format] (the newest listed, when several are), or null. Pure, for its test. */
    fun find(list: JSONObject, id: String, format: Int): ModelFile? {
        val all = list.optJSONArray("models") ?: return null
        return (0 until all.length()).mapNotNull { all.optJSONObject(it) }
            .lastOrNull { it.optString("id") == id && it.optInt("format") == format }
            ?.let(::entry)
    }
    // (an entry missing a field is skipped, never thrown: the list is kept on the phone, and the tools read it often)
    internal fun entry(o: JSONObject) = runCatching { ModelFile(o.getString("file"), o.getString("sha256").lowercase(), o.getLong("bytes")) }.getOrNull()
        ?.takeIf { it.file.matches(Regex("[A-Za-z0-9._-]+")) && it.sha256.length == 64 && it.bytes > 0 }

    /** The list as last read, or null. */
    fun cached(ctx: Context): JSONObject? = runCatching { JSONObject(listFile(ctx).readText()) }.getOrNull()

    /** The list read from GitHub now (and kept), or null when it couldn't be. Off the main thread. */
    suspend fun fetch(ctx: Context): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            Updates.github(BASE + "models.json", api = false) { conn -> conn.inputStream.use { it.readCapped(Updates.MAX_ANSWER).decodeToString() } }
                .let(::JSONObject).also { f -> listFile(ctx).writeText(f.toString()); changed++ }
        }.getOrNull()
    }

    /** Reads the list again when it's a day old (a tool was used): a newer model is then offered next time. */
    suspend fun refreshIfOld(ctx: Context, now: Long = System.currentTimeMillis()) {
        if (now - listFile(ctx).lastModified() >= MAX_AGE_MS) fetch(ctx)
    }

    fun declined(ctx: Context, id: String): String? = File(dir(ctx), "$id.declined").takeIf { it.exists() }?.readText()
    fun decline(ctx: Context, id: String, sha: String) { File(dir(ctx), "$id.declined").writeText(sha) }
}

/**
 * A first run's comparison, as its verdict: "good", "bad" (it failed, or the graphics chip was slower or wrong), or
 * null when it was cancelled part way (runCatching took that for "bad", and the graphics chip was never tried again
 * for that model, the audit 2026-12-21).
 */
internal suspend fun gpuVerdict(compare: suspend () -> Boolean): String? =
    try { if (compare()) "good" else "bad" } catch (_: kotlinx.coroutines.CancellationException) { null } catch (_: Throwable) { "bad" }
