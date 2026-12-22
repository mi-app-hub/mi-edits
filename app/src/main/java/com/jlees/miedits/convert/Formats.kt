// The converter's formats and the ways between them. The idea is convert.to.it's (github.com/p2r3/convert, GPL: the
// idea only, none of its code): every format is a point, every way one format can become another is a step between two
// points with a cost, and a conversion is the cheapest path through them, so a video can become a PDF (a frame of it,
// then a page) even though nothing turns one into the other directly. Everything here runs on the phone.
// Pure: no Android, all of it tested (ConvertTest).
package com.jlees.miedits.convert

/** What a format is, for grouping the choices. */
enum class Category(val label: String, val icon: String) {
    VIDEO("Video", "movie"), AUDIO("Audio", "graphic_eq"), IMAGE("Image", "image"), DOCUMENT("Document", "description"), DATA("Data", "draft"), ARCHIVE("Archive", "folder_zip"),
}

enum class Format(val label: String, val ext: String, val mime: String, val category: Category, val readOnly: Boolean = false) {
    MP4("MP4", "mp4", "video/mp4", Category.VIDEO), MOV("MOV", "mov", "video/quicktime", Category.VIDEO), MKV("MKV", "mkv", "video/x-matroska", Category.VIDEO),
    WEBM("WebM", "webm", "video/webm", Category.VIDEO), AVI("AVI", "avi", "video/x-msvideo", Category.VIDEO), THREE_GP("3GP", "3gp", "video/3gpp", Category.VIDEO),
    TS("MPEG-TS", "ts", "video/mp2t", Category.VIDEO), FLV("FLV", "flv", "video/x-flv", Category.VIDEO, readOnly = true),
    GIF("GIF", "gif", "image/gif", Category.IMAGE),
    MP3("MP3", "mp3", "audio/mpeg", Category.AUDIO), M4A("M4A", "m4a", "audio/mp4", Category.AUDIO), AAC("AAC", "aac", "audio/aac", Category.AUDIO),
    WAV("WAV", "wav", "audio/wav", Category.AUDIO), FLAC("FLAC", "flac", "audio/flac", Category.AUDIO), OGG("OGG", "ogg", "audio/ogg", Category.AUDIO),
    OPUS("Opus", "opus", "audio/opus", Category.AUDIO), AIFF("AIFF", "aiff", "audio/aiff", Category.AUDIO), AC3("AC3", "ac3", "audio/ac3", Category.AUDIO),
    AMR("AMR", "amr", "audio/amr", Category.AUDIO, readOnly = true), WMA("WMA", "wma", "audio/x-ms-wma", Category.AUDIO, readOnly = true),
    WAVPACK("WavPack", "wv", "audio/x-wavpack", Category.AUDIO, readOnly = true), APE("APE", "ape", "audio/ape", Category.AUDIO, readOnly = true),
    JPG("JPEG", "jpg", "image/jpeg", Category.IMAGE), PNG("PNG", "png", "image/png", Category.IMAGE), WEBP("WebP", "webp", "image/webp", Category.IMAGE),
    BMP("BMP", "bmp", "image/bmp", Category.IMAGE), TIFF("TIFF", "tiff", "image/tiff", Category.IMAGE),
    HEIC("HEIC", "heic", "image/heic", Category.IMAGE, readOnly = true), AVIF("AVIF", "avif", "image/avif", Category.IMAGE, readOnly = true),
    PDF("PDF", "pdf", "application/pdf", Category.DOCUMENT), TXT("Text", "txt", "text/plain", Category.DOCUMENT),
    MD("Markdown", "md", "text/markdown", Category.DOCUMENT), HTML("HTML", "html", "text/html", Category.DOCUMENT),
    CSV("CSV", "csv", "text/csv", Category.DATA), JSON("JSON", "json", "application/json", Category.DATA),
    ZIP("ZIP", "zip", "application/zip", Category.ARCHIVE),
}

/** Who does a step: ffmpeg, Android's own image or PDF code, or plain text handling. */
enum class Tool { FFMPEG, IMAGE, PDF, TEXT, ZIP }

/** One way [from] becomes [to]; [cost] how much is lost or how long it takes (the route search prefers less). */
data class Step(val from: Format, val to: Format, val tool: Tool, val cost: Int)

private val VIDEOS = listOf(Format.MP4, Format.MOV, Format.MKV, Format.WEBM, Format.AVI, Format.THREE_GP, Format.TS, Format.FLV)
private val AUDIO_OUT = listOf(Format.MP3, Format.M4A, Format.AAC, Format.WAV, Format.FLAC, Format.OGG, Format.OPUS, Format.AIFF, Format.AC3)
private val AUDIOS = AUDIO_OUT + listOf(Format.AMR, Format.WMA, Format.WAVPACK, Format.APE)
private val FF_IMAGES = listOf(Format.PNG, Format.JPG, Format.BMP, Format.TIFF)

/** Every step there is. */
val STEPS: List<Step> = buildList {
    // ---- ffmpeg: video, sound, and pictures it can read and write
    for (a in VIDEOS) for (b in VIDEOS) if (a != b && !b.readOnly) add(Step(a, b, Tool.FFMPEG, 3))
    for (v in VIDEOS) { add(Step(v, Format.GIF, Tool.FFMPEG, 3)); for (s in AUDIO_OUT) add(Step(v, s, Tool.FFMPEG, 2)) }
    for (v in VIDEOS) { add(Step(v, Format.PNG, Tool.FFMPEG, 4)); add(Step(v, Format.JPG, Tool.FFMPEG, 4)) } // a frame
    add(Step(Format.GIF, Format.MP4, Tool.FFMPEG, 3)); add(Step(Format.GIF, Format.WEBM, Tool.FFMPEG, 3))
    for (a in AUDIOS) for (b in AUDIO_OUT) if (a != b) add(Step(a, b, Tool.FFMPEG, 2))
    for (a in AUDIOS) add(Step(a, Format.PNG, Tool.FFMPEG, 4)) // a picture of its waveform
    for (a in FF_IMAGES + Format.GIF) for (b in FF_IMAGES) if (a != b) add(Step(a, b, Tool.FFMPEG, 2))
    // ---- Android's own pictures: it reads HEIC, AVIF and WebP too, and writes JPEG, PNG and WebP well
    for (a in listOf(Format.JPG, Format.PNG, Format.WEBP, Format.HEIC, Format.AVIF, Format.GIF, Format.BMP))
        for (b in listOf(Format.JPG, Format.PNG, Format.WEBP)) if (a != b) add(Step(a, b, Tool.IMAGE, 1))
    // ---- PDF: pictures become pages; a PDF's first page a picture, all its pages a ZIP of pictures; text laid out
    for (a in listOf(Format.JPG, Format.PNG, Format.WEBP)) add(Step(a, Format.PDF, Tool.PDF, 1))
    add(Step(Format.PDF, Format.PNG, Tool.PDF, 2)); add(Step(Format.PDF, Format.JPG, Tool.PDF, 2)); add(Step(Format.PDF, Format.ZIP, Tool.PDF, 2))
    add(Step(Format.TXT, Format.PDF, Tool.PDF, 1))
    // ---- text and data
    for ((a, b) in listOf(Format.MD to Format.HTML, Format.MD to Format.TXT, Format.HTML to Format.TXT, Format.TXT to Format.HTML, Format.TXT to Format.MD,
        Format.CSV to Format.JSON, Format.JSON to Format.CSV, Format.CSV to Format.HTML, Format.JSON to Format.TXT, Format.CSV to Format.TXT)) add(Step(a, b, Tool.TEXT, 1))
    // ---- anything can go in a ZIP
    for (f in Format.entries) if (f != Format.ZIP) add(Step(f, Format.ZIP, Tool.ZIP, 6))
}

/** The cheapest way from [from] to [to] (Dijkstra over [STEPS]), or null when there's none. Empty when they're the same. */
fun route(from: Format, to: Format, steps: List<Step> = STEPS): List<Step>? {
    if (from == to) return emptyList()
    val best = HashMap<Format, Int>().apply { put(from, 0) }
    val via = HashMap<Format, Step>()
    val queue = java.util.PriorityQueue<Pair<Int, Format>>(compareBy { it.first }).apply { add(0 to from) }
    val out = steps.groupBy { it.from }
    while (queue.isNotEmpty()) {
        val (d, f) = queue.poll()
        if (d > (best[f] ?: Int.MAX_VALUE)) continue
        if (f == to) break
        for (s in out[f].orEmpty()) {
            // every step costs a little on top of its own cost, so of two equal ways the one with fewer steps wins
            val nd = d + s.cost + 1
            if (nd < (best[s.to] ?: Int.MAX_VALUE)) { best[s.to] = nd; via[s.to] = s; queue.add(nd to s.to) }
        }
    }
    if (to !in via) return null
    val path = ArrayList<Step>(); var at = to
    while (at != from) { val s = via.getValue(at); path += s; at = s.from }
    return path.reversed()
}

/** Every format [from] can become, by category (the converter's choices). */
fun targets(from: Format): List<Format> = Format.entries.filter { it != from && !it.readOnly && route(from, it) != null }

/**
 * What a file is: by its first bytes ([head]) when they say, else its name's extension, else its MIME type. Null when
 * none of them is a format the converter knows.
 */
fun detect(name: String, mime: String?, head: ByteArray): Format? {
    fun at(i: Int, vararg b: Int) = head.size >= i + b.size && b.indices.all { head[i + it].toInt() and 0xFF == b[it] }
    fun ascii(i: Int, s: String) = head.size >= i + s.length && s.indices.all { head[i + it].toInt().toChar() == s[it] }
    val ext = name.substringAfterLast('.', "").lowercase().let { if (it == "jpeg") "jpg" else if (it == "tif") "tiff" else if (it == "htm") "html" else it }
    val byExt = Format.entries.firstOrNull { it.ext == ext }
    // a text or data file named as one may start with the same two or three letters as a picture, sound or archive
    // ("BMI,…" in a CSV, "PK" in a document): for those short marks, its name wins
    val named = byExt?.category == Category.DOCUMENT || byExt?.category == Category.DATA
    val sniffed = when {
        at(0, 0x89, 0x50, 0x4E, 0x47) -> Format.PNG
        at(0, 0xFF, 0xD8, 0xFF) -> Format.JPG
        ascii(0, "GIF8") -> Format.GIF
        ascii(0, "RIFF") && ascii(8, "WEBP") -> Format.WEBP
        ascii(0, "RIFF") && ascii(8, "WAVE") -> Format.WAV
        ascii(0, "RIFF") && ascii(8, "AVI ") -> Format.AVI
        ascii(0, "%PDF") -> Format.PDF
        ascii(0, "BM") && head.size > 14 && !named -> Format.BMP
        at(0, 0x49, 0x49, 0x2A, 0x00) || at(0, 0x4D, 0x4D, 0x00, 0x2A) -> Format.TIFF
        ascii(0, "fLaC") -> Format.FLAC
        ascii(0, "OggS") -> if (byExt == Format.OPUS) Format.OPUS else Format.OGG
        (ascii(0, "ID3") || at(0, 0xFF, 0xFB) || at(0, 0xFF, 0xF3)) && !named -> Format.MP3
        ascii(0, "FORM") && ascii(8, "AIFF") -> Format.AIFF
        ascii(0, "#!AMR") -> Format.AMR
        ascii(0, "wvpk") -> Format.WAVPACK
        ascii(0, "MAC ") -> Format.APE
        at(0, 0x1A, 0x45, 0xDF, 0xA3) -> if (byExt == Format.WEBM) Format.WEBM else Format.MKV
        ascii(4, "ftyp") -> when {
            ascii(8, "heic") || ascii(8, "heix") || ascii(8, "mif1") -> Format.HEIC
            ascii(8, "avif") -> Format.AVIF
            ascii(8, "qt  ") -> Format.MOV
            ascii(8, "M4A ") -> Format.M4A
            ascii(8, "3gp") -> Format.THREE_GP
            else -> if (byExt in listOf(Format.MOV, Format.M4A, Format.THREE_GP)) byExt else Format.MP4
        }
        at(0, 0x47) && head.size > 188 && head[188].toInt() == 0x47 -> Format.TS
        ascii(0, "FLV") && !named -> Format.FLV
        ascii(0, "PK") && !named -> Format.ZIP
        at(0, 0x30, 0x26, 0xB2, 0x75) -> if (byExt == Format.WMA) Format.WMA else null
        else -> null
    }
    return sniffed ?: byExt ?: mime?.let { m -> Format.entries.firstOrNull { it.mime == m } }
}
