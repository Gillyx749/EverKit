package app.everkit.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.*
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** A small file that holds one list or plan. [version] goes up when the shape changes, and a file from a newer version is never written over. */
class ListFile<T>(val name: String, val version: Int, private val shape: KSerializer<T>, val empty: T, private val folder: String = "Records/Lists") {
    val path get() = "$folder/$name.json"
    private val format get() = "everkit-list/$version"
    fun write(value: T): ByteArray = json.encodeToString(JsonObject.serializer(), JsonObject(mapOf<String, JsonElement>("format" to JsonPrimitive(format)) + json.encodeToJsonElement(shape, value).jsonObject)).toByteArray()
    fun read(bytes: ByteArray): T {
        val o = try { json.parseToJsonElement(bytes.decodeToString()).jsonObject } catch (e: Exception) { throw VaultException("$path is not readable.", e) }
        val v = (o["format"] as? JsonPrimitive)?.contentOrNull?.removePrefix("everkit-list/")?.toIntOrNull() ?: throw VaultException("$path was not made by EverKit.")
        if (v > version) throw VaultException("$path was made by a newer EverKit. Update the app to use it.")
        return try { json.decodeFromJsonElement(shape, JsonObject(o - "format")) } catch (e: Exception) { throw VaultException("$path is damaged.", e) }
    }
    companion object {
        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
        val WORK = ListFile("Work", 2, Work.serializer(), Work())
        val HABITS = ListFile("Habits", 1, Habits.serializer(), Habits())
        val SHOPPING = ListFile("Shopping", 1, Shopping.serializer(), Shopping())
        val HOLIDAYS = ListFile("Holidays", 1, Holidays.serializer(), Holidays())
        val TAX = ListFile("Tax", 1, TaxChoice.serializer(), TaxChoice())
        val CALCULATORS = ListFile("Calculators", 1, OwnCalculators.serializer(), OwnCalculators())
        val SKILLS = ListFile("Skills", 1, Skills.serializer(), Skills())
        val PLANS = ListFile("Plans", 1, Plans.serializer(), Plans())
        val REQUESTS = ListFile("Requests", 1, Requests.serializer(), Requests())
        val EXTRAS = ListFile("Extras", 1, Extras.serializer(), Extras())
        val FEEDBACK = ListFile("Feedback", 1, FeedbackList.serializer(), FeedbackList())
        val all = listOf(WORK, HABITS, SHOPPING, HOLIDAYS, TAX, CALCULATORS, SKILLS, PLANS, REQUESTS, EXTRAS, FEEDBACK)
    }
}

/** What the screens from GillCentre keep, by name: AI bots and chats, and the emergency card. They choose the shape of each part. */
@Serializable data class Extras(val parts: Map<String, JsonElement> = emptyMap())

// ---- app feedback ----

@Serializable enum class FeedbackKind(val label: String) { @kotlinx.serialization.SerialName("bug") BUG("Doesn't work"), @kotlinx.serialization.SerialName("change") CHANGE("Change this"), @kotlinx.serialization.SerialName("idea") IDEA("New idea") }

/** Something to fix or change in EverKit itself. [place] is the page it was written on and [version] the app's version then. */
@Serializable data class Feedback(val id: String, val place: String, val text: String, val at: Moment, val version: String, val kind: FeedbackKind = FeedbackKind.BUG, val done: Boolean = false) {
    companion object {
        /** The whole list to paste somewhere else, grouped by page and oldest first. */
        fun asText(items: List<Feedback>, phone: String) = buildString {
            append("# EverKit feedback\n\n$phone\n")
            for ((place, l) in items.sortedBy { it.at }.groupBy { it.place }) {
                append("\n## $place\n")
                for (f in l) append("- ${f.kind.label}: ${f.text.trim().replace("\n", "\n  ")} (${f.version}, ${f.at.toLocalDate()})\n")
            }
        }
    }
}
@Serializable data class FeedbackList(val items: List<Feedback> = emptyList())

object DayText : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("day", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}
object TimeText : KSerializer<LocalDateTime> {
    override val descriptor = PrimitiveSerialDescriptor("time", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDateTime) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDateTime = LocalDateTime.parse(decoder.decodeString())
}
typealias Day = @Serializable(DayText::class) LocalDate
typealias Moment = @Serializable(TimeText::class) LocalDateTime

// ---- work ----

/** Time worked. Times are as the clock on the wall showed them. [rate] is in cents an hour, as it was then. */
@Serializable
data class Shift(val from: Moment, val to: Moment, /** Unpaid minutes. */ val breaks: Int = 0, val rate: Long = 0, val note: String = "",
    /** Paid minutes before overtime starts, or 0 for none, and how many times the rate it pays. */ val overAfter: Int = 0, val overTimes: Double = 1.5,
    /** Allowances for the shift, in cents. */ val extra: Long = 0) {
    /** Real minutes, so a night when the clocks change is right. */
    fun minutes(zone: ZoneId): Int = (Duration.between(from.atZone(zone), to.atZone(zone)).toMinutes() - breaks).toInt().coerceAtLeast(0)
    fun overtime(zone: ZoneId): Int = if (overAfter <= 0) 0 else (minutes(zone) - overAfter).coerceAtLeast(0)
    fun pay(zone: ZoneId): Long { val o = overtime(zone); return Math.round((minutes(zone) - o + o * overTimes) * rate / 60.0) + extra }
}
/** Clocked on now. [breakFrom] is set during a break. */
@Serializable
data class Clocked(val from: Moment, val breakFrom: Moment? = null, /** Finished breaks, in minutes, with any seconds over in [breakSeconds]. */ val breaks: Int = 0, val breakSeconds: Int = 0)

/** [pattern] has one letter for each day, w for work and - for off, and starts again when it runs out. [patternFrom] is the day its first letter stands for. */
@Serializable
data class Work(
    val rate: Long = 0, val pattern: String = "", val patternFrom: Day? = null, val start: Int = 9 * 60, val end: Int = 17 * 60,
    /** Any day that was a pay day, and the days between them. */ val paid: Day? = null, val payEvery: Int = 14,
    val now: Clocked? = null, val shifts: List<Shift> = emptyList(),
    /** For new shifts, as in [Shift]. */ val overAfter: Int = 0, val overTimes: Double = 1.5, val extra: Long = 0,
) {
    fun works(day: LocalDate): Boolean = pattern.isNotEmpty() && patternFrom != null && pattern[Math.floorMod(ChronoUnit.DAYS.between(patternFrom, day), pattern.length)] == 'w'
    /** The planned shift that starts on [day]. One that ends before it starts runs past midnight. */
    fun planned(day: LocalDate): Pair<LocalDateTime, LocalDateTime>? = if (!works(day)) null else day.atTime(start / 60, start % 60).let { s -> s to (if (end > start) day else day.plusDays(1)).atTime(end / 60, end % 60) }
    /** The shift under way, or the next one. */
    fun next(at: LocalDateTime): Pair<LocalDateTime, LocalDateTime>? = (-1L..366L).firstNotNullOfOrNull { d -> planned(at.toLocalDate().plusDays(d))?.takeIf { it.second > at } }
    fun payday(today: LocalDate): LocalDate? = paid?.takeIf { payEvery > 0 }?.let { p -> today.plusDays(Math.floorMod(-ChronoUnit.DAYS.between(p, today), payEvery).toLong()) }

    fun on(at: LocalDateTime) = if (now != null) this else copy(now = Clocked(at.truncatedTo(ChronoUnit.SECONDS)))
    fun breakStart(at: LocalDateTime) = if (now == null || now.breakFrom != null) this else copy(now = now.copy(breakFrom = at.truncatedTo(ChronoUnit.SECONDS)))
    fun breakEnd(at: LocalDateTime, zone: ZoneId): Work { val n = now ?: return this; val b = n.breakFrom ?: return this; val s = n.breakSeconds + gap(b, at, zone); return copy(now = n.copy(breakFrom = null, breaks = n.breaks + s / 60, breakSeconds = s % 60)) }
    /** Clocking off during a break ends the break too. */
    fun off(at: LocalDateTime, zone: ZoneId): Work = soFar(at, zone)?.let { copy(now = null, shifts = (shifts + it).sortedBy { s -> s.from }) } ?: this
    /** The shift as it would be if it ended now. */
    fun soFar(at: LocalDateTime, zone: ZoneId): Shift? = now?.let { n -> val from = n.from.truncatedTo(ChronoUnit.MINUTES); val to = maxOf(at.truncatedTo(ChronoUnit.MINUTES), from); Shift(from, to, n.breaks + (n.breakSeconds + (n.breakFrom?.let { gap(it, at, zone) } ?: 0) + 30) / 60, rate, "", overAfter, overTimes, extra) }
    /** Working time so far to the second, for the clock on the page. It stands still during a break. */
    fun seconds(at: LocalDateTime, zone: ZoneId): Int = now?.let { n -> (gap(n.from, n.breakFrom ?: at, zone) - n.breaks * 60 - n.breakSeconds).coerceAtLeast(0) } ?: 0
    private fun gap(a: LocalDateTime, b: LocalDateTime, zone: ZoneId) = Duration.between(a.atZone(zone), b.atZone(zone)).seconds.toInt().coerceAtLeast(0)

    fun csv(zone: ZoneId): String = "Date,From,To,Unpaid break (min),Hours,Overtime hours,Overtime times,Rate,Allowances,Pay,Note\r\n" + shifts.joinToString("") { s ->
        listOf(s.from.toLocalDate().toString(), s.from.toLocalTime().toString(), s.to.toLocalTime().toString(), "${s.breaks}", "%.2f".format(java.util.Locale.ROOT, s.minutes(zone) / 60.0), "%.2f".format(java.util.Locale.ROOT, s.overtime(zone) / 60.0), if (s.overtime(zone) > 0) Quantity.show(s.overTimes) else "", Money.plain(s.rate), Money.plain(s.extra), Money.plain(s.pay(zone)), s.note).joinToString(",", transform = Inventory::cell) + "\r\n"
    }
}

// ---- skills ----

/** [level] and [aim] go from 0, not started, to 5. */
@Serializable
data class Skill(val id: String, val name: String, val level: Int = 0, val aim: Int = 3, val next: String = "", val practised: Set<Day> = emptySet()) {
    fun practise(day: LocalDate) = copy(practised = if (day in practised) practised - day else practised + day)
    fun recent(today: LocalDate) = practised.count { it > today.minusDays(30) && it <= today }
}
@Serializable
data class Skills(val items: List<Skill> = emptyList())
val SKILL_LEVELS = listOf("Not started", "Starting", "Can do with help", "Can do alone", "Good at it", "Can teach it")

// ---- habits ----

/** [days] are the weekdays it is meant for, 1 for Monday to 7 for Sunday. */
@Serializable
data class Habit(val id: String, val name: String, val days: Set<Int> = (1..7).toSet(), val done: Set<Day> = emptySet(), val stopped: Boolean = false) {
    fun due(d: LocalDate) = d.dayOfWeek.value in days
    /** Days in a row it was done, counting only days it was meant for. Today does not break it until it is over. */
    fun streak(today: LocalDate): Int {
        if (days.isEmpty()) return 0
        var n = 0; var d = today
        if (d !in done) d = d.minusDays(1)
        val first = done.minOrNull() ?: return 0
        while (d >= first) { if (d in done) n++ else if (due(d)) break; d = d.minusDays(1) }
        return n
    }
    fun tick(d: LocalDate) = copy(done = if (d in done) done - d else done + d)
}
@Serializable data class Habits(val habits: List<Habit> = emptyList())

// ---- shopping ----

@Serializable data class Buy(val name: String, val got: Boolean = false)
@Serializable
data class Shopping(val items: List<Buy> = emptyList()) {
    /** One for each line. Something already on the list is put back on it, not added twice. */
    fun add(text: String): Shopping = copy(items = text.lines().map { it.trim().removePrefix("- ").trim() }.filter { it.isNotEmpty() }.fold(items) { l, n ->
        if (l.any { it.name.equals(n, true) }) l.map { if (it.name.equals(n, true)) it.copy(got = false) else it } else l + Buy(n)
    })
    fun tick(b: Buy) = copy(items = items.map { if (it == b) it.copy(got = !it.got) else it })
}

// ---- public holidays ----

@Serializable data class OwnDay(val date: Day, val name: String)
@Serializable
data class Holidays(val state: String = "", /** Local holidays and days the workplace is shut. */ val own: List<OwnDay> = emptyList()) {
    fun all(): Set<LocalDate> = own.map { it.date }.toSet() + PublicHolidays.of(state)
}

/** Whole days that count across a whole state or territory. Part days and days for one region or one kind of worker are left out, and can be added by hand. */
object PublicHolidays {
    val source = Source("2026 public holidays and 2027 public holidays", "Fair Work Ombudsman", "https://www.fairwork.gov.au/employment-conditions/public-holidays/2027-public-holidays", LocalDate.of(2026, 12, 28))
    val years = 2026..2027
    val states = linkedMapOf("ACT" to "Australian Capital Territory", "NSW" to "New South Wales", "NT" to "Northern Territory", "QLD" to "Queensland", "SA" to "South Australia", "TAS" to "Tasmania", "VIC" to "Victoria", "WA" to "Western Australia")
    private val days = mapOf(
        "ACT" to ("1/1 26/1 9/3 3/4 4/4 5/4 6/4 25/4 27/4 1/6 8/6 5/10 25/12 26/12 28/12" to "1/1 26/1 8/3 26/3 27/3 28/3 29/3 25/4 26/4 31/5 14/6 4/10 25/12 26/12 27/12 28/12"),
        "NSW" to ("1/1 26/1 3/4 4/4 5/4 6/4 25/4 27/4 8/6 5/10 25/12 26/12 28/12" to "1/1 26/1 26/3 27/3 28/3 29/3 25/4 26/4 14/6 4/10 25/12 26/12 27/12 28/12"),
        "NT" to ("1/1 26/1 3/4 4/4 5/4 6/4 25/4 4/5 8/6 3/8 25/12 26/12 28/12" to "1/1 26/1 26/3 27/3 28/3 29/3 26/4 3/5 14/6 2/8 25/12 26/12 27/12 28/12"),
        "QLD" to ("1/1 26/1 3/4 4/4 5/4 6/4 25/4 4/5 5/10 25/12 26/12 28/12" to "1/1 26/1 26/3 27/3 28/3 29/3 26/4 3/5 4/10 25/12 26/12 27/12 28/12"),
        "SA" to ("1/1 26/1 9/3 3/4 4/4 5/4 6/4 25/4 8/6 5/10 25/12 26/12 28/12" to "1/1 26/1 8/3 26/3 27/3 28/3 29/3 25/4 14/6 4/10 25/12 26/12 27/12 28/12"),
        "TAS" to ("1/1 26/1 9/3 3/4 6/4 25/4 8/6 25/12 28/12" to "1/1 26/1 8/3 26/3 29/3 25/4 14/6 25/12 27/12 28/12"),
        "VIC" to ("1/1 26/1 9/3 3/4 4/4 5/4 6/4 25/4 8/6 25/9 3/11 25/12 26/12 28/12" to "1/1 26/1 8/3 26/3 27/3 28/3 29/3 25/4 14/6 2/11 25/12 26/12 27/12 28/12"),
        "WA" to ("1/1 26/1 2/3 3/4 5/4 6/4 25/4 27/4 1/6 28/9 25/12 26/12 28/12" to "1/1 26/1 1/3 26/3 28/3 29/3 25/4 26/4 7/6 27/9 25/12 26/12 27/12 28/12"))
    fun of(state: String): Set<LocalDate> = days[state]?.let { (a, b) -> (read(a, 2026) + read(b, 2027)).toSet() }.orEmpty()
    private fun read(s: String, year: Int) = s.split(' ').map { d -> LocalDate.of(year, d.substringAfter('/').toInt(), d.substringBefore('/').toInt()) }
    /** What to say about the days this state's list leaves out. */
    fun note(state: String): String = when (state) {
        "VIC" -> "The Friday before the 2027 AFL Grand Final had no date yet."
        "QLD" -> "The Brisbane show day and the evening of 24 December are not counted."
        "TAS" -> "Regatta, show, Recreation Day and Easter Tuesday are not counted, because they are not for everyone."
        "NT", "SA" -> "The evenings of 24 and 31 December are not counted."
        else -> ""
    }
}

// ---- pay and tax ----

/** One income year for an Australian resident. Each step is income above [first], taxed at [second] percent. Amounts are in dollars. */
@Serializable
data class TaxYear(val name: String, val steps: List<Pair<Double, Double>>, val medicare: Double, val medicareFrom: Double, val superRate: Double, val loan: List<Pair<Double, Double>>, /** Above this, [loanAll] percent of all of it. */ val loanAllFrom: Double, val loanAll: Double) {
    data class Bill(val tax: Double, val offset: Double, val medicare: Double, val loan: Double) { val total get() = tax + medicare + loan }
    fun on(income: Double, studyLoan: Boolean): Bill {
        val before = steps.mapIndexed { i, (from, rate) -> (minOf(income, steps.getOrNull(i + 1)?.first ?: Double.MAX_VALUE) - from).coerceAtLeast(0.0) * rate / 100 }.sum()
        // The low income offset cannot take tax below nothing.
        val low = when { income <= 37_500 -> 700.0; income <= 45_000 -> 700 - (income - 37_500) * 0.05; else -> (325 - (income - 45_000) * 0.015).coerceAtLeast(0.0) }
        val levy = minOf(income * medicare / 100, (income - medicareFrom) * 0.1).coerceAtLeast(0.0)
        val repay = if (!studyLoan) 0.0 else if (income > loanAllFrom) income * loanAll / 100 else loan.mapIndexed { i, (from, rate) -> (minOf(income, loan.getOrNull(i + 1)?.first ?: Double.MAX_VALUE) - from).coerceAtLeast(0.0) * rate / 100 }.sum()
        return Bill((before - low).coerceAtLeast(0.0), minOf(low, before), levy, repay)
    }
    companion object {
        private val read = LocalDate.of(2026, 12, 28)
        val y2027 = TaxYear("2026–27", listOf(18_200.0 to 15.0, 45_000.0 to 30.0, 135_000.0 to 37.0, 190_000.0 to 45.0), 2.0, 28_011.0, 12.0, listOf(69_528.0 to 15.0, 129_717.0 to 17.0), 186_050.0, 10.0)
        val y2026 = TaxYear("2025–26", listOf(18_200.0 to 16.0, 45_000.0 to 30.0, 135_000.0 to 37.0, 190_000.0 to 45.0), 2.0, 28_011.0, 12.0, listOf(67_000.0 to 15.0, 125_000.0 to 17.0), 179_285.0, 10.0)
        val builtIn = listOf(y2027, y2026)
        val sources = listOf(
            Source("Tax rates, Australian residents", "Australian Taxation Office, updated 13 August 2026", "https://www.ato.gov.au/tax-rates-and-codes/tax-rates-australian-residents", read),
            Source("Low income tax offset", "Australian Taxation Office, updated 1 December 2026", "https://www.ato.gov.au/individuals-and-families/income-deductions-offsets-and-records/tax-offsets/low-income-tax-offset", read),
            Source("Medicare levy reduction for low-income earners", "Australian Taxation Office, updated 30 June 2026", "https://www.ato.gov.au/individuals-and-families/medicare-and-private-health-insurance/medicare-levy/medicare-levy-reduction/medicare-levy-reduction-for-low-income-earners", read),
            Source("Study and training loan repayment thresholds and rates", "Australian Taxation Office, updated 30 June 2026", "https://www.ato.gov.au/tax-rates-and-codes/study-and-training-support-loans-rates-and-repayment-thresholds", read),
            Source("Super guarantee", "Australian Taxation Office, updated 17 April 2026", "https://www.ato.gov.au/tax-rates-and-codes/key-superannuation-rates-and-thresholds/super-guarantee", read))
        /** Lines such as "18200 15": income above, then percent. Null if a line cannot be read or they are out of order. */
        fun steps(text: String): List<Pair<Double, Double>>? = text.lines().filter { it.isNotBlank() }.map { l ->
            val p = l.replace(",", "").replace("$", "").replace("%", "").trim().split(Regex("\\s+")).map { it.toDoubleOrNull()?.takeIf { v -> v >= 0 && v.isFinite() } ?: return null }
            if (p.size != 2 || p[1] > 100) return null; p[0] to p[1]
        }.takeIf { l -> l.isNotEmpty() && l.zipWithNext().all { (a, b) -> a.first < b.first } }
    }
}
/** The owner's own year, for when the rates change before EverKit is updated. */
@Serializable data class TaxChoice(val own: TaxYear? = null)

enum class PayPer(val title: String, val aYear: Double) { HOUR("Hour", 52.0), WEEK("Week", 52.0), FORTNIGHT("Fortnight", 26.0), MONTH("Month", 12.0), YEAR("Year", 1.0) }
