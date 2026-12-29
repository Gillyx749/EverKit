package app.everkit.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Drawing and reading curves of y against x. */
object Graph {
    class Curve(val text: String, private val e: Expression, private val degrees: Boolean) {
        /** NaN where it has no value. */
        fun at(x: Double): Double = try { e.evaluate(mapOf("x" to x), degrees) } catch (_: ExpressionError) { Double.NaN }
    }
    fun curve(text: String, degrees: Boolean): Curve {
        val e = Expression(text.trim().replace(Regex("^y\\s*="), "").replace("√", "sqrt").replace("π", "pi"))
        (e.variables - "x").firstOrNull()?.let { throw ExpressionError("“$it” is not known. Use x.") }
        return Curve(text, e, degrees)
    }
    fun sample(c: Curve, from: Double, to: Double, steps: Int): DoubleArray = DoubleArray(steps + 1) { c.at(from + (to - from) * it / steps) }

    /** A height that shows the curves, leaving out the few points that shoot off beside a gap such as the one in 1/x. */
    fun height(samples: List<DoubleArray>): Pair<Double, Double> {
        val all = samples.flatMap { s -> s.filter { it.isFinite() } }.sorted()
        if (all.isEmpty()) return -10.0 to 10.0
        var low = all.first(); var high = all.last()
        val a = all[all.size / 20]; val b = all[all.size - 1 - all.size / 20]
        if (high - low > 8 * (b - a) && b > a) { low = a - (b - a) / 2; high = b + (b - a) / 2 }
        if (high - low < 1e-9 * maxOf(1.0, abs(high))) { val r = maxOf(1.0, abs(high) / 2); return low - r to high + r }
        val room = (high - low) * 0.06
        return low - room to high + room
    }
    /** Round numbers for the lines behind the curve: steps of 1, 2 or 5 times a power of ten. */
    fun ticks(from: Double, to: Double, about: Int = 6): List<Double> {
        val rough = (to - from) / about
        if (!rough.isFinite() || rough <= 0) return emptyList()
        val p = 10.0.pow(floor(log10(rough)))
        val step = p * when { rough / p < 1.5 -> 1; rough / p < 3.5 -> 2; rough / p < 7.5 -> 5; else -> 10 }
        val first = kotlin.math.ceil(from / step - 1e-9).toLong(); val last = floor(to / step + 1e-9).toLong()
        return if (last - first > 100) emptyList() else (first..last).map { java.math.BigDecimal(it * step).round(java.math.MathContext(12)).toDouble() }
    }
    /** Where [f] goes through 0. It looks for a change of sign, so a curve that only touches the line is missed, and so are two crossings closer together than a step. */
    fun crossings(from: Double, to: Double, steps: Int = 2000, f: (Double) -> Double): List<Double> {
        val out = mutableListOf<Double>()
        val scale = maxOf(abs(from), abs(to))
        fun add(x: Double) { val y = if (abs(x) < scale * 1e-12) 0.0 else x; if (out.isEmpty() || abs(out.last() - y) > (to - from) / steps / 10) out += y }
        var x0 = from; var y0 = f(from)
        if (y0 == 0.0) add(from)
        for (i in 1..steps) {
            val x1 = from + (to - from) * i / steps; val y1 = f(x1)
            if (y1 == 0.0) add(x1)
            else if (y0.isFinite() && y1.isFinite() && y0 != 0.0 && (y0 < 0) != (y1 < 0)) {
                var a = x0; var b = x1; var ya = y0
                repeat(80) { val m = (a + b) / 2; val y = f(m); if (y.isFinite() && (y < 0) == (ya < 0) && y != 0.0) { a = m; ya = y } else b = m }
                // At a gap such as the one in 1/x the sign changes too, but the curve gets further from the line and not closer.
                val r = f(b); if (r.isFinite() && abs(r) <= minOf(abs(y0), abs(y1))) add(b)
            }
            x0 = x1; y0 = y1
        }
        return out
    }
}
