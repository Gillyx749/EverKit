package app.everkit.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One thing to fill in. With [choices] it is picked from a list instead of typed. */
@Serializable
data class OwnInput(val symbol: String, val name: String, val unit: String = "", val value: Double = 0.0, val min: Double? = null, val max: Double? = null, val choices: List<Pick> = emptyList())
@Serializable
data class Pick(val name: String, val value: Double)
@Serializable
data class OwnResult(val name: String, val sum: String, val unit: String = "")

/** A calculator the owner made. It can only do sums, so one from somebody else is safe to open. */
@Serializable
data class OwnCalculator(val id: String, val name: String, val about: String = "", val inputs: List<OwnInput>, val results: List<OwnResult>) {
    val item get() = PREFIX + id
    /** Null if it is ready to use, or else the first thing to put right. */
    fun fault(): String? {
        if (name.isBlank()) return "Give the calculator a name."
        if (inputs.isEmpty()) return "Add something to fill in."
        if (results.isEmpty()) return "Add an answer."
        if (inputs.size > 40 || results.size > 40) return "That is too many lines for one calculator."
        for (i in inputs) {
            if (i.name.isBlank()) return "Every line to fill in needs a name."
            if (!SYMBOL.matches(i.symbol)) return "The short name of “${i.name}” has to start with a letter and have only letters and digits."
            if (i.symbol in Expression.reserved) return "“${i.symbol}” already has a meaning in sums. Use another short name for “${i.name}”."
            if (i.min != null && i.max != null && i.min > i.max) return "The smallest value of “${i.name}” is larger than its largest."
        }
        inputs.groupBy { it.symbol }.values.firstOrNull { it.size > 1 }?.let { return "“${it[0].name}” and “${it[1].name}” have the same short name." }
        val known = inputs.map { it.symbol }.toSet()
        for (r in results) {
            if (r.name.isBlank()) return "Every answer needs a name."
            val e = try { Expression(r.sum) } catch (e: ExpressionError) { return "In “${r.name}”: ${e.message}" }
            (e.variables - known).firstOrNull()?.let { return "In “${r.name}”: “$it” is not one of the short names." }
        }
        return null
    }
    fun formula(): Formula = Formula(id, name, results[0].sum, results[0].name, results[0].unit,
        inputs.map { i -> Variable(i.symbol, i.name, i.unit, i.min, i.max, choices = i.choices.map { it.name to it.value }) }, inputs.associate { it.symbol to it.value }, 0.0, results.drop(1).map { Result(it.name, it.sum, it.unit) })
    fun share(): String = json.encodeToString(serializer(), this)
    companion object {
        const val PREFIX = "tool:own:"
        private val SYMBOL = Regex("[A-Za-z][A-Za-z0-9]{0,19}")
        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
        /** One that was copied out of EverKit. It gets [id], so it never replaces one that is there. */
        fun read(text: String, id: String): OwnCalculator {
            if (text.length > 200_000) throw VaultException("That is too long to be a calculator.")
            val c = try { json.decodeFromString(serializer(), text.trim()) } catch (e: Exception) { throw VaultException("What you copied is not an EverKit calculator.", e) }
            c.fault()?.let { throw VaultException("This calculator has a fault. $it") }
            return c.copy(id = id)
        }
        /** "Pine 12.5" on each line. */
        fun picks(text: String): List<Pick>? = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { l -> Pick(l.substringBeforeLast(' ').trim(), Quantity.parse(l.substringAfterLast(' ')) ?: return null).also { if (' ' !in l) return null } }
        val example = OwnCalculator("", "Quote for a job", "Materials with a markup, plus labour. A small job has a minimum charge.",
            listOf(OwnInput("m", "Materials", "$", 180.0, 0.0), OwnInput("u", "Markup", "%", 20.0, 0.0), OwnInput("h", "Hours", "h", 3.0, 0.0), OwnInput("r", "Hourly rate", "$", 65.0, 0.0), OwnInput("g", "Add GST", "", 1.1, choices = listOf(Pick("Yes", 1.1), Pick("No", 1.0)))),
            listOf(OwnResult("Quote", "max(150, m*(1+u/100)+h*r)*g", "$"), OwnResult("Labour", "h*r", "$"), OwnResult("Materials with markup", "m*(1+u/100)", "$")))
    }
}
@Serializable
data class OwnCalculators(val items: List<OwnCalculator> = emptyList())
