package com.contentshq

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Catches entries an assessor would send back, such as "Misc clothing". */
object Vague {
    private val filler = setOf("misc", "miscellaneous", "various", "assorted", "other", "random", "general", "stuff", "things", "items", "bits", "pieces", "etc", "contents", "belongings", "goods", "some", "lots", "bulk", "household", "personal", "and", "of", "my", "the", "a", "old", "new", "kids", "mens", "men's", "womens", "women's", "all")
    private val broad = mapOf("clothing" to "Clothing", "clothes" to "Clothing", "clothings" to "Clothing", "apparel" to "Clothing", "shoes" to "Clothing", "linen" to "Bedding and linen", "bedding" to "Bedding and linen", "towels" to "Bedding and linen", "kitchenware" to "Kitchen", "crockery" to "Kitchen", "utensils" to "Kitchen", "cookware" to "Kitchen", "dishes" to "Kitchen",
        "books" to "Books and media", "dvds" to "Books and media", "games" to "Books and media", "tools" to "Tools and garden", "toys" to "Toys and kids", "electronics" to null, "furniture" to null, "appliances" to null, "decor" to null, "decorations" to null, "jewellery" to null, "jewelry" to null, "toiletries" to null, "makeup" to null, "cosmetics" to null, "accessories" to null, "stationery" to null, "food" to null, "equipment" to null, "gear" to null, "valuables" to null)

    private val holders = setOf("box", "boxes", "bag", "bags", "pile")
    data class Problem(val message: String, val sheet: String?)
    fun check(name: String): Problem? {
        val w = name.lowercase().replace(Regex("^\\s*(a |the )?(box|bag|pile|load|bunch)(e?s)? (of|with)\\b"), " ").split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() }
        if (w.isEmpty()) return Problem("Give this a name", null)
        val real = w.filter { it !in filler && it.toIntOrNull() == null }; val group = real.firstOrNull { it in broad }
        if (real.any { it !in broad && it !in holders } || real.size > 1 && real.last() in holders) return null
        return Problem("Too vague for a claim. What are they, and how many?", group?.let { broad[it] })
    }
}

enum class Gap(val label: String) {
    NAME("Name is missing or too vague"), PRICE("No replacement value"), PHOTO("No photo"), PROOF("No quote, link or price photo"), ESTIMATE("High value based on an estimate"), STALE("Price is more than 90 days old"), DAMAGE("No damage description"), TECH("Technician assessment still needed")
}

object Values {
    const val STALE_DAYS = 90L
    /** Estimates at or above this are worth replacing with a quote. */
    const val HIGH = 300_00L

    fun total(items: List<Item>): Long = items.sumOf { it.total ?: 0 }
    fun backed(i: Item, c: Contents): Boolean = i.unit != null && i.source?.backed == true && (i.link.isNotBlank() || c.photosOf(i.id).any { it.kind == PhotoKind.PRICE || it.kind == PhotoKind.TECH })
    fun backedTotal(items: List<Item>, c: Contents): Long = items.filter { backed(it, c) }.sumOf { it.total ?: 0 }

    fun gaps(i: Item, c: Contents, today: LocalDate, e: Event? = null, ei: EventItem? = null): List<Gap> = buildList {
        if (Vague.check(i.name) != null) add(Gap.NAME)
        if (i.unit == null) add(Gap.PRICE)
        if (c.photosOf(i.id).none { it.kind == PhotoKind.ITEM || it.kind == PhotoKind.DAMAGE }) add(Gap.PHOTO)
        if (i.unit != null) { if (i.source?.backed == true && !backed(i, c)) add(Gap.PROOF); if (i.source?.backed != true && i.total!! >= HIGH) add(Gap.ESTIMATE); if (i.pricedOn != null && ChronoUnit.DAYS.between(i.pricedOn, today) > STALE_DAYS) add(Gap.STALE) }
        if (e?.kind == EventKind.CLAIM && ei != null) { if (ei.damage.isBlank()) add(Gap.DAMAGE); if (ei.techNeeded && (ei.tech.isBlank() || ei.finding.isBlank())) add(Gap.TECH) }
    }
}

/** What a shared page gives us: a link, and a title when the browser sends one. */
object Shared {
    private val url = Regex("https?://\\S+")
    data class Link(val url: String, val shop: String)
    fun parse(text: String): Link? = url.find(text)?.value?.trimEnd('.', ',', ')', ']', '"', '\'')?.let { u -> val host = u.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':').substringAfterLast('@').removePrefix("www."); if ('.' !in host) null else Link(u, host) }
    fun safe(u: String) = url.matches(u.trim())
}

data class ReportOptions(val gaps: Boolean = true, val paid: Boolean = false, val serials: Boolean = true, val photos: Boolean = true, val address: Boolean = true)
data class Owner(val name: String = "", val address: String = "", val contact: String = "")

data class Evidence(val tag: String, val photoId: String, val kind: PhotoKind, val items: List<Int>)
data class Row(val no: Int, val item: Item, val extra: EventItem?, val gaps: List<Gap>, val evidence: List<String>)
data class RoomRows(val place: String, val rows: List<Row>) { val total get() = rows.sumOf { it.item.total ?: 0 } }
/** Every number in the PDF comes from here, so the summary, schedule and evidence always agree. */
data class Report(val event: Event, val owner: Owner, val on: LocalDate, val options: ReportOptions, val rooms: List<RoomRows>, val evidence: List<Evidence>, val backed: Long) {
    val rows get() = rooms.flatMap { it.rows }; val total get() = rooms.sumOf { it.total }; val count get() = rows.sumOf { it.item.qty }; val unpriced get() = rows.count { it.item.unit == null }

    companion object {
        fun build(c: Contents, e: Event, o: Owner, opt: ReportOptions, today: LocalDate): Report {
            val picked = c.itemsOf(e).associateBy { it.first.id }; val order = c.places.sortedWith(compareBy({ it.sort }, { it.name }))
            val sorted = order.map { p -> p to picked.values.filter { it.first.placeId == p.id }.sortedBy { it.first.createdAt } }.filter { it.second.isNotEmpty() }
            val no = sorted.flatMap { it.second }.mapIndexed { i, x -> x.first.id to i + 1 }.toMap()
            // A photo shared by several items is printed once and listed against each of them.
            val ev = ArrayList<Evidence>(); val tags = HashMap<String, MutableList<String>>()
            c.links.filter { it.itemId in no }.groupBy { it.photoId }.entries.sortedWith(compareBy({ x -> x.value.minOf { no.getValue(it.itemId) } }, { x -> x.value.first().kind.ordinal }, { it.key })).forEachIndexed { i, (pid, l) ->
                val t = "E${i + 1}"; ev += Evidence(t, pid, l.first().kind, l.map { no.getValue(it.itemId) }.sorted()); l.forEach { tags.getOrPut(it.itemId) { ArrayList() } += t } }
            val rooms = sorted.map { (p, l) -> RoomRows(p.name, l.map { (i, x) -> Row(no.getValue(i.id), i, x, Values.gaps(i, c, today, e, x), tags[i.id].orEmpty()) }) }
            return Report(e, o, today, opt, rooms, ev, Values.backedTotal(picked.values.map { it.first }, c))
        }
    }
}
