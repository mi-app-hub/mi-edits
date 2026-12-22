// In-app update check against GitHub Releases (latest non-prerelease, tag "vX.Y.Z", one .apk asset): it asks GitHub
// whether there's a newer version, and downloads it if you say Install. (mi. Edits' one other connection, also GitHub's,
// is the photo tools' models: photo/Models.kt, through [github] here.)
package com.jlees.miedits.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.jlees.miedits.data.copyCapped
import com.jlees.miedits.data.readCapped
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Release(val version: String, val apkUrl: String)

/** The repo releases come from. */
const val REPO = "mi-app-hub/mi-edits"

object Updates {
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"

    /**
     * Whether the launch check should ask GitHub now. [lastNothingNew] is when a check last found nothing new: the next
     * waits 12 hours. (A found update doesn't start the wait, so it's offered again at every launch.)
     */
    fun dueForCheck(now: Long, lastNothingNew: Long) = now - lastNothingNew >= 12 * 3_600_000L

    /** True when [candidate] ("v1.2.3", "1.2.3-beta") is a higher x.y.z than [current]. */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /**
     * The latest release if it's newer than [current] and ships an APK, else null. A failure (offline, GitHub
     * unreachable) is reported, not mistaken for "up to date". A repo with no releases yet (404) is up to date.
     */
    suspend fun check(current: String): Result<Release?> = withContext(Dispatchers.IO) {
        runCatching {
            github(LATEST) { conn -> if (conn.responseCode == 404) null else pickRelease(conn.inputStream.use { it.readCapped(MAX_ANSWER).decodeToString() }, current) }
        }
    }

    /** From GitHub's latest-release answer: the release if it's newer than [current] and has an APK served by GitHub itself. */
    fun pickRelease(json: String, current: String): Release? {
        val o = JSONObject(json)
        val tag = o.getString("tag_name")
        val assets = o.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it).getString("browser_download_url") }
            // only accept APKs served from GitHub itself
            .firstOrNull { it.endsWith(".apk") && runCatching { URL(it).host.equals("github.com", ignoreCase = true) }.getOrDefault(false) }
        return if (apk != null && isNewer(tag, current)) Release(tag.removePrefix("v"), apk) else null
    }

    /**
     * A request to GitHub, closed after: only what it needs is sent. Android's default User-Agent names the phone's
     * model and build; this names only the app.
     */
    internal fun <T> github(url: String, readTimeoutMs: Int = 10_000, api: Boolean = true, use: (HttpURLConnection) -> T): T {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = readTimeoutMs
            if (api) setRequestProperty("Accept", "application/vnd.github+json") // (not on the APK's own download)
            setRequestProperty("User-Agent", "mi-edits")
        }
        try { return use(conn) } finally { conn.disconnect() }
    }

    /** The most a GitHub answer (a release, the models' list) is read to: far past any real one (the audit 2026-12-20). */
    const val MAX_ANSWER = 2 shl 20
    /** The most an update's APK is read to. */
    const val MAX_APK = 512L shl 20


    /** [input] into [f] whole, or nothing: a failed or over-cap download left up to [MAX_APK] in the cache (the audit 2026-12-20). */
    internal fun savedWhole(input: java.io.InputStream, f: File, max: Long) =
        runCatching { f.outputStream().use { input.copyCapped(it, max) } }.onFailure { f.delete() }.getOrThrow()

    /**
     * Downloads the APK into the app cache, for [handOver] to give the system package installer. Android shows its own
     * confirmation (and, the first time, asks to allow installs from mi. Edits). It only accepts the update if it's
     * signed with the same key as the installed app, and keeps all its data.
     */
    suspend fun download(ctx: Context, release: Release): File = withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
            File(dir, "mi-edits-${release.version}.apk").also { f ->
                // (only GitHub's file itself: an error page was handed to the installer as an APK, the audit 2026-12-20)
                github(release.apkUrl, readTimeoutMs = 30_000, api = false) { conn ->
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) throw java.io.IOException("update download: ${conn.responseCode}")
                    conn.inputStream.use { savedWhole(it, f, MAX_APK) }
                }
            }
    }
}
