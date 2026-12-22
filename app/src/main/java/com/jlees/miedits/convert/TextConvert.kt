// The converter's text and data steps: Markdown to HTML or plain text, HTML to plain text, CSV to JSON and back, CSV to
// an HTML table, JSON laid out to read. Plain Kotlin, all tested (ConvertTest).
package com.jlees.miedits.convert

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object TextConvert {
    fun run(from: Format, to: Format, text: String): String = when (from to to) {
        Format.MD to Format.HTML -> page(mdToHtml(text))
        Format.MD to Format.TXT -> mdToText(text)
        Format.HTML to Format.TXT -> htmlToText(text)
        Format.TXT to Format.HTML -> page(text.split(Regex("\n\\s*\n")).joinToString("\n") { "<p>${esc(it).replace("\n", "<br>")}</p>" })
        Format.TXT to Format.MD -> text
        Format.CSV to Format.JSON -> csvToJson(text)
        Format.JSON to Format.CSV -> jsonToCsv(text)
        Format.CSV to Format.HTML -> page(csvToTable(text))
        Format.JSON to Format.TXT -> pretty.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(text))
        Format.CSV to Format.TXT -> csvToText(text)
        else -> error("No text step from $from to $to")
    }

    private val pretty = Json { prettyPrint = true }

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun page(body: String) = "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\"></head>\n<body>\n$body\n</body></html>\n"

    /** Markdown's everyday parts: headings, paragraphs, lists, code blocks, quotes, bold, italic, code and links. */
    fun mdToHtml(md: String): String {
        val out = StringBuilder(); val lines = md.replace("\r\n", "\n").lines()
        var i = 0; var list: String? = null; val para = ArrayList<String>()
        fun flushPara() { if (para.isNotEmpty()) { out.append("<p>").append(inline(para.joinToString(" "))).append("</p>\n"); para.clear() } }
        fun closeList() { list?.let { out.append("</$it>\n") }; list = null }
        while (i < lines.size) {
            val line = lines[i]; val t = line.trim()
            when {
                t.startsWith("```") -> {
                    flushPara(); closeList()
                    val code = ArrayList<String>(); i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) { code += lines[i]; i++ }
                    out.append("<pre><code>").append(esc(code.joinToString("\n"))).append("</code></pre>\n")
                }
                t.isEmpty() -> { flushPara(); closeList() }
                Regex("^#{1,6} ").containsMatchIn(t) -> { flushPara(); closeList(); val n = t.takeWhile { it == '#' }.length; out.append("<h$n>").append(inline(t.drop(n).trim())).append("</h$n>\n") }
                Regex("^[-*+] ").containsMatchIn(t) || Regex("^\\d+[.)] ").containsMatchIn(t) -> {
                    flushPara()
                    val kind = if (t[0].isDigit()) "ol" else "ul"
                    if (list != kind) { closeList(); out.append("<$kind>\n"); list = kind }
                    out.append("<li>").append(inline(t.substringAfter(' ').trim())).append("</li>\n")
                }
                t.startsWith(">") -> { flushPara(); closeList(); out.append("<blockquote>").append(inline(t.removePrefix(">").trim())).append("</blockquote>\n") }
                t.matches(Regex("^(-{3,}|\\*{3,})$")) -> { flushPara(); closeList(); out.append("<hr>\n") }
                else -> { closeList(); para += t }
            }
            i++
        }
        flushPara(); closeList()
        return out.toString().trimEnd()
    }

    private fun inline(s: String): String = esc(s)
        .replace(Regex("`([^`]+)`"), "<code>$1</code>")
        .replace(Regex("\\*\\*([^*]+)\\*\\*"), "<strong>$1</strong>")
        .replace(Regex("(?<![*\\w])\\*([^*]+)\\*(?![*\\w])"), "<em>$1</em>")
        .replace(Regex("\\[([^]]+)]\\(([^)\\s]+)\\)"), "<a href=\"$2\">$1</a>")

    fun mdToText(md: String): String = md.lines().joinToString("\n") { l ->
        l.replace(Regex("^#{1,6} "), "").replace(Regex("^\\s*[-*+] "), "• ").replace(Regex("^>\\s?"), "")
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1").replace(Regex("\\*([^*]+)\\*"), "$1").replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\[([^]]+)]\\(([^)\\s]+)\\)"), "$1 ($2)")
    }.replace(Regex("```\\w*\n?"), "").trim() + "\n"

    fun htmlToText(html: String): String = html
        .replace(Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>"), "")
        .replace(Regex("(?i)<br\\s*/?>"), "\n").replace(Regex("(?i)</(p|div|h[1-6]|li|tr|blockquote)>"), "\n").replace(Regex("(?i)<li[^>]*>"), "• ")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        .lines().map { it.trim() }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim() + "\n"

    /** CSV rows: commas split cells, quotes keep commas, line breaks and doubled quotes inside a cell. */
    fun parseCsv(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>(); var row = ArrayList<String>(); val cell = StringBuilder(); var quoted = false; var i = 0
        val s = text.removePrefix("\uFEFF")
        while (i < s.length) {
            val c = s[i]
            if (quoted) {
                if (c == '"' && i + 1 < s.length && s[i + 1] == '"') { cell.append('"'); i++ }
                else if (c == '"') quoted = false else cell.append(c)
            } else when (c) {
                '"' -> quoted = true
                ',' -> { row += cell.toString(); cell.clear() }
                '\r' -> {}
                '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = ArrayList() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows.filter { r -> r.any { it.isNotEmpty() } }
    }

    private fun csvCell(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** The first row names the columns; each row after it becomes an object (numbers stay numbers). */
    fun csvToJson(text: String): String {
        val rows = parseCsv(text); if (rows.isEmpty()) return "[]\n"
        val head = rows.first()
        val arr = JsonArray(rows.drop(1).map { r -> JsonObject(head.mapIndexed { i, h -> h to value(r.getOrElse(i) { "" }) }.toMap()) })
        return pretty.encodeToString(JsonElement.serializer(), arr) + "\n"
    }

    private fun value(s: String): JsonElement = s.toLongOrNull()?.let { JsonPrimitive(it) } ?: s.toDoubleOrNull()?.let { JsonPrimitive(it) }
        ?: when (s) { "true" -> JsonPrimitive(true); "false" -> JsonPrimitive(false); "" -> JsonNull; else -> JsonPrimitive(s) }

    /** A list of objects becomes rows under every key that appears; a list of lists, rows as they are. */
    fun jsonToCsv(text: String): String {
        val root = Json.parseToJsonElement(text)
        val list = (root as? JsonArray) ?: (root as? JsonObject)?.let { JsonArray(listOf(it)) } ?: return csvCell(root.toString()) + "\n"
        fun cell(e: JsonElement?): String = when (e) { null, is JsonNull -> ""; is JsonPrimitive -> e.content; else -> e.toString() }
        return if (list.all { it is JsonObject }) {
            val keys = LinkedHashSet<String>().apply { list.forEach { addAll((it as JsonObject).keys) } }.toList()
            (listOf(keys.joinToString(",") { csvCell(it) }) + list.map { o -> keys.joinToString(",") { k -> csvCell(cell((o as JsonObject)[k])) } }).joinToString("\n") + "\n"
        } else list.joinToString("\n") { r -> ((r as? JsonArray)?.toList() ?: listOf(r)).joinToString(",") { csvCell(cell(it)) } } + "\n"
    }

    fun csvToTable(text: String): String {
        val rows = parseCsv(text); if (rows.isEmpty()) return "<table></table>"
        return buildString {
            append("<table border=\"1\" cellspacing=\"0\" cellpadding=\"4\">\n<tr>"); rows.first().forEach { append("<th>").append(esc(it)).append("</th>") }; append("</tr>\n")
            rows.drop(1).forEach { r -> append("<tr>"); r.forEach { append("<td>").append(esc(it)).append("</td>") }; append("</tr>\n") }
            append("</table>")
        }
    }

    fun csvToText(text: String): String {
        val rows = parseCsv(text); if (rows.isEmpty()) return ""
        val widths = (0 until rows.maxOf { it.size }).map { c -> rows.maxOf { it.getOrElse(c) { "" }.length } }
        return rows.joinToString("\n") { r -> r.mapIndexed { i, s -> s.padEnd(widths[i]) }.joinToString("  ").trimEnd() } + "\n"
    }
}
