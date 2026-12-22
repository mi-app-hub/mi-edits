// The Converter page (the home's left edge, or swiping its Pill right): choose a file, see what it is, pick what it
// should become from every format it can reach (grouped, searchable with the page's Pill), then Convert. The route is
// shown when it takes several steps ("via PNG"). The result is saved where exports go, with Open and Share.
package com.jlees.miedits.convert

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.jlees.miedits.EditsViewModel
import com.jlees.miedits.effects.Chips
import com.jlees.miedits.export.Destination
import com.jlees.miedits.export.discardUnsaved
import com.jlees.miedits.export.saveExport
import com.jlees.miedits.ui.common.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The converter's state, kept by the ViewModel so a conversion carries on (and its result stays) when the page closes. */
class ConvertState {
    var uri by mutableStateOf<Uri?>(null)
    var name by mutableStateOf("")
    var size by mutableLongStateOf(0L)
    var from by mutableStateOf<Format?>(null)
    var to by mutableStateOf<Format?>(null)
    /** Running: which step of how many, and how far through it. */
    var step by mutableStateOf<Triple<Int, Int, Float>?>(null)
    var job: Job? = null
    /** The last result: where it was saved, its name and type. */
    var saved by mutableStateOf<Triple<Uri, String, String>?>(null)
}

@Composable
fun ConverterView(vm: EditsViewModel) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val st = vm.convert
    var query by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        vm.viewModelScope.launch {
            val (f, name, size) = withContext(kotlinx.coroutines.Dispatchers.IO) { Converter.inspect(ctx, uri) }
            st.uri = uri; st.name = name; st.size = size; st.from = f; st.to = null; st.saved = null
            if (f == null) Notices.show("mi. Edits can't convert that kind of file yet")
        }
    }
    fun start(to: Format, dest: Destination) {
        val uri = st.uri ?: return; val from = st.from ?: return
        // text and data are read whole: a huge one is turned down, not left to run the phone out of memory
        if (Converter.readsText(from, to) && st.size > Converter.MAX_TEXT_BYTES) return Notices.show("Too big to convert as text", long = true)
        st.saved = null
        // the app's context, not this screen's: the work outlives the screen
        val app = ctx.applicationContext
        st.step = Triple(0, 1, 0f)
        st.job = vm.viewModelScope.launch {
            var file: java.io.File? = null
            var kept: android.net.Uri? = null
            try {
                val base = st.name.substringBeforeLast('.').ifBlank { "Converted" }
                com.jlees.miedits.media.Ffmpeg.lastFailure = null
                file = Converter.run(app, uri, from, to, base) { i, n, f -> st.step = Triple(i, n, f) }
                val saved = file?.let { withContext(kotlinx.coroutines.Dispatchers.IO) { app.saveExport(it, to.mime, dest) } }
                kept = saved
                if (saved != null) { st.saved = Triple(saved, file!!.name, to.mime); Notices.show("Saved ${file!!.name}", done = true) }
                else com.jlees.miedits.logic.Problems.show("Couldn't convert that file", "Converting ${from.name} to ${to.name}",
                    com.jlees.miedits.media.Ffmpeg.lastFailure?.let { com.jlees.miedits.export.whyFailed(it, count = 8, max = 1500) } ?: "No more details")
            } catch (e: kotlinx.coroutines.CancellationException) {
                Notices.show("Stopped converting"); throw e
            } finally {
                // the run's own folder, saved or not; Convert comes back only once it has really stopped
                file?.parentFile?.deleteRecursively()
                if (kept == null) app.discardUnsaved(dest) // (a named file left empty)
                st.step = null
            }
        }
    }
    // (the choice is kept in the ViewModel, so it survives the Save dialog even if the screen is made again)
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val to = st.to
        if (uri != null && to != null) start(to, Destination.File(uri))
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = sheetPillSpace())) {
            Txt("Turn a file into another kind: a video into a GIF or its sound, a photo into a PDF, a recording into FLAC. It all happens on your phone.",
                13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(start = 4.dp, bottom = 14.dp), lineHeight = 18f)
            // ---- the file
            val from = st.from
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(ui.radius.coerceAtLeast(12).dp)).background(ui.cs.surfaceContainerHighest)
                    .touchable(enabled = st.step == null) { pick.launch(arrayOf("*/*")) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(ui.cs.secondaryContainer), contentAlignment = Alignment.Center) {
                    Sym(from?.category?.icon ?: "upload_file", 22f, ui.cs.onSecondaryContainer)
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Txt(if (st.uri == null) "Choose a File" else st.name, 16f, ui.cs.onSurface, ui.bold, maxLines = 1)
                    Txt(if (st.uri == null) "Any video, sound, photo, PDF, text or data file" else listOfNotNull(from?.label ?: "Unknown", st.size.takeIf { it > 0 }?.let { android.text.format.Formatter.formatShortFileSize(ctx, it) }).joinToString(" · "),
                        13f, ui.cs.onSurfaceVariant, ui.regular, maxLines = 1)
                }
                if (st.uri != null && st.step == null) Txt("Change", 14f, ui.cs.primary, ui.bold)
            }
            // ---- what it can become
            if (from != null) {
                val all = remember(from) { targets(from) }
                val choices = all.filter { query.isBlank() || it.label.contains(query, true) || it.ext.contains(query, true) }
                if (choices.isEmpty()) EmptyState("search", if (query.isBlank()) "Nothing to Convert To" else "No Matches")
                choices.groupBy { it.category }.toSortedMap().forEach { (cat, list) ->
                    Row(Modifier.padding(start = 8.dp, top = 20.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Sym(cat.icon, 18f, ui.cs.primary, Modifier.padding(end = 8.dp)); Txt(cat.label, 15f, ui.cs.primary, ui.bold)
                    }
                    Chips(list.map { it.label }, list.indexOf(st.to)) { if (st.step == null) { st.to = list[it]; st.saved = null } }
                }
                val to = st.to
                if (to != null) {
                    val path = remember(from, to) { route(from, to).orEmpty() }
                    if (path.size > 1) Txt("Via " + path.dropLast(1).joinToString(", ") { it.to.label }, 13f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(start = 4.dp, top = 14.dp))
                    val step = st.step
                    if (step == null) Button(
                        onClick = {
                            // where its kind of file goes (documents and data with videos)
                            val dest = vm.destination(when (to.category) {
                                com.jlees.miedits.convert.Category.AUDIO -> com.jlees.miedits.data.ExportKind.AUDIO
                                com.jlees.miedits.convert.Category.IMAGE -> com.jlees.miedits.data.ExportKind.PHOTO
                                else -> com.jlees.miedits.data.ExportKind.VIDEO
                            })
                            if (dest != null) start(to, dest) else saveAs.launch("${st.name.substringBeforeLast('.')}.${to.ext}")
                        },
                        Modifier.fillMaxWidth().padding(top = 16.dp).height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = ui.cs.primary, contentColor = ui.cs.onPrimary),
                    ) { Sym("transform", 20f, ui.cs.onPrimary, Modifier.padding(end = 8.dp)); Txt("Convert to ${to.label}", 16f, ui.cs.onPrimary, ui.bold) }
                    else Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Txt(if (step.second > 1) "Step ${step.first + 1} of ${step.second}" else "Converting", 14f, ui.cs.onSurface, ui.semibold, Modifier.weight(1f))
                            com.jlees.miedits.ui.common.SoftButton(onClick = { st.job?.cancel() }) { Txt("Cancel", 14f, ui.cs.primary, ui.bold) }
                        }
                        if (step.third > 0f) LinearProgressIndicator(progress = { step.third }, Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)))
                        else LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)))
                    }
                }
            }
            // ---- the result
            st.saved?.let { (uri, name, mime) ->
                Row(Modifier.fillMaxWidth().padding(top = 20.dp).clip(RoundedCornerShape(16.dp)).background(ui.cs.primaryContainer).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Sym("check_circle", 22f, ui.cs.onPrimaryContainer, Modifier.padding(end = 10.dp))
                    Txt(name, 14f, ui.cs.onPrimaryContainer, ui.semibold, Modifier.weight(1f), maxLines = 1)
                    com.jlees.miedits.ui.common.SoftButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { Notices.show("No app here opens that") }
                    }) { Txt("Open", 14f, ui.cs.onPrimaryContainer, ui.bold) }
                    com.jlees.miedits.ui.common.SoftButton(onClick = {
                        runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)) }
                    }) { Txt("Share", 14f, ui.cs.onPrimaryContainer, ui.bold) }
                }
                FilledTonalButton(onClick = { st.uri = null; st.from = null; st.to = null; st.saved = null }, Modifier.padding(top = 12.dp).height(44.dp)) {
                    Txt("Convert Another", 14f, ui.cs.onSecondaryContainer, ui.bold)
                }
            }
        }
        SheetSearchPill(query, { query = it }, placeholder = "Search formats")
    }
}


