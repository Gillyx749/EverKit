package com.contentshq

import app.everkit.core.Kind
import app.everkit.core.NoteFormat
import app.everkit.core.Record
import app.everkit.core.RecordFile
import org.json.JSONException
import org.json.JSONObject
import java.io.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import javax.crypto.*
import javax.crypto.spec.*
import app.everkit.core.Money as Cash

// Where EverKit's inventory meets the code from ContentsHQ.

/** What a picture shows, from words in its file's name. ContentsHQ's own pictures are named this way when they are brought in. */
internal fun kindOf(file: String): PhotoKind = file.lowercase().let { n -> when { "damage" in n -> PhotoKind.DAMAGE; "receipt" in n || "invoice" in n -> PhotoKind.RECEIPT; "quote" in n || "price" in n -> PhotoKind.PRICE; "technician" in n -> PhotoKind.TECH; else -> PhotoKind.ITEM } }
private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")

/** [place] gives the full name of where something is. */
fun reportOf(event: Event, items: List<Record>, place: (Record) -> String, owner: Owner, options: ReportOptions, today: LocalDate): Report {
    val names = items.map(place).distinct().sortedWith(compareBy({ it.isEmpty() }, { it.lowercase() }))
    val list = items.sortedBy { it.title.lowercase() }.mapIndexed { i, r ->
        val shop = r.fields["shop"].orEmpty(); val link = Shared.parse(shop)
        Item(r.id, place(r), r.title, r.qty, r.money("value"), when (r.fields["source"]) { "quote" -> Source.QUOTE; "shop" -> Source.SHOP; "valuer" -> Source.TECH; "estimate" -> Source.ESTIMATE; else -> null }, link?.shop ?: shop, link?.url.orEmpty(), r.date("priced"),
            r.money("paid"), r.date("bought")?.nice ?: r.fields["bought"].orEmpty(), r.fields["brand"].orEmpty(), r.fields["model"].orEmpty(), r.fields["serial"].orEmpty(), r.fields["condition"].orEmpty(), createdAt = i.toLong())
    }
    val links = items.flatMap { r -> r.attachments.filter { it.substringAfterLast('.').lowercase() in PICTURES }.map { PhotoLink(it, r.id, kindOf(it.substringAfterLast('/'))) } }
    val extra = items.map { r -> EventItem(event.id, r.id, r.fields["damage"].orEmpty(), when (r.fields["outcome"]) { "replace" -> Outcome.REPLACE; "repair" -> Outcome.REPAIR; else -> Outcome.UNDECIDED }, false, r.fields["tech"].orEmpty(), r.date("techOn"), r.fields["finding"].orEmpty(), r.fields["box"].orEmpty()) }
    return Report.build(Contents(names.mapIndexed { i, n -> Place(n, n.ifEmpty { "No location" }, i) }, list, links.map { Photo(it.photoId) }.distinctBy { it.id }, links, listOf(event), extra), event, owner, options, today)
}

/** Everything in a ContentsHQ backup, as EverKit records that keep their ContentsHQ ids. Pictures wait in [folder]. */
class Brought(val records: List<Record>, /** For each record, the pictures to add to it. The same file may be on several. */ val pictures: Map<String, List<File>>, val owner: Owner)

/** Reads a whole "CHQB" file and checks every part of it before anything is used. The format is described in ContentsHQ's Backup.kt. */
object ChqBackup {
    fun read(input: InputStream, password: CharArray, folder: File): Brought = try {
        val s = DataInputStream(BufferedInputStream(input)); val head = ByteArray(25).also(s::readFully); val h = ByteBuffer.wrap(head)
        if (!ByteArray(4).also { h.get(it) }.contentEquals("CHQB".toByteArray())) throw IOException("This is not a ContentsHQ backup file.")
        if (h.get().toInt() != 1) throw IOException(NEWER); val rounds = h.int; if (rounds !in 100_000..5_000_000) throw IOException(DAMAGED)
        val spec = PBEKeySpec(password, ByteArray(16).also { h.get(it) }, rounds, 256); val key = try { SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES") } finally { spec.clearPassword() }
        var n = 0
        fun next(): ByteArray { val len = s.readInt(); if (len !in 16..200_000_000) throw IOException(DAMAGED); val iv = ByteArray(12).also(s::readFully); val e = ByteArray(len).also(s::readFully)
            return Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)); updateAAD(head + ByteBuffer.allocate(4).putInt(n++).array()); doFinal(e) } }
        val root = JSONObject(next().decodeToString()); if (root.getInt("schema") > 1) throw IOException(NEWER)
        val t = root.getJSONObject("tables"); fun rows(name: String) = t.optJSONArray(name)?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()
        val links = rows("PhotoLink"); val names = rows("Item").associate { it.getString("id") to it.getString("name") }; val files = HashMap<String, File>()
        root.getJSONArray("photos").let { a -> for (i in 0 until a.length()) { val o = a.getJSONObject(i); val id = o.getString("id"); val b = next()
            if (!NoteFormat.isId(id) || MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) } != o.getString("sha")) throw IOException(DAMAGED)
            val l = links.firstOrNull { it.getString("photoId") == id }; val what = when (l?.getString("kind")) { "DAMAGE" -> " damage"; "PRICE" -> " price"; "RECEIPT" -> " receipt"; "TECH" -> " technician"; else -> "" }
            val name = names[l?.getString("itemId")].orEmpty().replace(Regex("[^\\p{L}\\p{N} ,'()-]+"), " ").trim().take(50).ifEmpty { "Photo" }
            files[id] = File(folder.also { it.mkdirs() }, "$name$what ${i + 1}.jpg").also { it.writeBytes(b) } } }
        fun JSONObject.s(k: String) = if (isNull(k)) "" else getString(k)
        fun JSONObject.l(k: String) = if (isNull(k)) null else getLong(k)
        fun JSONObject.day(k: String) = l(k)?.let { LocalDate.ofEpochDay(it).toString() }.orEmpty()
        fun JSONObject.cash(k: String) = l(k)?.let(Cash::plain).orEmpty()
        fun rec(id: String, kind: Kind, title: String, notes: String = "", fields: Map<String, String> = emptyMap(), parent: String? = null, links: List<String> = emptyList()): Record { if (!NoteFormat.isId(id)) throw IOException(DAMAGED); return Record(id, kind, title, notes, fields.filterValues { it.isNotBlank() }, parent = parent, links = links, created = Instant.EPOCH, updated = Instant.EPOCH) }
        val inEvents = rows("EventItem"); val events = rows("Event").associateBy { it.getString("id") }
        val places = rows("Place").map { rec(it.getString("id"), Kind.PLACE, it.s("name").ifBlank { "Room" }) }
        val items = rows("Item").map { o -> val id = o.getString("id")
            // If something is in more than one event, the item shows the latest. The event's own page keeps what each of them said.
            val e = inEvents.filter { it.getString("itemId") == id }.sortedBy { events[it.getString("eventId")]?.l("date") ?: 0 }; fun last(k: String) = e.lastOrNull { it.s(k).isNotBlank() }?.s(k).orEmpty()
            rec(id, Kind.ITEM, o.s("name").ifBlank { "Unnamed item" }, o.s("notes"), mapOf("qty" to "${o.getLong("qty")}", "value" to o.cash("unit"), "source" to when (o.s("source")) { "QUOTE" -> "quote"; "SHOP" -> "shop"; "TECH" -> "valuer"; "ESTIMATE" -> "estimate"; else -> "" },
                "shop" to listOf(o.s("shop"), o.s("link")).filter { it.isNotBlank() }.joinToString(" "), "priced" to o.day("pricedOn"), "paid" to o.cash("paid"), "bought" to o.s("bought"), "brand" to o.s("brand"), "model" to o.s("model"), "serial" to o.s("serial"), "condition" to o.s("condition"),
                "box" to last("box"), "damage" to last("damage"), "outcome" to last("outcome").lowercase().takeIf { it == "replace" || it == "repair" }.orEmpty(), "tech" to last("tech"), "techOn" to (e.lastOrNull { !it.isNull("techOn") }?.day("techOn").orEmpty()), "finding" to last("finding")), o.getString("placeId")) }
        val pages = events.values.map { v -> val id = v.getString("id"); val mine = inEvents.filter { it.getString("eventId") == id }
            val lines = mine.map { x -> "- " + names[x.getString("itemId")].orEmpty().ifBlank { "Unnamed item" } + listOfNotNull(x.s("damage").ifBlank { null }, x.s("outcome").takeIf { it == "REPLACE" || it == "REPAIR" }?.lowercase(), x.s("tech").ifBlank { null }?.let { "looked at by $it" + x.day("techOn").let { d -> if (d.isEmpty()) "" else " on $d" } }, x.s("finding").ifBlank { null }, "still needs a technician".takeIf { x.l("techNeeded") == 1L && x.s("finding").isBlank() }, x.s("box").ifBlank { null }?.let { "box $it" }).joinToString("; ").let { if (it.isEmpty()) "" else ": $it" } }
            val kind = EventKind.entries.firstOrNull { it.name == v.s("kind") }?.label ?: "Event"
            rec(id, Kind.PROJECT, v.s("name").ifBlank { kind }, (listOf("$kind from ContentsHQ, dated ${v.day("date")}.", v.s("reference").let { if (it.isBlank()) "" else "Reference: $it" }, v.s("details")).filter { it.isNotBlank() } + lines).joinToString("\n"), links = mine.map { it.getString("itemId") }) }
        Brought(places + items + pages, links.groupBy({ it.getString("itemId") }) { files[it.getString("photoId")] ?: throw IOException(DAMAGED) }, root.optJSONObject("owner").let { Owner(it?.optString("name").orEmpty(), it?.optString("address").orEmpty(), it?.optString("contact").orEmpty()) })
    } catch (e: AEADBadTagException) { throw IOException("That is the wrong password, or the file is damaged. Nothing was brought in.") } catch (e: EOFException) { throw IOException("This backup file is cut short. Nothing was brought in.") } catch (e: JSONException) { throw IOException(DAMAGED) }

    private const val DAMAGED = "This backup file is damaged. Nothing was brought in."; private const val NEWER = "This backup was made by a newer version of ContentsHQ than EverKit knows."
}
