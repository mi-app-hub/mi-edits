// The ready-made looks a photo or clip can wear (Looks, in both editors): the built-in ones, the ones you saved from
// your own adjustments, and colour tables imported from .cube files. Yours are kept in looks.json beside the projects,
// and an imported table's file in files/looks/; both go in backups. A look names one by id ("builtin:vivid",
// "saved:<uuid>", "cube:<uuid>"), so the same id means the same colour on a photo, a clip, the preview and the export.
package com.jlees.miedits.effects

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jlees.miedits.data.writeAtomically
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.UUID

/** A look you saved ([look]) or imported ([cube]: its file's name in files/looks/). */
@Serializable data class SavedLook(val id: String, val name: String, val look: Look? = null, val cube: String? = null, val createdAt: Long = 0)

/** A built-in look. */
class BuiltInLook(val key: String, val name: String, val look: Look) { val id get() = "builtin:$key" }

private fun mixOf(vararg b: Pair<Band, MixBand>) = Look().let { l -> b.fold(l) { acc, (band, m) -> acc.withBand(band, m) }.mix }

val BUILT_IN_LOOKS = listOf(
    BuiltInLook("vivid", "Vivid", Look(contrast = 0.18f, vibrance = 0.4f, saturation = 0.08f)),
    BuiltInLook("warm", "Warm", Look(temp = 0.6f, tint = 0.04f, vibrance = 0.1f, grading = Grading(highlights = Tone(40f, 0.15f)))),
    BuiltInLook("cool", "Cool", Look(temp = -0.6f, tint = -0.04f, vibrance = 0.05f, grading = Grading(shadows = Tone(210f, 0.15f)))),
    BuiltInLook("golden", "Golden Hour", Look(temp = 0.35f, tint = 0.08f, highlights = -0.15f, shadows = 0.15f,
        grading = Grading(shadows = Tone(25f, 0.2f), highlights = Tone(40f, 0.4f)))),
    BuiltInLook("teal_orange", "Teal & Orange", Look(contrast = 0.15f, saturation = 0.05f,
        grading = Grading(shadows = Tone(190f, 0.32f), midtones = Tone(28f, 0.08f), highlights = Tone(30f, 0.4f)))),
    BuiltInLook("blue_hour", "Blue Hour", Look(temp = -0.35f, tint = 0.1f, contrast = 0.1f, grading = Grading(highlights = Tone(220f, 0.3f)))),
    BuiltInLook("bright", "Bright & Airy", Look(exposure = 0.35f, contrast = -0.15f, highlights = -0.2f, shadows = 0.3f, vibrance = 0.15f, temp = 0.05f)),
    BuiltInLook("dramatic", "Dramatic", Look(contrast = 0.4f, highlights = -0.3f, shadows = 0.2f, clarity = 0.4f, vibrance = 0.1f, vignette = -0.25f)),
    BuiltInLook("moody", "Moody", Look(exposure = -0.2f, contrast = 0.2f, saturation = -0.25f, vignette = -0.3f, grading = Grading(shadows = Tone(210f, 0.3f)))),
    BuiltInLook("film", "Film", Look(contrast = -0.1f, saturation = -0.1f, fade = 0.35f, grain = 0.14f,
        curves = Curves(rgb = CurvePoints(listOf(0.25f, 0.75f), listOf(0.22f, 0.78f))), grading = Grading(shadows = Tone(200f, 0.15f), highlights = Tone(45f, 0.15f)))),
    BuiltInLook("faded", "Faded", Look(contrast = -0.2f, saturation = -0.2f, fade = 0.5f)),
    BuiltInLook("pastel", "Pastel", Look(exposure = 0.2f, contrast = -0.25f, saturation = -0.15f, fade = 0.3f)),
    BuiltInLook("lush", "Lush", Look(vibrance = 0.2f, mix = mixOf(Band.GREEN to MixBand(sat = 0.3f, lum = -0.1f), Band.YELLOW to MixBand(hue = -0.2f)))),
    BuiltInLook("mono", "Mono", Look(saturation = -1f, contrast = 0.15f)),
    BuiltInLook("noir", "Noir", Look(saturation = -1f, contrast = 0.45f, blacks = -0.2f, vignette = -0.35f)),
    BuiltInLook("sepia", "Sepia", Look(saturation = -1f, contrast = 0.05f, grading = Grading(midtones = Tone(35f, 0.55f), highlights = Tone(40f, 0.3f)))),
)

/** The largest a .cube file may be (a 65-point table with long numbers is about 8 MB). */
private const val MAX_CUBE_BYTES = 16L shl 20

object Looks : Presets {
    /** Your saved and imported looks, newest first. */
    var saved by mutableStateOf<List<SavedLook>>(emptyList()); private set
    private var dir: File? = null
    private val tables = HashMap<String, Lut>()

    private fun looksDir(ctx: Context) = File(ctx.filesDir, "looks").apply { mkdirs() }
    private fun listFile(ctx: Context) = File(looksDir(ctx), "looks.json")

    /** Reads your looks (off the main thread, at launch). */
    fun load(ctx: Context) {
        dir = looksDir(ctx)
        saved = runCatching { com.jlees.miedits.data.json.decodeFromString(ListSerializer(SavedLook.serializer()), listFile(ctx).readText()) }.getOrDefault(emptyList())
    }

    private fun persist(ctx: Context) {
        val text = com.jlees.miedits.data.json.encodeToString(ListSerializer(SavedLook.serializer()), saved)
        runCatching { listFile(ctx).writeAtomically { it.write(text.toByteArray()) } }
    }

    /** Saves [look] as a look of your own called [name]; its id back. */
    fun save(ctx: Context, name: String, look: Look): String {
        val s = SavedLook("saved:" + UUID.randomUUID(), name.trim().ifEmpty { "My Look" }, look = look, createdAt = System.currentTimeMillis())
        saved = listOf(s) + saved
        persist(ctx)
        return s.id
    }

    /** A picked .cube file as a look (off the main thread: a big table is a lot to read); null when it isn't one. */
    suspend fun importCube(ctx: Context, uri: Uri, name: String): String? {
        // read up to the size the largest table could be: a video picked by mistake isn't read whole
        val text = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { s ->
                val bytes = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0L
                while (true) { val n = s.read(buf); if (n < 0) break; total += n; if (total > MAX_CUBE_BYTES) return null; bytes.write(buf, 0, n) }
                bytes.toString(Charsets.UTF_8.name())
            }
        }.getOrNull() ?: return null
        val lut = Lut.parseCube(text) ?: return null
        val file = UUID.randomUUID().toString() + ".cube"
        runCatching { File(looksDir(ctx), file).writeText(text) }.getOrElse { return null }
        val s = SavedLook("cube:" + file.removeSuffix(".cube"), name.replace(Regex("\\.cube$", RegexOption.IGNORE_CASE), "").ifEmpty { "Imported Look" }, cube = file, createdAt = System.currentTimeMillis())
        // (on a background thread: the table under find's lock; the list on the main thread, where looks are saved and deleted)
        synchronized(tables) { tables[s.id] = lut }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { saved = listOf(s) + saved; persist(ctx) }
        return s.id
    }

    /** Bumped when a saved look is deleted: the colour tables drawn with it (PhotoRender's, the preview's) are made again. */
    @Volatile var version = 0; private set

    fun delete(ctx: Context, id: String) {
        version++
        saved.firstOrNull { it.id == id }?.cube?.let { File(looksDir(ctx), it).delete() }
        synchronized(tables) { tables.remove(id) }
        saved = saved.filterNot { it.id == id }
        persist(ctx)
    }

    override fun find(id: String): Preset? {
        BUILT_IN_LOOKS.firstOrNull { it.id == id }?.let { return Preset.OfLook(it.look) }
        val s = saved.firstOrNull { it.id == id } ?: return null
        s.look?.let { return Preset.OfLook(it) }
        val file = s.cube ?: return null
        val lut = synchronized(tables) {
            tables[id] ?: dir?.let { d -> runCatching { Lut.parseCube(File(d, file).readText()) }.getOrNull() }?.also { tables[id] = it }
        }
        return lut?.let { Preset.OfLut(it) }
    }

    /** A backup's looks ([text]: its looks.json) added to yours; one you already have (by id) stays as it is. */
    fun merge(ctx: Context, text: String) {
        val incoming = runCatching { com.jlees.miedits.data.json.decodeFromString(ListSerializer(SavedLook.serializer()), text) }.getOrNull() ?: return
        val have = saved.map { it.id }.toSet()
        // a table's name from a file that came from anywhere: a plain .cube name only, never a path (deleting the look
        // would delete whatever that path names)
        saved = saved + incoming.filter { it.id !in have && (it.cube == null || isPlainCubeName(it.cube)) }
        persist(ctx)
    }

    /** A table's file name as a backup may give it: plain (no folders, not hidden), ending in .cube. */
    fun isPlainCubeName(name: String) = name.endsWith(".cube", ignoreCase = true) && !name.startsWith(".") && name == File(name).name

    /** A backup's imported table, kept under its own name (never replacing one that's here). */
    fun keepCube(ctx: Context, name: String, bytes: ByteArray) {
        if (!isPlainCubeName(name)) return
        val f = File(looksDir(ctx), name)
        if (!f.exists()) runCatching { f.writeBytes(bytes) }
    }

    /** The files a backup carries (the list and each imported table). */
    fun files(ctx: Context): List<File> = looksDir(ctx).listFiles()?.toList().orEmpty()
}
