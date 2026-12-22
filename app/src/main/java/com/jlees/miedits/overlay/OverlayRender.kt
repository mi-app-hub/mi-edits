// An overlay drawn as a picture, the same for the preview and the export: text and stickers laid out for a frame of a
// given width (so they wrap and scale alike at any size), photos with their edits, each cut to its shape and with its
// green screen taken out. The export adds the turn and opacity (the preview does those as it draws).
package com.jlees.miedits.overlay

import com.jlees.miedits.projects.varies
import com.jlees.miedits.projects.at
import com.jlees.miedits.projects.largest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import com.jlees.miedits.R
import com.jlees.miedits.data.writeAtomically
import com.jlees.miedits.photo.PhotoRender
import com.jlees.miedits.projects.Overlay
import com.jlees.miedits.projects.OverlayFont
import com.jlees.miedits.projects.OverlayKind
import com.jlees.miedits.projects.OverlayShape
import com.jlees.miedits.projects.TextBack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

object OverlayRender {
    /** Text's and a sticker's letter size, as a share of the frame's width per unit of [Overlay.size]. */
    private const val TEXT_SCALE = 0.18f
    private const val STICKER_SCALE = 0.5f

    /** Android 8 doesn't apply a variable font's axes as set (Ui.kt's `gsf`), so there each weight is its own file. */
    private val bakedFonts = android.os.Build.VERSION.SDK_INT < 28

    private fun typeface(ctx: Context, f: OverlayFont, bold: Boolean): Typeface = when (f) {
        OverlayFont.SANS, OverlayFont.ROUNDED -> ResourcesCompat.getFont(ctx, when {
            !bakedFonts -> R.font.google_sans_flex
            f == OverlayFont.ROUNDED -> if (bold) R.font.gsf_700_round else R.font.gsf_400_round
            else -> if (bold) R.font.gsf_700 else R.font.gsf_400
        }) ?: Typeface.SANS_SERIF
        OverlayFont.SERIF -> Typeface.SERIF
        OverlayFont.MONO -> Typeface.MONOSPACE
        OverlayFont.CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    }

    /** Text or a sticker laid out for a frame [frameW] px wide: no wider than 90% of it, wrapping past that. */
    fun text(ctx: Context, o: Overlay, frameW: Int): Bitmap {
        val sticker = o.kind == OverlayKind.STICKER
        val px = max(4f, o.size * frameW * if (sticker) STICKER_SCALE else TEXT_SCALE)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = px
            color = if (sticker) Color.BLACK else o.color.toInt()
            if (!sticker) {
                typeface = typeface(ctx, o.font, o.bold)
                val ours = o.font == OverlayFont.SANS || o.font == OverlayFont.ROUNDED
                if (!ours) isFakeBoldText = o.bold
                else if (!bakedFonts) fontVariationSettings = "'wght' ${if (o.bold) 700 else 450}" + if (o.font == OverlayFont.ROUNDED) ", 'ROND' 100" else ""
                if (o.back == TextBack.SHADOW) setShadowLayer(px * 0.08f, 0f, px * 0.04f, 0x99000000.toInt())
            }
        }
        val words = o.text.ifEmpty { if (sticker) "🙂" else " " }
        val maxW = (frameW * 0.9f).toInt().coerceAtLeast(1)
        val widest = words.lines().maxOf { ceil(Layout.getDesiredWidth(it, paint)).toInt() }.coerceIn(1, maxW)
        val align = when (o.align) { -1 -> Layout.Alignment.ALIGN_NORMAL; 1 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_CENTER }
        val layout = StaticLayout.Builder.obtain(words, 0, words.length, paint, widest).setAlignment(align).setIncludePad(true).build()
        val boxed = !sticker && (o.back == TextBack.BOX || o.back == TextBack.SOFT)
        val pad = (if (boxed) px * 0.4f else px * 0.15f).toInt()
        val b = Bitmap.createBitmap(layout.width + pad * 2, layout.height + pad * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (boxed) {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = o.backColor.toInt(); if (o.back == TextBack.SOFT) alpha = (alpha * 0.7f).toInt() }
            val r = if (o.back == TextBack.SOFT) px * 0.5f else px * 0.18f
            c.drawRoundRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), r, r, bg)
        }
        c.translate(pad.toFloat(), pad.toFloat())
        layout.draw(c)
        return shaped(b, o.shape)
    }

    /** A photo overlay with its edits, [width] px wide, cut to its shape and keyed. */
    suspend fun photo(ctx: Context, o: Overlay, width: Int): Bitmap? = withContext(Dispatchers.Default) {
        val w = width.coerceIn(8, 4096)
        val src = PhotoRender.decode(ctx, o.uri, w) ?: return@withContext null
        val clip = o.asClip()
        val drawn = if (clip.styled) PhotoRender.render(src, clip) else src
        val h = (w.toFloat() * drawn.height / drawn.width).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(drawn, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        shaped(keyed(scaled, o.key, o.keyStrength), o.shape)
    }

    /** [b] cut to [shape] (rounded corners or a circle), outside it see-through. */
    fun shaped(b: Bitmap, shape: OverlayShape): Bitmap {
        if (shape == OverlayShape.NONE) return b
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawPath(shapePath(shape, b.width.toFloat(), b.height.toFloat()), p)
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        c.drawBitmap(b, 0f, 0f, p)
        return out
    }

    fun shapePath(shape: OverlayShape, w: Float, h: Float) = Path().apply {
        when (shape) {
            OverlayShape.CIRCLE -> addOval(RectF(0f, 0f, w, h), Path.Direction.CW)
            OverlayShape.ROUNDED -> minOf(w, h).times(0.12f).let { r -> addRoundRect(RectF(0f, 0f, w, h), r, r, Path.Direction.CW) }
            OverlayShape.NONE -> addRect(0f, 0f, w, h, Path.Direction.CW)
        }
    }

    /** The green screen: colours near [key] (RGB) made see-through, softly at the edge of [strength]. */
    fun keyed(b: Bitmap, key: Long?, strength: Float): Bitmap {
        if (key == null) return b
        val kr = (key shr 16 and 0xFF).toInt(); val kg = (key shr 8 and 0xFF).toInt(); val kb = (key and 0xFF).toInt()
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val near = com.jlees.miedits.projects.keyDistance(strength); val soft = near * 0.5f
        for (i in px.indices) {
            val c = px[i]
            val d = chromaDistance(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF, kr, kg, kb)
            if (d < near + soft) {
                val a = ((d - near) / soft).coerceIn(0f, 1f)
                px[i] = (((c ushr 24) * a).toInt() shl 24) or (c and 0xFFFFFF)
            }
        }
        b.setPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return b
    }

    /** How far apart two colours' hues are (brightness left out, as a green screen's shadows are still green): 0..~1.4. */
    fun chromaDistance(r: Int, g: Int, b: Int, kr: Int, kg: Int, kb: Int): Float {
        fun cb(r: Int, g: Int, b: Int) = (-0.169f * r - 0.331f * g + 0.5f * b) / 255f
        fun cr(r: Int, g: Int, b: Int) = (0.5f * r - 0.419f * g - 0.081f * b) / 255f
        val du = cb(r, g, b) - cb(kr, kg, kb); val dv = cr(r, g, b) - cr(kr, kg, kb)
        return kotlin.math.sqrt(du * du + dv * dv)
    }

    /** The export's picture of a text, sticker or photo overlay for a frame [frameW] px wide: turned and see-through as set. */
    suspend fun exportPng(ctx: Context, o: Overlay, frameW: Int, dir: File): File? = withContext(Dispatchers.Default) {
        // keyframed: drawn at the largest it gets (the export scales it down over time, never up), and unturned when its
        // turn is keyframed (the export turns it over time)
        val big = if (o.keys.isEmpty()) o else o.copy(size = o.largest)
        val b = when (o.kind) {
            OverlayKind.TEXT, OverlayKind.STICKER -> text(ctx, big, frameW)
            OverlayKind.PHOTO -> photo(ctx, big, (big.size * frameW).toInt()) ?: return@withContext null
            OverlayKind.VIDEO -> return@withContext null
        }
        // (keyframed opacity: drawn opaque, the export's blend fades it over time)
        val out = turned(b, if (o.keys.any { com.jlees.miedits.projects.Prop.ROTATION in it.values }) 0f else o.rotation,
            if (o.keys.varies(com.jlees.miedits.projects.Prop.OPACITY)) 1f else o.at(o.startMs).opacity)
        val f = File(dir.apply { mkdirs() }, "overlay-${o.id}.png")
        runCatching { f.writeAtomically { out.compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrNull() ?: return@withContext null
        f
    }

    /** [b] turned [degrees] about its middle (on a canvas just big enough), at [alpha]. */
    fun turned(b: Bitmap, degrees: Float, alpha: Float): Bitmap {
        if (degrees == 0f && alpha >= 1f) return b
        val a = Math.toRadians(degrees.toDouble())
        val w = (abs(b.width * cos(a)) + abs(b.height * sin(a))).toInt().coerceAtLeast(1)
        val h = (abs(b.width * sin(a)) + abs(b.height * cos(a))).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val m = Matrix().apply { postTranslate(-b.width / 2f, -b.height / 2f); postRotate(degrees); postTranslate(w / 2f, h / 2f) }
        Canvas(out).drawBitmap(b, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt() })
        return out
    }

    /** A video overlay's shape as a mask ffmpeg can merge in as its see-through: white inside, black out, [w]×[h]. */
    fun maskPng(o: Overlay, w: Int, h: Int, dir: File): File? {
        if (o.shape == OverlayShape.NONE) return null
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawColor(Color.BLACK)
        c.drawPath(shapePath(o.shape, w.toFloat(), h.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        val f = File(dir.apply { mkdirs() }, "mask-${o.id}.png")
        return runCatching { f.writeAtomically { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; f }.getOrNull()
    }
}
