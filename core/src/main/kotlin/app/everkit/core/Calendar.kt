package app.everkit.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Something on a date. [time] is null for a whole day. */
data class CalendarEvent(
    val uid: String, val title: String, val date: LocalDate, val time: LocalTime? = null, val minutes: Int = 0, val repeat: Repeat = Repeat.NONE,
    val details: String = "", /** Why it will not come over exactly, in words for the user. */ val caution: String? = null,
)

/** Calendar files (iCalendar, RFC 5545), as other calendar apps save and open them. */
object CalendarFile {
    const val MAX_BYTES = 10_000_000
    private const val MAX_EVENTS = 20_000
    private val DATE = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    private class Line(val name: String, val params: Map<String, String>, val value: String)

    /** Every event it could understand, and how many it could not. Times come out on the clock of [zone]. Throws if it is not a calendar file. */
    fun read(text: String, zone: ZoneId): Pair<List<CalendarEvent>, Int> {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').replace(Regex("\n[ \t]"), "").split('\n')
        if (lines.none { it.trim().equals("BEGIN:VCALENDAR", true) }) throw VaultException("This is not a calendar file.")
        val out = mutableListOf<CalendarEvent>(); var failed = 0
        val inside = ArrayDeque<String>(); var event: MutableList<Line>? = null
        for (raw in lines) {
            val l = parse(raw) ?: continue
            when (l.name) {
                "BEGIN" -> { inside.addLast(l.value.uppercase()); if (l.value.equals("VEVENT", true)) event = mutableListOf() }
                "END" -> {
                    if (l.value.equals("VEVENT", true)) event?.let { e ->
                        if (out.size + failed >= MAX_EVENTS) throw VaultException("This file has too many events to bring in at once.")
                        val made = runCatching { event(e, zone) }.getOrNull()
                        if (made != null) out += made else if (e.none { it.name == "STATUS" && it.value.equals("CANCELLED", true) }) failed++
                        event = null
                    }
                    if (inside.lastOrNull().equals(l.value, true)) inside.removeLast()
                }
                // An alarm inside an event has fields of its own.
                else -> if (inside.lastOrNull() == "VEVENT") event?.add(l)
            }
        }
        // A changed copy of one date in a series carries the same name as the series.
        return out.sortedWith(compareBy({ it.date }, { it.time ?: LocalTime.MIN })) to failed
    }

    private fun parse(raw: String): Line? {
        // The first colon outside quotation marks ends the name.
        var quoted = false; var at = -1
        for ((i, c) in raw.withIndex()) if (c == '"') quoted = !quoted else if (c == ':' && !quoted) { at = i; break }
        if (at <= 0) return null
        val head = raw.substring(0, at).split(Regex(";(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)"))
        return Line(head[0].uppercase(), head.drop(1).associate { it.substringBefore('=').uppercase() to it.substringAfter('=', "").trim('"') }, raw.substring(at + 1))
    }

    private fun event(e: List<Line>, zone: ZoneId): CalendarEvent? {
        fun one(n: String) = e.firstOrNull { it.name == n }
        if (one("STATUS")?.value.equals("CANCELLED", true)) return null
        val start = one("DTSTART") ?: return null
        val cautions = mutableListOf<String>()
        val whole = start.params["VALUE"].equals("DATE", true) || !start.value.contains('T')
        val from = if (whole) LocalDate.parse(start.value.trim().take(8), DATE).atStartOfDay() else moment(start, zone, cautions)
        val to = one("DTEND")?.let { runCatching { if (whole) LocalDate.parse(it.value.trim().take(8), DATE).atStartOfDay() else moment(it, zone, mutableListOf()) }.getOrNull() }
        val length = to?.let { java.time.Duration.between(from, it).toMinutes() } ?: one("DURATION")?.let { runCatching { java.time.Duration.parse(it.value.trim()).toMinutes() }.getOrNull() } ?: 0
        if (whole && length > 1440) cautions += "It lasts ${length / 1440} days. Only the first is kept."
        val rule = one("RRULE")?.value
        val repeat = if (rule == null) Repeat.NONE else repeat(rule, from.toLocalDate()) ?: Repeat.NONE.also { cautions += "It repeats in a way EverKit cannot follow. Only this date is kept." }
        if (repeat != Repeat.NONE && e.any { it.name == "EXDATE" }) cautions += "Some dates were taken out of the series. EverKit will show them."
        if (one("RECURRENCE-ID") != null) cautions += "This is a changed date in a series."
        val place = one("LOCATION")?.let { plain(it.value) }?.takeIf { it.isNotBlank() }
        val details = listOfNotNull(place?.let { "Where: $it" }, one("DESCRIPTION")?.let { plain(it.value).trim() }?.takeIf { it.isNotEmpty() }).joinToString("\n\n").take(20_000)
        val uid = (one("UID")?.value?.trim().orEmpty().ifEmpty { "${start.value} ${one("SUMMARY")?.value}" } + (one("RECURRENCE-ID")?.let { " ${it.value}" } ?: "")).take(500)
        return CalendarEvent(uid, one("SUMMARY")?.let { plain(it.value) }?.replace('\n', ' ')?.trim()?.take(300)?.ifEmpty { null } ?: "Untitled event", from.toLocalDate(), if (whole) null else from.toLocalTime(), if (whole) 0 else length.coerceIn(0, 1_000_000).toInt(), repeat, details, cautions.joinToString(" ").ifEmpty { null })
    }

    private fun moment(l: Line, zone: ZoneId, cautions: MutableList<String>): LocalDateTime {
        val v = l.value.trim()
        val t = LocalDateTime.parse(v.removeSuffix("Z"), STAMP)
        if (v.endsWith("Z")) return t.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDateTime()
        val name = l.params["TZID"] ?: return t // no zone means the clock wherever you are
        val from = runCatching { ZoneId.of(name) }.getOrNull() ?: WINDOWS[name]?.let(ZoneId::of)
        if (from == null) { cautions += "Its time zone, “$name”, is not known, so the time is as written."; return t }
        return t.atZone(from).withZoneSameInstant(zone).toLocalDateTime()
    }
    /** Names Outlook writes for zones in and near Australia, from Unicode's windowsZones list. */
    private val WINDOWS = mapOf("AUS Eastern Standard Time" to "Australia/Sydney", "E. Australia Standard Time" to "Australia/Brisbane", "Cen. Australia Standard Time" to "Australia/Adelaide", "AUS Central Standard Time" to "Australia/Darwin",
        "W. Australia Standard Time" to "Australia/Perth", "Tasmania Standard Time" to "Australia/Hobart", "New Zealand Standard Time" to "Pacific/Auckland", "GMT Standard Time" to "Europe/London", "Eastern Standard Time" to "America/New_York", "Pacific Standard Time" to "America/Los_Angeles")

    private val WEEKDAY = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    /** Null if it is more than EverKit's own repeats can say. */
    private fun repeat(rule: String, day: LocalDate): Repeat? {
        val p = rule.trim().uppercase().split(';').filter { it.isNotBlank() }.associate { it.substringBefore('=') to it.substringAfter('=', "") }.toMutableMap()
        val f = p.remove("FREQ"); p.remove("WKST"); if (p["INTERVAL"] == "1") p.remove("INTERVAL")
        if (f == "WEEKLY" && p["BYDAY"] == WEEKDAY[day.dayOfWeek.value - 1]) p.remove("BYDAY")
        if (f == "MONTHLY" || f == "YEARLY") { if (f == "YEARLY" && p["BYMONTH"]?.toIntOrNull() == day.monthValue) p.remove("BYMONTH"); if (p["BYMONTHDAY"]?.toIntOrNull() == day.dayOfMonth) p.remove("BYMONTHDAY") }
        if (p["BYSETPOS"] == "-1" && p["BYMONTHDAY"]?.startsWith("28,29") == true) { p.remove("BYSETPOS"); p.remove("BYMONTHDAY") } // as written below
        return if (p.isNotEmpty()) null else when (f) { "DAILY" -> Repeat.DAILY; "WEEKLY" -> Repeat.WEEKLY; "MONTHLY" -> Repeat.MONTHLY; "YEARLY" -> Repeat.YEARLY; else -> null }
    }
    private fun plain(s: String) = Regex("\\\\([nN,;\\\\])").replace(s) { if (it.groupValues[1].lowercase() == "n") "\n" else it.groupValues[1] }
    private fun escaped(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\n").replace("\n", "\\n")

    /** Times are written without a zone, which means the clock wherever the phone is, as EverKit's reminders work. [anchors] gives the first date of a series that falls on the 29th to 31st. */
    fun write(events: List<CalendarEvent>, now: Instant, anchors: Map<String, LocalDate> = emptyMap()): String = buildString {
        fun line(s: String) { // no line may be longer than 75 bytes, and a letter must not be cut in half
            var width = 0
            s.codePoints().forEach { c -> val t = String(Character.toChars(c)); val n = t.toByteArray().size; if (width + n > 74) { append("\r\n "); width = 1 }; append(t); width += n }
            append("\r\n")
        }
        line("BEGIN:VCALENDAR"); line("VERSION:2.0"); line("PRODID:-//EverKit//EverKit//EN"); line("CALSCALE:GREGORIAN")
        val stamp = STAMP.format(now.atOffset(ZoneOffset.UTC)) + "Z"
        for (e in events) {
            line("BEGIN:VEVENT"); line("UID:" + escaped(e.uid)); line("DTSTAMP:$stamp"); line("SUMMARY:" + escaped(e.title))
            if (e.time == null) line("DTSTART;VALUE=DATE:" + DATE.format(e.date)) else { line("DTSTART:" + STAMP.format(e.date.atTime(e.time))); line("DURATION:PT${e.minutes.coerceAtLeast(1)}M") }
            val a = anchors[e.uid] ?: e.date
            when (e.repeat) {
                Repeat.NONE -> {}
                // Other calendars skip a month that has no 31st. EverKit uses its last day.
                Repeat.MONTHLY -> line("RRULE:FREQ=MONTHLY" + if (a.dayOfMonth > 28) ";BYMONTHDAY=" + (28..a.dayOfMonth).joinToString(",") + ";BYSETPOS=-1" else "")
                Repeat.YEARLY -> line("RRULE:FREQ=YEARLY" + if (a.monthValue == 2 && a.dayOfMonth == 29) ";BYMONTH=2;BYMONTHDAY=28,29;BYSETPOS=-1" else "")
                else -> line("RRULE:FREQ=" + e.repeat.name)
            }
            if (e.details.isNotEmpty()) line("DESCRIPTION:" + escaped(e.details))
            if (e.time != null) { line("BEGIN:VALARM"); line("ACTION:DISPLAY"); line("DESCRIPTION:" + escaped(e.title)); line("TRIGGER:PT0M"); line("END:VALARM") }
            line("END:VEVENT")
        }
        line("END:VCALENDAR")
    }
}

/** Where a to-do came from, so that bringing the same file in twice does not double it. */
const val CALENDAR_UID = "calendarUid"
/** How long the event was, so that it is as long when it goes back out. */
const val CALENDAR_MINUTES = "calendarMinutes"
/** A series that began before [today] starts at its next date, so that it is not overdue at once. */
fun CalendarEvent.toTask(today: LocalDate): Task = Task("", title, details, created = Instant.EPOCH, updated = Instant.EPOCH, extra = mapOf(CALENDAR_UID to kotlinx.serialization.json.JsonPrimitive(uid)) + if (time != null && minutes > 0) mapOf(CALENDAR_MINUTES to kotlinx.serialization.json.JsonPrimitive(minutes)) else emptyMap()).withSchedule(date, time, repeat).let { if (repeat != Repeat.NONE && date < today) it.copy(due = nextDate(date, repeat, today.minusDays(1))) else it }
fun Task.calendarUid(): String? = (extra[CALENDAR_UID] as? kotlinx.serialization.json.JsonPrimitive)?.content
fun Task.toEvent(): CalendarEvent? = due?.let { CalendarEvent("$id@everkit", title, it, remind, (extra[CALENDAR_MINUTES] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()?.takeIf { m -> m in 1..100_000 } ?: 15, repeat, details) }
/** The days in [from]..[to] on which this to-do falls. A repeating one shows ahead of its next date. */
fun Task.dates(from: LocalDate, to: LocalDate): List<LocalDate> {
    var d = due ?: return emptyList()
    if (repeat == Repeat.NONE || done) return if (d in from..to) listOf(d) else emptyList()
    if (d < from) d = nextDate(anchor ?: d, repeat, from.minusDays(1))
    val out = mutableListOf<LocalDate>()
    while (d <= to) { out += d; d = nextDate(anchor ?: due, repeat, d) }
    return out
}
