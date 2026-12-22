// Letting go of everything mi. Edits kept about what's gone: a project deleted for good, a photo or video deleted from
// the phone. Nothing of it stays in the app (the user, 2026-12-09: edit a photo you'd rather nobody saw, delete it,
// and no trace is left): its cover, the photos drawn from it, its sound's waveform, its thumbnails and pictures in
// memory, and the app's permission to read the file. (Own copies and recordings go with MediaFiles.clean, after this.)
package com.jlees.miedits.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.jlees.miedits.projects.Project
import com.jlees.miedits.projects.mediaUris
import java.io.File

object Traces {
    /** [gone]: projects deleted for good; [kept]: every project still here (Recently Deleted's too). Off the main thread. */
    fun forgetProjects(ctx: Context, gone: List<Project>, kept: List<Project>) {
        if (gone.isEmpty()) return
        MediaFiles.forgetCovers(ctx, gone)
        val stillUsed = kept.flatMap { it.mediaUris() }.toSet()
        forgetFiles(ctx, gone.flatMap { it.mediaUris() }.toSet() - stillUsed, releaseAccess = true)
        // photos drawn with their edits (for the timeline, the preview, pictures over the video): drawn again when wanted
        // (not while exporting: the export reads the ones it drew; old ones age out anyway, PhotoRender.trimStills)
        if (com.jlees.miedits.export.Exports.current == null) File(ctx.cacheDir, "stills").deleteRecursively()
        // and what Erase was looking for, if the app closed mid-Erase
        com.jlees.miedits.photo.Segmenter.forgetFound(ctx)
    }

    /**
     * Every thumbnail, picture and waveform of [uris] (files no project uses any more, or deleted from the phone);
     * [releaseAccess]: Android's grant to read them goes too (Android keeps a list of every file an app was given).
     */
    fun forgetFiles(ctx: Context, uris: Set<String>, releaseAccess: Boolean) {
        if (uris.isEmpty()) return
        MediaFiles.forgetThumbs(uris)
        com.jlees.miedits.photo.PhotoRender.forget(uris)
        Waveforms.forget(ctx, uris)
        Proxies.forget(ctx, uris)
        // (quick cuts are made from those files' frames: all of them go, made again as they're wanted; the speed audit,
        // 2026-12-20: a deleted project's frames stayed till 40 newer ones pushed them out)
        QuickCuts.forgetAll(ctx)
        com.jlees.miedits.gallery.Gallery.forget(uris)
        if (releaseAccess) uris.filter { it.startsWith("content:") }.forEach { u ->
            runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(u), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
}
