// The frame at a moment of a video, as one picture: the clip's frame with its look, fitted into the video's shape with
// its background, and the overlays showing then laid over it (as the export would draw that frame).
package com.jlees.miedits.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.jlees.miedits.export.Quality
import com.jlees.miedits.export.frameSize
import com.jlees.miedits.media.MediaFiles
import com.jlees.miedits.photo.PhotoRender
import com.jlees.miedits.effects.toLook
import com.jlees.miedits.projects.at
import com.jlees.miedits.projects.*

object Snapshot {
    suspend fun of(ctx: Context, p: Project, t: Long): Bitmap? {
        val (w, h) = frameSize(p, Quality.STANDARD)
        // (past the clips, what's over the video on black, as the preview and the export show it: it said "Couldn't save
        // that frame", the audit 2026-12-20)
        val starts = p.clipStarts()
        val i = p.clipIndexAt(t).takeIf { it >= 0 && t < starts[it] + p.clips[it].length() }
        // as the preview shows it: its look and a video clip's mirror
        val c = i?.let { p.clips[it] }
        val frame = if (c == null || i == null) null else if (c.still) PhotoRender.baked(ctx, c, maxEdge = maxOf(w, h))?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
            else MediaFiles.frame(ctx, c.uri, p.clipKeyTime(c.id, t), maxOf(w, h), exact = true)
                ?.let { b -> if (c.look.isNone && !c.crop.flipH) b else PhotoRender.render(b.copy(Bitmap.Config.ARGB_8888, false), c.copy(crop = com.jlees.miedits.effects.Crop(flipH = c.crop.flipH), masks = emptyList())) }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        when (p.backdrop.kind) {
            BackdropKind.COLOR -> canvas.drawColor(p.backdrop.color.toInt() or (0xFF shl 24))
            BackdropKind.BLUR -> if (frame != null) {
                // the frame filling it, blurred
                val soft = PhotoRender.blurred(frame, 0.06f * minOf(frame.width, frame.height))
                canvas.drawBitmap(soft, null, cover(soft.width, soft.height, w, h), paint)
            } else canvas.drawColor(android.graphics.Color.BLACK)
            BackdropKind.BLACK -> canvas.drawColor(android.graphics.Color.BLACK)
        }
        // (framed as it is then: zoomed, moved, turned, keyframed; it was saved unframed, the audit 2026-12-20)
        if (frame != null && c != null) {
            val pl = p.clipPlaceAt(c.id, t) ?: c.place
            val r = fit(frame.width, frame.height, w, h)
            canvas.save()
            canvas.translate(w / 2f + pl.x * w, h / 2f + pl.y * h); canvas.rotate(pl.rotation); canvas.scale(pl.scale, pl.scale)
            canvas.drawBitmap(frame, null, android.graphics.RectF(-r.width() / 2f, -r.height() / 2f, r.width() / 2f, r.height() / 2f), paint)
            canvas.restore()
        }
        // what's over it then, lowest row first
        p.overlays.filter { it.on(t) }.sortedBy { it.layer }.map { it.at(t) }.forEach { o -> // (keyframed: where it is then)
            val pic = when (o.kind) {
                OverlayKind.TEXT, OverlayKind.STICKER -> OverlayRender.text(ctx, o, w)
                OverlayKind.PHOTO -> OverlayRender.photo(ctx, o, (o.size * w).toInt())
                OverlayKind.VIDEO -> MediaFiles.frame(ctx, o.uri, o.sourceAt(t), 1280, exact = true)?.let { full ->
                    // cut to its crop's edges, as the preview and the export show it
                    val cr = o.crop
                    val cx = (cr.left * full.width).toInt().coerceIn(0, full.width - 1); val cy = (cr.top * full.height).toInt().coerceIn(0, full.height - 1)
                    val cut = if (cr.keepsAll) full else Bitmap.createBitmap(full, cx, cy,
                        ((cr.right - cr.left) * full.width).toInt().coerceIn(1, full.width - cx), ((cr.bottom - cr.top) * full.height).toInt().coerceIn(1, full.height - cy))
                    // (mirrored after its crop, as the preview and the export)
                    val b = if (!cr.flipH) cut else Bitmap.createBitmap(cut, 0, 0, cut.width, cut.height, android.graphics.Matrix().apply { preScale(-1f, 1f) }, true)
                    val pw = (o.size * w).toInt().coerceAtLeast(2)
                    val plain = Bitmap.createScaledBitmap(b, pw, (pw.toFloat() * b.height / b.width).toInt().coerceAtLeast(2), true).copy(Bitmap.Config.ARGB_8888, true)
                    // its look, as the preview and the export grade it
                    val s = if (o.look.isNone) plain else PhotoRender.render(plain, o.asClip().copy(crop = com.jlees.miedits.effects.Crop(), masks = emptyList()))
                        .let { if (it.isMutable) it else it.copy(Bitmap.Config.ARGB_8888, true) }
                    OverlayRender.shaped(OverlayRender.keyed(s, o.key, o.keyStrength), o.shape)
                }
            } ?: return@forEach
            val a = o.animAt(t)
            val m = Matrix().apply {
                postTranslate(-pic.width / 2f, -pic.height / 2f)
                postScale(a.scale, a.scale); postRotate(o.rotation)
                postTranslate((o.x + a.dx) * w, (o.y + a.dy) * h)
            }
            canvas.drawBitmap(pic, m, Paint(paint).apply { alpha = (a.alpha.coerceIn(0f, 1f) * 255).toInt() })
        }
        return out
    }

    private fun fit(bw: Int, bh: Int, w: Int, h: Int): RectF {
        val s = minOf(w.toFloat() / bw, h.toFloat() / bh)
        return RectF((w - bw * s) / 2, (h - bh * s) / 2, (w + bw * s) / 2, (h + bh * s) / 2)
    }
    private fun cover(bw: Int, bh: Int, w: Int, h: Int): RectF {
        val s = maxOf(w.toFloat() / bw, h.toFloat() / bh)
        return RectF((w - bw * s) / 2, (h - bh * s) / 2, (w + bw * s) / 2, (h + bh * s) / 2)
    }
}
