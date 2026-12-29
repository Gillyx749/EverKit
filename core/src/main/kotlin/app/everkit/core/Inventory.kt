package app.everkit.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Rules for a home contents list that would stand up in an insurance claim. Brought over from ContentsHQ. */
object Inventory {
    private const val STALE_DAYS = 90L
    /** Estimates at or above this are worth replacing with a quote. */
    private const val HIGH = 300_00L

    private val filler = "misc miscellaneous various assorted other random general stuff things items bits pieces etc contents belongings goods some lots bulk household personal and of my the a old new kids mens men's womens women's all".split(' ').toSet()
    private val broad = "clothing clothes clothings apparel shoes linen bedding towels kitchenware crockery utensils cookware dishes books dvds games tools toys electronics furniture appliances decor decorations jewellery jewelry toiletries makeup cosmetics accessories stationery food equipment gear valuables".split(' ').toSet()
    private val holders = setOf("box", "boxes", "bag", "bags", "pile")
    private val leading = Regex("^\\s*(a |the )?(box|bag|pile|load|bunch)(e?s)? (of|with)\\b")

    /** Catches entries an assessor would send back, such as "Misc clothing". */
    fun isVague(name: String): Boolean {
        val real = name.lowercase().replace(leading, " ").split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() && it !in filler && it.toIntOrNull() == null }
        return !(real.any { it !in broad && it !in holders } || real.size > 1 && real.last() in holders)
    }

    /** What is still missing before this entry could be relied on in a claim. */
    fun gaps(r: Record, today: LocalDate): List<String> = buildList {
        val value = r.money("value"); val source = r.fields["source"]
        val backed = source == "quote" || source == "shop" || source == "valuer"
        if (isVague(r.title)) add("The name is too general for a claim")
        if (value == null) add("No replacement price")
        if (r.attachments.isEmpty()) add("No photo")
        if (value != null) {
            if (source.isNullOrBlank()) add("Where the price came from is not set")
            if (backed && r.fields["shop"].isNullOrBlank() && r.attachments.size < 2) add("No quote, link or price photo")
            if (!backed && r.total!! >= HIGH) add("High value based on an estimate")
            r.date("priced")?.let { if (ChronoUnit.DAYS.between(it, today) > STALE_DAYS) add("Price is more than 90 days old") }
        }
    }

    private val costly = listOf("fridge", "mattress", "sofa", "couch", "lounge", "television", " tv", "laptop", "computer", "macbook", "ring", "necklace", "watch", "camera", "piano", "guitar", "washing", "dryer", "dishwasher", "bike", "bicycle", "console", "playstation", "xbox", "phone", "tablet", "ipad", " bed ", "wardrobe", "dining table", "mower", "drill", "vacuum", "suit")
    /** Items without a price, likely expensive ones first. A sorting guess only: it never becomes a value. */
    fun toPrice(items: List<Record>): List<Record> = items.filter { it.money("value") == null }.sortedWith(
        compareBy<Record> { r -> val n = " ${r.title.lowercase()} "; costly.indexOfFirst { it in n }.let { if (it < 0) costly.size else it } }.thenByDescending { it.qty }.thenBy { it.title.lowercase() })

    /** Lists for counting everyday things quickly. No prices are suggested: only the owner knows what theirs would cost. */
    val sheets: Map<String, List<String>> = linkedMapOf(
        "Clothing" to listOf("T-shirts", "Shirts and blouses", "Jumpers and hoodies", "Jackets and coats", "Jeans", "Pants", "Shorts", "Skirts", "Dresses", "Suits", "Activewear pieces", "Sleepwear sets", "Underwear", "Bras", "Socks (pairs)", "Swimwear", "Casual shoes (pairs)", "Work or dress shoes (pairs)", "Boots (pairs)", "Hats", "Belts", "Handbags"),
        "Bedding and linen" to listOf("Quilts", "Quilt cover sets", "Sheet sets", "Pillows", "Blankets and throws", "Mattress protectors", "Bath towels", "Hand towels", "Tea towels", "Tablecloths", "Curtains (pairs)", "Cushions"),
        "Kitchen" to listOf("Dinner plates", "Side plates", "Bowls", "Mugs", "Glasses", "Wine glasses", "Cutlery sets", "Knives", "Saucepans", "Frying pans", "Baking trays", "Mixing bowls", "Storage containers", "Chopping boards", "Cooking utensils"),
        "Books and media" to listOf("Paperback books", "Hardcover books", "Children's books", "Cookbooks", "Video games", "Board games", "DVDs and Blu-rays", "Vinyl records"),
        "Tools and garden" to listOf("Cordless drills", "Power saws", "Hammers", "Screwdrivers", "Spanner sets", "Socket sets", "Hand saws", "Ladders", "Spades and shovels", "Rakes", "Garden hoses", "Extension leads"),
        "Toys and kids" to listOf("Building block sets", "Dolls and figures", "Soft toys", "Puzzles", "Toy vehicles", "Craft sets", "Outdoor toys", "Ride-on toys"),
    )

    /** A cell that a spreadsheet will not take for a formula. */
    internal fun cell(s: String) = (if (s.firstOrNull() in setOf('=', '+', '-', '@', '\t', '\r')) "'$s" else s).let { if (it.any { c -> c in ",\"\n\r" }) "\"" + it.replace("\"", "\"\"") + "\"" else it }
    fun csv(items: List<Record>, all: Map<String, Record>): String {
        // A cell starting with one of these would run as a formula when the file is opened in a spreadsheet.
        val fields = Kind.ITEM.fields.filter { it.key != "qty" }
        val head = listOf("Location", "Item", "How many") + fields.map { it.label } + listOf("Total to replace", "Notes", "Photos and files")
        val rows = items.map { r -> Triple(pathOf(r.parent, all), r.title, r) }.sortedWith(compareBy({ it.first.lowercase() }, { it.second.lowercase() })).map { (place, title, r) ->
            listOf(place, title, r.qty.toString()) + fields.map { f -> val v = r.fields[f.key].orEmpty(); f.choices[v] ?: v } + listOf(r.total?.let(Money::plain).orEmpty(), r.notes, r.attachments.joinToString("; ") { it.substringAfterLast('/') })
        }
        return "\uFEFF" + (listOf(head) + rows).joinToString("\r\n", postfix = "\r\n") { it.joinToString(",", transform = ::cell) }
    }
}
