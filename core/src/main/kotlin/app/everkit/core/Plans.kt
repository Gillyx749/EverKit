package app.everkit.core

import kotlinx.serialization.Serializable

/** Something a part has to say about itself. [number] ones hold a plain number. */
class Spec(val key: String, val label: String, val unit: String = "", val number: Boolean = true)
enum class Slot(val title: String, val needed: Boolean, val specs: List<Spec>) {
    CPU("Processor", true, listOf(Spec("socket", "Socket", number = false), Spec("watts", "Most power", "W"))),
    BOARD("Motherboard", true, listOf(Spec("socket", "Socket", number = false), Spec("form", "Size, such as ATX or mATX", number = false), Spec("ram", "Memory type, such as DDR5", number = false), Spec("slots", "Memory slots"), Spec("most", "Most memory", "GB"), Spec("m2", "M.2 slots"), Spec("sata", "SATA ports"))),
    RAM("Memory", true, listOf(Spec("ram", "Type, such as DDR5", number = false), Spec("sticks", "Sticks"), Spec("size", "Size of each", "GB"))),
    GPU("Graphics card", false, listOf(Spec("watts", "Most power", "W"), Spec("length", "Length", "mm"), Spec("plugs", "8-pin power plugs it needs"))),
    STORAGE("Storage", true, listOf(Spec("m2", "M.2 drives"), Spec("sata", "SATA drives"))),
    COOLER("Cooler", false, listOf(Spec("socket", "Sockets it fits", number = false), Spec("watts", "Heat it can move", "W"), Spec("height", "Height", "mm"))),
    PSU("Power supply", true, listOf(Spec("watts", "Power", "W"), Spec("plugs", "8-pin graphics plugs"))),
    CASE("Case", true, listOf(Spec("form", "Board sizes it takes", number = false), Spec("length", "Longest graphics card", "mm"), Spec("height", "Tallest cooler", "mm"))),
    OTHER("Something else", false, emptyList())
}
@Serializable data class PcPart(val id: String, val slot: Slot, val name: String = "", val price: String = "", val specs: Map<String, String> = emptyMap())
@Serializable data class PcPlan(val id: String, val name: String, val parts: List<PcPart> = emptyList()) {
    val cost get() = parts.sumOf { Money.parse(it.price) ?: 0 }
    val unpriced get() = parts.count { Money.parse(it.price) == null }
    /** What fits, what does not, and what cannot be told yet. A blank is never taken as a yes. */
    fun checks(): List<Check> = buildList {
        fun all(s: Slot) = parts.filter { it.slot == s }
        fun say(p: PcPart) = p.name.ifBlank { p.slot.title }
        fun n(p: PcPart, k: String) = p.specs[k]?.let { Quantity.parse(it) }?.takeIf { it >= 0 }
        fun t(p: PcPart, k: String) = p.specs[k]?.uppercase()?.split(',', ';', '/')?.map { w -> w.filter { it.isLetterOrDigit() } }?.filter { it.isNotEmpty() }?.ifEmpty { null }
        fun label(p: PcPart, k: String) = p.slot.specs.first { it.key == k }.label.substringBefore(", such").let { if (it.startsWith("SATA") || it.startsWith("M.2")) it else it.replaceFirstChar(Char::lowercase) }
        fun check(what: String, needs: List<Pair<PcPart, String>>, text: Boolean = false, test: () -> String?) {
            val gap = needs.filter { (p, k) -> if (text) t(p, k) == null else n(p, k) == null }
            if (gap.isNotEmpty()) add(Check(null, "$what: not known. Fill in ${gap.joinToString(" and ") { (p, k) -> "the ${label(p, k)} of ${say(p)}" }}.")) else test().let { add(Check(it == null, if (it == null) "$what: fine" else "$what: $it")) }
        }
        val sizes = listOf("ITX", "MATX", "ATX", "EATX"); fun size(s: String) = when (s) { "MINIITX" -> "ITX"; "MICROATX", "UATX" -> "MATX"; "EXTENDEDATX" -> "EATX"; else -> s }
        for (b in all(Slot.BOARD)) {
            for (c in all(Slot.CPU)) check("Processor in the board", listOf(c to "socket", b to "socket"), true) { if (t(c, "socket")!![0] in t(b, "socket")!!) null else "${c.specs["socket"]} does not go in ${b.specs["socket"]}" }
            val ram = all(Slot.RAM)
            for (r in ram) check("Memory type", listOf(r to "ram", b to "ram"), true) { if (t(r, "ram")!![0] in t(b, "ram")!!) null else "the board takes ${b.specs["ram"]}, not ${r.specs["ram"]}" }
            if (ram.isNotEmpty()) {
                check("Memory slots", ram.map { it to "sticks" } + (b to "slots")) { val s = ram.sumOf { n(it, "sticks")!! }; if (s <= n(b, "slots")!!) null else "${Quantity.show(s)} sticks for ${Quantity.show(n(b, "slots")!!)} slots" }
                check("Amount of memory", ram.flatMap { listOf(it to "sticks", it to "size") } + (b to "most")) { val s = ram.sumOf { n(it, "sticks")!! * n(it, "size")!! }; if (s <= n(b, "most")!!) null else "${Quantity.show(s)} GB is more than the board takes" }
            }
            val drives = all(Slot.STORAGE)
            for ((k, name) in listOf("m2" to "M.2 drives", "sata" to "SATA drives")) if (drives.any { n(it, k) != 0.0 }) check(name, drives.map { it to k } + (b to k)) { val s = drives.sumOf { n(it, k)!! }; if (s <= n(b, k)!!) null else "${Quantity.show(s)} drives for ${Quantity.show(n(b, k)!!)} places" }
            for (c in all(Slot.CASE)) check("Board in the case", listOf(b to "form", c to "form"), true) { val f = size(t(b, "form")!![0]); val takes = t(c, "form")!!.map(::size)
                if (f in takes) null else if (f in sizes && takes.any { sizes.indexOf(it) > sizes.indexOf(f) }) return@check null else "a ${b.specs["form"]} board does not go in a case for ${c.specs["form"]}" }
        }
        for (k in all(Slot.COOLER)) {
            for (c in all(Slot.CPU)) { check("Cooler on the processor", listOf(c to "socket", k to "socket"), true) { if (t(c, "socket")!![0] in t(k, "socket")!!) null else "it does not fit ${c.specs["socket"]}" }; check("Cooling", listOf(c to "watts", k to "watts")) { if (n(k, "watts")!! >= n(c, "watts")!!) null else "the processor can make ${c.specs["watts"]} W and the cooler moves ${k.specs["watts"]} W" } }
            for (c in all(Slot.CASE)) check("Cooler in the case", listOf(k to "height", c to "height")) { if (n(k, "height")!! <= n(c, "height")!!) null else "it is ${Quantity.show(n(k, "height")!! - n(c, "height")!!)} mm too tall" }
        }
        val cards = all(Slot.GPU)
        for (g in cards) for (c in all(Slot.CASE)) check("Graphics card in the case", listOf(g to "length", c to "length")) { if (n(g, "length")!! <= n(c, "length")!!) null else "it is ${Quantity.show(n(g, "length")!! - n(c, "length")!!)} mm too long" }
        for (p in all(Slot.PSU)) {
            val load = (all(Slot.CPU) + cards).map { it to "watts" }
            // 75 W for the rest and a third spare, the same as the power supply calculator starts with.
            if (load.isNotEmpty()) check("Power", load + (p to "watts")) { val w = load.sumOf { n(it.first, "watts")!! } + 75; if (n(p, "watts")!! >= w * 1.3) null else "it could draw ${Quantity.show(w)} W, so look for ${Quantity.show(Math.ceil(w * 1.3 / 50) * 50)} W or more" }
            if (cards.isNotEmpty()) check("Graphics power plugs", cards.map { it to "plugs" } + (p to "plugs")) { val s = cards.sumOf { n(it, "plugs")!! }; if (s <= n(p, "plugs")!!) null else "it needs ${Quantity.show(s)} and the supply has ${p.specs["plugs"]}" }
        }
        val gone = Slot.entries.filter { it.needed && all(it).isEmpty() }
        if (gone.isNotEmpty()) add(Check(null, "Not chosen yet: ${gone.joinToString(", ") { it.title.lowercase() }}."))
    }
}
/** [ok] is null if it cannot be told. */
data class Check(val ok: Boolean?, val text: String)

/** Blank numbers are not known. They are left out of the sums, and the result says so. */
@Serializable data class Guest(val id: String, val name: String = "", val cores: Double? = null, val ram: Double? = null, val disk: Double? = null, val snapshots: Double? = null, val gpus: Double? = null, val net: String = "", val on: Boolean = true)
@Serializable data class HostPlan(val id: String, val name: String, val threads: Double? = null, val ram: Double? = null, val disk: Double? = null, val gpus: Double? = null, /** Kept for the host itself, in GB. */ val keep: Double = 4.0, /** PcPart of the disk left free, in percent. */ val spare: Double = 20.0, /** Virtual cores for each thread. */ val share: Double = 3.0, val guests: List<Guest> = emptyList()) {
    fun checks(): List<Check> = buildList {
        val on = guests.filter { it.on }
        fun line(what: String, unit: String, room: Double?, used: List<Pair<Guest, Double?>>, note: String = "") {
            val s = used.sumOf { it.second ?: 0.0 }; val gap = used.filter { it.second == null }.map { it.first.name.ifBlank { "one without a name" } }
            val more = if (gap.isEmpty()) "" else " Not known for ${gap.joinToString(", ")}."
            fun q(v: Double) = "${Quantity.show(v)} $unit".trim()
            add(if (room == null) Check(null, "$what: ${q(s)} wanted. Fill in what the host has.$more") else if (s > room + 1e-9) Check(false, "$what: ${q(s - room)} too much. ${q(s)} wanted and ${q(room)} to share out$note.$more") else Check(if (gap.isEmpty()) true else null, "$what: ${q(s)} of ${q(room)} used, ${q(room - s)} left$note.$more"))
        }
        line("Memory", "GB", ram?.let { maxOf(0.0, it - keep) }, on.map { it to it.ram })
        line("Processor", "virtual cores", threads?.let { it * share }, on.map { it to it.cores }, threads?.let { ", at ${Quantity.show(share)} for each of ${Quantity.show(it)} threads" }.orEmpty())
        // Something that is off still fills its disk.
        line("Disk", "GB", disk?.let { it * (1 - spare / 100) }, guests.map { g -> g to g.disk?.let { it * (1 + (g.snapshots ?: 0.0) / 100) } })
        val cards = on.filter { (it.gpus ?: 0.0) > 0 }; if (cards.isNotEmpty()) line("Graphics cards", "", gpus, cards.map { it to it.gpus })
        threads?.let { t -> on.filter { (it.cores ?: 0.0) > t }.forEach { add(Check(false, "${it.name.ifBlank { "One" }} has more cores than the host has threads, which only slows it down.")) } }
    }
}
@Serializable data class Plans(val pcs: List<PcPlan> = emptyList(), val hosts: List<HostPlan> = emptyList())
