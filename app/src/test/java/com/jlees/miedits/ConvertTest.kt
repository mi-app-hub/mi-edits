package com.jlees.miedits

import com.jlees.miedits.convert.Format
import com.jlees.miedits.convert.TextConvert
import com.jlees.miedits.convert.Tool
import com.jlees.miedits.convert.detect
import com.jlees.miedits.convert.route
import com.jlees.miedits.convert.targets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The converter's routes, what it recognises a file as, and its text and data steps. */
class ConvertTest {
    @Test fun routesFindTheCheapestWay() {
        assertEquals(1, route(Format.MOV, Format.MP4)!!.size)
        assertEquals(Tool.IMAGE, route(Format.HEIC, Format.JPG)!!.single().tool) // Android reads HEIC; ffmpeg doesn't
        // no step turns a video into a PDF directly: a frame of it, then a page
        val vp = route(Format.MKV, Format.PDF)!!
        assertTrue(vp.size == 2 && vp.first().to.category == com.jlees.miedits.convert.Category.IMAGE && vp.last().to == Format.PDF)
        // a sound becomes a picture of its waveform, then a page
        assertEquals(Format.PNG, route(Format.FLAC, Format.PDF)!!.first().to)
        assertEquals(emptyList<Any>(), route(Format.MP3, Format.MP3))
        // a read-only format is never a destination
        assertNull(route(Format.MP4, Format.HEIC))
    }

    @Test fun everyFormatGoesSomewhere() {
        // (a ZIP isn't opened yet: nothing comes out of one)
        Format.entries.filter { it != Format.ZIP }.forEach { f -> assertTrue("$f has no targets", targets(f).isNotEmpty()) }
        assertTrue(Format.ZIP !in targets(Format.ZIP))
    }

    @Test fun filesAreRecognisedByTheirBytesFirst() {
        fun b(vararg x: Int) = ByteArray(16) { i -> x.getOrElse(i) { 0 }.toByte() }
        assertEquals(Format.PNG, detect("photo.jpg", "image/jpeg", b(0x89, 0x50, 0x4E, 0x47)))
        assertEquals(Format.JPG, detect("x", null, b(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals(Format.PDF, detect("x.bin", null, "%PDF-1.7".toByteArray() + ByteArray(8)))
        // a CSV whose header starts "BM" is still a CSV (a short mark is only trusted when the name doesn't say text)
        assertEquals(Format.CSV, detect("people.csv", "text/csv", "BMI,height,weight\n".toByteArray()))
        assertEquals(Format.BMP, detect("x", null, "BM".toByteArray() + ByteArray(20)))
        assertEquals(Format.HEIC, detect("IMG.HEIC", null, b(0, 0, 0, 0x18) .also { "ftypheic".toByteArray().copyInto(it, 4) }))
        assertEquals(Format.MOV, detect("clip.mov", null, ByteArray(16).also { "ftypqt  ".toByteArray().copyInto(it, 4) }))
        assertEquals(Format.WEBM, detect("a.webm", null, b(0x1A, 0x45, 0xDF, 0xA3)))
        assertEquals(Format.CSV, detect("table.csv", null, "a,b\n1,2".toByteArray()))
        assertNull(detect("mystery", null, ByteArray(4)))
    }

    @Test fun markdownBecomesHtml() {
        val html = TextConvert.mdToHtml("# Title\n\nSome **bold** and *it* and `code` and [a link](https://x.y).\n\n- one\n- two\n\n```\n<raw>\n```")
        assertTrue(html.contains("<h1>Title</h1>"))
        assertTrue(html.contains("<strong>bold</strong>") && html.contains("<em>it</em>") && html.contains("<code>code</code>"))
        assertTrue(html.contains("<a href=\"https://x.y\">a link</a>"))
        assertTrue(html.contains("<ul>\n<li>one</li>\n<li>two</li>\n</ul>"))
        assertTrue(html.contains("<pre><code>&lt;raw&gt;</code></pre>"))
    }

    @Test fun htmlBecomesText() {
        assertEquals("Hello\nworld & more\n", TextConvert.htmlToText("<html><head><style>x{}</style></head><body><p>Hello</p><div>world &amp; more</div></body></html>"))
    }

    @Test fun csvAndJsonGoBothWays() {
        val csv = "name,age,note\nAda,36,\"likes, commas\"\nBob,,\"says \"\"hi\"\"\"\n"
        val json = TextConvert.csvToJson(csv)
        assertTrue(json.contains("\"age\": 36") && json.contains("\"note\": \"likes, commas\"") && json.contains("\"age\": null"))
        val back = TextConvert.jsonToCsv(json)
        assertEquals(TextConvert.parseCsv(csv).map { r -> r.map { it } }.drop(1).map { it[0] }, TextConvert.parseCsv(back).drop(1).map { it[0] })
        assertTrue(back.lines().first() == "name,age,note")
        assertTrue(back.contains("\"likes, commas\"") && back.contains("\"says \"\"hi\"\"\""))
        assertTrue(TextConvert.csvToTable(csv).contains("<th>name</th>"))
    }

    @Test fun ffmpegStepsOnlyUseWhatIsBuilt() {
        val script = java.io.File("../ffmpeg/build.sh").takeIf { it.exists() } ?: java.io.File("ffmpeg/build.sh")
        fun list(name: String) = script.readLines().first { it.startsWith("$name=") }.substringAfter('=').split(',').toSet()
        // every encoder and container the converter's ffmpeg steps name
        val encoders = setOf("h264_mediacodec", "libvpx_vp8", "mpeg4", "aac", "opus", "libmp3lame", "pcm_s16le", "pcm_s16be", "flac", "vorbis", "ac3", "mjpeg", "png", "bmp", "tiff", "gif")
        assertTrue("not built: ${encoders - list("ENCODERS")}", list("ENCODERS").containsAll(encoders))
        val muxers = setOf("mp4", "mov", "matroska", "webm", "avi", "3gp", "mpegts", "gif", "image2", "mp3", "adts", "wav", "aiff", "flac", "ogg", "opus", "ac3", "ipod")
        assertTrue("not built: ${muxers - list("MUXERS")}", list("MUXERS").containsAll(muxers))
        assertTrue(list("FILTERS").containsAll(setOf("showwavespic", "palettegen", "paletteuse", "split", "fps", "scale", "format")))
    }
}
