package app.everkit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate

data class Source(val title: String, val by: String, val url: String, /** When it was read for this article. */ val seen: LocalDate)
data class Result(val label: String, val expression: String, val unit: String)
internal fun written(v: Double, unit: String) = if (unit == "$") Quantity.money(v) else if (unit == "%") Quantity.show(v) + "%" else "${Quantity.show(v)} $unit".trim()
data class Variable(val symbol: String, val name: String, val unit: String, val min: Double?, val max: Double? = null, /** Only whole numbers make sense. */ val whole: Boolean = false, /** Picked from these instead of typed. */ val choices: List<Pair<String, Double>> = emptyList())
/** A formula that can be worked out on the page. [example] and [expected] are checked by the automated tests. */
data class Formula(val id: String, val title: String, val expression: String, val result: String, val unit: String, val variables: List<Variable>, val example: Map<String, Double>, val expected: Double,
    /** Further answers from the same numbers. */ val more: List<Result> = emptyList()) {
    /** Every answer with its label, ready to show. */
    fun answers(values: Map<String, Double>): List<Pair<String, String>> {
        val first = solve(values)
        return (listOf(result to first) + more.map { it.label to Expression(it.expression).evaluate(values) }).zip(listOf(unit) + more.map { it.unit }) { (l, v), u -> l to written(v, u) }
    }
    /** Throws [ExpressionError] saying what is wrong. */
    fun solve(values: Map<String, Double>): Double {
        for (v in variables) {
            val x = values[v.symbol] ?: throw ExpressionError("${v.name} is missing.")
            if (v.min != null && x < v.min) throw ExpressionError("${v.name} cannot be less than ${Quantity.show(v.min)}.")
            if (v.max != null && x > v.max) throw ExpressionError("${v.name} cannot be more than ${Quantity.show(v.max)}.")
            if (v.whole && x % 1.0 != 0.0) throw ExpressionError("${v.name} has to be a whole number.")
        }
        return Expression(expression).evaluate(values)
    }
}
/** A built-in article. It cannot be edited: the owner's copies and notes are ordinary notes in the vault. */
data class Article(
    val id: String, val pack: String, val title: String, val also: List<String>, val revision: Int, val applies: String?, val body: String,
    val formulas: List<Formula>, val see: List<String>, val sources: List<Source>, /** One line on what it is for. */ val about: String = "",
) {
    val hasTable get() = Regex("(?m)^\\|").containsMatchIn(body)
    val hasCommands get() = Regex("(?m)^```").containsMatchIn(body)
    fun matches(words: List<String>) = words.all { w -> title.contains(w, true) || about.contains(w, true) || also.any { it.contains(w, true) } || pack.contains(w, true) || body.contains(w, true) || formulas.any { it.title.contains(w, true) } }
}
data class Answer(val text: String, val next: String)
/** One question in a troubleshooting guide, or an ending if it has no answers. */
data class Step(val id: String, val text: String, val why: String?, val answers: List<Answer>)
data class Guide(val id: String, val pack: String, val title: String, val also: List<String>, val revision: Int, val start: String, val steps: Map<String, Step>, val sources: List<Source>, val about: String = "") {
    fun matches(words: List<String>) = words.all { w -> title.contains(w, true) || about.contains(w, true) || also.any { it.contains(w, true) } }
    /** Problems that would strand someone part way: a missing step, a step nothing leads to, or a circle. */
    fun faults(): List<String> = buildList {
        val seen = mutableSetOf<String>()
        fun walk(id: String, path: List<String>) {
            if (id in path) { add("$id leads back to itself"); return }
            val s = steps[id] ?: run { add("$id does not exist"); return }
            if (!seen.add(id)) return
            s.answers.forEach { walk(it.next, path + id) }
        }
        walk(start, emptyList())
        (steps.keys - seen).forEach { add("nothing leads to $it") }
    }
}

/** The built-in library. It is part of the app and is never written to the vault. */
object Knowledge {
    /** Marks an ID as built in, so links in the vault can point at it. */
    const val PREFIX = "kit:"
    /** Where the owner's own articles are kept. They are notes in every other way. */
    const val FOLDER = "Notes/Knowledge"
    private const val BASED_ON = "basedOn: "
    private const val ROOT = "/knowledge"

    private fun text(path: String) = (Knowledge::class.java.getResourceAsStream("$ROOT/$path") ?: error("Missing $path")).use { it.readBytes().decodeToString() }
    private val files by lazy { text("index.txt").lines().filter { it.isNotBlank() } }
    val articles: List<Article> by lazy { files.filter { it.endsWith(".md") }.map { readArticle(text(it)) } }
    val guides: List<Guide> by lazy { files.filter { it.endsWith(".json") }.map { readGuide(text(it)) } }
    private val byId by lazy { articles.associateBy { it.id } }
    private val guideById by lazy { guides.associateBy { it.id } }
    fun articleOf(id: String): Article? = byId[id]
    fun guideOf(id: String): Guide? = guideById[id]
    fun title(id: String): String? = byId[id]?.title ?: guideById[id]?.title

    /** Header line for the owner's copy of an article, so that it can say when the original has changed. */
    fun basedOn(a: Article) = "$BASED_ON${a.id}@${a.revision}"
    /** The article a note was copied from and its revision at the time, or null. */
    fun origin(n: Note): Pair<String, Int>? = n.extra.firstOrNull { it.startsWith(BASED_ON) }?.removePrefix(BASED_ON)?.trim()
        ?.let { it.substringBeforeLast('@') to (it.substringAfterLast('@').toIntOrNull() ?: 0) }

    /** The article as Markdown, with its sources, for the owner's copy. */
    fun asMarkdown(a: Article) = buildString {
        append(a.body.trim())
        if (a.formulas.isNotEmpty()) { append("\n\n## Formulas\n"); a.formulas.forEach { append("- ${it.title}: `${it.expression}` (${it.unit})\n") } }
        append("\n\n## Sources\n"); a.sources.forEach { append("- [${it.title}](${it.url}), ${it.by}, read ${it.seen}\n") }
    }.trim() + "\n"

    private fun list(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    internal fun readArticle(raw: String): Article {
        val lines = raw.replace("\r\n", "\n").split('\n')
        require(lines.first() == "---")
        val end = lines.drop(1).indexOf("---") + 1
        val head = lines.subList(1, end).map { it.substringBefore(':') to it.substringAfter(':').trim() }
        fun one(k: String) = head.firstOrNull { it.first == k }?.second
        fun all(k: String) = head.filter { it.first == k }.map { Json.parseToJsonElement(it.second).jsonObject }
        return Article(
            PREFIX + one("id")!!, one("pack")!!, one("title")!!, list(one("also").orEmpty()), one("revision")!!.toInt(), one("applies"), lines.drop(end + 1).joinToString("\n").trim(),
            all("formula").map { f ->
                Formula(f.s("id"), f.s("title"), f.s("expression"), f.s("result"), f.s("unit"),
                    f.getValue("variables").jsonArray.map { v -> v.jsonObject.let { Variable(it.s("symbol"), it.s("name"), it.s("unit"), it["min"]?.jsonPrimitive?.double, it["max"]?.jsonPrimitive?.double, it["whole"]?.jsonPrimitive?.content == "true") } },
                    f.getValue("example").jsonObject.mapValues { it.value.jsonPrimitive.double }, f.getValue("expected").jsonPrimitive.double)
            },
            list(one("see").orEmpty()).map { PREFIX + it }, all("source").map(::source), one("about").orEmpty())
    }
    private fun source(o: JsonObject) = Source(o.s("title"), o.s("by"), o.s("url"), LocalDate.parse(o.s("seen")))

    internal fun readGuide(raw: String): Guide {
        val o = Json.parseToJsonElement(raw).jsonObject
        return Guide(PREFIX + o.s("id"), o.s("pack"), o.s("title"), o.getValue("also").jsonArray.map { it.jsonPrimitive.content }, o.s("revision").toInt(), o.s("start"),
            o.getValue("steps").jsonObject.mapValues { (id, v) ->
                val s = v.jsonObject
                Step(id, s.s("text"), s["why"]?.jsonPrimitive?.contentOrNull, s["answers"]?.jsonObject.orEmpty().map { (t, n) -> Answer(t, n.jsonPrimitive.content) })
            }, o.getValue("sources").jsonArray.map { source(it.jsonObject) }, o.s("about"))
    }
}
