// The export over the editor while its project exports (the user, 2026-12-16: "a basic modal with basic buttons"): a card
// with everything centred, its progress a line running round the card's own edge from the top, clockwise, over a faint
// track. ffmpeg reports how far it's got in steps, so what's shown glides between them at the pace it's going (never
// back, never past what's coming); while the files are read in, before there's a pace, a short arc goes round instead.
// Saved while it was watched, it stays, the line all the way round: Close (to the projects) and Open Video (the user,
// 2026-12-17).
package com.jlees.miedits.editor

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jlees.miedits.export.Exports
import com.jlees.miedits.ui.common.LocalUi
import com.jlees.miedits.ui.common.ReducedMotion
import com.jlees.miedits.ui.common.Txt
import com.jlees.miedits.ui.common.asHeading

private val CARD_RADIUS = 28.dp
private val RING = 5.dp

/** [job]'s progress over the editor, with Close (back to the projects, it carrying on) and Cancel; once [done], Close and Open Video. */
@Composable
fun ExportProgress(job: Exports.Job?, done: Exports.Saved?, onCancel: () -> Unit, onBack: () -> Unit, onClose: () -> Unit, onOpen: (Exports.Saved) -> Unit,
                   modifier: Modifier = Modifier, failed: Exports.Failed? = null, onDismissFailed: () -> Unit = {}) {
    val ui = LocalUi.current
    if (failed != null) return ExportFailed(job?.name.orEmpty(), failed, onDismissFailed, modifier)
    val preparing = if (done != null) null else job?.preparing
    val shown = if (done != null) 1f else smoothProgress(job, job?.progress ?: 0f)
    val pct = (shown * 100).toInt().coerceIn(0, 100)
    // (getting ready: how long that takes isn't known, so an arc goes round)
    val turn = if (preparing != null && !ReducedMotion.on) rememberInfiniteTransition(label = "preparing")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "turn").value else 0f
    val track = ui.cs.outlineVariant.copy(alpha = 0.5f); val line = ui.cs.primary
    Box(
        modifier.card(ui.cs.surfaceContainerHigh)
            .semantics {
                contentDescription = if (done != null) "Exported" else if (preparing != null) "Exporting: $preparing" else "Exporting: $pct%"
                if (preparing == null && done == null) progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) { if (preparing != null) edgeRing(track, line, turn, turn + 0.18f) else edgeRing(track, line, 0f, shown) }
        Column(Modifier.padding(horizontal = 28.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // one height, whatever it says (the user, 2026-12-17: the card grew and shrank as the steps changed): the headline
            // in a slot its biggest fits, the step in two lines' room (a longer one cut short), done or not
            val density = androidx.compose.ui.platform.LocalDensity.current
            Box(Modifier.height(with(density) { 68.sp.toDp() }), contentAlignment = Alignment.Center) {
                // (shrunk to fit at large text sizes, never cut off; headings for screen readers; the usability audit 2026-12-21)
                if (done != null) Txt("Exported", 34f, ui.cs.onSurface, ui.extrabold, Modifier.asHeading(), maxLines = 1, shrinkTo = 18f)
                else if (preparing != null) Txt("Getting ready", 26f, ui.cs.onSurface, ui.extrabold, Modifier.asHeading(), maxLines = 1, shrinkTo = 16f)
                else Txt("$pct%", 56f, ui.cs.onSurface, ui.extrabold, maxLines = 1, shrinkTo = 24f)
            }
            Txt(job?.name.orEmpty(), 16f, ui.cs.onSurface, ui.semibold, Modifier.padding(top = 6.dp), maxLines = 1)
            // what it's doing now (which step, which clip): a hang says what it's on (the user, 2026-12-17)
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(with(density) { 36.sp.toDp() }), contentAlignment = Alignment.TopCenter) {
                Txt(if (done != null) "Saved to your phone." else preparing ?: job?.doing ?: "Starting…", 13f, ui.cs.onSurfaceVariant, ui.regular,
                    lineHeight = 18f, align = TextAlign.Center, maxLines = 2)
            }
            // about how long it has left (from its pace so far), or how long it took; one line's room whatever it says
            var now by remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(done) { while (done == null) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
            val eta = if (done != null) done.tookMs.takeIf { it > 0 }?.let { "Took ${com.jlees.miedits.export.spoken((it + 500) / 1000)}" }
                else job?.takeIf { it.encodingSince > 0 && preparing == null }?.let { com.jlees.miedits.export.timeLeft(job.progress, now - it.encodingSince) }
            Box(Modifier.fillMaxWidth().height(with(density) { 20.sp.toDp() }), contentAlignment = Alignment.Center) {
                Txt(eta.orEmpty(), 13f, ui.cs.primary, ui.semibold, maxLines = 1)
            }
            // (two short ones at either side, a gap always between: Close left, the other right; the user, 2026-12-17)
            Row(Modifier.fillMaxWidth().padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                if (done != null) {
                    com.jlees.miedits.ui.common.SoftButton(onClose) { Txt("Close", 14f, ui.cs.onSecondaryContainer, ui.bold) }
                    Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
                    // (what it is: a video, a sound, a GIF)
                    val what = done.mime.orEmpty().let { m -> if (m.startsWith("audio")) "Open Audio" else if (m == "image/gif") "Open GIF" else "Open Video" }
                    androidx.compose.material3.Button({ onOpen(done) }) { Txt(what, 14f, ui.cs.onPrimary, ui.bold) }
                } else {
                    // Close: back to the projects, the export carrying on (its tile shows it there)
                    com.jlees.miedits.ui.common.SoftButton(onBack) { Txt("Close", 14f, ui.cs.onSecondaryContainer, ui.bold) }
                    Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
                    com.jlees.miedits.ui.common.SoftButton(onCancel, danger = true) { Txt("Cancel", 14f, ui.cs.onErrorContainer, ui.bold) }
                }
            }
        }
    }
}

/**
 * An export that failed, said on its card (the user, 2026-12-17: a notice cut off the reason): what went wrong as ffmpeg
 * put it (no file names), to read or copy, and Close (back to the editor, the project as it was).
 */
/**
 * A failed export as a bug report: its details alone, never the card's message, which names the project ("Couldn't
 * export Trip", "Couldn't save Trip.mp4"): with no details it went into a public issue as it was (the privacy audit
 * 2026-12-21). Pure.
 */
internal fun exportReport(f: com.jlees.miedits.export.Exports.Failed) =
    com.jlees.miedits.logic.Problem("Couldn't export", "Exporting", com.jlees.miedits.logic.Problems.scrub(f.details ?: "No more details"))

@Composable
private fun ExportFailed(name: String, f: Exports.Failed, onClose: () -> Unit, modifier: Modifier) {
    val ui = LocalUi.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Box(modifier.card(ui.cs.surfaceContainerHigh)
        .semantics { contentDescription = f.message }, contentAlignment = Alignment.Center) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt("Couldn't Export", 26f, ui.cs.error, ui.extrabold, Modifier.asHeading(), maxLines = 1, shrinkTo = 16f)
            Txt(name, 16f, ui.cs.onSurface, ui.semibold, Modifier.padding(top = 6.dp), maxLines = 1)
            val details = f.details ?: f.message
            val scroll = rememberScrollState()
            androidx.compose.foundation.text.selection.SelectionContainer(Modifier.padding(top = 12.dp).heightIn(max = 220.dp).verticalScroll(scroll)) {
                Txt(details, 12f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 17f)
            }
            // (its two buttons at either side, the user, 2026-12-17)
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                com.jlees.miedits.ui.common.SoftButton(onClose) { Txt("Close", 14f, ui.cs.onSecondaryContainer, ui.bold) }
                Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
                // the GitHub bug form filled in with it (logic/Problems.kt; the text above can still be selected and copied)
                androidx.compose.material3.Button({
                    com.jlees.miedits.ui.openReport(ctx, exportReport(f))
                }) { Txt("Report", 14f, ui.cs.onPrimary, ui.bold) }
            }
        }
    }
}

/**
 * Files coming into the project ([imp]: copied into mi. Edits' own folder and read) over the editor, as the export is
 * shown: how far round the card's edge, and Cancel (the user, 2026-12-17: editing while a long video came in lagged).
 */
@Composable
fun ImportProgress(imp: Importing, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val ui = LocalUi.current
    val shown = smoothProgress(imp, imp.done)
    val pct = (shown * 100).toInt().coerceIn(0, 100)
    val track = ui.cs.outlineVariant.copy(alpha = 0.5f); val line = ui.cs.primary
    Box(
        modifier.card(ui.cs.surfaceContainerHigh)
            .semantics { contentDescription = "Importing: $pct%"; progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f) },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) { edgeRing(track, line, 0f, shown) }
        Column(Modifier.padding(horizontal = 28.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt("$pct%", 56f, ui.cs.onSurface, ui.extrabold, maxLines = 1)
            Txt(if (imp.count > 1) "Importing ${imp.count} files" else "Importing", 16f, ui.cs.onSurface, ui.semibold, Modifier.padding(top = 6.dp), maxLines = 1)
            Txt("Bringing it into the project. Edits wait till it's in.", 13f, ui.cs.onSurfaceVariant, ui.regular,
                Modifier.padding(top = 4.dp), lineHeight = 18f, align = TextAlign.Center)
            com.jlees.miedits.ui.common.SoftButton(onCancel, Modifier.padding(top = 20.dp), danger = true) { Txt("Cancel", 14f, ui.cs.onErrorContainer, ui.bold) }
        }
    }
}

/**
 * [s] opened in the phone's own app for it: its default straight away; with none set, Android's list without mi. Edits
 * (which takes videos in too: opening its own export in itself would start a new project).
 */
fun openSaved(ctx: android.content.Context, s: Exports.Saved) {
    val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(s.uri, s.mime).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val pm = ctx.packageManager
    val default = runCatching { pm.resolveActivity(view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName }.getOrNull()
    val mine = { pkg: String? -> pkg?.startsWith("com.jlees.miedits") == true }
    val go = if (default != null && default != "android" && !mine(default)) view else {
        val ours = runCatching { pm.queryIntentActivities(view, 0) }.getOrDefault(emptyList()).map { it.activityInfo }.filter { mine(it.packageName) }
            .map { android.content.ComponentName(it.packageName, it.name) }
        android.content.Intent.createChooser(view, null).putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, ours.toTypedArray())
    }
    runCatching { ctx.startActivity(go) }.onFailure { com.jlees.miedits.ui.common.Notices.show("No app here can open it") }
}

/** The rounded rectangle [r] (corners [radius]) as one line from its top middle, clockwise, back to the top middle. */
private fun edgePath(r: Rect, radius: Float): Path = Path().apply {
    val d = radius * 2
    moveTo(r.center.x, r.top)
    lineTo(r.right - radius, r.top); arcTo(Rect(r.right - d, r.top, r.right, r.top + d), -90f, 90f, false)
    lineTo(r.right, r.bottom - radius); arcTo(Rect(r.right - d, r.bottom - d, r.right, r.bottom), 0f, 90f, false)
    lineTo(r.left + radius, r.bottom); arcTo(Rect(r.left, r.bottom - d, r.left + d, r.bottom), 90f, 90f, false)
    lineTo(r.left, r.top + radius); arcTo(Rect(r.left, r.top, r.left + d, r.top + d), 180f, 90f, false)
    lineTo(r.center.x, r.top)
}

/**
 * [target] (0..1, as ffmpeg last said; [job]'s) as shown: gliding on between its steps at the pace of the last few seconds,
 * never further ahead than a second and a half of that pace or 99.5%, never back.
 */
@Composable
private fun smoothProgress(job: Any?, target: Float): Float {
    var shown by remember(job) { mutableFloatStateOf(target) }
    val now by rememberUpdatedState(target)
    val seen = remember(job) { ArrayDeque<Pair<Long, Float>>() } // (when, how far) of its last steps
    LaunchedEffect(target) { seen.addLast(System.currentTimeMillis() to target); while (seen.size > 8) seen.removeFirst() }
    // (it stops once the line is all the way round: a finished card left on screen drew a frame every frame, for nothing;
    // the speed audit, 2026-12-20)
    LaunchedEffect(job) {
        while (!(now >= 1f && shown >= 0.999f)) withFrameMillis {
            val t = System.currentTimeMillis()
            val first = seen.firstOrNull(); val last = seen.lastOrNull()
            val pace = if (first != null && last != null && last.first - first.first >= 300) (last.second - first.second) / (last.first - first.first) else 0f
            val ahead = if (last != null) minOf(pace * (t - last.first), pace * 1500f) else 0f
            val goal = minOf(maxOf(now, now + ahead), if (now >= 1f) 1f else 0.995f)
            shown = maxOf(shown, shown + (goal - shown) * 0.12f)
        }
    }
    return shown
}

/** The export's and import's cards: centred, at most 360dp wide, round-cornered on [ground]. */
private fun Modifier.card(ground: Color) = padding(32.dp).widthIn(max = 360.dp).fillMaxWidth().clip(RoundedCornerShape(CARD_RADIUS)).background(ground)

/** The line round a card's edge from the top, clockwise: [from]..[to] shares of its length (past 1 it wraps on), over a faint [track]. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.edgeRing(track: Color, line: Color, from: Float, to: Float) {
    val sw = RING.toPx(); val inset = sw / 2
    val edge = edgePath(Rect(inset, inset, size.width - inset, size.height - inset), CARD_RADIUS.toPx() - inset)
    drawPath(edge, track, style = Stroke(sw))
    if (to <= from) return
    val m = PathMeasure().apply { setPath(edge, false) }; val len = m.length
    fun arc(a: Float, b: Float) = drawPath(Path().also { m.getSegment(a * len, b * len, it, true) }, line, style = Stroke(sw, cap = StrokeCap.Round))
    arc(from, minOf(to, 1f)); if (to > 1f) arc(0f, to - 1f)
}
