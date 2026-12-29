package app.everkit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

data class Note(
    val id: String,
    val title: String,
    val body: String,
    val tags: List<String> = emptyList(),
    val created: Instant,
    val updated: Instant,
    val revision: Int = 1,
    val trashedAt: Instant? = null,
    val trashedFrom: String? = null,
    /** Vault paths of attached files. */
    val attachments: List<String> = emptyList(),
    /** IDs of linked notes and to-dos. */
    val links: List<String> = emptyList(),
    /** False when the ID is worked out from the file's path because the file does not carry one yet. */
    val stored: Boolean = true,
    /** Front matter lines EverKit does not understand. Kept exactly as found. */
    val extra: List<String> = emptyList(),
)

/** What a Markdown file says about itself. Missing fields stay null so the caller can choose defaults. */
data class ParsedNote(
    val id: String?, val title: String?, val body: String, val tags: List<String>,
    val created: Instant?, val updated: Instant?, val revision: Int?,
    val trashedAt: Instant?, val trashedFrom: String?, val extra: List<String>,
    val attachments: List<String> = emptyList(), val links: List<String> = emptyList(),
)

/** Notes are Markdown files with a short YAML header that any text editor can open. */
object NoteFormat {
    private const val FENCE = "---"
    private const val MARKER = "everkit: note/1"

    fun write(n: Note): String = buildString {
        appendLine(FENCE)
        appendLine(MARKER)
        appendLine("id: ${n.id}")
        appendLine("title: ${JsonPrimitive(n.title)}")
        appendLine("created: ${n.created}")
        appendLine("updated: ${n.updated}")
        appendLine("revision: ${n.revision}")
        appendLine("tags: ${JsonArray(n.tags.map(::JsonPrimitive))}")
        if (n.attachments.isNotEmpty()) appendLine("attachments: ${JsonArray(n.attachments.map(::JsonPrimitive))}")
        if (n.links.isNotEmpty()) appendLine("links: ${JsonArray(n.links.map(::JsonPrimitive))}")
        n.trashedAt?.let { appendLine("trashed: $it") }
        n.trashedFrom?.let { appendLine("trashedFrom: ${JsonPrimitive(it)}") }
        n.extra.forEach { appendLine(it) }
        appendLine(FENCE)
        append(n.body)
    }

    fun parse(raw: String): ParsedNote {
        val text = raw.removePrefix("\uFEFF")
        val header = splitHeader(text)
            ?: return ParsedNote(null, null, text, emptyList(), null, null, null, null, null, emptyList())
        val (lines, body) = header
        val ours = lines.any { it == MARKER }
        var id: String? = null; var title: String? = null; var tags = emptyList<String>()
        var created: Instant? = null; var updated: Instant? = null; var revision: Int? = null
        var trashed: Instant? = null; var from: String? = null
        var attachments = emptyList<String>(); var links = emptyList<String>()
        val extra = mutableListOf<String>()
        for (line in lines) {
            val key = line.substringBefore(':', "")
            val value = line.substringAfter(':', "").trim()
            // Foreign files keep their whole header. Only a plain title is borrowed from it.
            val understood = when {
                line == MARKER -> true
                !ours -> { if (key == "title" && value.isNotEmpty()) title = scalar(value); false }
                key == "id" -> { id = value.takeIf(::isId); id != null }
                key == "title" -> { title = scalar(value); true }
                key == "created" -> { created = instant(value); created != null }
                key == "updated" -> { updated = instant(value); updated != null }
                key == "revision" -> { revision = value.toIntOrNull(); revision != null }
                key == "tags" -> { val t = list(value); if (t != null) tags = t; t != null }
                key == "attachments" -> { val a = list(value); if (a != null) attachments = a; a != null }
                key == "links" -> { val l = list(value); if (l != null) links = l; l != null }
                key == "trashed" -> { trashed = instant(value); trashed != null }
                key == "trashedFrom" -> { from = scalar(value); true }
                else -> false
            }
            // A foreign title moves to our own title line, so it must not be written twice.
            if (!understood && !(key == "title" && title != null)) extra += line
        }
        return ParsedNote(id, title, body, tags, created, updated, revision, trashed, from, extra, attachments, links)
    }

    private fun splitHeader(text: String): Pair<List<String>, String>? {
        if (!text.startsWith("$FENCE\n") && !text.startsWith("$FENCE\r\n")) return null
        var pos = text.indexOf('\n') + 1
        val lines = mutableListOf<String>()
        while (pos < text.length) {
            val end = text.indexOf('\n', pos)
            val line = (if (end < 0) text.substring(pos) else text.substring(pos, end)).removeSuffix("\r")
            pos = if (end < 0) text.length else end + 1
            if (line == FENCE) return lines to text.substring(pos)
            lines += line
        }
        return null // never closed, so it is just text
    }

    private val ID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    fun isId(s: String) = ID.matches(s)
    private fun instant(s: String) = runCatching { Instant.parse(s) }.getOrNull()
    private fun scalar(s: String): String =
        if (s.startsWith("\"")) runCatching { Json.parseToJsonElement(s).jsonPrimitive.content }.getOrDefault(s)
        else s.removeSurrounding("'")
    private fun list(s: String): List<String>? =
        runCatching { Json.parseToJsonElement(s).jsonArray.map { it.jsonPrimitive.content } }.getOrNull()
}
