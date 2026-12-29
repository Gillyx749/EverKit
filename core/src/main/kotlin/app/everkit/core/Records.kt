package app.everkit.core

import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDate

enum class FieldType { TEXT, LONG_TEXT, NUMBER, MONEY, DATE, CHOICE }
data class Field(val key: String, val label: String, val type: FieldType = FieldType.TEXT, val choices: Map<String, String> = emptyMap(), /** Only wanted for an insurance claim, so the page keeps it out of the way. */ val claim: Boolean = false)

private val brand = Field("brand", "Brand")
private val model = Field("model", "Model")
private val serial = Field("serial", "Serial number")
private val barcode = Field("barcode", "Barcode")
private val bought = Field("bought", "Bought", FieldType.DATE)
private val paid = Field("paid", "Price paid", FieldType.MONEY)
private val condition = Field("condition", "Condition")

/** What kinds of record exist and which fields each one offers. Editors, search and export all read from here. */
enum class Kind(val folder: String, val label: String, val plural: String, val fields: List<Field>) {
    PROJECT("Projects", "Project", "Projects", listOf(
        Field("status", "Status", FieldType.CHOICE, linkedMapOf("idea" to "Idea", "active" to "Active", "hold" to "On hold", "done" to "Done", "archived" to "Archived")),
        Field("goal", "Goal", FieldType.LONG_TEXT), Field("deadline", "Deadline", FieldType.DATE), Field("budget", "Budget", FieldType.MONEY))),
    EQUIPMENT("Equipment", "Equipment", "Equipment", listOf(brand, model, serial, barcode, bought, paid,
        Field("warranty", "Warranty ends", FieldType.DATE), Field("usage", "Hours or distance", FieldType.NUMBER), condition)),
    ITEM("Inventory", "Item", "Inventory", listOf(
        Field("qty", "How many", FieldType.NUMBER), Field("value", "Cost to replace one", FieldType.MONEY),
        Field("source", "Where that price came from", FieldType.CHOICE, linkedMapOf("quote" to "Written quote", "shop" to "Shop price", "valuer" to "Technician or valuer", "estimate" to "My estimate")),
        Field("shop", "Shop or link"), Field("priced", "Priced on", FieldType.DATE), paid, bought, brand, model, serial, barcode, condition, Field("box", "Moving box"),
        Field("damage", "What happened to it", FieldType.LONG_TEXT, claim = true), Field("outcome", "What you are asking for", FieldType.CHOICE, linkedMapOf("replace" to "Replace", "repair" to "Repair"), true),
        Field("tech", "Looked at by", claim = true), Field("techOn", "Looked at on", FieldType.DATE, claim = true), Field("finding", "What they found", FieldType.LONG_TEXT, claim = true))),
    PLACE("Places", "Location", "Locations", emptyList()),
    DEVICE("Network", "Network device", "Network notebook", listOf(
        Field("type", "What it is", FieldType.CHOICE, linkedMapOf("server" to "Server", "pc" to "Computer", "nas" to "Storage", "router" to "Router", "switch" to "Switch", "wifi" to "Wi-Fi point", "vm" to "Virtual machine", "container" to "Container", "other" to "Something else")),
        Field("host", "Name on the network"), Field("ip", "IP address"), Field("mac", "MAC address"), Field("where", "Where it is"), Field("os", "System and version"), serial,
        Field("hardware", "Hardware", FieldType.LONG_TEXT), Field("services", "Services and their ports, one on each line", FieldType.LONG_TEXT), Field("storage", "Drives and shares", FieldType.LONG_TEXT),
        Field("cables", "Cables: which port goes where", FieldType.LONG_TEXT), Field("config", "Settings files and where they are", FieldType.LONG_TEXT),
        Field("backup", "What is backed up, and where", FieldType.LONG_TEXT), Field("restore", "How to bring it back, step by step", FieldType.LONG_TEXT)));

    val hasPlace get() = this == ITEM || this == EQUIPMENT || this == PLACE
    val hasLog get() = this == PROJECT || this == EQUIPMENT || this == DEVICE
    val logKinds get() = if (this == PROJECT) listOf(LogKind.NOTE, LogKind.COST) else listOf(LogKind.SERVICE, LogKind.FAULT, LogKind.FIX, LogKind.NOTE, LogKind.COST)
}

enum class LogKind(val label: String) { NOTE("Note"), COST("Cost"), SERVICE("Service"), FAULT("Fault"), FIX("Fix") }
/** One dated line in a project's or a machine's history. [amount] is in cents. */
data class LogLine(val date: LocalDate, val kind: LogKind, val text: String, val amount: Long? = null)
/** Something short you keep forgetting, such as a button combination. Shown at the top of the equipment page. */
data class Card(val title: String, val text: String)

data class Record(
    val id: String, val kind: Kind, val title: String, val notes: String = "",
    /** Values as typed. Dates are ISO dates and amounts are plain decimals. Something unreadable is kept, not dropped. */
    val fields: Map<String, String> = emptyMap(),
    /** The user's own fields, in order. */
    val custom: List<Pair<String, String>> = emptyList(),
    /** The location something is in, the project a project belongs to, or the device a device runs on. */
    val parent: String? = null,
    val cards: List<Card> = emptyList(), val log: List<LogLine> = emptyList(),
    val attachments: List<String> = emptyList(), val links: List<String> = emptyList(),
    val created: Instant, val updated: Instant, val revision: Int = 1, val trashedAt: Instant? = null,
    val extra: Map<String, JsonElement> = emptyMap(),
) {
    fun money(key: String): Long? = fields[key]?.let(Money::parse)
    fun date(key: String): LocalDate? = fields[key]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val qty: Int get() = fields["qty"]?.trim()?.toIntOrNull()?.takeIf { it in 0..1_000_000 } ?: 1
    /** Replacement cost of all of them. What was paid never counts towards it. */
    val total: Long? get() = money("value")?.let { it * qty }
    val spent: Long get() = log.sumOf { it.amount ?: 0 }
    fun matches(words: List<String>): Boolean {
        val all = listOf(title, notes) + fields.values + custom.flatMap { listOf(it.first, it.second) } + cards.flatMap { listOf(it.title, it.text) } + log.map { it.text }
        return words.all { w -> all.any { it.contains(w, ignoreCase = true) } }
    }
}

object RecordFormat {
    private const val FORMAT = "everkit-record/1"
    private val pretty = Json { prettyPrint = true }
    private fun strings(l: List<String>) = JsonArray(l.map(::JsonPrimitive))

    fun write(r: Record): ByteArray {
        val known = buildJsonObject {
            put("format", FORMAT); put("id", r.id); put("kind", r.kind.name.lowercase()); put("title", r.title)
            if (r.notes.isNotEmpty()) put("notes", r.notes)
            r.parent?.let { put("parent", it) }
            val fields = r.fields.filterValues { it.isNotBlank() }
            if (fields.isNotEmpty()) put("fields", JsonObject(fields.mapValues { JsonPrimitive(it.value) }))
            if (r.custom.isNotEmpty()) put("custom", JsonArray(r.custom.map { (l, v) -> buildJsonObject { put("label", l); put("value", v) } }))
            if (r.cards.isNotEmpty()) put("cards", JsonArray(r.cards.map { buildJsonObject { put("title", it.title); put("text", it.text) } }))
            if (r.log.isNotEmpty()) put("log", JsonArray(r.log.map { l -> buildJsonObject {
                put("date", l.date.toString()); put("kind", l.kind.name.lowercase()); put("text", l.text); l.amount?.let { put("amount", Money.plain(it)) } } }))
            if (r.attachments.isNotEmpty()) put("attachments", strings(r.attachments))
            if (r.links.isNotEmpty()) put("links", strings(r.links))
            put("created", r.created.toString()); put("updated", r.updated.toString()); put("revision", r.revision)
            r.trashedAt?.let { put("trashed", it.toString()) }
        }
        return pretty.encodeToString(JsonObject.serializer(), JsonObject(r.extra + known)).toByteArray()
    }

    private val KEYS = setOf("format", "id", "kind", "title", "notes", "parent", "fields", "custom", "cards", "log", "attachments", "links", "created", "updated", "revision", "trashed")

    fun parse(bytes: ByteArray): Record = try {
        val o = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
        fun list(k: String) = o[k]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        fun objects(k: String) = o[k]?.jsonArray?.map { it.jsonObject }.orEmpty()
        require(o.s("format") == FORMAT)
        val created = Instant.parse(o.s("created")!!)
        Record(
            id = o.s("id")!!.also { require(NoteFormat.isId(it)) }, kind = Kind.valueOf(o.s("kind")!!.uppercase()), title = o.s("title")!!,
            notes = o.s("notes").orEmpty(), fields = o["fields"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty(),
            custom = objects("custom").map { it.s("label")!! to it.s("value")!! }, parent = o.s("parent"),
            cards = objects("cards").map { Card(it.s("title")!!, it.s("text")!!) },
            log = objects("log").map { l -> LogLine(LocalDate.parse(l.s("date")!!), LogKind.valueOf(l.s("kind")!!.uppercase()), l.s("text")!!, l.s("amount")?.let { requireNotNull(Money.parse(it)) }) },
            attachments = list("attachments"), links = list("links"), created = created, updated = o.s("updated")?.let(Instant::parse) ?: created,
            revision = o["revision"]?.jsonPrimitive?.intOrNull ?: 1, trashedAt = o.s("trashed")?.let(Instant::parse), extra = o.filterKeys { it !in KEYS },
        )
    } catch (e: Exception) {
        throw VaultException("Not a record this version of EverKit can read. It was left alone.", e)
    }
}

/** Dollars and cents held as whole cents, so nothing is lost to rounding. From BudgetHQ and ContentsHQ. */
object Money {
    const val MAX = 1_000_000_000_00L
    private val shape = Regex("\\d+(\\.\\d{0,2})?|\\.\\d{1,2}")
    fun parse(s: String): Long? {
        val t = s.trim().replace(",", "").replace("$", "").replace(" ", "")
        if (!shape.matches(t)) return null
        return runCatching { java.math.BigDecimal(t).setScale(2).unscaledValue().longValueExact() }.getOrNull()?.takeIf { it <= MAX }
    }
    fun plain(cents: Long): String = java.math.BigDecimal.valueOf(cents, 2).toPlainString()
    fun show(cents: Long): String {
        val digits = java.math.BigInteger.valueOf(cents).abs().toString().padStart(3, '0')
        return (if (cents < 0) "−" else "") + "$" + digits.dropLast(2).reversed().chunked(3).joinToString(",").reversed() + "." + digits.takeLast(2)
    }
}

/** "House / Garage / Shelf 2". Stops at a loop, which could only come from editing files by hand. */
fun pathOf(id: String?, records: Map<String, Record>): String {
    val names = ArrayDeque<String>(); val seen = mutableSetOf<String>(); var at = id
    while (at != null && seen.add(at)) { val r = records[at]?.takeIf { it.trashedAt == null } ?: break; names.addFirst(r.title); at = r.parent }
    return names.joinToString(" / ")
}
/** True if [candidate] is [id] or sits anywhere inside it, so it cannot become the parent of [id]. */
fun isInside(candidate: String, id: String?, records: Map<String, Record>): Boolean {
    val seen = mutableSetOf<String>(); var at: String? = candidate
    while (at != null && seen.add(at)) { if (at == id) return true; at = records[at]?.parent }
    return false
}
