package app.everkit.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** A resistor's coloured bands. The values are those in the built-in article "Resistor colour bands". */
enum class Band(val title: String, val argb: Long, val digit: Int?, val times: Double?, val tolerance: Double?) {
    BLACK("Black", 0xFF000000, 0, 1.0, null), BROWN("Brown", 0xFF7B3F00, 1, 10.0, 1.0), RED("Red", 0xFFD32F2F, 2, 100.0, 2.0), ORANGE("Orange", 0xFFF57C00, 3, 1e3, null), YELLOW("Yellow", 0xFFFDD835, 4, 1e4, null),
    GREEN("Green", 0xFF388E3C, 5, 1e5, 0.5), BLUE("Blue", 0xFF1976D2, 6, 1e6, 0.25), VIOLET("Violet", 0xFF8E24AA, 7, 1e7, 0.1), GREY("Grey", 0xFF9E9E9E, 8, 1e8, 0.05), WHITE("White", 0xFFFFFFFF, 9, 1e9, null),
    GOLD("Gold", 0xFFCFA63A, null, 0.1, 5.0), SILVER("Silver", 0xFFC0C0C0, null, 0.01, 10.0)
}
object Resistor {
    data class Value(val ohms: Double, val tolerance: Double)
    /** What a band in this place can be. The last is the tolerance and the one before it the multiplier. */
    fun allowed(place: Int, bands: Int): List<Band> = Band.entries.filter { if (place == bands - 1) it.tolerance != null else if (place == bands - 2) it.times != null else it.digit != null }
    fun read(bands: List<Band>): Value {
        if (bands.size !in 4..5 || bands.withIndex().any { (i, b) -> b !in allowed(i, bands.size) }) throw InputError("Those bands do not make a resistor.")
        return Value(bands.dropLast(2).fold(0) { n, b -> n * 10 + b.digit!! } * bands[bands.size - 2].times!!, bands.last().tolerance!!)
    }
    /** The bands for [ohms], or a fault if it cannot be written with that many digits. */
    fun bands(ohms: Double, count: Int, last: Band): List<Band> {
        val digits = count - 2; val most = 10.0.pow(digits)
        if (!(ohms > 0)) throw InputError("Type a value above zero.")
        for (m in Band.entries.filter { it.times != null }.sortedBy { it.times }) {
            val n = ohms / m.times!!; if (n >= most - 1e-6) continue
            val w = Math.round(n)
            if (abs(n - w) < 1e-6 * maxOf(1.0, n) && w > 0) return w.toString().padStart(digits, '0').map { c -> Band.entries.first { it.digit == c - '0' } } + m + last
            break
        }
        throw InputError(if (ohms >= most * 1e9 || ohms < 0.01) "No resistor is marked with that value." else "$digits digits are not enough to write that value.")
    }
    private val E24 = listOf(10, 11, 12, 13, 15, 16, 18, 20, 22, 24, 27, 30, 33, 36, 39, 43, 47, 51, 56, 62, 68, 75, 82, 91)
    /** The two values in the E24 series on either side of [ohms]. Both are the same if it is one of them. */
    fun nearest(ohms: Double): Pair<Double, Double> {
        if (!(ohms >= 0.01 && ohms <= 1e10)) throw InputError("Type a value from 0.01 Ω to 10 GΩ.")
        val p = Math.floor(log10(ohms)).toInt()
        val all = (p - 1..p + 1).flatMap { q -> E24.map { java.math.BigDecimal(it).scaleByPowerOfTen(q - 1).toDouble() } }
        return all.last { it <= ohms * (1 + 1e-9) } to all.first { it >= ohms * (1 - 1e-9) }
    }
    fun show(ohms: Double): String = (if (ohms >= 1e9) ohms / 1e9 to "GΩ" else if (ohms >= 1e6) ohms / 1e6 to "MΩ" else if (ohms >= 1e3) ohms / 1e3 to "kΩ" else ohms to "Ω").let { (n, u) -> "${Quantity.show(n)} $u" }
    /** Numbers printed on a small part: 472, 4R7 or 4k7, and four digits such as 4701. */
    fun marking(s: String): Double {
        val t = s.trim().uppercase()
        if (Regex("0+").matches(t)) return 0.0
        Regex("(\\d*)([RKM])(\\d*)").matchEntire(t)?.let { m ->
            val (a, l, b) = m.destructured; if (a.isEmpty() && b.isEmpty()) return@let
            return "${a.ifEmpty { "0" }}.${b.ifEmpty { "0" }}".toDouble() * mapOf("R" to 1.0, "K" to 1e3, "M" to 1e6).getValue(l)
        }
        if (Regex("\\d{3,4}").matches(t)) return t.dropLast(1).toDouble() * 10.0.pow(t.last() - '0')
        throw InputError("That marking is not one EverKit can read. Try one such as 472, 4701 or 4R7. Codes with a letter at the end, such as 01C, need the maker's table.")
    }
}
object Capacitor {
    private val LETTERS = mapOf('F' to "±1%", 'G' to "±2%", 'J' to "±5%", 'K' to "±10%", 'M' to "±20%", 'Z' to "+80% −20%")
    /** Farads and tolerance from a code such as 104K: two digits, then how many zeros, in picofarads. */
    fun marking(s: String): Pair<Double, String?> {
        val t = s.trim().uppercase(); val m = Regex("(\\d)(\\d)([0-689])([A-Z]?)").matchEntire(t)
        if (m != null) {
            val (a, b, z, l) = m.destructured
            val k = if (z == "8") -2 else if (z == "9") -1 else z.toInt()
            if (l.isNotEmpty() && l[0] !in LETTERS) throw InputError("The letter $l is not a tolerance EverKit knows.")
            return java.math.BigDecimal(a + b).scaleByPowerOfTen(k - 12).toDouble() to l.firstOrNull()?.let { LETTERS[it] }
        }
        Regex("(\\d*)([PNU])(\\d*)").matchEntire(t)?.let { r -> val (a, u, b) = r.destructured; if (a.isNotEmpty() || b.isNotEmpty()) return java.math.BigDecimal("${a.ifEmpty { "0" }}.${b.ifEmpty { "0" }}").scaleByPowerOfTen(mapOf("P" to -12, "N" to -9, "U" to -6).getValue(u)).toDouble() to null }
        throw InputError("Type the code as printed, such as 104, 472K or 4n7.")
    }
    fun show(f: Double): String = (if (f >= 1e-6) f * 1e6 to "µF" else if (f >= 1e-9) f * 1e9 to "nF" else f * 1e12 to "pF").let { (n, u) -> "${Quantity.show(n)} $u" }
}

/** A sum of trues and falses, such as "A and not (B or C)". */
class Logic(text: String) {
    private sealed interface Node
    private class In(val i: Int) : Node
    private class Fix(val v: Boolean) : Node
    private class Not(val a: Node) : Node
    private class Op(val f: (Boolean, Boolean) -> Boolean, val a: Node, val b: Node) : Node
    /** Inputs in alphabetical order. */
    val names: List<String>
    private val tokens: List<String>; private var at = 0; private var depth = 0; private val root: Node

    init {
        if (text.length > 500) throw InputError("That is too long.")
        val found = TOKEN.findAll(text).toList(); var end = 0
        for (t in found) { if (text.substring(end, t.range.first).isNotBlank()) throw InputError("“${text.substring(end, t.range.first).trim()}” is not understood."); end = t.range.last + 1 }
        if (text.substring(end).isNotBlank()) throw InputError("“${text.substring(end).trim()}” is not understood.")
        tokens = found.map { it.value.lowercase().let { w -> WORDS[w] ?: it.value } }
        names = tokens.filter { it[0].isLetter() && it !in OPS }.distinct().sorted()
        if (names.isEmpty()) throw InputError("Use letters for the inputs, such as A and B.")
        if (names.size > 6) throw InputError("Use at most 6 inputs.")
        root = level(0); if (at < tokens.size) throw InputError("“${tokens[at]}” was not expected here.")
    }
    private fun level(n: Int): Node {
        if (n == LEVELS.size) return not()
        var a = level(n + 1)
        while (true) { val f = LEVELS[n][tokens.getOrNull(at)] ?: return a; at++; a = Op(f, a, level(n + 1)) }
    }
    private fun not(): Node {
        if (++depth > 100) throw InputError("There are too many brackets.")
        val t = tokens.getOrNull(at++) ?: throw InputError("Something is missing at the end.")
        var a: Node = when { t == "NOT" -> Not(not()); t == "(" -> level(0).also { if (tokens.getOrNull(at++) != ")") throw InputError("A closing bracket is missing.") }; t == "0" || t == "1" -> Fix(t == "1"); t in names -> In(names.indexOf(t)); else -> throw InputError("“$t” was not expected here.") }
        while (tokens.getOrNull(at) == "'") { at++; a = Not(a) }
        depth--; return a
    }
    /** The first name is the highest bit of [row], so rows read in the usual order. */
    fun at(row: Int): Boolean {
        fun go(n: Node): Boolean = when (n) { is In -> row shr (names.size - 1 - n.i) and 1 == 1; is Fix -> n.v; is Not -> !go(n.a); is Op -> n.f(go(n.a), go(n.b)) }
        return go(root)
    }
    fun bit(row: Int, i: Int) = row shr (names.size - 1 - i) and 1
    val rows get() = 1 shl names.size
    /** An equal but short form: ORs of ANDs. Not always the shortest there is. */
    fun short(): String {
        val on = (0 until rows).filter { at(it) }; if (on.isEmpty()) return "0"; if (on.size == rows) return "1"
        // Quine-McCluskey. A term is its bits and the places that do not matter.
        var now = on.map { it to 0 }.toSet(); val prime = mutableSetOf<Pair<Int, Int>>()
        while (now.isNotEmpty()) {
            val used = mutableSetOf<Pair<Int, Int>>(); val next = mutableSetOf<Pair<Int, Int>>()
            for (t in now) for (i in names.indices) { val b = 1 shl i; if (t.second and b != 0) continue; val u = (t.first xor b) to t.second; if (u in now) { used += t; next += (t.first and b.inv()) to (t.second or b) } }
            prime += now - used; now = next
        }
        fun covers(t: Pair<Int, Int>, r: Int) = r and t.second.inv() == t.first and t.second.inv()
        val left = on.toMutableSet(); val take = mutableListOf<Pair<Int, Int>>()
        on.forEach { r -> prime.filter { covers(it, r) }.singleOrNull()?.let { if (it !in take) { take += it; left.removeAll { x -> covers(it, x) } } } }
        while (left.isNotEmpty()) { val t = prime.maxBy { p -> left.count { covers(p, it) } * 10 + Integer.bitCount(p.second) }; take += t; left.removeAll { covers(t, it) } }
        return take.joinToString(" OR ") { t -> val p = names.indices.filter { t.second shr (names.size - 1 - it) and 1 == 0 }.map { (if (bit(t.first, it) == 1) "" else "NOT ") + names[it] }; if (p.size > 1 && take.size > 1) p.joinToString(" AND ", "(", ")") else p.joinToString(" AND ") }
    }
    private companion object {
        val TOKEN = Regex("[A-Za-z][A-Za-z0-9_]*|&&|\\|\\||[&|^!~()'·*+01¬∧∨⊕]")
        val WORDS = mapOf("and" to "AND", "&" to "AND", "&&" to "AND", "*" to "AND", "·" to "AND", "∧" to "AND", "or" to "OR", "|" to "OR", "||" to "OR", "+" to "OR", "∨" to "OR", "xor" to "XOR", "^" to "XOR", "⊕" to "XOR", "not" to "NOT", "!" to "NOT", "~" to "NOT", "¬" to "NOT", "nand" to "NAND", "nor" to "NOR", "xnor" to "XNOR")
        val OPS = WORDS.values.toSet()
        /** Loosest first. */
        val LEVELS: List<Map<String, (Boolean, Boolean) -> Boolean>> = listOf(mapOf("OR" to { a, b -> a || b }, "NOR" to { a, b -> !(a || b) }), mapOf("XOR" to { a, b -> a != b }, "XNOR" to { a, b -> a == b }), mapOf("AND" to { a, b -> a && b }, "NAND" to { a, b -> !(a && b) }))
    }
}

/** Holes evenly round a circle, measured from its middle: x to the right and y up. */
object BoltCircle {
    data class Hole(val n: Int, val angle: Double, val x: Double, val y: Double)
    fun holes(count: Int, across: Double, start: Double): List<Hole> {
        if (count !in 2..360) throw InputError("Use from 2 to 360 holes."); if (!(across > 0)) throw InputError("The circle has to be bigger than nothing.")
        return List(count) { i -> val a = (((start + i * 360.0 / count) % 360) + 360) % 360; val r = Math.toRadians(a); Hole(i + 1, a, clean(across / 2 * cos(r)), clean(across / 2 * sin(r))) }
    }
    /** Straight from the middle of one hole to the middle of the next. */
    fun gap(count: Int, across: Double) = across * sin(Math.PI / count)
    private fun clean(v: Double) = if (abs(v) < 1e-9) 0.0 else v
}
