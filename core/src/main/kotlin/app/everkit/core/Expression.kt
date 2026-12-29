package app.everkit.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class ExpressionError(message: String) : IllegalArgumentException(message)

/**
 * Works out a written sum such as "(Vs-Vf)/I". It can only do arithmetic: there is no way to run code from it.
 * ^ binds tighter than a minus in front, so -2^2 is -4. A percentage added or taken off is of what is before it, so 200-10% is 180.
 * if(a > b, x, y) picks one of two sums, and min and max take any number of them.
 * Angles are in radians unless degrees are asked for.
 */
class Expression(private val text: String) {
    private sealed interface Node
    private class Num(val v: Double) : Node
    private class Var(val name: String) : Node
    private class Neg(val a: Node) : Node
    private class Bin(val op: Char, val a: Node, val b: Node) : Node
    private class Call(val f: (Double) -> Double, val a: Node) : Node
    private class Angle(val name: String, val a: Node) : Node
    private class Percent(val a: Node) : Node
    private class Many(val name: String, val args: List<Node>) : Node
    private class Test(val op: String, val a: Node, val b: Node) : Node

    private var at = 0
    private var depth = 0
    private val names = linkedSetOf<String>()
    private val root: Node

    init {
        if (text.length > MAX_LENGTH) throw ExpressionError("That is too long to work out.")
        root = sum()
        if (peek() != null) throw ExpressionError("“${text[at]}” was not expected here.")
    }

    /** Names that need a value, in the order they appear. */
    val variables: Set<String> get() = names

    private fun peek(): Char? { while (at < text.length && text[at].isWhitespace()) at++; return text.getOrNull(at) }
    private fun take(c: Char): Boolean = (peek() == c).also { if (it) at++ }

    private fun sum(): Node {
        var a = product()
        while (true) a = when { take('+') -> part('+', a, product()); take('-') || take('−') -> part('-', a, product()); else -> return a }
    }
    private fun part(op: Char, a: Node, b: Node): Node = Bin(op, a, if (b is Percent) Bin('*', a, b) else b)
    private fun product(): Node {
        var a = signed()
        while (true) a = when { take('*') || take('×') -> Bin('*', a, signed()); take('/') || take('÷') -> Bin('/', a, signed())
            // 2x and 3(x+1) are how people write them. 1/2x is worked out from left to right, so it is half of x.
            peek().let { it == '(' || it != null && it.isLetter() } -> Bin('*', a, power()); else -> return a }
    }
    private fun signed(): Node = nested { if (take('-') || take('−')) Neg(signed()) else if (take('+')) signed() else power() }
    private fun power(): Node {
        var a = atom()
        while (true) a = if (take('!')) Call(::factorial, a) else if (take('%')) Percent(a) else break
        return if (take('^')) Bin('^', a, signed()) else a
    }

    private fun atom(): Node {
        val c = peek() ?: throw ExpressionError("Something is missing at the end.")
        if (take('(')) return nested { sum() }.also { if (!take(')')) throw ExpressionError("A closing bracket is missing.") }
        if (c.isDigit() || c == '.') {
            val m = NUMBER.matchAt(text, at) ?: throw ExpressionError("“$c” is not a number.")
            at = m.range.last + 1
            return Num(m.value.toDouble())
        }
        if (c.isLetter()) {
            val start = at
            while (at < text.length && (text[at].isLetterOrDigit() || text[at] == '_')) at++
            val name = text.substring(start, at)
            if (name in ANGLES) return if (peek() == '(') Angle(name, atom()) else throw ExpressionError("$name needs brackets after it.")
            FUNCTIONS[name]?.let { f -> if (peek() == '(') return Call(f, atom()) else throw ExpressionError("$name needs brackets after it.") }
            if (name in MANY) return if (take('(')) nested { many(name) } else throw ExpressionError("$name needs brackets after it.")
            CONSTANTS[name]?.let { return Num(it) }
            names += name
            return Var(name)
        }
        throw ExpressionError("“$c” was not expected here.")
    }
    private fun many(name: String): Node {
        val args = mutableListOf<Node>()
        do { args += if (name == "if" && args.isEmpty() || name in LOGIC) test() else sum() } while (take(','))
        if (!take(')')) throw ExpressionError("A closing bracket is missing.")
        if (name == "if" && args.size != 3) throw ExpressionError("if needs a test and two sums, such as if(a > b, a, b).")
        if (name == "not" && args.size != 1) throw ExpressionError("not takes one test.")
        return Many(name, args)
    }
    private fun test(): Node {
        val a = sum()
        val op = TESTS.firstOrNull { peek() != null && text.startsWith(it, at) } ?: return a
        at += op.length
        return Test(op, a, sum())
    }
    private fun nested(block: () -> Node): Node {
        if (++depth > MAX_DEPTH) throw ExpressionError("There are too many brackets.")
        return block().also { depth-- }
    }

    /** Throws if a value is missing or there is no answer, as when dividing by zero. */
    fun evaluate(values: Map<String, Double> = emptyMap(), degrees: Boolean = false): Double {
        fun go(n: Node): Double = when (n) {
            is Num -> n.v
            is Var -> values[n.name] ?: throw ExpressionError("${n.name} has no value.")
            is Neg -> -go(n.a)
            is Call -> n.f(go(n.a))
            is Angle -> angle(n.name, go(n.a), degrees)
            is Percent -> go(n.a) / 100
            is Test -> { val a = go(n.a); val b = go(n.b); if (when (n.op) { "<=", "≤" -> a <= b; ">=", "≥" -> a >= b; "!=", "≠" -> a != b; "<" -> a < b; ">" -> a > b; else -> a == b }) 1.0 else 0.0 }
            is Many -> when (n.name) {
                "if" -> { val t = go(n.args[0]); if (t.isNaN()) t else go(n.args[if (t != 0.0) 1 else 2]) } // only the one that is picked, so the other may be impossible
                "min" -> n.args.minOf(::go); "max" -> n.args.maxOf(::go)
                "and" -> if (n.args.all { go(it) != 0.0 }) 1.0 else 0.0; "or" -> if (n.args.any { go(it) != 0.0 }) 1.0 else 0.0
                else -> if (go(n.args[0]) == 0.0) 1.0 else 0.0
            }
            is Bin -> { val a = go(n.a); val b = go(n.b); when (n.op) { '+' -> a + b; '-' -> a - b; '*' -> a * b; '/' -> a / b; else -> a.pow(b) } }
        }
        return go(root).also { if (!it.isFinite()) throw ExpressionError("There is no answer for these values.") }
    }

    companion object {
        private const val MAX_LENGTH = 1000
        private const val MAX_DEPTH = 100
        private val NUMBER = Regex("(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?")
        private val CONSTANTS = mapOf("pi" to Math.PI, "e" to Math.E)
        private val LOGIC = setOf("and", "or", "not")
        private val MANY = setOf("if", "min", "max") + LOGIC
        private val TESTS = listOf("<=", ">=", "!=", "≤", "≥", "≠", "<", ">", "=")
        /** Names that cannot be used for a value. */
        val reserved: Set<String> get() = CONSTANTS.keys + ANGLES + FUNCTIONS.keys + MANY
        private val ANGLES = setOf("sin", "cos", "tan", "asin", "acos", "atan")
        private fun factorial(x: Double): Double = if (x < 0 || x % 1.0 != 0.0) Double.NaN else if (x > 170) Double.POSITIVE_INFINITY else (2..x.toInt()).fold(1.0) { a, b -> a * b }
        private fun angle(name: String, x: Double, degrees: Boolean): Double {
            when (name) { "asin" -> asin(x); "acos" -> acos(x); "atan" -> atan(x); else -> null }?.let { return if (degrees) Math.toDegrees(it) else it }
            if (degrees && x % 90 == 0.0) { // exact at the corners, where the nearest stored angle is slightly off
                val turn = Math.floorMod((x / 90 % 4).toInt(), 4)
                val s = doubleArrayOf(0.0, 1.0, 0.0, -1.0)
                return when (name) { "sin" -> s[turn]; "cos" -> s[(turn + 1) % 4]; else -> if (turn % 2 == 0) 0.0 else Double.NaN }
            }
            val r = if (degrees) Math.toRadians(x) else x
            return when (name) { "sin" -> sin(r); "cos" -> cos(r); else -> tan(r) }
        }
        private val FUNCTIONS: Map<String, (Double) -> Double> = mapOf("sqrt" to ::sqrt, "cbrt" to Math::cbrt, "ln" to ::ln, "log" to ::log10, "log2" to { ln(it) / ln(2.0) }, "exp" to ::exp, "abs" to ::abs, "floor" to ::floor, "ceil" to ::ceil, "round" to ::round)
    }
}

/** Numbers as people type and read them. */
object Quantity {
    private val PREFIX = mapOf('p' to 1e-12, 'n' to 1e-9, 'u' to 1e-6, 'µ' to 1e-6, 'μ' to 1e-6, 'm' to 1e-3, 'k' to 1e3, 'K' to 1e3, 'M' to 1e6, 'G' to 1e9)

    /** Accepts "4700", "4.7k", "100n" and "1,000". Capital M is million and small m is thousandth. Null if it is not a number. */
    fun parse(s: String): Double? {
        val t = s.trim().replace(Regex("(?<=\\d),(?=\\d{3}(\\D|$))"), "").replace(" ", "")
        if (t.isEmpty()) return null
        val scale = PREFIX[t.last()]
        val body = if (scale == null) t else t.dropLast(1)
        if (!Regex("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?").matches(body)) return null
        // Divided rather than multiplied for small prefixes, so that "100n" is as exact as it can be.
        return body.toDouble().let { if (scale == null) it else if (scale < 1) it / round(1 / scale) else it * scale }.takeIf { it.isFinite() }
    }

    /** With cents. Halves round away from zero. */
    fun money(v: Double): String = java.math.BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP).let { (if (it.signum() < 0) "−$" else "$") + String.format(java.util.Locale.ENGLISH, "%,.2f", it.abs()) }

    /** Rounded to [digits] significant figures, without trailing zeros. */
    fun show(v: Double, digits: Int = 6): String {
        if (v == 0.0) return "0"
        val r = java.math.BigDecimal(v).round(java.math.MathContext(digits)).stripTrailingZeros()
        return if (abs(v) >= 1e-4 && abs(v) < 1e12) r.toPlainString() else r.toString().replace("E+", " × 10^").replace("E", " × 10^")
    }
}
