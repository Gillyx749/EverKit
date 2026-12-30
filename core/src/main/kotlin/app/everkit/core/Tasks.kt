package app.everkit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

enum class Repeat { NONE, DAILY, WEEKLY, MONTHLY, YEARLY }
enum class Priority { LOW, NORMAL, HIGH }
/** One line of a to-do's checklist. */
data class TaskStep(val text: String, val done: Boolean = false)

data class Task(
    val id: String,
    val title: String,
    val details: String = "",
    val due: LocalDate? = null,
    /** Time of the reminder on the due date, on the clock wherever the phone is. */
    val remind: LocalTime? = null,
    val repeat: Repeat = Repeat.NONE,
    /** The first date of a repeating to-do. Counting from it keeps the 31st on the 31st. */
    val anchor: LocalDate? = null,
    val priority: Priority = Priority.NORMAL,
    val doneAt: Instant? = null,
    /** When a repeating to-do was last ticked. It moves to its next date instead of staying done. */
    val lastDone: Instant? = null,
    val links: List<String> = emptyList(),
    val steps: List<TaskStep> = emptyList(),
    /** When it was given to someone, and when it was finished. Both are the owner's to set; ticking it fills in the second. */
    val allocated: LocalDate? = null, val completed: LocalDate? = null,
    val created: Instant,
    val updated: Instant,
    val revision: Int = 1,
    val trashedAt: Instant? = null,
    /** Fields from other versions of EverKit, kept as found. */
    val extra: Map<String, JsonElement> = emptyMap(),
) {
    val done get() = doneAt != null
    val reminderAt: LocalDateTime? get() = if (done || trashedAt != null || due == null || remind == null) null else due.atTime(remind)

    fun withSchedule(due: LocalDate?, remind: LocalTime?, repeat: Repeat): Task {
        val r = if (due == null) Repeat.NONE else repeat
        return copy(due = due, remind = remind.takeIf { due != null }, repeat = r,
            anchor = when { r == Repeat.NONE -> null; due == this.due && r == this.repeat -> anchor ?: due; else -> due })
    }

    /** A completed date ticks it off too. One that repeats is only finished by its tick, which moves it to the next date. */
    fun finishedOn(day: LocalDate?, now: Instant) = copy(completed = day, doneAt = if (day != null && repeat == Repeat.NONE) doneAt ?: now else doneAt)

    fun ticked(now: Instant, today: LocalDate): Task {
        if (done) return copy(doneAt = null, completed = null)
        if (repeat == Repeat.NONE || due == null) return copy(doneAt = now, completed = completed ?: today)
        // The next time round starts with nothing ticked.
        return copy(due = nextDate(anchor ?: due, repeat, maxOf(due, today)), lastDone = now, steps = steps.map { it.copy(done = false) })
    }
}

/** The first date in the series that is later than [after]. */
fun nextDate(anchor: LocalDate, repeat: Repeat, after: LocalDate): LocalDate {
    fun at(n: Long) = when (repeat) {
        Repeat.DAILY -> anchor.plusDays(n)
        Repeat.WEEKLY -> anchor.plusWeeks(n)
        Repeat.MONTHLY -> anchor.plusMonths(n)
        Repeat.YEARLY -> anchor.plusYears(n)
        Repeat.NONE -> throw IllegalArgumentException("Does not repeat")
    }
    val unit = when (repeat) {
        Repeat.DAILY -> java.time.temporal.ChronoUnit.DAYS; Repeat.WEEKLY -> java.time.temporal.ChronoUnit.WEEKS
        Repeat.MONTHLY -> java.time.temporal.ChronoUnit.MONTHS; else -> java.time.temporal.ChronoUnit.YEARS
    }
    var n = maxOf(0L, unit.between(anchor, after) - 1)
    while (!at(n).isAfter(after)) n++
    return at(n)
}

object TaskFormat {
    private const val FORMAT = "everkit-task/1"
    private val pretty = Json { prettyPrint = true }

    fun write(t: Task): ByteArray {
        val m = LinkedHashMap<String, JsonElement>()
        fun put(k: String, v: String?) { if (v != null) m[k] = JsonPrimitive(v) }
        put("format", FORMAT); put("id", t.id); put("title", t.title)
        if (t.details.isNotEmpty()) put("details", t.details)
        put("due", t.due?.toString()); put("remind", t.remind?.toString())
        if (t.repeat != Repeat.NONE) put("repeat", t.repeat.name.lowercase())
        put("anchor", t.anchor?.toString()); put("priority", t.priority.name.lowercase())
        put("done", t.doneAt?.toString()); put("lastDone", t.lastDone?.toString())
        put("allocated", t.allocated?.toString()); put("completed", t.completed?.toString())
        val steps = t.steps.filter { it.text.isNotBlank() }
        if (steps.isNotEmpty()) m["steps"] = JsonArray(steps.map { JsonObject(mapOf("text" to JsonPrimitive(it.text), "done" to JsonPrimitive(it.done))) })
        if (t.links.isNotEmpty()) m["links"] = JsonArray(t.links.map(::JsonPrimitive))
        put("created", t.created.toString()); put("updated", t.updated.toString()); m["revision"] = JsonPrimitive(t.revision)
        put("trashed", t.trashedAt?.toString())
        t.extra.forEach { (k, v) -> m.putIfAbsent(k, v) }
        return pretty.encodeToString(JsonObject.serializer(), JsonObject(m)).toByteArray()
    }

    /** Throws if the file is not a to-do. A half-understood to-do must not be saved over the original. */
    fun parse(bytes: ByteArray): Task = try {
        val o = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        val used = mutableSetOf("format")
        fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull.also { used += k }
        require(o["format"]?.jsonPrimitive?.contentOrNull == FORMAT)
        val created = Instant.parse(s("created")!!)
        Task(
            id = s("id")!!.also { require(NoteFormat.isId(it)) }, title = s("title")!!, details = s("details").orEmpty(),
            due = s("due")?.let(LocalDate::parse), remind = s("remind")?.let(LocalTime::parse),
            repeat = s("repeat")?.let { Repeat.valueOf(it.uppercase()) } ?: Repeat.NONE, anchor = s("anchor")?.let(LocalDate::parse),
            priority = s("priority")?.let { Priority.valueOf(it.uppercase()) } ?: Priority.NORMAL,
            doneAt = s("done")?.let(Instant::parse), lastDone = s("lastDone")?.let(Instant::parse),
            allocated = s("allocated")?.let(LocalDate::parse), completed = s("completed")?.let(LocalDate::parse),
            steps = o["steps"].also { used += "steps" }?.jsonArray?.map { it.jsonObject }?.map { TaskStep(it.getValue("text").jsonPrimitive.content, it["done"]?.jsonPrimitive?.contentOrNull == "true") }.orEmpty(),
            links = o["links"].also { used += "links" }?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
            created = created, updated = s("updated")?.let(Instant::parse) ?: created,
            revision = o["revision"].also { used += "revision" }?.jsonPrimitive?.intOrNull ?: 1,
            trashedAt = s("trashed")?.let(Instant::parse), extra = o.filterKeys { it !in used },
        )
    } catch (e: Exception) {
        throw VaultException("Not a to-do this version of EverKit can read. It was left alone.", e)
    }
}
