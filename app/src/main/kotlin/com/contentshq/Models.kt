package com.contentshq

// From the owner's ContentsHQ app: what goes into its report. EverKit keeps the items themselves as its own records.

import java.math.BigInteger
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

/** Where a replacement value came from. [backed] ones can be checked by someone else. */
enum class Source(val label: String, val backed: Boolean) {
    QUOTE("Written quote", true), SHOP("Shop price", true), TECH("Technician or valuer", true), ESTIMATE("My estimate", false)
}
enum class PhotoKind(val label: String) { ITEM("Item"), DAMAGE("Damage"), PRICE("Quote or price"), RECEIPT("Receipt or proof"), TECH("Technician report") }
enum class EventKind(val label: String, val about: String) { INVENTORY("Home inventory", "What you own, before anything happens"), CLAIM("Insurance claim", "Items damaged, lost or stolen"), MOVE("Moving house", "Items packed, with declared values") }
enum class Outcome(val label: String) { UNDECIDED("Not decided"), REPLACE("Replace"), REPAIR("Repair") }

data class Place(val id: String = newId(), val name: String, val sort: Int = 0)

/** One line of the inventory. [unit] is today's cost of one, new. [paid] is history only and never adds to a total. */
data class Item(
    val id: String = newId(), val placeId: String, val name: String = "", val qty: Int = 1, val unit: Long? = null, val source: Source? = null, val shop: String = "", val link: String = "", val pricedOn: LocalDate? = null,
    val paid: Long? = null, val bought: String = "", val brand: String = "", val model: String = "", val serial: String = "", val condition: String = "", val notes: String = "", val createdAt: Long = System.currentTimeMillis(),
) { val total: Long? get() = unit?.let { Math.multiplyExact(it, qty.toLong()) } }

data class Photo(val id: String = newId(), val takenAt: Long = System.currentTimeMillis())
/** One photo can cover a whole group of items. */
data class PhotoLink(val photoId: String, val itemId: String, val kind: PhotoKind = PhotoKind.ITEM)

data class Event(val id: String = newId(), val kind: EventKind, val name: String, val reference: String = "", val date: LocalDate, val details: String = "", val createdAt: Long = System.currentTimeMillis())
data class EventItem(val eventId: String, val itemId: String, val damage: String = "", val outcome: Outcome = Outcome.UNDECIDED, val techNeeded: Boolean = false, val tech: String = "", val techOn: LocalDate? = null, val finding: String = "", val box: String = "")

data class Contents(val places: List<Place> = emptyList(), val items: List<Item> = emptyList(), val photos: List<Photo> = emptyList(), val links: List<PhotoLink> = emptyList(), val events: List<Event> = emptyList(), val eventItems: List<EventItem> = emptyList()) {
    private val byItem by lazy { links.groupBy { it.itemId } }
    fun photosOf(id: String): List<PhotoLink> = byItem[id].orEmpty()
    fun place(id: String) = places.firstOrNull { it.id == id }?.name ?: "No room"
    fun itemsOf(e: Event): List<Pair<Item, EventItem>> { val m = eventItems.filter { it.eventId == e.id }.associateBy { it.itemId }; return items.mapNotNull { i -> m[i.id]?.let { i to it } } }
}

object Money {
    fun format(v: Long): String { val a = BigInteger.valueOf(v).abs().toString().padStart(3, '0'); return (if (v < 0) "−" else "") + "$" + a.dropLast(2).reversed().chunked(3).joinToString(",").reversed() + "." + a.takeLast(2) }
}
val Long.money: String get() = Money.format(this)
private val dMonY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
val LocalDate.nice: String get() = format(dMonY)
