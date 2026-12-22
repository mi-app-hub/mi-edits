// Quick cuts rendered for the preview ("render preview", as desktop editors have it): a stretch of jump cuts (clips under
// a second, joined by plain cuts) made into one file from their preview copies, each clip's speed and sound baked in, and
// played as one piece. Media3 1.11 can't start playback on a piece with under about half a second left (Preview.kt's
// safeStart: a lead-in covers it meanwhile), and every cut is a decoder finding its place in a file again; one piece has
// neither (the user, 2026-12-16). Colour, mirroring, framing and keyframes stay live: the preview's effects work out
// from the timeline's time which clip a frame is, whatever piece it came from.
//
// A stretch never borders a blending transition (its sound plays on into the next clip there: soundPieces), so it's one
// plain piece of sound too. Made one at a time in the background once its clips' copies are ready, kept in the cache by
// what's in it (a change to any clip in it is a new file), the oldest let go past a few dozen.
package com.jlees.miedits.media

import com.jlees.miedits.projects.volumeAt
import com.jlees.miedits.export.volumeExpr
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import com.jlees.miedits.projects.Kind
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.TransitionKind
import com.jlees.miedits.projects.length
import com.jlees.miedits.projects.transitionAfter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** A clip shorter than this makes its stretch of cuts worth rendering. */
internal const val QUICK_MS = 1000L
private const val FPS = 30

/**
 * The stretches of [this] worth rendering (clip indices, first..last): at least two video clips of one size joined by
 * plain cuts, one of them under [QUICK_MS], neither end against a blending transition. Pure, for its test.
 */
internal fun Project.quickStretches(): List<IntRange> {
    if (kind != Kind.VIDEO) return emptyList()
    val out = ArrayList<IntRange>()
    fun video(i: Int) = clips[i].let { !it.still && it.hasVideo }
    var i = 0
    while (i < clips.size) {
        if (!video(i)) { i++; continue }
        var j = i
        while (j + 1 < clips.size && video(j + 1) && transitionAfter(j).kind == TransitionKind.CUT &&
            clips[j + 1].width == clips[i].width && clips[j + 1].height == clips[i].height) j++
        var a = i; var b = j
        if (a > 0 && transitionAfter(a - 1).kind != TransitionKind.CUT) a++
        if (b < clips.lastIndex && transitionAfter(b).kind != TransitionKind.CUT) b--
        if (b > a && (a..b).any { clips[it].length() < QUICK_MS }) out += a..b
        i = j + 1
    }
    return out
}

/** What stretch [r] of [this] is made of, as a file name: any change to its clips is a new one. */
internal fun Project.quickKey(r: IntRange): String {
    val what = "v1|" + r.joinToString("|") { i -> clips[i].run { "$uri,$inMs,$outMs,$speed,$warp,$pitch,$volume,$fx,$fadeInMs,$fadeOutMs,$audioDetached,$hasAudio,${keys.filter { com.jlees.miedits.projects.Prop.VOLUME in it.values }}" } }
    return java.security.MessageDigest.getInstance("SHA-1").digest(what.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
}

/**
 * The ffmpeg command rendering stretch [r] of [p] to [out] from each clip's copy ([copy]: its path). Each clip gets
 * exactly the frames (at [FPS]) and samples its stretch of the timeline holds, counted from the stretch's start, so
 * twenty quarter-second clips don't drift; its speed, pitch, volume, fades and sound effects as the export makes them.
 * Pure, for its test.
 */
internal fun quickArgs(p: Project, r: IntRange, copy: (String) -> String, out: String): List<String> {
    // (the export's sample rate and seconds: its `soundChain` is what makes each clip's sound here)
    val rate = com.jlees.miedits.export.RATE
    fun s(ms: Long) = com.jlees.miedits.export.sec(ms)
    val args = ArrayList<String>()
    val graph = ArrayList<String>()
    var at = 0L // ms into the stretch
    r.forEachIndexed { k, i ->
        val c = p.clips[i]; val len = c.length()
        args += listOf("-ss", s(c.inMs), "-t", s(c.outMs - c.inMs + 300), "-i", copy(c.uri))
        // its frames: those whose time on the grid falls in its stretch, the last held if its file runs out first
        val frames = (Math.ceil((at + len) * FPS / 1000.0) - Math.ceil(at * FPS / 1000.0)).toLong()
        graph += "[$k:v]setpts=(PTS-STARTPTS)/${String.format(Locale.US, "%.4f", c.speed)},fps=$FPS,tpad=stop_mode=clone:stop_duration=1," +
            "trim=end_frame=$frames,setpts=PTS-STARTPTS,setsar=1,format=yuv420p[v$k]"
        val samples = Math.round((at + len) * rate / 1000.0) - Math.round(at * rate / 1000.0)
        graph += if (c.hasAudio && !c.audioDetached)
            (com.jlees.miedits.export.soundChain(c.speed, c.pitch, c.volumeAt(c.inMs), c.fadeInMs, c.fadeOutMs, len, c.fx, warp = c.warp, volumeExpr = c.volumeExpr()) +
                listOf("apad", "atrim=end_sample=$samples", "asetpts=PTS-STARTPTS")).joinToString(",", "[$k:a]", "[a$k]")
        else "anullsrc=r=$rate:cl=stereo,atrim=end_sample=$samples,aformat=sample_fmts=fltp:channel_layouts=stereo[a$k]"
        at += len
    }
    // (then back to a 1/30 s timebase: joined, it's in microseconds, which ffmpeg 7's MPEG-4 encoder refuses)
    graph += (0 until r.count()).joinToString("") { "[v$it][a$it]" } + "concat=n=${r.count()}:v=1:a=1[vj][a];[vj]fps=$FPS[v]"
    return args + listOf("-filter_complex", graph.joinToString(";"), "-map", "[v]", "-map", "[a]") + PREVIEW_ENCODE + out
}

object QuickCuts {
    /** Stretches (their keys) rendered, and their file's uri. Read in composition: the preview rebuilds onto one. */
    val ready = mutableStateMapOf<String, String>()
    private val queue = LinkedHashMap<String, Triple<Project, IntRange, Map<String, String>>>()
    private var running = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** The stretch being made, and its run: let go of once no edit wants it any more. */
    private var making: Pair<String, kotlinx.coroutines.Job>? = null
    /** Stretches that couldn't be made this time the app's open: not tried again after every edit. */
    private val failed = HashSet<String>()
    private const val KEEP = 40

    private fun dir(ctx: Context) = File(ctx.cacheDir, "quickcuts").apply { mkdirs() }

    /** [p]'s stretches made, those whose clips' copies are ready ([copies]), oldest asked first, one at a time. */
    fun ensure(ctx: Context, p: Project, copies: Map<String, String>) {
        val app = ctx.applicationContext
        val wanted = p.quickStretches().filter { r -> r.all { p.clips[it].uri in copies } }.associateBy { p.quickKey(it) }
        synchronized(queue) {
            queue.keys.retainAll(wanted.keys) // (an edit since: those no longer wanted aren't made)
            // (nor one being made: it was made to the end, then another, the speed audit 2026-12-20)
            making?.let { (k, job) -> if (k !in wanted) job.cancel() }
            wanted.forEach { (key, r) ->
                if (key in ready || key in failed) return@forEach
                val f = File(dir(app), "$key.mp4")
                if (f.length() > 0) { f.setLastModified(System.currentTimeMillis()); ready[key] = Uri.fromFile(f).toString() }
                else queue.putIfAbsent(key, Triple(p, r, copies))
            }
            if (queue.isEmpty() || running) return
            running = true
        }
        scope.launch {
            try {
                while (true) {
                    // (what's next and letting go are one step, as Proxies': one queued between them waited for the next edit)
                    val (key, job) = synchronized(queue) { queue.entries.firstOrNull()?.toPair() ?: run { running = false; null } } ?: return@launch
                    // an export goes first: it needs every core
                    while (com.jlees.miedits.export.Exports.current != null) delay(2000)
                    val run = launch { make(app, key, job.first, job.second, job.third) }
                    synchronized(queue) { making = key to run }
                    try { run.join() } finally { synchronized(queue) { queue.remove(key); making = null } }
                }
            } catch (e: Throwable) { synchronized(queue) { running = false }; throw e }
        }
    }

    /** The project's closed: no stretch more made for it, the one being made let go (as [Proxies.stop]). */
    fun stop() = synchronized(queue) { queue.clear(); making?.second?.cancel() }

    private suspend fun make(ctx: Context, key: String, p: Project, r: IntRange, copies: Map<String, String>) {
        val out = File(dir(ctx), "$key.mp4"); val tmp = File(out.parentFile, "$key.part.mp4")
        val total = r.sumOf { p.clips[it].length() }
        val res = Ffmpeg.run(ctx, quickArgs(p, r, { u -> Uri.parse(copies[u]).path ?: u }, tmp.path), total, background = true)
        if (res.ok && tmp.length() > 0 && tmp.renameTo(out)) { ready[key] = Uri.fromFile(out).toString(); trim(ctx) }
        else { tmp.delete(); if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive != false) synchronized(queue) { failed += key }
            if (com.jlees.miedits.BuildConfig.DEBUG) android.util.Log.w("mi-edits", "quick cuts failed: ${res.log.takeLast(800)}") }
    }

    /** Half-made ones a run killed left behind gone, and the oldest past [KEEP] (at launch, with the media's cleaning). */
    fun tidy(ctx: Context) {
        if (running) return
        dir(ctx).listFiles { f -> f.name.endsWith(".part.mp4") }?.forEach { it.delete() }
        trim(ctx)
    }

    /** Every one gone (a project's files deleted for good: its frames go with them); made again as they're wanted. */
    fun forgetAll(ctx: Context) {
        synchronized(queue) { making?.second?.cancel(); queue.clear() }
        ready.clear()
        dir(ctx).listFiles()?.forEach { it.delete() }
    }

    /** The oldest let go past [KEEP] (each is a few MB; any is made again when it's wanted). */
    private fun trim(ctx: Context) {
        val files = dir(ctx).listFiles { f -> f.name.endsWith(".mp4") && !f.name.endsWith(".part.mp4") }?.sortedByDescending { it.lastModified() } ?: return
        files.drop(KEEP).forEach { f -> ready.remove(f.nameWithoutExtension); f.delete() }
    }
}
