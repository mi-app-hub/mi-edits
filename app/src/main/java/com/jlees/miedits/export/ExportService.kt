// An export runs here: a foreground service, so it carries on while you're in other apps, with a notification that
// follows its progress and can cancel it. ffmpeg writes into the cache first; the finished file is then saved where
// Settings › Export says (the gallery's mi. Edits folders, a folder you picked, or a file you were asked for).
package com.jlees.miedits.export

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jlees.miedits.BuildConfig
import com.jlees.miedits.MainActivity
import com.jlees.miedits.R
import com.jlees.miedits.media.Ffmpeg
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.withLinkedKeys
import com.jlees.miedits.ui.common.Notices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Where a finished export goes. */
sealed interface Destination {
    data object Gallery : Destination
    data class Folder(val tree: Uri) : Destination
    /** A file the user named in the system's Save dialog. */
    data class File(val uri: Uri) : Destination
}

/** The export in progress (one at a time), for the editor and the home page to show. */
object Exports {
    class Job(val projectId: String, val name: String) {
        var progress by mutableStateOf(0f)
        /** Before the encoding starts: what's happening ("Preparing… 120 MB": the picked videos being read in), else null. */
        var preparing by mutableStateOf<String?>("Preparing…")
        /** What it's working on once it's encoding, or after (which clip, the saving), for its card: a hang says where. */
        var doing by mutableStateOf<String?>(null)
        /** When it began, and when its encoding did (its first progress): for the time left, and how long it took. */
        val startedAt = System.currentTimeMillis()
        @Volatile var encodingSince = 0L
    }
    var current by mutableStateOf<Job?>(null); internal set

    /**
     * [run] over: its project free again, unless a newer export has begun meanwhile (a cancelled run still winding down,
     * stuck drawing a photo, cleared the next one's and its card went mid-export, the audit 2026-12-21).
     */
    internal fun ended(run: Job?) { if (current === run) current = null }

    /** A run's own working folder (shared, a cancelled run's clean-up deleted the next one's files). */
    internal fun runDir(cache: java.io.File) = java.io.File(cache, "exports/${java.util.UUID.randomUUID()}")
    /** An export just saved: where it went and what it is, for its editor's finished screen (Open Video). */
    class Saved(val projectId: String, val uri: Uri, val mime: String?, val tookMs: Long = 0)
    var saved by mutableStateOf<Saved?>(null)
    /** An export that failed: what it said, and the whole reason (ffmpeg's error lines, no file names), for its card. */
    class Failed(val projectId: String, val message: String, val details: String?)
    var failed by mutableStateOf<Failed?>(null)
    /** Told (on the main thread) when a project's export is saved: Delete After Export (EditsViewModel). */
    var onSaved: ((projectId: String) -> Unit)? = null
    internal var pending: Triple<Project, ExportOptions, Destination>? = null

    /** Starts exporting [p]; nothing while another export runs. */
    fun start(ctx: Context, p: Project, o: ExportOptions, to: Destination) {
        if (current != null) return
        saved = null; failed = null
        com.jlees.miedits.logic.Breadcrumbs.note("Exported: ${if (o.soundOnly || p.kind != com.jlees.miedits.projects.Kind.VIDEO) "audio ${o.audio.name}" else "${o.video.name} ${o.quality.name}"}")
        pending = Triple(p, o, to)
        current = Job(p.id, p.name)
        val i = Intent(ctx, ExportService::class.java)
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
    }

    /**
     * Cancel: the project's free again at once, whatever state the work under it is in (stuck reading a file, say), and
     * the service told to stop it.
     */
    fun cancel(ctx: Context) {
        current = null
        runCatching { ctx.startService(Intent(ctx, ExportService::class.java).setAction(ACTION_CANCEL)) }
    }
}

private const val ACTION_CANCEL = "cancel"
private const val CHANNEL = "exports"
private const val CHANNEL_DONE = "exports_done"
private const val ID_PROGRESS = 1
private const val ID_DONE = 2

class ExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    /** The export's reading in of its files, to stop at once on Cancel (a blocked read ignores being interrupted). */
    @Volatile private var inputs: Ffmpeg.Inputs? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels()
        if (intent?.action == ACTION_CANCEL) {
            Exports.current = null
            inputs?.abort()
            job?.cancel()
            if (job?.isActive != true) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
            return START_NOT_STICKY
        }
        val (p, o, to) = Exports.pending ?: run { stopSelf(); return START_NOT_STICKY }
        Exports.pending = null
        val n = progressNotification(p.name, 0f)
        when {
            Build.VERSION.SDK_INT >= 35 -> startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= 29 -> startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> startForeground(ID_PROGRESS, n)
        }
        // the processor kept awake while it runs: a service in the foreground doesn't stop it sleeping once the screen
        // is off, and the export paused (or its watchdog took the pause for a stall; the speed audit, 2026-12-20)
        val awake = (getSystemService(POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "miedits:export")
            .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        val work = scope.launch { try { export(p, o, to) } finally { if (awake.isHeld) awake.release() } }
        job = work
        // a picked video that isn't on the phone (Google Photos keeps some only in the cloud) is downloaded by its app as
        // it's read in, with nothing coming until it's done: it says so, however long that takes (Cancel stops it)
        scope.launch {
            while (work.isActive) {
                kotlinx.coroutines.delay(1_000)
                val j = Exports.current?.takeIf { it.projectId == p.id } ?: break
                val since = inputs?.waitingSince ?: 0L
                if (j.preparing != null && since > 0 && System.currentTimeMillis() - since > 3_000) j.preparing = "Downloading a video…"
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun export(p: Project, o: ExportOptions, to: Destination) {
        val nm = getSystemService(NotificationManager::class.java)
        var saved: Uri? = null
        // all of it off the main thread: picked files are copied into the cache first, which takes a while for a long video
        // (Cancel tapped as the file was already being saved: it was saved, so it says so)
        // (this run's own: a newer one may begin while this one, cancelled, winds down)
        val mine = Exports.current?.takeIf { it.projectId == p.id }
        val me = kotlin.coroutines.coroutineContext[Job]
        val message = try { withContext(Dispatchers.IO) { encodeAndSave(p, o, to, nm, mine) { saved = it } } } catch (_: kotlinx.coroutines.CancellationException) { if (saved != null) "Saved ${p.name}" else "Export cancelled" }
        // (before current goes: its editor's screen turns into the finished one, never closing in between)
        saved?.let { u -> Exports.saved = Exports.Saved(p.id, u, runCatching { contentResolver.getType(u) }.getOrNull(),
            mine?.let { System.currentTimeMillis() - it.startedAt } ?: 0) }
        if (saved == null && message != "Export cancelled") Exports.failed = Exports.Failed(p.id, message, failDetails)
        Exports.ended(mine)
        // (NonCancellable: after Cancel this coroutine is cancelled, and a plain withContext would throw before the rest)
        if (saved == null) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { discardUnsaved(to) }
        Notices.show(message, done = saved != null, long = saved == null)
        if (saved != null) Exports.onSaved?.invoke(p.id)
        saved?.let { nm.notify(ID_DONE, doneNotification(message, it)) }
        // (a newer export running: its progress notification and the service are its own)
        if (job !== me) return
        nm.cancel(ID_PROGRESS)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** A failed export's whole reason, as [encodeAndSave] found it. */
    @Volatile private var failDetails: String? = null

    /** The export itself, on a background thread: what it ends saying, and [onSaved] with where it went. */
    private suspend fun encodeAndSave(p: Project, o: ExportOptions, to: Destination, nm: NotificationManager, mine: Exports.Job?, onSaved: (Uri) -> Unit): String {
        // (a first version's slider colour is already its look: every project is brought up to today's as it's read, `withLooks`)
        val dir = Exports.runDir(cacheDir).apply { mkdirs() }
        // its progress shown only while it's still the export showing (never a newer one's card)
        val shown = { mine?.takeIf { Exports.current === it } }
        var message: String
        failDetails = null
        try {
            Ffmpeg.Inputs(this) { bytes ->
                shown()?.let { j -> j.preparing = "Reading your files… ${android.text.format.Formatter.formatShortFileSize(this, bytes)}" }
            }.also { this.inputs = it }.use { inputs ->
                // the picture's parts (colour tables, photos drawn, overlays drawn) only when there's a picture: a sound-only
                // export doesn't wait for them
                val picture = p.kind == com.jlees.miedits.projects.Kind.VIDEO && !o.soundOnly
                // MKV is made as MP4, its streams then copied into MKV unchanged (CLAUDE.md §3: a phone's encoder gave the
                // video's headers only with its first frame; with ffmpeg's own encoder now, it may no longer be needed)
                val remux = picture && o.video == VideoFormat.MKV
                val encode = if (remux) o.copy(video = VideoFormat.MP4) else o
                val ext = when { remux -> VideoFormat.MKV.ext; picture -> encode.video.ext; else -> encode.audio.ext }
                val file = File(dir, "${safeName(p.name)}.$ext")
                val encoded = if (remux) File(dir, "encoded.mp4") else file
                // the frame's size, once (each photo and overlay is drawn for it: bigger is only decoded to be shrunk again)
                val frame = if (picture && p.clips.isNotEmpty()) frameSize(p, encode.quality) else null
                // each look's colour table as a .cube file for lut3d, and each photo drawn with its edits
                // (each step said on its card as it starts: a hang shows where it is, the user, 2026-12-17)
                fun step(s: String) { shown()?.let { j -> if (j.preparing != null) j.preparing = s else j.doing = s } }
                step("Getting colours ready…")
                val cubes = if (!picture) emptyMap() else (p.clips.filter { !it.still }.map { it.look } + p.overlays.filter { it.kind == com.jlees.miedits.projects.OverlayKind.VIDEO }.map { it.look })
                    .filter { it.changesColour }.distinct().associateWith { look ->
                    File(dir, "look-${look.hashCode().toUInt().toString(16)}.cube").apply { writeText(com.jlees.miedits.effects.Lut.of(look.colourPart(), com.jlees.miedits.effects.Looks).toCube()) }.path
                }
                // each photo drawn at the frame's size (bigger is only decoded to be shrunk again)
                val frameEdge = frame?.let { maxOf(it.first, it.second) } ?: 1080
                if (picture && p.clips.any { it.still }) step("Drawing ${p.clips.count { it.still }.let { if (it == 1) "the photo" else "$it photos" }}…")
                val stills = if (!picture) emptyMap() else p.clips.filter { it.still }.associate { c -> c.id to com.jlees.miedits.photo.PhotoRender.baked(this, c, maxEdge = frameEdge)?.path }
                // each text, sticker and photo overlay drawn for the frame; a video overlay's shape as a mask
                val frameW = frame?.first ?: 0
                if (picture && p.overlays.isNotEmpty()) step("Drawing ${p.overlays.size.let { if (it == 1) "the overlay" else "$it overlays" }}…")
                val pngs = if (!picture) emptyMap() else p.overlays.filter { it.kind != com.jlees.miedits.projects.OverlayKind.VIDEO }.associate { ov -> ov.id to com.jlees.miedits.overlay.OverlayRender.exportPng(this, ov, frameW, dir)?.path }
                val masks = if (!picture) emptyMap() else p.overlays.filter { it.kind == com.jlees.miedits.projects.OverlayKind.VIDEO }.associate { ov ->
                    val (pw, ph) = overlayPixels(ov, frameW); ov.id to com.jlees.miedits.overlay.OverlayRender.maskPng(ov, pw, ph, dir)?.path
                }
                // copying the picked files: Cancel interrupts it
                step("Reading your files…")
                val plan = kotlinx.coroutines.runInterruptible {
                    // HDR video among anything that isn't (photos, overlays, other clips): all made normal, as the preview
                    // shows it; HDR video alone stays HDR (MediaFiles.sdrCube: Media3's and Android's own conversion)
                    val hdrFiles = (p.clips.filter { !it.still && it.hasVideo }.map { it.uri } + p.overlays.filter { it.kind == com.jlees.miedits.projects.OverlayKind.VIDEO }.map { it.uri })
                        .distinct().filter { com.jlees.miedits.media.MediaFiles.isHdr(this, it) }.toSet()
                    val mixed = picture && hdrFiles.isNotEmpty() && (p.overlays.isNotEmpty() || p.clips.any { it.hasVideo && (it.still || it.uri !in hdrFiles) })
                    exportPlan(p.withLinkedKeys(), encode, inputs::path, encoded.path, cube = { c -> cubes[c.look] }, still = { c -> stills[c.id] },
                        hdrCube = { u -> if (mixed && u in hdrFiles) com.jlees.miedits.media.MediaFiles.sdrCube(this, u) else null },
                        hdrSource = { u -> u in hdrFiles },
                        hdrPq = hdrFiles.any { com.jlees.miedits.media.MediaFiles.hdrTransfer(this, it) == android.media.MediaFormat.COLOR_TRANSFER_ST2084 },
                        overlayPng = { pngs[it.id] }, overlayMask = { masks[it.id] }, overlayCube = { cubes[it.look] })
                }
                var lastPct = -1
                val onProgress = { f: Float ->
                    shown()?.let { j -> if (j.encodingSince == 0L && f > 0f) j.encodingSince = System.currentTimeMillis() }
                    shown()?.progress = f
                    shown()?.doing = exportStep(p, (f * plan.totalMs).toLong())
                    val pct = (f * 100).toInt()
                    if (pct != lastPct) { lastPct = pct; nm.notify(ID_PROGRESS, progressNotification(p.name, f)) }
                }
                shown()?.preparing = null
                // (every video is ffmpeg's own encoder's, WebM libvpx's: no phone's encoder to retry without)
                val r = Ffmpeg.run(this, plan.args, plan.totalMs, onProgress = onProgress)
                if (r.ok && remux) shown()?.doing = "Putting it in an MKV file…"
                val ok = r.ok && (!remux || Ffmpeg.run(this, listOf("-i", encoded.path, "-map", "0", "-c", "copy", file.path), 0).ok)
                if (!ok) {
                    // ffmpeg's log names the files and their details (a phone video's location among them): debug builds only
                    if (BuildConfig.DEBUG) android.util.Log.w("mi-edits", "ffmpeg failed:\n${r.log}")
                    message = failureMessage(p.name, r.log)
                    failDetails = whyFailed(r.log, count = 8, max = 1500) ?: "The export stopped without saying why"
                } else {
                    shown()?.doing = "Saving it to your phone…"
                    val saved = saveExport(file, if (remux) VideoFormat.MKV.mime else plan.mime, to, o.datedAt)
                    saved?.let(onSaved)
                    message = if (saved != null) "Saved ${file.name}" else "Couldn't save ${file.name}"
                    if (saved == null) failDetails = "The finished file couldn't be saved where you chose"
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) android.util.Log.w("mi-edits", "export failed", e)
            // (what went wrong before ffmpeg, its kind and message without paths: something to go on)
            val said = e.message?.let { com.jlees.miedits.logic.withoutPaths(it) }
            failDetails = e.javaClass.simpleName + (said?.let { ": $it" } ?: "")
            message = "Couldn't export ${p.name}: ${e.javaClass.simpleName}" + (said?.take(70)?.let { " $it" } ?: "")
        } finally {
            dir.deleteRecursively()
        }
        return message
    }

    private fun channels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Exports", NotificationManager.IMPORTANCE_LOW).apply { description = "An export in progress" })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Finished exports", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "When an export is saved" })
    }

    private fun progressNotification(name: String, f: Float): Notification {
        val cancel = PendingIntent.getService(this, 1, Intent(this, ExportService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.sym_ios_share).setContentTitle("Exporting $name").privateAs(this, CHANNEL, R.drawable.sym_ios_share, "Exporting a project")
            .setProgress(100, (f * 100).toInt(), f <= 0f).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setLocalOnly(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }

    private fun doneNotification(text: String, uri: Uri): Notification {
        val open = Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.sym_check).setContentTitle(text).privateAs(this, CHANNEL_DONE, R.drawable.sym_check, "Export saved").setAutoCancel(true).setLocalOnly(true)
            .setContentIntent(PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    /** Android 15's time limit for the service's type (6 hours a day) ran out: stop as Cancel does, or Android crashes the app. */
    override fun onTimeout(startId: Int, fgsType: Int) { job?.cancel() ?: stopSelf() }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

/** A project's name as a file name: characters file systems refuse become spaces. */
internal fun safeName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { "mi. Edits" }

/**
 * Shown on a locked screen as [publicTitle] alone: a project's name is yours, and the lock screen is anyone's (it said
 * "Exporting Mom's 60th" there, the audit 2026-12-20).
 */
internal fun Notification.Builder.privateAs(ctx: Context, channel: String, icon: Int, publicTitle: String): Notification.Builder =
    setVisibility(Notification.VISIBILITY_PRIVATE)
        .setPublicVersion(Notification.Builder(ctx, channel).setSmallIcon(icon).setContentTitle(publicTitle).build())
