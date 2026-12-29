package app.everkit.core

import java.time.LocalDate

/** Checks over the devices in the network notebook, and the book that says how to put it all back. */
object Network {
    private val MAC = Regex("([0-9A-Fa-f]{2}[:-]?){5}[0-9A-Fa-f]{2}")
    private fun words(s: String?) = s.orEmpty().split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }
    private fun plainMac(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
    /** The same address however it was typed, or null if it is not one. */
    private fun plainIp(s: String): String? = runCatching { val a = s.substringBefore('/'); Subnet.of(a + if (':' in a) "/128" else "/32").network }.getOrNull()

    fun faults(all: List<Record>): List<String> = buildList {
        val devices = all.sortedBy { it.title.lowercase() }
        for (d in devices) {
            words(d.fields["ip"]).filter { !it.equals("dhcp", true) && plainIp(it) == null }.forEach { add("${d.title}: “$it” is not an IP address.") }
            words(d.fields["mac"]).filter { !MAC.matches(it) }.forEach { add("${d.title}: “$it” is not a MAC address.") }
        }
        fun twice(what: String, of: (Record) -> List<String>) = devices.flatMap { d -> of(d).distinct().map { it to d.title } }.groupBy({ it.first }, { it.second }).filter { it.value.size > 1 }.forEach { (k, l) -> add("${l.joinToString(" and ")} have the same $what, ${k.substringBefore("/32").substringBefore("/128")}.") }
        twice("IP address") { d -> words(d.fields["ip"]).mapNotNull(::plainIp) }
        twice("MAC address") { d -> words(d.fields["mac"]).filter(MAC::matches).map { plainMac(it).chunked(2).joinToString(":") } }
        twice("network name") { d -> words(d.fields["host"]).map { it.lowercase() } }
    }

    /** Each device with how deep it sits, so that what something runs on always comes before it. */
    fun tree(devices: List<Record>): List<Pair<Record, Int>> {
        val ids = devices.associateBy { it.id }; val out = mutableListOf<Pair<Record, Int>>(); val seen = mutableSetOf<String>()
        fun walk(d: Record, depth: Int) { if (!seen.add(d.id)) return; out += d to depth; devices.filter { it.parent == d.id }.sortedBy { it.title.lowercase() }.forEach { walk(it, depth + 1) } }
        devices.filter { it.parent == null || it.parent !in ids }.sortedBy { it.title.lowercase() }.forEach { walk(it, 0) }
        devices.forEach { walk(it, 0) } // only reached by a loop, which hand editing could make
        return out
    }

    fun book(devices: List<Record>, today: LocalDate): String = buildString {
        val tree = tree(devices); val names = devices.associate { it.id to it.title }
        append("Made on $today from the network notebook. Bring things back in this order: each one comes after what it runs on.\n\n## What there is\n")
        tree.forEach { (d, n) -> append("  ".repeat(n)).append("- ").append(d.title).append(listOfNotNull(Kind.DEVICE.fields[0].choices[d.fields["type"]], d.fields["ip"]).joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" }).append('\n') }
        val thin = tree.map { it.first }.filter { it.fields["restore"].isNullOrBlank() }
        if (thin.isNotEmpty()) append("\n**Nothing written yet about how to bring back:** ${thin.joinToString(", ") { it.title }}.\n")
        for ((d, _) in tree) {
            append("\n## ${d.title}\n"); d.parent?.let { names[it] }?.let { append("- **Runs on:** $it\n") }
            for (f in Kind.DEVICE.fields) { val v = d.fields[f.key]?.trim()?.ifEmpty { null } ?: continue
                if (f.type == FieldType.LONG_TEXT) append("\n### ${f.label}\n${v.lines().joinToString("\n") { "- ${it.trim()}" }}\n") else append("- **${f.label}:** ${f.choices[v] ?: v}\n") }
            d.custom.filter { it.first.isNotBlank() }.forEach { append("- **${it.first}:** ${it.second}\n") }
            if (d.notes.isNotBlank()) append("\n### Notes\n${d.notes.trim()}\n")
            if (d.log.isNotEmpty()) append("\n### History\n" + d.log.sortedByDescending { it.date }.joinToString("") { "- ${it.date}, ${it.kind.label.lowercase()}: ${it.text}\n" })
            if (d.attachments.isNotEmpty()) append("\n### Files in the vault\n" + d.attachments.joinToString("") { "- $it\n" })
        }
    }
}
