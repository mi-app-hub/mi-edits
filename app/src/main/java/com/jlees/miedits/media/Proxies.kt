// Preview copies ("proxies", as editors call them, and as LibreCuts makes them): each video a small copy the preview plays
// instead, its long side at most 1280px, a whole picture every third of a second (ffmpeg's own mpeg4, `-g 10`, no
// B-frames). A phone's video keeps one every second or two, so a clip starting between them was decoded from the one
// before every time the preview reached it: a run of half-second clips stalled the preview and the timeline with it
// (the user, 2026-12-15); a phone's 4K HEVC was heavy to decode as well. The export always reads the original.
//
// Made one at a time in the background (waiting while an export runs), kept in the cache (cache/proxies/, named after
// the media file: files in files/media/ never change), and the preview moves onto each as it's ready. 8-bit and plain
// BT.709, as the export draws an HDR video too, and labelled so (`setparams`: ffmpeg gives the encoder each frame's own
// label, so a Pixel's HLG video's copy said HLG, and the preview treated it as HDR: tone-mapped on a phone, refused on
// the emulator, 2026-12-16). [VERSION] is in each copy's name: a copy made the old way is made again.
package com.jlees.miedits.media

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

object Proxies {
    /** Videos (their uris) whose preview copy is ready, and its uri. Read in composition: the preview rebuilds onto one. */
    val ready = mutableStateMapOf<String, String>()
    /** Videos (their uris) waiting for their copy or having it made, and how far it's got (0..1): the editor shows it. */
    val pending = mutableStateMapOf<String, Float>()
    // (in the order asked, the open project's first: a HashSet took them in any order, the speed audit 2026-12-20)
    private var queued = LinkedHashSet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running = false
    /** The copy being made, and its run: let go of once no open project wants it (it was made to the end, minutes of a
     *  4K video, for a project already closed; the speed audit 2026-12-21). */
    private var making: Pair<String, kotlinx.coroutines.Job>? = null

    /** How copies are made now: in each one's name (".p3.mp4"), so one made before (other or no number) is made again
     *  (2: labelled SDR, 3: an HDR video made normal, not only labelled). */
    private const val VERSION = 3
    private const val SUFFIX = ".p$VERSION.mp4"
    private fun dir(ctx: Context) = File(ctx.cacheDir, "proxies").apply { mkdirs() }
    private fun fileFor(ctx: Context, uri: String): File? {
        val src = Uri.parse(uri).takeIf { it.scheme == "file" }?.path?.let(::File) ?: return null
        return File(dir(ctx), src.nameWithoutExtension + SUFFIX)
    }

    /** What the preview plays for [uri]: its copy once it's made, else the file itself. */
    fun preview(uri: String): String = ready[uri] ?: uri
    /** [uri]'s copy if it's made, looked for on disk too (before [ensure] has run, a project just opening). */
    fun copyOf(ctx: Context, uri: String): String? = ready[uri] ?: fileFor(ctx.applicationContext, uri)?.takeIf { it.length() > 0 }?.let { Uri.fromFile(it).toString() }

    /**
     * Copies made for any of [uris] that need one (videos of mi. Edits' own), one at a time, in the order asked. [open]:
     * they're the open project's: they go first, and ones still waiting for a project that's closed are dropped (its
     * copies were made before the next one's, the speed audit 2026-12-20). A copy already made is marked used, so the
     * ones no project has opened for a while can go ([trim]).
     */
    fun ensure(ctx: Context, uris: Collection<String>, open: Boolean = false) {
        val app = ctx.applicationContext
        val missing = synchronized(queued) {
            uris.forEach { u -> fileFor(app, u)?.takeIf { it.length() > 0 }?.setLastModified(System.currentTimeMillis()) }
            val fresh = uris.filter { it !in ready && it !in queued }.onEach { uri ->
                val f = fileFor(app, uri)
                if (f != null && f.length() > 0) ready[uri] = Uri.fromFile(f).toString()
            }.filter { it !in ready && fileFor(app, it) != null }
            if (open) {
                val dropped = queued.filter { it !in uris }
                queued = LinkedHashSet(uris.filter { it in queued } + fresh + queued.filter { it in uris && it !in fresh })
                dropped.forEach { pending.remove(it) }
                making?.let { (u, job) -> if (u !in uris) job.cancel() }
            } else queued.addAll(fresh)
            fresh.onEach { u -> pending[u] = 0f }
        }
        if (missing.isEmpty()) return
        scope.launch {
            synchronized(queued) { if (running) return@launch; running = true }
            try {
                while (true) {
                    // (what's next and letting go are one step: one queued between them was never made, the audit 2026-12-20)
                    val uri = synchronized(queued) { queued.firstOrNull() ?: run { running = false; null } } ?: return@launch
                    // an export goes first: it needs every core
                    while (com.jlees.miedits.export.Exports.current != null) delay(2000)
                    val run = launch { make(app, uri) }
                    synchronized(queued) { making = uri to run }
                    try { run.join() } finally { pending.remove(uri); synchronized(queued) { queued.remove(uri); making = null } }
                }
            } catch (e: Throwable) { synchronized(queued) { running = false }; throw e }
        }
    }

    /**
     * The project's closed: nothing more is made for it, the copy being made let go (they ran on for minutes after,
     * on the home page or in the background; the speed audit 2026-12-21). It's made again when the project opens.
     */
    fun stop() = synchronized(queued) { queued.clear(); pending.clear(); making?.second?.cancel() }

    private suspend fun make(ctx: Context, uri: String) {
        val out = fileFor(ctx, uri) ?: return
        val src = Uri.parse(uri).path ?: return
        val info = MediaFiles.probe(ctx, Uri.parse(uri)) ?: return
        if (!info.hasVideo || info.still) return // (nothing to copy: not waited for)
        val tmp = File(out.parentFile, out.name + ".part")
        val r = try { Ffmpeg.run(ctx, proxyArgs(src, tmp.path, MediaFiles.sdrCube(ctx, uri)), info.durationMs, background = true) { f -> pending[uri] = f.coerceIn(0f, 1f) } }
            catch (e: kotlinx.coroutines.CancellationException) { tmp.delete(); throw e }
        if (r.ok && tmp.length() > 0 && tmp.renameTo(out)) ready[uri] = Uri.fromFile(out).toString()
        else { tmp.delete(); if (com.jlees.miedits.BuildConfig.DEBUG) android.util.Log.w("mi-edits", "proxy failed: ${r.log.takeLast(800)}") }
    }

    /** Every copy whose media file isn't one of [names] (no project uses it any more), or made the old way, deleted. */
    fun keepOnly(ctx: Context, names: Set<String>) {
        dir(ctx).listFiles()?.forEach { f ->
            val n = f.name.removeSuffix(".part")
            if ((!n.endsWith(SUFFIX) || n.removeSuffix(SUFFIX) !in names) && !(f.name.endsWith(".part") && running)) f.delete()
        }
        ready.keys.filter { u -> Uri.parse(u).path?.let(::File)?.nameWithoutExtension !in names }.forEach { ready.remove(it) }
    }

    /**
     * Copies no project has opened for [unusedDays] go, then the longest unused till they're under [maxBytes]: each
     * video of every project kept its copy for good, however long since it was opened (the speed audit, 2026-12-20). A
     * project opened again has its copies made again.
     */
    fun trim(ctx: Context, now: Long = System.currentTimeMillis(), unusedDays: Int = 30, maxBytes: Long = 4L shl 30) {
        if (running) return
        val files = dir(ctx).listFiles()?.filter { it.name.endsWith(SUFFIX) }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (now - f.lastModified() < unusedDays * 86_400_000L && total <= maxBytes) break
            total -= f.length(); f.delete()
            ready.entries.removeAll { (_, copy) -> Uri.parse(copy).path == f.path }
        }
    }

    /** [uris]' copies gone with them (Traces: their projects deleted for good). */
    fun forget(ctx: Context, uris: Collection<String>) = uris.forEach { u -> ready.remove(u); fileFor(ctx, u)?.delete() }
}

/**
 * The ffmpeg command for a preview copy of [src] at [out]: at most 1280px on its long side (never larger than it was),
 * a whole picture every 10 frames and none predicted from later ones, 8-bit (an HDR video made normal with [sdr], its
 * colour table: [toSdr]), its sound as AAC. Pure, for its test.
 */
internal fun proxyArgs(src: String, out: String, sdr: String? = null): List<String> = listOf(
    "-i", src, "-map", "0:v:0", "-map", "0:a:0?",
    "-vf", (listOf("scale='min(1280,iw)':'min(1280,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2") +
        toSdr(sdr) + SDR_LABEL).distinct().joinToString(","),
) + PREVIEW_ENCODE + out

/**
 * How a preview copy (and a quick cut, made from them) is encoded: ffmpeg's MPEG-4 with a whole picture every 10 frames
 * and no B-frames, so any moment starts quickly; no tags. One list for both (the structure audit 2026-12-21).
 */
internal val PREVIEW_ENCODE = listOf("-c:v", "mpeg4", "-q:v", "5", "-g", "10", "-bf", "0", "-c:a", "aac", "-b:a", "128k", "-map_metadata", "-1", "-f", "mp4")

/** A picture labelled plain BT.709 (SDR), whatever its frames said: ffmpeg's encoder takes their own label. */
internal const val SDR_LABEL = "setparams=range=tv:color_primaries=bt709:color_trc=bt709:colorspace=bt709"

/**
 * A copy's picture as 8-bit: an HDR one (a Pixel's HLG) made normal through [cube], its colour table
 * (MediaFiles.sdrCube: Lut.hdrToSdr, as Media3 and Android's thumbnails show it). Left as HLG's signal and labelled SDR,
 * it looked faded (the user, 2026-12-16). The export's too, for an HDR clip among photos and overlays (ExportPlan).
 */
internal fun toSdr(cube: String?): List<String> = if (cube == null) listOf("format=yuv420p") else listOf(
    "scale=in_color_matrix=bt2020:in_range=tv", "format=rgb24", "lut3d=file='${cube.replace("'", "\\'")}':interp=tetrahedral",
    "scale=out_color_matrix=bt709:out_range=tv", "format=yuv420p", SDR_LABEL,
)
