package app.everkit.core

/** The parts of Markdown EverKit can show. Anything else is shown as plain text, never dropped. */
sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Text(val text: String) : Block
    /** [mark] is "•" or a number. [done] is set for checklist lines. */
    data class Point(val depth: Int, val mark: String, val text: String, val done: Boolean? = null) : Block
    data class Code(val text: String) : Block
    data class Quote(val text: String) : Block
    data class Table(val head: List<String>, val rows: List<List<String>>) : Block
    data object Rule : Block
}

data class Span(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false, val link: String? = null)

object Markdown {
    private val HEADING = Regex("(#{1,6})\\s+(.+?)\\s*#*")
    private val POINT = Regex("(\\s*)([-*+]|\\d{1,9}[.)])\\s+(.*)")
    private val TASK = Regex("\\[([ xX])]\\s+(.*)")
    private val RULE = Regex("\\s*([-*_])(\\s*\\1){2,}\\s*")
    private val DIVIDER = Regex("\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*")

    fun parse(source: String): List<Block> {
        val lines = source.replace("\r\n", "\n").split('\n')
        val out = mutableListOf<Block>()
        val para = mutableListOf<String>()
        fun flush() { if (para.isNotEmpty()) { out += Block.Text(para.joinToString("\n")); para.clear() } }
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            val t = l.trim()
            when {
                t.startsWith("```") -> {
                    flush()
                    val end = (i + 1 until lines.size).firstOrNull { lines[it].trim().startsWith("```") } ?: lines.size
                    out += Block.Code(lines.subList(i + 1, end).joinToString("\n")); i = end
                }
                t.isEmpty() -> flush()
                RULE.matches(l) -> { flush(); out += Block.Rule }
                HEADING.matches(t) -> { flush(); HEADING.matchEntire(t)!!.destructured.let { (h, x) -> out += Block.Heading(h.length, x) } }
                t.startsWith(">") -> {
                    flush()
                    val q = lines.drop(i).takeWhile { it.trim().startsWith(">") }
                    out += Block.Quote(q.joinToString("\n") { it.trim().drop(1).trim() }); i += q.size - 1
                }
                '|' in l && i + 1 < lines.size && '|' in lines[i + 1] && DIVIDER.matches(lines[i + 1]) -> {
                    flush()
                    val head = cells(l)
                    val rows = lines.drop(i + 2).takeWhile { it.isNotBlank() && '|' in it }
                    val body = rows.map(::cells)
                    val width = maxOf(head.size, body.maxOfOrNull { it.size } ?: 0) // a row with extra cells still shows all of them
                    out += Block.Table(head + List(width - head.size) { "" }, body.map { c -> c + List(width - c.size) { "" } }); i += 1 + rows.size
                }
                POINT.matches(l) -> {
                    flush()
                    val (space, mark, text) = POINT.matchEntire(l)!!.destructured
                    val task = TASK.matchEntire(text)
                    out += Block.Point(space.replace("\t", "    ").length / 2, if (mark[0].isDigit()) mark.dropLast(1) + "." else "•", task?.groupValues?.get(2) ?: text, task?.let { it.groupValues[1] != " " })
                }
                else -> para += t
            }
            i++
        }
        flush()
        return out
    }

    private fun cells(line: String): List<String> =
        line.trim().removePrefix("|").removeSuffix("|").split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|") }

    /** The text without its marks, still line by line and with its bullets. */
    fun lines(text: String): String = text.lines().joinToString("\n") { l -> val bullet = Regex("^(\\s*)[-*+]\\s+(.*)").find(l); if (bullet != null) bullet.groupValues[1] + "• " + plain(bullet.groupValues[2]) else plain(l) }.replace(Regex("\n{3,}"), "\n\n").trim()

    /** Just the words, on one line, for previews. */
    fun plain(source: String): String = parse(source).mapNotNull { b ->
        when (b) {
            is Block.Heading -> b.text; is Block.Text -> b.text; is Block.Point -> b.text; is Block.Quote -> b.text; is Block.Code -> b.text
            is Block.Table -> (listOf(b.head) + b.rows).flatten().filter { it.isNotEmpty() }.joinToString(" "); Block.Rule -> null
        }
    }.joinToString(" ") { t -> spans(t).joinToString("") { it.text } }.replace(Regex("\\s+"), " ").trim()

    private val INLINE = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*|(?<![\\w*])\\*([^*\\s][^*]*?)\\*(?!\\w)|(?<!\\w)_([^_\\s][^_]*?)_(?!\\w)|\\[([^\\]]+)]\\(([^)\\s]+)\\)")

    fun spans(text: String): List<Span> = buildList {
        var at = 0
        for (m in INLINE.findAll(text)) {
            if (m.range.first > at) add(Span(text.substring(at, m.range.first)))
            val g = m.groups
            when {
                g[1] != null -> add(Span(g[1]!!.value, code = true))
                g[2] != null -> addAll(spans(g[2]!!.value).map { it.copy(bold = true) })
                g[3] != null -> add(Span(g[3]!!.value, italic = true))
                g[4] != null -> add(Span(g[4]!!.value, italic = true))
                else -> add(Span(g[5]!!.value, link = g[6]!!.value))
            }
            at = m.range.last + 1
        }
        if (at < text.length) add(Span(text.substring(at)))
    }
}
