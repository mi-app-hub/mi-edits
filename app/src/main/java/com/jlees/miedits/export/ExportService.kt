// An export runs here: a foreground service, so it carries on while you're in other apps, with a notification that
// follows its progress and can cancel it. ffmpeg writes into the cache first; the finished file is then saved where
// Settings › Export says (the gallery's mi. Edits folders, a folder you picked, or a file you were asked for).
package com.jlees.miedits.export

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jlees.miedits.BuildConfig
import com.jlees.miedits.MainActivity
import com.jlees.miedits.R
import com.jlees.miedits.media.Ffmpeg
import com.jlees.miedits.projects.Project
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
    }
    var current by mutableStateOf<Job?>(null); internal set
    internal var pending: Triple<Project, ExportOptions, Destination>? = null

    /** Starts exporting [p]; nothing while another export runs. */
    fun start(ctx: Context, p: Project, o: ExportOptions, to: Destination) {
        if (current != null) return
        pending = Triple(p, o, to)
        current = Job(p.id, p.name)
        val i = Intent(ctx, ExportService::class.java)
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
    }

    fun cancel(ctx: Context) { ctx.startService(Intent(ctx, ExportService::class.java).setAction(ACTION_CANCEL)) }
}

private const val ACTION_CANCEL = "cancel"
private const val CHANNEL = "exports"
private const val CHANNEL_DONE = "exports_done"
private const val ID_PROGRESS = 1
private const val ID_DONE = 2

class ExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels()
        if (intent?.action == ACTION_CANCEL) { job?.cancel(); return START_NOT_STICKY }
        val (p, o, to) = Exports.pending ?: run { stopSelf(); return START_NOT_STICKY }
        Exports.pending = null
        val n = progressNotification(p.name, 0f)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID_PROGRESS, n)
        job = scope.launch { export(p, o, to) }
        return START_NOT_STICKY
    }

    private suspend fun export(p: Project, o: ExportOptions, to: Destination) {
        val nm = getSystemService(NotificationManager::class.java)
        var saved: Uri? = null
        // all of it off the main thread: picked files are copied into the cache first, which takes a while for a long video
        val message = try { withContext(Dispatchers.IO) { encodeAndSave(p, o, to, nm) { saved = it } } } catch (_: kotlinx.coroutines.CancellationException) { "Export cancelled" }
        Exports.current = null
        Notices.show(message, done = saved != null, long = saved == null)
        nm.cancel(ID_PROGRESS)
        if (saved != null) nm.notify(ID_DONE, doneNotification(message, saved!!))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** The export itself, on a background thread: what it ends saying, and [onSaved] with where it went. */
    private suspend fun encodeAndSave(p: Project, o: ExportOptions, to: Destination, nm: NotificationManager, onSaved: (Uri) -> Unit): String {
        val dir = File(cacheDir, "exports").apply { deleteRecursively(); mkdirs() }
        var message: String
        try {
            Ffmpeg.Inputs(this).use { inputs ->
                // MKV needs the video's headers before its first frame, which the phone's encoder only gives with that
                // frame: it's encoded as MP4, then its streams copied into MKV unchanged
                val remux = p.kind == com.jlees.miedits.projects.Kind.VIDEO && o.video == VideoFormat.MKV
                val encode = if (remux) o.copy(video = VideoFormat.MP4) else o
                val ext = when { remux -> VideoFormat.MKV.ext; p.kind == com.jlees.miedits.projects.Kind.VIDEO -> encode.video.ext; else -> encode.audio.ext }
                val file = File(dir, "${safeName(p.name)}.$ext")
                val encoded = if (remux) File(dir, "encoded.mp4") else file
                // copying the picked files: Cancel interrupts it
                val plan = kotlinx.coroutines.runInterruptible { exportPlan(p, encode, inputs::path, encoded.path) }
                var shown = -1
                val r = Ffmpeg.run(this, plan.args, plan.totalMs) { f ->
                    Exports.current?.progress = f
                    val pct = (f * 100).toInt()
                    if (pct != shown) { shown = pct; nm.notify(ID_PROGRESS, progressNotification(p.name, f)) }
                }
                val ok = r.ok && (!remux || Ffmpeg.run(this, listOf("-i", encoded.path, "-map", "0", "-c", "copy", file.path), 0).ok)
                if (!ok) {
                    // ffmpeg's log names the files and their details (a phone video's location among them): debug builds only
                    if (BuildConfig.DEBUG) android.util.Log.w("mi-edits", "ffmpeg failed:\n${r.log}")
                    message = failureMessage(p.name, r.log)
                } else {
                    val saved = save(file, if (remux) VideoFormat.MKV.mime else plan.mime, to)
                    saved?.let(onSaved)
                    message = if (saved != null) "Saved ${file.name}" else "Couldn't save ${file.name}"
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) android.util.Log.w("mi-edits", "export failed", e)
            message = "Couldn't export ${p.name}"
        } finally {
            dir.deleteRecursively()
        }
        return message
    }

    /**
     * Puts the finished [file] where [to] says; its uri there, or null when it couldn't be written (and then nothing is
     * left behind: no empty file in the folder, no hidden one in the gallery).
     */
    private fun save(file: File, mime: String, to: Destination): Uri? {
        var made: Uri? = null
        return runCatching { saveTo(file, mime, to) { made = it } }.onFailure {
            if (BuildConfig.DEBUG) android.util.Log.w("mi-edits", "save failed", it)
            made?.let { t -> runCatching { if (to == Destination.Gallery) contentResolver.delete(t, null, null) else DocumentsContract.deleteDocument(contentResolver, t) } }
        }.getOrNull()
    }

    private fun saveTo(file: File, mime: String, to: Destination, onMade: (Uri) -> Unit): Uri {
        val target: Uri = when (to) {
            is Destination.File -> to.uri
            is Destination.Folder -> DocumentsContract.createDocument(contentResolver, DocumentsContract.buildDocumentUriUsingTree(to.tree, DocumentsContract.getTreeDocumentId(to.tree)), mime, file.name)!!
            Destination.Gallery -> {
                // Android 10+: the shared Movies, Music or Pictures folder, in "mi. Edits", without any permission.
                // (Android 8 and 9 never get here: they're asked where to save, see EditsViewModel.destination)
                val (collection, folder) = when {
                    mime.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
                    mime.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
                    else -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/mi. Edits")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                contentResolver.insert(collection, values)!!
            }
        }
        onMade(target)
        contentResolver.openOutputStream(target, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        if (to == Destination.Gallery) contentResolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return target
    }

    private fun channels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Exports", NotificationManager.IMPORTANCE_LOW).apply { description = "An export in progress" })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Finished exports", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "When an export is saved" })
    }

    private fun progressNotification(name: String, f: Float): Notification {
        val cancel = PendingIntent.getService(this, 1, Intent(this, ExportService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.sym_ios_share).setContentTitle("Exporting $name")
            .setProgress(100, (f * 100).toInt(), f <= 0f).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setLocalOnly(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }

    private fun doneNotification(text: String, uri: Uri): Notification {
        val open = Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return Notification.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.sym_check).setContentTitle(text).setAutoCancel(true).setLocalOnly(true)
            .setContentIntent(PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

/** A project's name as a file name: characters file systems refuse become spaces. */
internal fun safeName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { "mi. Edits" }
