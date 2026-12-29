package app.everkit.core

import kotlinx.serialization.json.*
import java.io.InputStream
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.CRC32

/** Checks and lays out JSON without changing a value: numbers stay as they were written, and nothing is dropped. */
class JsonText(private val s: String) {
    private var i = 0; private var line = 1; private var lineStart = 0
    /** Names used twice in the same object. Most programs keep only the last. */
    val repeats = linkedSetOf<String>()
    private sealed interface Node
    private class Leaf(val text: String) : Node
    private class Group(val names: List<String>?, val items: List<Node>) : Node
    private val root: Node

    init { if (s.startsWith("\uFEFF")) i = 1; space(); if (i >= s.length) throw InputError("There is nothing here."); root = value(0); space(); if (i < s.length) fail("There is more after the end") }

    private fun fail(what: String): Nothing = throw InputError("$what. Line $line, letter ${i - lineStart + 1}" + if (i < s.length) ", at “${s.substring(i, minOf(s.length, i + 12)).substringBefore('\n')}”." else ", at the end.")
    private fun space() { while (i < s.length && s[i] in " \t\r\n") { if (s[i] == '\n') { line++; lineStart = i + 1 }; i++ } }
    private fun value(depth: Int): Node {
        if (depth > 200) fail("This is nested too deeply")
        space()
        val c = s.getOrNull(i) ?: fail("A value is missing")
        return when {
            c == '{' -> {
                i++; space(); val names = mutableListOf<String>(); val items = mutableListOf<Node>(); val seen = mutableSetOf<String>()
                if (s.getOrNull(i) == '}') { i++; return Group(names, items) }
                while (true) {
                    space(); if (s.getOrNull(i) == '}') fail("A comma before } is not allowed"); if (s.getOrNull(i) == '\'') fail("Names need double quotation marks"); if (s.getOrNull(i) != '"') fail("A name in quotation marks was expected")
                    val n = string(); if (!seen.add(n)) repeats += n.trim('"'); names += n; space()
                    if (s.getOrNull(i) != ':') fail("A colon is missing after the name"); i++
                    items += value(depth + 1); space()
                    when (s.getOrNull(i)) { ',' -> i++; '}' -> { i++; return Group(names, items) }; else -> fail("A comma or } was expected") }
                }
                @Suppress("UNREACHABLE_CODE") Leaf("")
            }
            c == '[' -> {
                i++; space(); val items = mutableListOf<Node>()
                if (s.getOrNull(i) == ']') { i++; return Group(null, items) }
                while (true) {
                    space(); if (s.getOrNull(i) == ']') fail("A comma before ] is not allowed")
                    items += value(depth + 1); space()
                    when (s.getOrNull(i)) { ',' -> i++; ']' -> { i++; return Group(null, items) }; else -> fail("A comma or ] was expected") }
                }
                @Suppress("UNREACHABLE_CODE") Leaf("")
            }
            c == '"' -> Leaf(string())
            c == '-' || c in '0'..'9' -> { val m = NUMBER.matchAt(s, i) ?: fail("This number is not written correctly"); i = m.range.last + 1; if (s.getOrNull(i)?.let { it.isLetterOrDigit() || it == '.' } == true) fail("This number is not written correctly"); Leaf(m.value) }
            else -> WORDS.firstOrNull { s.startsWith(it, i) && s.getOrNull(i + it.length)?.isLetterOrDigit() != true }?.let { i += it.length; Leaf(it) } ?: fail(if (c == '\'') "Text needs double quotation marks" else if (s.startsWith("//", i) || s.startsWith("/*", i)) "JSON has no comments" else "A value was expected")
        }
    }
    private fun string(): String {
        val from = i++
        while (true) {
            val c = s.getOrNull(i) ?: fail("A closing quotation mark is missing")
            when {
                c == '"' -> { i++; return s.substring(from, i) }
                c == '\\' -> { val e = s.getOrNull(i + 1); if (e == 'u') { if (s.drop(i + 2).take(4).let { h -> h.length < 4 || h.any { it.digitToIntOrNull(16) == null } }) fail("\\u needs four hexadecimal digits"); i += 6 } else if (e != null && e in "\"\\/bfnrt") i += 2 else fail("This backslash does not stand for anything") }
                c < ' ' -> fail(if (c == '\n') "A closing quotation mark is missing" else "A tab or other control character has to be written with a backslash")
                else -> i++
            }
        }
    }
    fun pretty(): String = buildString { put(root, 0) }
    private fun StringBuilder.put(n: Node, deep: Int) {
        when (n) {
            is Leaf -> append(n.text)
            is Group -> {
                val (a, z) = if (n.names != null) '{' to '}' else '[' to ']'
                append(a); if (n.items.isEmpty()) { append(z); return }
                n.items.forEachIndexed { k, x -> append(if (k > 0) ",\n" else "\n").append("  ".repeat(deep + 1)); n.names?.let { append(it[k]).append(": ") }; put(x, deep + 1) }
                append('\n').append("  ".repeat(deep)).append(z)
            }
        }
    }
    fun small(): String = buildString {
        fun go(n: Node) { when (n) { is Leaf -> append(n.text); is Group -> { append(if (n.names != null) '{' else '['); n.items.forEachIndexed { k, x -> if (k > 0) append(','); n.names?.let { append(it[k]).append(':') }; go(x) }; append(if (n.names != null) '}' else ']') } } }
        go(root)
    }
    companion object { val NUMBER = Regex("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?"); private val WORDS = listOf("true", "false", "null") }
}

object Csv {
    /** Every row, with quotation marks taken off. A cell may hold commas and new lines if it is quoted. */
    fun read(text: String, mark: Char = guess(text)): List<List<String>> {
        val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val cell = StringBuilder()
        var i = if (text.startsWith("\uFEFF")) 1 else 0; var quoted = false; var was = false; var line = 1; var opened = 0
        fun endCell() { row += cell.toString(); cell.clear(); was = false }
        fun endRow() { endCell(); if (row.size > 1 || row[0].isNotEmpty()) rows += row; row = mutableListOf() }
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') line++
            if (quoted) { if (c == '"') { if (text.getOrNull(i + 1) == '"') { cell.append('"'); i++ } else quoted = false } else cell.append(c) }
            else when {
                c == '"' && cell.isEmpty() && !was -> { quoted = true; was = true; opened = line }
                c == mark -> endCell()
                c == '\n' -> endRow()
                c == '\r' && text.getOrNull(i + 1) == '\n' -> {}
                c == '\r' -> endRow()
                was -> throw InputError("On line $line there is something after a closing quotation mark.")
                else -> cell.append(c)
            }
            i++
        }
        if (quoted) throw InputError("The quotation mark opened on line $opened is never closed.")
        if (cell.isNotEmpty() || row.isNotEmpty() || was) endRow()
        return rows
    }
    /** The mark that splits the first line into the most cells. */
    fun guess(text: String): Char { val first = text.removePrefix("\uFEFF").lineSequence().firstOrNull().orEmpty().replace(Regex("\"[^\"]*\""), ""); return listOf(',', ';', '\t', '|').maxByOrNull { m -> first.count { it == m } }!! }
    fun write(rows: List<List<String>>, mark: Char = ','): String = rows.joinToString("") { r -> r.joinToString(mark.toString()) { c -> if (c.any { it == mark || it == '"' || it == '\n' || it == '\r' } || c != c.trim() || r.size == 1 && c.isEmpty()) "\"" + c.replace("\"", "\"\"") + "\"" else c } + "\r\n" }

    /** The first row gives the names. With [numbers], 12.5 becomes a number, but 007 and +61 stay text so that nothing is lost. */
    fun toJson(text: String, numbers: Boolean): String {
        val rows = read(text); if (rows.isEmpty()) throw InputError("There is nothing here.")
        val names = rows[0]
        names.groupBy { it }.values.firstOrNull { it.size > 1 }?.let { throw InputError("Two columns are called “${it[0]}”. Each needs its own name.") }
        rows.forEachIndexed { i, r -> if (r.size > names.size) throw InputError("Row ${i + 1} has ${r.size} cells, but there are only ${names.size} names in the first row.") }
        val list = rows.drop(1).map { r -> JsonObject(names.mapIndexed { k, n -> val v = r.getOrElse(k) { "" }; n to when { numbers && JsonText.NUMBER.matches(v) && !v.contains('e', true) -> JsonUnquotedLiteral(v); numbers && (v == "true" || v == "false") -> JsonPrimitive(v == "true"); else -> JsonPrimitive(v) } }.toMap()) }
        return JsonText(JsonArray(list).toString()).pretty()
    }
    /** From a list of objects, or one object. Anything nested is put in its cell as JSON. */
    fun fromJson(text: String): String {
        val j = JsonText(text); j.repeats.firstOrNull()?.let { throw InputError("“$it” is there twice in one object, and a table can hold only one of them.") }
        val list = when (val e = Json.parseToJsonElement(text.removePrefix("\uFEFF"))) { is JsonArray -> e; is JsonObject -> JsonArray(listOf(e)); else -> throw InputError("A table needs a list of objects.") }
        if (list.isEmpty()) throw InputError("The list is empty.")
        fun cell(e: JsonElement?) = when (e) { null, JsonNull -> ""; is JsonPrimitive -> e.content; else -> e.toString() }
        if (list.all { it is JsonArray }) return write(list.map { r -> r.jsonArray.map(::cell) })
        val names = linkedSetOf<String>()
        list.forEachIndexed { i, e -> names += (e as? JsonObject ?: throw InputError("Item ${i + 1} is not an object, so it has no columns.")).keys }
        return write(listOf(names.toList()) + list.map { r -> names.map { cell(r.jsonObject[it]) } })
    }
}

/** Checksums, all worked out in one pass over the data. */
data class Sums(val bytes: Long, val list: List<Pair<String, String>>, /** The first bytes, to tell what kind of file it is. */ val head: ByteArray, /** From 0 to 8 bits a byte. */ val entropy: Double) {
    /** The name of the checksum that [pasted] is, or null if it matches none. A line from a checksum file works too. */
    fun matching(pasted: String): String? { val w = pasted.lowercase().split(Regex("[\\s*=()]+")).map { it.removePrefix("0x") }.toSet(); return list.firstOrNull { it.second in w }?.first }
    companion object {
        fun of(input: InputStream, each: (Long) -> Unit = {}): Sums {
            val d = listOf("MD5", "SHA-1", "SHA-256", "SHA-512").map { it to MessageDigest.getInstance(it) }; val crc = CRC32(); val seen = LongArray(256)
            val b = ByteArray(1 shl 17); var n = 0L; val head = java.io.ByteArrayOutputStream()
            while (true) {
                val r = input.read(b); if (r < 0) break
                if (head.size() < 256) head.write(b, 0, minOf(r, 256 - head.size()))
                d.forEach { it.second.update(b, 0, r) }; crc.update(b, 0, r); for (i in 0 until r) seen[b[i].toInt() and 255]++
                n += r; each(n)
            }
            val e = if (n == 0L) 0.0 else -seen.filter { it > 0 }.sumOf { val p = it.toDouble() / n; p * Math.log(p) / Math.log(2.0) }
            return Sums(n, listOf("CRC-32" to "%08x".format(crc.value)) + d.map { (k, m) -> k to m.digest().joinToString("") { "%02x".format(it) } }, head.toByteArray(), Math.abs(e))
        }
    }
}

/** What a file is, from its first bytes and not its name. */
object FileKind {
    private class Kind(val name: String, val ends: List<String>, val at: Int, val hex: String, val then: Pair<Int, String>? = null)
    private val kinds = listOf(
        Kind("PNG picture", listOf("png"), 0, "89504e470d0a1a0a"), Kind("JPEG picture", listOf("jpg", "jpeg", "jfif"), 0, "ffd8ff"), Kind("GIF picture", listOf("gif"), 0, "47494638"),
        Kind("WebP picture", listOf("webp"), 0, "52494646", 8 to "57454250"), Kind("WAV sound", listOf("wav"), 0, "52494646", 8 to "57415645"), Kind("AVI video", listOf("avi"), 0, "52494646", 8 to "41564920"),
        Kind("HEIC picture", listOf("heic", "heif"), 4, "6674797068656963"), Kind("AVIF picture", listOf("avif"), 4, "6674797061766966"), Kind("MP4 or related video or sound", listOf("mp4", "m4a", "m4v", "mov", "3gp", "m4b"), 4, "66747970"),
        Kind("Matroska or WebM video", listOf("mkv", "webm", "mka"), 0, "1a45dfa3"), Kind("Ogg sound", listOf("ogg", "opus", "oga"), 0, "4f676753"), Kind("FLAC sound", listOf("flac"), 0, "664c6143"), Kind("MP3 sound", listOf("mp3"), 0, "494433"),
        Kind("PDF document", listOf("pdf"), 0, "255044462d"), Kind("ZIP, or something built on it such as APK, DOCX or EPUB", listOf("zip", "apk", "docx", "xlsx", "pptx", "epub", "jar", "odt", "ods", "3mf", "cbz", "everkit"), 0, "504b0304"),
        Kind("7-Zip archive", listOf("7z"), 0, "377abcaf271c"), Kind("RAR archive", listOf("rar", "cbr"), 0, "526172211a07"), Kind("gzip file", listOf("gz", "tgz"), 0, "1f8b"), Kind("bzip2 file", listOf("bz2"), 0, "425a68"), Kind("xz file", listOf("xz"), 0, "fd377a585a00"), Kind("Zstandard file", listOf("zst"), 0, "28b52ffd"), Kind("tar archive", listOf("tar"), 257, "7573746172"),
        Kind("Windows program", listOf("exe", "dll", "sys", "scr"), 0, "4d5a"), Kind("Linux or Android program", listOf("so", "elf", "bin", "o"), 0, "7f454c46"), Kind("Android code", listOf("dex"), 0, "6465780a"), Kind("Java class", listOf("class"), 0, "cafebabe"),
        Kind("SQLite database", listOf("db", "sqlite", "sqlite3"), 0, "53514c69746520666f726d6174203300"), Kind("GGUF AI model", listOf("gguf"), 0, "47475546"), Kind("TIFF picture", listOf("tif", "tiff", "dng"), 0, "49492a00"), Kind("TIFF picture", listOf("tif", "tiff"), 0, "4d4d002a"),
        Kind("Older Office document", listOf("doc", "xls", "ppt", "msi"), 0, "d0cf11e0a1b11ae1"), Kind("BMP picture", listOf("bmp"), 0, "424d"), Kind("EverKit protected backup", listOf("everkit"), 0, "45564b5345414c31"),
    )
    private fun ByteArray.has(at: Int, hex: String) = size >= at + hex.length / 2 && hex.chunked(2).withIndex().all { (i, h) -> this[at + i] == h.toInt(16).toByte() }
    private fun find(head: ByteArray) = kinds.firstOrNull { k -> head.has(k.at, k.hex) && k.then?.let { head.has(it.first, it.second) } != false }
    fun of(head: ByteArray): String? = find(head)?.name ?: if (head.isNotEmpty() && head.none { it.toInt() in 0..8 || it.toInt() in 14..26 }) "Probably plain text" else null
    /** Something to warn about when the name says one thing and the contents another. */
    fun mismatch(head: ByteArray, name: String): String? {
        val end = name.substringAfterLast('.', "").lowercase()
        val k = find(head) ?: return if (of(head) != null && end != "bin" && kinds.any { end in it.ends }) "The name ends in .$end, but the contents look like plain text." else null
        // Only endings it knows. Programs invent their own, and those are not wrong.
        return if (end.isEmpty() || end in k.ends || kinds.none { end in it.ends }) null else "The name ends in .$end, but the contents say: ${k.name}."
    }
}

/** Times as computers count them, in seconds or thousandths since the start of 1970. */
object UnixTime {
    /** [text] is a count, or a date such as 2026-12-28 09:30, which is on the clock of [zone] unless it says otherwise. */
    fun read(text: String, zone: ZoneId): Instant {
        val t = text.trim()
        t.toLongOrNull()?.let { n -> return try { when { Math.abs(n) < 100_000_000_000L -> Instant.ofEpochSecond(n); Math.abs(n) < 100_000_000_000_000L -> Instant.ofEpochMilli(n); Math.abs(n) < 100_000_000_000_000_000L -> Instant.ofEpochSecond(Math.floorDiv(n, 1_000_000L), Math.floorMod(n, 1_000_000L) * 1000); else -> Instant.ofEpochSecond(Math.floorDiv(n, 1_000_000_000L), Math.floorMod(n, 1_000_000_000L)) } } catch (e: RuntimeException) { throw InputError("That is too far away.") } }
        runCatching { return java.time.OffsetDateTime.parse(t).toInstant() }; runCatching { return Instant.parse(t) }
        runCatching { return java.time.ZonedDateTime.parse(t, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }
        val local = t.replace(Regex("\\s+"), "T").let { if ('T' in it) it.replace(Regex("T(\\d):"), "T0$1:") else it + "T00:00" }
        return try { LocalDateTime.parse(local).atZone(zone).toInstant() } catch (e: RuntimeException) { throw InputError("Type a count such as 1735689600, or a date such as 2026-12-28 09:30.") }
    }
    fun show(i: Instant, zone: ZoneId): List<Pair<String, String>> = listOf("Seconds" to "${i.epochSecond}", "Thousandths" to "${i.toEpochMilli()}", "Here" to DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm:ss").format(i.atZone(zone)), "UTC" to DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm:ss").format(i.atOffset(ZoneOffset.UTC)), "ISO 8601" to DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX").format(i.atZone(zone)))
}

/** A line such as "30 6 * * 1-5" that says when a program runs. */
class Cron(text: String) {
    private val sets: List<Set<Int>>; private val open: List<Boolean>
    init {
        val t = text.trim().let { MACROS[it.lowercase()] ?: it }
        val f = t.split(Regex("\\s+"))
        if (f.size != 5) throw InputError(if (t.startsWith("@")) "“$t” is not one of @hourly, @daily, @weekly, @monthly or @yearly." else "There should be 5 parts: minute, hour, day, month and weekday. This has ${if (t.isEmpty()) 0 else f.size}.")
        sets = f.mapIndexed(::part); open = f.map { it.startsWith("*") }
    }
    private fun part(i: Int, s: String): Set<Int> {
        val (name, range, words) = PARTS[i]
        fun n(w: String): Int = (words.indexOf(w.lowercase()).takeIf { it >= 0 }?.plus(range.first) ?: w.toIntOrNull())?.takeIf { it in range } ?: throw InputError("“$w” is not a $name. It goes from ${range.first} to ${range.last}.")
        return s.split(',').flatMap { p ->
            val step = if ('/' in p) p.substringAfter('/').toIntOrNull()?.takeIf { it > 0 } ?: throw InputError("“$p” needs a whole number after the /.") else 1
            val base = p.substringBefore('/')
            val r = when { base == "*" -> range; '-' in base -> { val a = n(base.substringBefore('-')); val b = n(base.substringAfter('-')); if (a > b) throw InputError("In “$p” the first is after the last."); a..b }; '/' in p -> n(base)..range.last; else -> n(base).let { it..it } }
            r step step
        }.map { if (i == 4 && it == 7) 0 else it }.toSet()
    }
    fun matches(t: LocalDateTime): Boolean = t.minute in sets[0] && t.hour in sets[1] && day(t)
    /** If both the day and the weekday are given, either will do. That is how cron has always worked. */
    private fun day(t: LocalDateTime): Boolean {
        if (t.monthValue !in sets[3]) return false
        val d = t.dayOfMonth in sets[2]; val w = t.dayOfWeek.value % 7 in sets[4]
        return if (!open[2] && !open[4]) d || w else d && w
    }
    /** The next times, on a clock that never changes for summer. Empty if there are none in the next 8 years, as for 31 February. */
    fun next(after: LocalDateTime, count: Int): List<LocalDateTime> {
        val out = mutableListOf<LocalDateTime>(); var t = after.withSecond(0).withNano(0).plusMinutes(1); val end = after.plusYears(8)
        while (out.size < count && t < end) t = when { !day(t) -> t.toLocalDate().plusDays(1).atStartOfDay(); t.hour !in sets[1] -> t.withMinute(0).plusHours(1); t.minute !in sets[0] -> t.plusMinutes(1); else -> { out += t; t.plusMinutes(1) } }
        return out
    }
    val either get() = !open[2] && !open[4]
    fun describe(): String {
        fun two(n: Int) = "%02d".format(n)
        val (m, h, d, mo, w) = sets
        val time = when { m.size == 1 && h.size == 24 -> "at ${m.first()} minutes past every hour"; m.size == 60 && h.size == 24 -> "every minute"; m.size == 60 -> "every minute of hour " + few(h.sorted().map(::two)); m.size * h.size <= 6 -> "at " + few(h.sorted().flatMap { a -> m.sorted().map { "${two(a)}:${two(it)}" } })
            else -> "at minutes ${few(m.sorted().map { "$it" })}" + if (h.size == 24) " of every hour" else " of hours ${few(h.sorted().map(::two))}" }
        val days = if (open[2] && d.size == 31) null else "on day ${few(d.sorted().map { "$it" })} of the month"
        val week = if (w.size == 7) null else "on " + few(listOf(1, 2, 3, 4, 5, 6, 0).filter { it in w }.map { DayOfWeek.of(if (it == 0) 7 else it).name.lowercase().replaceFirstChar(Char::uppercase) })
        val months = if (mo.size == 12) null else "in " + few(mo.sorted().map { java.time.Month.of(it).name.lowercase().replaceFirstChar(Char::uppercase) })
        return (listOf(time) + listOfNotNull(listOfNotNull(days, week).joinToString(if (either) ", and also " else " when it is also ").ifEmpty { null }, months)).joinToString(", ").replaceFirstChar(Char::uppercase) + "."
    }
    private fun few(l: List<String>) = if (l.size == 1) l[0] else l.dropLast(1).joinToString(", ") + " and " + l.last()
    private data class Part(val name: String, val range: IntRange, val words: List<String>)
    companion object {
        private val PARTS = listOf(Part("minute", 0..59, emptyList()), Part("hour", 0..23, emptyList()), Part("day of the month", 1..31, emptyList()), Part("month", 1..12, listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")), Part("weekday", 0..7, listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")))
        private val MACROS = mapOf("@hourly" to "0 * * * *", "@daily" to "0 0 * * *", "@midnight" to "0 0 * * *", "@weekly" to "0 0 * * 0", "@monthly" to "0 0 1 * *", "@yearly" to "0 0 1 1 *", "@annually" to "0 0 1 1 *")
    }
}
