package app.everkit.core

import java.math.BigInteger

/** A block of internet addresses, version 4 or 6. */
class Subnet private constructor(private val address: BigInteger, val prefix: Int, val six: Boolean) {
    private val bits = if (six) 128 else 32
    private val size: BigInteger = BigInteger.ONE.shiftLeft(bits - prefix)
    private val first = address.shiftRight(bits - prefix).shiftLeft(bits - prefix)
    private val last = first + size - BigInteger.ONE
    val network get() = "${text(first, six)}/$prefix"

    fun facts(): List<Pair<String, String>> = if (six) listOfNotNull(
        "Network" to network, "First address" to text(first, true), "Last address" to text(last, true), "Address in full" to full(address), "Address shortened" to text(address, true),
        "Addresses" to (if (128 - prefix < 40) "%,d".format(java.util.Locale.ENGLISH, size) else "2^${128 - prefix}"), if (prefix <= 64) "Networks of /64" to (if (64 - prefix < 40) "%,d".format(java.util.Locale.ENGLISH, 1L shl (64 - prefix)) else "2^${64 - prefix}") else null, kind()?.let { "Kind" to it },
    ) else {
        val mask = mask(prefix)
        listOfNotNull(
            "Network" to network, if (prefix < 31) "First device" to text(first + BigInteger.ONE, false) else "First address" to text(first, false), if (prefix < 31) "Last device" to text(last - BigInteger.ONE, false) else "Last address" to text(last, false),
            if (prefix < 31) "Broadcast" to text(last, false) else null, "Room for devices" to "%,d".format(java.util.Locale.ENGLISH, hosts(prefix)), "Mask" to text(mask, false), "Wildcard" to text(ALL4 - mask, false), "Mask in binary" to (0..3).joinToString(".") { (mask.shiftRight(24 - 8 * it).toInt() and 255).toString(2).padStart(8, '0') }, kind()?.let { "Kind" to it },
        )
    }
    private fun kind(): String? = (if (six) KINDS6 else KINDS4).firstOrNull { (net, _) -> of(net).let { it.prefix <= prefix && address.shiftRight(bits - it.prefix) == it.address.shiftRight(bits - it.prefix) } }?.second

    /** Gives each need the smallest network that fits, largest first so that no space is wasted between them. */
    fun plan(needs: List<Pair<String, Long>>): List<Pair<String, Subnet>> {
        if (six) throw InputError("Planning by number of devices is for IPv4. In IPv6 every network is normally a /64.")
        var at = first
        return needs.sortedByDescending { it.second }.map { (name, n) ->
            if (n < 1) throw InputError("“$name” needs at least 1 device.")
            val p = (30 downTo 1).firstOrNull { hosts(it) >= n } ?: throw InputError("“$name” is too big.")
            val s = BigInteger.ONE.shiftLeft(32 - p)
            if (at + s - BigInteger.ONE > last) throw InputError("There is not enough room in $network for “$name” and what is before it.")
            (name to Subnet(at, p, false)).also { at += s }
        }
    }
    fun room(): Long = hosts(prefix)

    companion object {
        private val ALL4 = BigInteger("ffffffff", 16)
        private fun mask(p: Int) = ALL4.shiftRight(32 - p).shiftLeft(32 - p)
        /** /31 has two usable addresses on a link between two devices (RFC 3021), and /32 is one device. */
        fun hosts(p: Int): Long = when (p) { 32 -> 1; 31 -> 2; else -> (1L shl (32 - p)) - 2 }
        private val KINDS4 = listOf("10.0.0.0/8" to "Private (RFC 1918)", "172.16.0.0/12" to "Private (RFC 1918)", "192.168.0.0/16" to "Private (RFC 1918)", "100.64.0.0/10" to "Shared by a provider's customers (RFC 6598)", "127.0.0.0/8" to "This device (loopback)", "169.254.0.0/16" to "Link-local: often means no address was handed out", "224.0.0.0/4" to "Multicast", "192.0.2.0/24" to "For examples in documents", "198.51.100.0/24" to "For examples in documents", "203.0.113.0/24" to "For examples in documents")
        private val KINDS6 = listOf("::1/128" to "This device (loopback)", "fe80::/10" to "Link-local: works only on this network", "fc00::/7" to "Private (unique local)", "ff00::/8" to "Multicast", "2001:db8::/32" to "For examples in documents", "2000::/3" to "Public")

        /** "192.168.1.10/24", "192.168.1.10 255.255.255.0" or "2001:db8::1/64". Without a size it is one address. */
        fun of(text: String): Subnet {
            val p = text.trim().split(Regex("\\s*/\\s*|\\s+"))
            if (p.size > 2 || p[0].isEmpty()) throw InputError("Type an address and its size, such as 192.168.1.10/24.")
            val six = ':' in p[0]; val a = if (six) read6(p[0]) else read4(p[0], "address")
            val most = if (six) 128 else 32
            val size = p.getOrNull(1) ?: "$most"
            val n = if ('.' in size && !six) { val m = read4(size, "mask"); (0..32).firstOrNull { mask(it) == m } ?: throw InputError("“$size” is not a mask. In binary its ones must all come first.") } else size.toIntOrNull()?.takeIf { it in 0..most } ?: throw InputError("The size after the / goes from 0 to $most.")
            return Subnet(a, n, six)
        }
        private fun read4(s: String, what: String): BigInteger {
            val p = s.split('.'); val n = p.map { w -> w.takeIf { it.length in 1..3 && it.all { c -> c in '0'..'9' } }?.toInt()?.takeIf { it < 256 } }
            if (p.size != 4 || null in n) throw InputError("“$s” is not an IPv4 $what. It has four numbers from 0 to 255.")
            if (p.any { it.length > 1 && it[0] == '0' }) throw InputError("Leave out the zeros in front, because some programs read 010 as 8.")
            return n.fold(BigInteger.ZERO) { a, b -> a.shiftLeft(8) + BigInteger.valueOf(b!!.toLong()) }
        }
        private fun read6(s: String): BigInteger {
            fun bad(): Nothing = throw InputError("“$s” is not an IPv6 address.")
            var t = s.substringBefore('%')
            if ('.' in t) { val v4 = read4(t.substringAfterLast(':'), "address"); t = t.substringBeforeLast(':') + ":" + v4.shiftRight(16).toString(16) + ":" + v4.and(BigInteger("ffff", 16)).toString(16) }
            fun part(x: String) = if (x.isEmpty()) emptyList() else x.split(':').map { w -> w.takeIf { it.length in 1..4 && it.all { c -> c.digitToIntOrNull(16) != null } }?.toLong(16) ?: bad() }
            val at = t.indexOf("::")
            val g = if (at < 0) part(t) else { if (t.indexOf("::", at + 1) >= 0) bad(); val a = part(t.substring(0, at)); val b = part(t.substring(at + 2)); if (a.size + b.size > 7) bad(); a + List(8 - a.size - b.size) { 0L } + b }
            if (g.size != 8) bad()
            return g.fold(BigInteger.ZERO) { a, b -> a.shiftLeft(16) + BigInteger.valueOf(b) }
        }
        private fun groups(a: BigInteger) = (0..7).map { a.shiftRight(112 - 16 * it).and(BigInteger("ffff", 16)).toInt() }
        private fun full(a: BigInteger) = groups(a).joinToString(":") { "%04x".format(it) }
        /** IPv6 as RFC 5952 asks: small letters, no zeros in front, and :: for the first longest run of two or more zeros. */
        private fun text(a: BigInteger, six: Boolean): String {
            if (!six) return (0..3).joinToString(".") { "${a.shiftRight(24 - 8 * it).toInt() and 255}" }
            val g = groups(a); var best = 0; var from = -1; var i = 0
            while (i < 8) { var j = i; while (j < 8 && g[j] == 0) j++; if (j - i > best && j - i > 1) { best = j - i; from = i }; i = maxOf(j, i + 1) }
            fun hex(l: List<Int>) = l.joinToString(":") { it.toString(16) }
            return if (from < 0) hex(g) else hex(g.take(from)) + "::" + hex(g.drop(from + best))
        }
    }
}
