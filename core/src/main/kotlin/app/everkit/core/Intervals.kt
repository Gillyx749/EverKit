package app.everkit.core

import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Work and rest, over and over. Lengths are in seconds. [longRest] takes the place of every [longEvery]th rest when both are set. */
data class IntervalPlan(val name: String, val work: Int, val rest: Int, val rounds: Int, val longRest: Int = 0, val longEvery: Int = 0) {
    init { require(work > 0 && rest >= 0 && rounds in 1..99 && longRest >= 0 && longEvery >= 0) }
    data class Phase(val work: Boolean, val round: Int, val seconds: Int, val long: Boolean = false)
    /** [left] is in milliseconds. */
    data class Place(val index: Int, val phase: Phase, val left: Long)
    /** There is no rest after the last round. */
    val phases: List<Phase> = (1..rounds).flatMap { r ->
        val long = longRest > 0 && longEvery > 0 && r % longEvery == 0
        listOfNotNull(Phase(true, r, work), Phase(false, r, if (long) longRest else rest, long).takeIf { r < rounds && it.seconds > 0 })
    }
    val total = phases.sumOf { it.seconds * 1000L }
    /** Null once it is all over. */
    fun at(elapsed: Long): Place? {
        var end = 0L
        phases.forEachIndexed { i, p -> end += p.seconds * 1000L; if (elapsed < end) return Place(i, p, end - elapsed) }
        return null
    }
    companion object {
        val presets = listOf(IntervalPlan("Focus: 25 minutes, with breaks", 1500, 300, 4), IntervalPlan("Focus: 50 minutes, with breaks", 3000, 600, 3), IntervalPlan("Look up from the screen every 20 minutes", 1200, 20, 6),
            IntervalPlan("Exercise: 20 seconds on, 10 off", 20, 10, 8), IntervalPlan("Exercise: 40 seconds on, 20 off", 40, 20, 10))
    }
}

/** A day to count towards. A yearly one moves on to next year once it has passed. */
data class BigDay(val name: String, val date: LocalDate, val yearly: Boolean = false) {
    fun next(today: LocalDate): LocalDate = if (!yearly || date >= today) date else {
        // Counted from the first date each time, so that 29 February comes back in leap years.
        val n = today.year - date.year
        date.plusYears(n.toLong()).takeIf { it >= today } ?: date.plusYears(n + 1L)
    }
    /** Below zero once it has passed. */
    fun days(today: LocalDate): Long = ChronoUnit.DAYS.between(today, next(today))
    companion object {
        fun write(days: List<BigDay>): String = JsonArray(days.map { buildJsonObject { put("name", it.name); put("date", it.date.toString()); put("yearly", it.yearly) } }).toString()
        /** Skips anything it cannot understand. */
        fun read(s: String?): List<BigDay> = runCatching { Json.parseToJsonElement(s ?: "[]").jsonArray }.getOrDefault(JsonArray(emptyList())).mapNotNull { e ->
            runCatching { e.jsonObject.let { o -> BigDay(o.getValue("name").jsonPrimitive.content, LocalDate.parse(o.getValue("date").jsonPrimitive.content), o["yearly"]?.jsonPrimitive?.booleanOrNull == true) } }.getOrNull()
        }
    }
}
