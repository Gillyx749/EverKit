package app.everkit.core

import kotlinx.serialization.json.*
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.common.ScalarStyle
import org.snakeyaml.engine.v2.events.ScalarEvent
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import org.snakeyaml.engine.v2.exceptions.YamlEngineException
import org.tomlj.Toml
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader

/** What was found in a configuration file. [json] is the same data as JSON, where that makes sense. */
data class ConfigCheck(val says: String, val notes: List<String>, val json: String?)

/** Checks the text of a configuration file. Faults are an [InputError] that names the line. Nothing in a file is ever run or fetched. */
enum class ConfigKind(val title: String, val ends: List<String>) {
    YAML("YAML", listOf("yml", "yaml")) { override fun read(text: String) = yaml(text) },
    TOML("TOML", listOf("toml")) { override fun read(text: String) = toml(text) },
    INI("INI or CONF", listOf("ini", "conf", "cfg")) { override fun read(text: String) = ini(text) },
    ENV("ENV", listOf("env")) { override fun read(text: String) = env(text) },
    XML("XML", listOf("xml")) { override fun read(text: String) = xml(text) };
    protected abstract fun read(text: String): ConfigCheck
    fun check(text: String): ConfigCheck {
        if (text.isBlank()) throw InputError("There is nothing here yet.")
        return read(text.removePrefix("\uFEFF"))
    }
    companion object {
        private fun yaml(text: String): ConfigCheck {
            val notes = mutableListOf<String>(); val s = LoadSettings.builder().setAllowDuplicateKeys(false).build()
            fun shown(l: List<Int>) = "line " + l.take(5).joinToString(", ") + if (l.size > 5) " and ${l.size - 5} more" else ""
            try {
                val words = mutableListOf<Int>(); val zeros = mutableListOf<Int>(); val times = mutableListOf<Int>()
                for (e in Parse(s).parseString(text)) if (e is ScalarEvent && e.scalarStyle == ScalarStyle.PLAIN) { val l = e.startMark.get().line + 1; if (WORDS.matches(e.value)) words += l; if (ZERO.matches(e.value)) zeros += l; if (TIME.matches(e.value)) times += l }
                if (words.isNotEmpty()) notes += "Some programs read yes, no, on and off as true and false. Put quotes round them if you mean the words: ${shown(words)}."
                if (zeros.isNotEmpty()) notes += "Some programs read a number that starts with 0 as octal. Put quotes round it if every digit matters: ${shown(zeros)}."
                if (times.isNotEmpty()) notes += "Older programs read digits with a colon, such as 22:22, as one number. Put quotes round them: ${shown(times)}."
                val docs = Load(s).loadAllFromString(text).map { json(it, notes, 0) }
                return ConfigCheck(if (docs.size == 1) "No faults found." else "No faults found. There are ${docs.size} documents in it.", notes.distinct(), JsonText((if (docs.size == 1) docs[0] else JsonArray(docs)).toString()).pretty())
            } catch (e: MarkedYamlEngineException) {
                val m = e.problemMark.orElse(e.contextMark.orElse(null)); val line = m?.let { text.lines().getOrNull(it.line) }.orEmpty()
                val why = if (line.takeWhile { it == ' ' || it == '\t' }.contains('\t')) "there is a tab at the start of the line. YAML only allows spaces there" else (e.problem ?: e.message.orEmpty()).trim().trimEnd('.')
                throw InputError((if (m != null) "Line ${m.line + 1}, letter ${m.column + 1}: " else "") + why + ".")
            } catch (e: YamlEngineException) { throw InputError("This is not YAML that can be read: ${e.message?.lineSequence()?.first()}") } catch (e: StackOverflowError) { throw InputError("This is nested too deeply.") }
        }
        private fun json(v: Any?, notes: MutableList<String>, depth: Int): JsonElement {
            if (depth > 100) throw InputError("This is nested too deeply, or part of it contains itself.")
            return when (v) {
                null -> JsonNull; is Boolean -> JsonPrimitive(v)
                is Double -> if (v.isFinite()) JsonPrimitive(v) else { notes += "JSON has no infinity or “not a number”, so they became text."; JsonPrimitive("$v") }
                is Number -> JsonPrimitive(v)
                is Map<*, *> -> JsonObject(LinkedHashMap<String, JsonElement>().apply { for ((k, x) in v) { if (k !is String) notes += "Names in JSON are always text, so names such as $k became text."; if (put("$k", json(x, notes, depth + 1)) != null) throw InputError("Two names become the same text in JSON: $k.") } })
                is Iterable<*> -> JsonArray(v.map { json(it, notes, depth + 1) })
                is ByteArray -> JsonPrimitive(java.util.Base64.getEncoder().encodeToString(v)).also { notes += "Binary data became Base64." }
                else -> JsonPrimitive("$v")
            }
        }
        private fun toml(text: String): ConfigCheck {
            val r = try { Toml.parse(text) } catch (e: StackOverflowError) { throw InputError("This is nested too deeply.") }
            r.errors().firstOrNull()?.let { e -> throw InputError("Line ${e.position().line()}, letter ${e.position().column()}: ${e.message?.replace(QUOTES, "text in quotes")?.trimEnd('.')}." + if (r.errors().size > 1) " There may be more after it." else "") }
            return ConfigCheck("No faults found.", emptyList(), runCatching { JsonText(r.toJson()).pretty() }.getOrNull())
        }
        private fun ini(text: String): ConfigCheck {
            val all = linkedMapOf<String, MutableMap<String, JsonElement>>(); var name = ""; val notes = mutableListOf<String>(); val seen = mutableSetOf<String>(); var last: String? = null
            text.lines().forEachIndexed { i, raw ->
                val l = raw.trim(); val at = "Line ${i + 1}: "
                when {
                    l.isEmpty() -> last = null
                    l[0] == ';' || l[0] == '#' -> {}
                    l[0] == '[' -> { if (!l.substringBefore(" ;").substringBefore(" #").trim().endsWith("]")) throw InputError(at + "the heading has no closing ]."); name = l.drop(1).substringBeforeLast(']').trim(); if (name.isEmpty()) throw InputError(at + "the heading is empty."); if (!seen.add(name)) notes += at + "[$name] is there twice. Most programs join them, but some keep only one."; last = null }
                    // An indented line carries on the one before it.
                    raw[0].isWhitespace() && last != null -> all.getValue(name).let { s -> s[last!!] = JsonPrimitive(s.getValue(last!!).jsonPrimitive.content + "\n" + l) }
                    else -> {
                        val k = l.indexOfFirst { it == '=' || it == ':' }
                        if (k < 0) throw InputError(at + "there is no = in “${l.take(40)}”."); if (k == 0) throw InputError(at + "there is no name before the ${l[0]}.")
                        val key = l.take(k).trim(); if (all.getOrPut(name) { linkedMapOf() }.put(key, JsonPrimitive(l.drop(k + 1).trim())) != null) notes += at + "$key is set twice under ${if (name.isEmpty()) "the top" else "[$name]"}."; last = key
                    }
                }
            }
            val out = JsonObject(all[""].orEmpty() + all.filterKeys { it.isNotEmpty() }.mapValues { JsonObject(it.value) })
            return ConfigCheck("No faults found.", notes + "There is no one standard for these files, so the program that reads it has the last word.", JsonText(out.toString()).pretty())
        }
        private fun env(text: String): ConfigCheck {
            val all = linkedMapOf<String, JsonElement>(); val notes = mutableListOf<String>()
            text.lines().forEachIndexed { i, raw ->
                val l = raw.trim().removePrefix("export "); val at = "Line ${i + 1}: "
                if (l.isEmpty() || l[0] == '#') return@forEachIndexed
                val key = l.substringBefore('=', "").ifEmpty { throw InputError(at + "it should look like NAME=value.") }; val v = l.substringAfter('=')
                if (key != key.trimEnd() || v != v.trimStart()) throw InputError(at + "there should be no space next to the =.")
                if (!Regex("[A-Za-z_][A-Za-z0-9_]*").matches(key)) throw InputError(at + "“$key” is not a name that can be used. Use letters, digits and _, and do not start with a digit.")
                val q = v.firstOrNull()?.takeIf { it == '"' || it == '\'' }; val end = if (q != null) (1 until v.length).firstOrNull { v[it] == q && (q == '\'' || v[it - 1] != '\\') } else null
                if (q != null && end == null) throw InputError(at + "the quote that opens is not closed.")
                if (q == null && Regex("\\S\\s+[^\\s#]").containsMatchIn(v.replace(Regex("\\s+#.*"), ""))) notes += at + "the value has spaces and no quotes. A shell would stop at the first one."
                if (all.put(key, JsonPrimitive(if (end != null) v.substring(1, end) else v.replace(Regex("\\s+#.*"), ""))) != null) notes += at + "$key is set twice. The last one usually wins."
            }
            return ConfigCheck("No faults found in ${all.size} ${if (all.size == 1) "setting" else "settings"}.", notes, JsonText(JsonObject(all).toString()).pretty())
        }
        private fun xml(text: String): ConfigCheck {
            // These can pull in other files or grow without end, and settings files have no need of them.
            if ("<!DOCTYPE" in text || "<!ENTITY" in text) throw InputError("This has a DOCTYPE, which can pull in other files, so EverKit does not read it. Take that part out to check the rest.")
            var n = 0; var root = ""
            try {
                val p = javax.xml.parsers.SAXParserFactory.newInstance().newSAXParser().xmlReader
                val h = object : DefaultHandler() {
                    override fun startElement(uri: String?, local: String?, q: String?, a: org.xml.sax.Attributes?) { if (n++ == 0) root = q?.ifEmpty { null } ?: local.orEmpty() }
                    override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
                    override fun fatalError(e: SAXParseException) = throw e
                }
                p.contentHandler = h; p.errorHandler = h; p.entityResolver = h; p.parse(InputSource(StringReader(text)))
            } catch (e: SAXParseException) { throw InputError("Line ${e.lineNumber}, letter ${maxOf(1, e.columnNumber)}: ${e.message?.substringAfter("): ")?.replace(Regex("^At line \\d+, column \\d+: "), "")?.trimEnd('.')}.") } catch (e: org.xml.sax.SAXException) { throw InputError("This is not XML that can be read: ${e.message}") }
            return ConfigCheck("No faults found. The outermost part is <$root>, and there ${if (n == 1) "is 1 element" else "are $n elements"}.", emptyList(), null)
        }
        /** The way the TOML reader lists the four kinds of quote marks. */
        private val QUOTES = Regex("', \", ''', \"\"\"")
        private val WORDS = Regex("(?i)y|n|yes|no|on|off"); private val ZERO = Regex("[-+]?0[0-9]+"); private val TIME = Regex("[-+]?[0-9]+(:[0-5]?[0-9])+")

        /** JSON written as YAML. Anything that some program might take for a number, a date or true is put in quotes. */
        fun toYaml(text: String): String {
            JsonText(text).let { it.small(); it.repeats.firstOrNull()?.let { r -> throw InputError("“$r” is there twice in one object, and YAML does not allow that.") } }
            val out = StringBuilder()
            fun word(s: String) = if (Regex("[A-Za-z_/][A-Za-z0-9_./-]*( [A-Za-z0-9_./-]+)*").matches(s) && !Regex("(?i)y|n|yes|no|on|off|true|false|null").matches(s)) s else JsonPrimitive(s).toString()
            fun put(e: JsonElement, pad: String, after: String) {
                when {
                    e is JsonObject && e.isNotEmpty() -> { var first = true; if (after == ":") out.append('\n'); for ((k, v) in e) { out.append(if (first && after == "-") " " else pad).append(word(k)).append(':'); first = false; put(v, "$pad  ", ":") } }
                    e is JsonArray && e.isNotEmpty() -> { var first = true; if (after == ":") out.append('\n'); for (v in e) { out.append(if (first && after == "-") " " else pad).append('-'); first = false; put(v, "$pad  ", "-") } }
                    else -> out.append(if (after.isEmpty()) "" else " ").append(if (e is JsonPrimitive && e.isString) word(e.content) else e.toString()).append('\n')
                }
            }
            put(Json.parseToJsonElement(text.removePrefix("\uFEFF")), "", ""); return out.toString()
        }
    }
}
