package app.everkit.core

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64

/** Something typed or pasted that cannot be used, in words for the user. */
class InputError(message: String) : IllegalArgumentException(message)

/** Ways of writing text with fewer kinds of letter. */
enum class Coding(val title: String, val about: String) {
    BASE64("Base64", "Letters, digits, + and /. Used in email, web pages and keys."),
    BASE64URL("Base64 for links", "The same, with - and _ so that it fits in a web address."),
    HEX("Hex", "Two hexadecimal digits for each byte."),
    BINARY("Binary", "Eight bits for each byte."),
    URL("Web address", "Percent signs, as in %20 for a space."),
    HTML("HTML", "&amp; and the like, so that text shows as it is on a web page."),
    CODEPOINTS("Unicode numbers", "The number of every character, such as U+00E9."),
    ESCAPES("JSON or code", "Backslashes, as in \\n for a new line and \\u00e9.");

    fun encode(text: String): String = when (this) {
        BASE64 -> Base64.getEncoder().encodeToString(text.toByteArray())
        BASE64URL -> Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray())
        HEX -> text.toByteArray().joinToString(" ") { "%02x".format(it) }
        BINARY -> text.toByteArray().joinToString(" ") { (it.toInt() and 255).toString(2).padStart(8, '0') }
        URL -> buildString { text.toByteArray().forEach { b -> val c = (b.toInt() and 255).toChar(); if (c < '\u0080' && (c.isLetterOrDigit() || c in "-._~")) append(c) else append("%%%02X".format(b)) } }
        HTML -> buildString { text.forEach { c -> append(when (c) { '&' -> "&amp;"; '<' -> "&lt;"; '>' -> "&gt;"; '"' -> "&quot;"; '\'' -> "&#39;"; else -> c }) } }
        CODEPOINTS -> text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }
        ESCAPES -> buildString { text.forEach { c -> when { c == '\n' -> append("\\n"); c == '\r' -> append("\\r"); c == '\t' -> append("\\t"); c == '"' || c == '\\' -> append('\\').append(c); c < ' ' || c > '~' -> append("\\u%04x".format(c.code)); else -> append(c) } } }
    }

    /** Throws [InputError] saying what is wrong. Nothing is guessed or left out. */
    fun decode(text: String): String = when (this) {
        BASE64, BASE64URL -> {
            val t = text.filterNot { it.isWhitespace() }.replace('-', '+').replace('_', '/').trimEnd('=')
            t.firstOrNull { !(it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/') }?.let { throw InputError("“$it” is not used in Base64.") }
            if (t.length % 4 == 1) throw InputError("This is cut short. A piece of Base64 cannot be ${t.length} letters long.")
            words(try { Base64.getDecoder().decode(t) } catch (e: IllegalArgumentException) { throw InputError("This is not Base64.") })
        }
        HEX -> {
            val t = text.replace(Regex("0[xX]|\\\\x|[\\s:,;-]"), "")
            t.firstOrNull { it.digitToIntOrNull(16) == null }?.let { throw InputError("“$it” is not a hexadecimal digit.") }
            if (t.length % 2 != 0) throw InputError("There is an odd number of digits, so one is missing.")
            words(ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        }
        BINARY -> {
            val t = text.filterNot { it.isWhitespace() }
            t.firstOrNull { it != '0' && it != '1' }?.let { throw InputError("“$it” is not 0 or 1.") }
            if (t.length % 8 != 0) throw InputError("Each byte needs 8 digits, and ${t.length % 8} are left over.")
            words(ByteArray(t.length / 8) { t.substring(it * 8, it * 8 + 8).toInt(2).toByte() })
        }
        URL -> {
            val out = java.io.ByteArrayOutputStream(); var i = 0
            while (i < text.length) {
                if (text[i] == '%') {
                    val n = text.drop(i + 1).take(2).takeIf { it.length == 2 }?.toIntOrNull(16)?.takeIf { text[i + 1].digitToIntOrNull(16) != null } ?: throw InputError("The % at letter ${i + 1} needs two hexadecimal digits after it.")
                    out.write(n); i += 3
                } else { val p = text.codePointAt(i); out.write(String(Character.toChars(p)).toByteArray()); i += Character.charCount(p) }
            }
            words(out.toByteArray())
        }
        HTML -> Regex("&(#[xX][0-9a-fA-F]+|#\\d+|[a-zA-Z]+\\d*);").replace(text) { m ->
            val n = m.groupValues[1]
            val point = if (n.startsWith("#x", true)) n.drop(2).toIntOrNull(16) else if (n.startsWith("#")) n.drop(1).toIntOrNull() else NAMES[n]
            if (point != null && Character.isValidCodePoint(point) && point !in 0xD800..0xDFFF) String(Character.toChars(point)) else m.value // a name it does not know stays as written
        }
        CODEPOINTS -> text.trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.joinToString("") { w ->
            val p = w.replace(Regex("^(U\\+|0x|\\\\u)", RegexOption.IGNORE_CASE), "").toIntOrNull(16)
            if (p == null || !Character.isValidCodePoint(p) || p in 0xD800..0xDFFF) throw InputError("“$w” is not the number of a character.") else String(Character.toChars(p))
        }
        ESCAPES -> {
            val out = StringBuilder(); var i = 0
            while (i < text.length) {
                if (text[i] != '\\') { out.append(text[i++]); continue }
                when (val c = text.getOrNull(i + 1)) {
                    'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t'); 'b' -> out.append('\b'); 'f' -> out.append('\u000C'); '"', '\\', '/', '\'' -> out.append(c)
                    'u' -> { out.append((text.drop(i + 2).take(4).takeIf { h -> h.length == 4 && h.all { it.digitToIntOrNull(16) != null } }?.toInt(16) ?: throw InputError("The \\u at letter ${i + 1} needs four hexadecimal digits.")).toChar()); i += 4 }
                    else -> throw InputError("The \\ at letter ${i + 1} is not followed by anything it can stand for.")
                }
                i += 2
            }
            out.toString()
        }
    }
    private fun words(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
    } catch (e: java.nio.charset.CharacterCodingException) { throw InputError("It decodes to ${b.size} bytes that are not text. In hex they start ${b.take(16).joinToString(" ") { "%02x".format(it) }}") }

    companion object { private val NAMES = mapOf("amp" to 38, "lt" to 60, "gt" to 62, "quot" to 34, "apos" to 39, "nbsp" to 160, "copy" to 169, "reg" to 174, "deg" to 176, "plusmn" to 177, "micro" to 181, "middot" to 183, "times" to 215, "divide" to 247, "eacute" to 233, "egrave" to 232, "agrave" to 224, "ccedil" to 231, "uuml" to 252, "ouml" to 246, "auml" to 228, "ntilde" to 241, "ndash" to 8211, "mdash" to 8212, "lsquo" to 8216, "rsquo" to 8217, "ldquo" to 8220, "rdquo" to 8221, "bull" to 8226, "hellip" to 8230, "euro" to 8364, "trade" to 8482, "larr" to 8592, "rarr" to 8594) }
}

/** Changes to a block of text, line by line. */
enum class LineTool(val title: String, private val work: (List<String>) -> List<String>) {
    SORT("Sort", { l -> l.sortedWith(String.CASE_INSENSITIVE_ORDER.then(naturalOrder())) }),
    SORT_NUMBERS("Sort by number", { l -> l.sortedBy { Regex("-?\\d+(\\.\\d+)?").find(it)?.value?.toBigDecimal() ?: java.math.BigDecimal("1e999") } }),
    REVERSE("Reverse", { it.reversed() }),
    UNIQUE("Remove repeats", { it.distinct() }),
    COUNT("Count repeats", { l -> l.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { "${it.value}\t${it.key}" } }),
    EMPTY("Remove empty lines", { l -> l.filter { it.isNotBlank() } }),
    TRIM("Trim spaces", { l -> l.map { it.trim() } }),
    SPACES("Single spaces", { l -> l.map { it.replace(Regex("[ \\t]+"), " ") } }),
    NUMBER("Number lines", { l -> l.mapIndexed { i, s -> "${i + 1}. $s" } }),
    JOIN("Join into one line", { l -> listOf(l.joinToString(" ") { it.trim() }.trim()) }),
    UPPER("CAPITALS", { l -> l.map { it.uppercase() } }),
    LOWER("small letters", { l -> l.map { it.lowercase() } });
    fun run(text: String): String {
        val end = if (text.endsWith("\n")) "\n" else ""
        return work(text.removeSuffix("\n").removeSuffix("\r").lines()).joinToString("\n") + end
    }
}
data class TextCount(val letters: Int, val noSpaces: Int, val words: Int, val lines: Int, val bytes: Int)
fun countText(t: String): TextCount = TextCount(t.codePointCount(0, t.length), t.codePoints().filter { !Character.isWhitespace(it) }.count().toInt(), Regex("\\S+").findAll(t).count(), if (t.isEmpty()) 0 else t.removeSuffix("\n").count { it == '\n' } + 1, t.toByteArray().size)

/** One line of a comparison. [left] and [right] are line numbers from 1, or null where the line is only on the other side. */
data class DiffLine(val text: String, val left: Int?, val right: Int?)
object Diff {
    private const val MOST = 3000
    /** The shortest list of lines taken out and put in (Myers, 1986). Throws [InputError] if the texts have too little in common to compare. */
    fun lines(a: List<String>, b: List<String>, same: (String) -> String = { it }): List<DiffLine> {
        val x = a.map(same); val y = b.map(same)
        var start = 0; while (start < x.size && start < y.size && x[start] == y[start]) start++
        var end = 0; while (end < x.size - start && end < y.size - start && x[x.size - 1 - end] == y[y.size - 1 - end]) end++
        val n = x.size - start - end; val m = y.size - start - end
        val v = IntArray(2 * MOST + 3); val off = MOST + 1
        val trace = ArrayList<IntArray>(); var found = -1
        search@ for (d in 0..minOf(MOST, n + m)) {
            trace += v.copyOfRange(off - d - 1, off + d + 2)
            for (k in -d..d step 2) {
                var i = if (k == -d || k != d && v[off + k - 1] < v[off + k + 1]) v[off + k + 1] else v[off + k - 1] + 1
                var j = i - k
                while (i < n && j < m && x[start + i] == y[start + j]) { i++; j++ }
                v[off + k] = i
                if (i >= n && j >= m) { found = d; break@search }
            }
        }
        if (found < 0) throw InputError("These differ in more than $MOST lines, which is too many to line up.")
        val out = ArrayList<DiffLine>()
        fun both(i: Int, j: Int) = DiffLine(b[start + j], start + i + 1, start + j + 1)
        var i = n; var j = m
        for (d in found downTo 1) {
            val t = trace[d]; fun at(k: Int) = t[k + d + 1]
            val k = i - j
            val before = if (k == -d || k != d && at(k - 1) < at(k + 1)) k + 1 else k - 1
            val pi = at(before); val pj = pi - before
            while (i > pi && j > pj) { i--; j--; out += both(i, j) }
            if (before == k + 1) { j--; out += DiffLine(b[start + j], null, start + j + 1) } else { i--; out += DiffLine(a[start + i], start + i + 1, null) }
        }
        while (i > 0 && j > 0) { i--; j--; out += both(i, j) }
        return (0 until start).map { DiffLine(b[it], it + 1, it + 1) } + out.asReversed() + (0 until end).map { val p = x.size - end + it; val q = y.size - end + it; DiffLine(b[q], p + 1, q + 1) }
    }
    /** As patch files show it, with [around] unchanged lines beside each change. */
    fun show(d: List<DiffLine>, around: Int = 3): String {
        val keep = BooleanArray(d.size)
        d.forEachIndexed { i, l -> if (l.left == null || l.right == null) for (k in maxOf(0, i - around)..minOf(d.size - 1, i + around)) keep[k] = true }
        return buildString { d.forEachIndexed { i, l -> if (keep[i]) { if (i > 0 && !keep[i - 1]) append("…\n"); append(if (l.left == null) "+ " else if (l.right == null) "- " else "  ").append(l.text).append('\n') } } }.trimEnd('\n')
    }
}

data class RegexMatch(val start: Int, val end: Int, val text: String, val groups: List<String?>)
data class RegexResult(val matches: List<RegexMatch>, /** True if there were more than are listed. */ val more: Boolean, val replaced: String?)
object RegexTool {
    const val MOST = 500
    /** Can run for ever on some patterns, so the app does this in a process it can stop. */
    fun run(pattern: String, ignoreCase: Boolean, lines: Boolean, dots: Boolean, text: String, replacement: String?): RegexResult {
        val flags = (if (ignoreCase) java.util.regex.Pattern.CASE_INSENSITIVE or java.util.regex.Pattern.UNICODE_CASE else 0) or (if (lines) java.util.regex.Pattern.MULTILINE else 0) or if (dots) java.util.regex.Pattern.DOTALL else 0
        val p = try { java.util.regex.Pattern.compile(pattern, flags) } catch (e: java.util.regex.PatternSyntaxException) { throw InputError((e.description ?: "This pattern has a fault") + if (e.index >= 0) ", near letter ${e.index + 1}." else ".") }
        val m = p.matcher(text); val out = mutableListOf<RegexMatch>(); var more = false
        while (m.find()) { if (out.size == MOST) { more = true; break }; out += RegexMatch(m.start(), m.end(), m.group(), (1..m.groupCount()).map { m.group(it) }) }
        val r = if (replacement == null) null else try { p.matcher(text).replaceAll(replacement) } catch (e: RuntimeException) { throw InputError("The replacement has a fault. \$1 stands for the first group, and a plain dollar sign is written \\$.") }
        return RegexResult(out, more, r)
    }
}
