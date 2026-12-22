// What the photo shows while a model works on it (Enhance, Erase, Select Subject): the photo blurred, a soft band of
// light sweeping over it, what's happening in a small label with Cancel beside it, and a thin bar along its bottom edge.
// On the photo only, and only while it runs (its animation stops with it).
package com.jlees.miedits.photo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import com.jlees.miedits.ui.common.LocalUi
import com.jlees.miedits.ui.common.ReducedMotion
import com.jlees.miedits.ui.common.Txt
import com.jlees.miedits.ui.common.blockTouches

/** A model at work on a photo: which clip, what it's doing ("Enhancing"), and how far (null: it can't tell). */
object AiWork {
    var clip by mutableStateOf<String?>(null); private set
    var label by mutableStateOf(""); private set
    var progress by mutableStateOf<Float?>(null)
    private var job: kotlinx.coroutines.Job? = null
    private var cancelled = false

    /**
     * Runs [block] for [clipId], shown as [what] over that photo, its progress (0..1) passed in as it goes. [cancel]
     * stops it: it ends in a CancellationException, nothing changed.
     */
    suspend fun <T> run(clipId: String, what: String, determinate: Boolean, block: suspend ((Float) -> Unit) -> T): T {
        // (its own token: a run that ends clears only itself; two on one photo, the first to end left the other running
        // unseen, its Cancel gone and the cleaner no longer held off, the audit 2026-12-20)
        val mine = Any(); token = mine
        clip = clipId; label = what; progress = if (determinate) 0f else null
        job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]; cancelled = false
        try { return block { p -> if (token === mine) progress = p } }
        catch (e: kotlinx.coroutines.CancellationException) { if (cancelled && token === mine) com.jlees.miedits.ui.common.Notices.show("$what stopped"); throw e }
        finally { if (token === mine) { clip = null; job = null; token = null } }
    }
    private var token: Any? = null

    /**
     * [block] with [busy] set while it runs and cleared however it ends: a Cancel ends it in a CancellationException,
     * and a flag cleared after it was left set for good (Erase greyed out till the photo was opened again, the audit).
     */
    suspend inline fun <T> whileBusy(busy: (Boolean) -> Unit, block: () -> T): T { busy(true); try { return block() } finally { busy(false) } }

    /** Cancel, over the photo: what's running stops (Enhance between its pieces, within a moment). */
    fun cancel() { cancelled = true; job?.cancel() }

    /** Its project deleted (or everything wiped): what's running on any of [clipIds] stops, without a word. */
    fun stopFor(clipIds: Collection<String>) { if (clip in clipIds) { cancelled = false; job?.cancel() } }
}

/**
 * On the photo while [AiWork] is on it, over [area] only (the part of the photo on screen, px in the view): a soft light
 * sweeping across it, what's happening in a small label, and a thin bar along its bottom edge filling as it goes. The
 * rest of the screen stays as it is.
 */
@Composable
fun AiWorkingOverlay(area: androidx.compose.ui.geometry.Rect, inView: androidx.compose.ui.geometry.Rect = area) {
    if (area.width <= 0f || area.height <= 0f) return
    val ui = LocalUi.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    // its own clock, 20 frames a second: smooth enough for a slow sweep, and the model keeps the cores
    var clock by remember { mutableFloatStateOf(0f) }
    // (Remove animations: held still, its label and bar say it's working; it ran regardless, the usability audit 2026-12-21)
    val still = ReducedMotion.on
    LaunchedEffect(still) { if (still) return@LaunchedEffect; val start = System.nanoTime(); while (true) { clock = (System.nanoTime() - start) / 1e9f; kotlinx.coroutines.delay(50) } }
    val sweep = aiSweep(clock, still)
    val accent = ui.cs.primary
    // (placed from the view's top-left: the view centres what it holds)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
        // the animation over all of the photo that shows ([area]: zoomed in, past the view's sides and down behind the
        // Pill, as the photo is). Drawn there from a canvas the view's size: drawing reaches past a canvas's bounds, a
        // layout size is capped at its parent's (sized to the area, it stopped at the view's edges, the audit 2026-12-20)
        Canvas(Modifier.fillMaxSize()) {
            translate(area.left, area.top) {
                val sz = area.size
                drawRect(Color.Black.copy(alpha = 0.12f), size = sz)
                // a wide, soft band of light passing over, left to right, again and again
                val w = sz.width; val x = sweep * w; val band = w * 0.45f
                drawRect(Brush.horizontalGradient(
                    0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.22f), 1f to Color.Transparent,
                    startX = x - band / 2, endX = x + band / 2,
                ), size = sz)
            }
        }
        // touches on the photo held off, and its progress along the foot of the part in the view ([inView]: the undo
        // row and the Pill under it stay usable)
        if (inView.width > 0f && inView.height > 0f) Box(
            Modifier.offset { androidx.compose.ui.unit.IntOffset(kotlin.math.round(inView.left).toInt(), kotlin.math.round(inView.top).toInt()) }
                .size(with(density) { inView.width.toDp() }, with(density) { inView.height.toDp() }).blockTouches(),
        ) {
            val p = AiWork.progress
            val bar = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
            if (p != null) androidx.compose.material3.LinearProgressIndicator(progress = { p }, bar, color = accent, trackColor = Color.Transparent, gapSize = 0.dp, drawStopIndicator = {})
            else androidx.compose.material3.LinearProgressIndicator(bar, color = accent, trackColor = Color.Transparent, gapSize = 0.dp)
        }
        // what's happening and Cancel, at the foot of the view, its own size whatever the photo's shape (inside a tall
        // narrow photo it was squeezed, the user, 2026-12-20)
        val p = AiWork.progress
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).clip(RoundedCornerShape(50)).background(ui.cs.inverseSurface.copy(alpha = 0.85f)).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // (what's at work said as it starts; its percentage shown, not said at every step: a hundred announcements, the audit)
            Txt(AiWork.label, 13f, ui.cs.inverseOnSurface, ui.semibold,
                androidx.compose.ui.Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }, maxLines = 1)
            Txt(p?.let { " ${(it * 100).toInt()}%" } ?: "…", 13f, ui.cs.inverseOnSurface, ui.semibold, maxLines = 1)
            androidx.compose.material3.TextButton(onClick = AiWork::cancel) { Txt("Cancel", 13f, ui.cs.inversePrimary, ui.bold) }
        }
    }
}

/** Where the working band is ([clock] in seconds): across and past the photo every 2.2 s, or held in the middle ([still]). */
internal fun aiSweep(clock: Float, still: Boolean): Float = if (still) 0.5f else (clock / 2.2f % 1f) * 1.6f - 0.3f
