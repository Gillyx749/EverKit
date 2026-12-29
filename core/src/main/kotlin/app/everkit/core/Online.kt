package app.everkit.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.IDN
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** A computer to reach, as a name or an address, and the port if one was typed with it. */
data class Target(val host: String, val port: Int?) {
    companion object {
        private val NAME = Regex("(?=.{1,253}$)[A-Za-z0-9_]([A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?(\\.[A-Za-z0-9_]([A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?)*")
        private val SIX = Regex("[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*(%[A-Za-z0-9._-]+)?")
        fun isSix(host: String) = SIX.matches(host)
        /** Takes a name, an address, name:port, [address]:port, or a whole web address that was pasted. */
        fun of(text: String): Target {
            val t = text.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
            if (t.isEmpty()) throw InputError("Type a name or an address.")
            val (host, port) = when {
                t.startsWith("[") -> t.drop(1).substringBefore(']') to t.substringAfter(']', "").removePrefix(":").ifEmpty { null }
                t.count { it == ':' } == 1 -> t.substringBefore(':') to t.substringAfter(':')
                else -> t to null
            }
            val p = port?.let { it.toIntOrNull()?.takeIf { n -> n in 1..65535 } ?: throw InputError("“$it” is not a port. Ports go from 1 to 65535.") }
            if (SIX.matches(host)) { Subnet.of(host.substringBefore('%')); return Target(host, p) }
            if (host.matches(Regex("[0-9.]+"))) { Subnet.of(host); return Target(host, p) }
            val plain = try { IDN.toASCII(host.trimEnd('.')) } catch (e: IllegalArgumentException) { "" }
            if (!NAME.matches(plain)) throw InputError("“${host.take(60)}” is not a name or an address that can be used.")
            return Target(plain, p)
        }
        /** A list such as 22, 80, 443. It is kept short, because this checks one computer and does not search. */
        fun ports(text: String): List<Int> {
            val l = text.split(Regex("[,;\\s]+")).filter { it.isNotEmpty() }.map { it.toIntOrNull()?.takeIf { n -> n in 1..65535 } ?: throw InputError("“$it” is not a port. Ports go from 1 to 65535.") }.distinct()
            if (l.isEmpty()) throw InputError("Type a port, such as 443."); if (l.size > MOST) throw InputError("Check up to $MOST ports at a time."); return l
        }
        const val MOST = 10
    }
}

/** Questions to a name server and what comes back, as in RFC 1035, 3596, 2782 and 8659. */
object Dns {
    enum class Type(val code: Int, val says: String) { A(1, "IPv4 address"), AAAA(28, "IPv6 address"), CNAME(5, "Another name for"), MX(15, "Mail"), TXT(16, "Text"), NS(2, "Name servers"), SOA(6, "Zone details"), SRV(33, "Service"), CAA(257, "Who may issue certificates"), PTR(12, "Name of an address") }
    data class Row(val name: String, val type: String, val ttl: Long, val text: String)
    /** [cut] means that the whole answer did not fit and has to be asked for again over TCP. */
    data class Answer(val rows: List<Row>, val code: Int, val cut: Boolean) {
        val says get() = when (code) { 0 -> if (rows.isEmpty()) "The name exists, but it has nothing of this kind." else null; 1 -> "The server did not understand the question."; 2 -> "The server could not get an answer."; 3 -> "There is no such name."; 5 -> "The server refused to answer."; else -> "The server answered with fault $code." }
    }
    /** The name that is asked for to turn an address back into a name. */
    fun reverse(address: ByteArray): String = if (address.size == 4) address.reversed().joinToString(".") { "${it.toInt() and 255}" } + ".in-addr.arpa"
        else address.reversed().joinToString(".") { b -> "%x.%x".format(b.toInt() and 15, b.toInt() shr 4 and 15) } + ".ip6.arpa"
    fun ask(id: Int, name: String, type: Type): ByteArray = ByteArrayOutputStream().apply {
        fun two(n: Int) { write(n shr 8 and 255); write(n and 255) }
        two(id); two(0x0100); two(1); two(0); two(0); two(0)
        for (l in name.trimEnd('.').split('.')) { val b = l.toByteArray(Charsets.US_ASCII); if (b.isEmpty() || b.size > 63) throw InputError("“$name” is not a name that can be looked up."); write(b.size); write(b) }
        write(0); two(type.code); two(1)
    }.toByteArray()
    fun read(b: ByteArray, id: Int): Answer = try { Reader(b).read(id) } catch (e: IndexOutOfBoundsException) { throw InputError("The server sent an answer that cannot be read.") }
    private class Reader(val b: ByteArray) {
        var at = 0
        fun one() = b[at++].toInt() and 255
        fun two() = one() shl 8 or one()
        fun four() = two().toLong() shl 16 or two().toLong()
        /** Names may point back to an earlier place. Counting the jumps stops one that points at itself. */
        fun name(): String {
            val l = mutableListOf<String>(); var back = -1; var jumps = 0
            while (true) {
                val n = one()
                if (n == 0) break
                if (n and 0xC0 == 0xC0) { val to = n and 0x3F shl 8 or one(); if (back < 0) back = at; if (++jumps > 40) throw IndexOutOfBoundsException(); at = to } else { l += text(n); if (l.size > 128) throw IndexOutOfBoundsException() }
            }
            if (back >= 0) at = back
            return l.joinToString(".").ifEmpty { "." }
        }
        fun text(n: Int): String { if (at + n > b.size) throw IndexOutOfBoundsException(); return String(b, at, n, Charsets.UTF_8).map { if (it < ' ') '\uFFFD' else it }.joinToString("").also { at += n } }
        fun read(id: Int): Answer {
            if (two() != id) throw InputError("The answer was not to this question."); val flags = two(); if (flags and 0x8000 == 0) throw InputError("The server sent back a question.")
            val asked = two(); val n = two(); at += 4; repeat(asked) { name(); at += 4 }
            val rows = List(n) {
                val who = name(); val code = two(); two(); val ttl = four(); val size = two(); val end = at + size; if (end > b.size) throw IndexOutOfBoundsException()
                val type = Type.entries.firstOrNull { it.code == code }
                val says = when (type) {
                    Type.A, Type.AAAA -> { if (size != (if (type == Type.A) 4 else 16)) throw IndexOutOfBoundsException(); InetAddress.getByAddress(b.copyOfRange(at, end)).hostAddress!!.let { if (type == Type.AAAA) Subnet.of(it).facts().first().second.substringBefore('/') else it } }
                    Type.CNAME, Type.NS, Type.PTR -> name()
                    Type.MX -> { val p = two(); "${name()}, order $p" }
                    Type.TXT -> buildString { while (at < end) append(text(one())) }
                    Type.SRV -> { val p = two(); val w = two(); val port = two(); "${name()}, port $port, order $p, weight $w" }
                    Type.SOA -> { val m = name(); val r = name(); "Main server $m, contact $r, version ${four()}" }
                    Type.CAA -> { one(); val tag = text(one()); "$tag ${text(end - at)}" }
                    null -> "$size bytes"
                }
                at = end; Row(who, type?.name ?: "Type $code", ttl, says)
            }
            return Answer(rows, flags and 15, flags and 0x0200 != 0)
        }
    }
}

/** A Wake-on-LAN message: six bytes of FF, then the computer's own address sixteen times. */
object Wake {
    fun mac(text: String): ByteArray {
        val h = text.trim().replace(Regex("[:.\\-\\s]"), "")
        if (!h.matches(Regex("[0-9A-Fa-f]{12}"))) throw InputError("A MAC address has 12 digits and letters from A to F, such as 00:11:22:AA:BB:CC.")
        return h.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
    fun packet(mac: ByteArray) = ByteArray(6) { -1 } + ByteArray(96) { mac[it % 6] }
}

data class Certificate(val who: String, val by: String, val from: Instant, val until: Instant, val names: List<String>, val sha256: String, val protocol: String, val cipher: String, /** Null when it can be trusted. */ val fault: String?) {
    fun daysLeft(now: Instant) = ChronoUnit.DAYS.between(now, until)
    companion object {
        /** Whether a certificate made out to [names] is good for [host]. A star stands for one part of a name, as in RFC 6125. */
        fun covers(names: List<String>, host: String) = names.any { n -> val a = n.lowercase().trimEnd('.'); val h = host.lowercase().trimEnd('.'); a == h || a.startsWith("*.") && h.contains('.') && h.substringAfter('.') == a.drop(2) }
    }
}
data class Hop(val address: String, val code: Int, val says: String, val headers: List<Pair<String, String>>)
data class SiteCheck(val hops: List<Hop>, val certificate: Certificate?, val fault: String?)

enum class PortState(val says: String) { OPEN("Open"), REFUSED("Closed: the computer answered, but nothing is listening"), SILENT("No answer: it may be blocked, off or not there"), UNREACHABLE("There is no way to that address from here") }
data class PortCheck(val port: Int, val state: PortState, val ms: Long)

data class WebAsk(val method: String, val url: String, val headers: String = "", val body: String = "", val seconds: Int = 15) {
    /** One header on each line, as Name: value. */
    fun lines(): List<Pair<String, String>> = headers.lines().filter { it.isNotBlank() }.map { l ->
        val n = l.substringBefore(':', "").trim(); val v = l.substringAfter(':').trim()
        if (!n.matches(Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]+")) || v.any { it < ' ' && it != '\t' }) throw InputError("“${l.take(40)}” should look like Name: value.")
        if (n.lowercase() in OURS) throw InputError("EverKit fills in $n itself."); n to v
    }
    private companion object { val OURS = setOf("host", "content-length", "transfer-encoding", "connection") }
}
class WebAnswer(val code: Int, val reason: String, val ms: Long, val headers: List<Pair<String, String>>, val body: ByteArray, /** There was more than EverKit reads. */ val cut: Boolean) {
    private fun header(n: String) = headers.firstOrNull { it.first.equals(n, true) }?.second
    val type get() = header("Content-Type").orEmpty()
    val goesTo get() = if (code in 300..399) header("Location") else null
    /** Null when it is not text. */
    fun text(): String? {
        if (body.any { it.toInt() in 0..8 }) return null
        val set = Regex("charset=\"?([^\";\\s]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)
        val t = String(body, runCatching { charset(set ?: "UTF-8") }.getOrDefault(Charsets.UTF_8))
        return if ("json" in type.lowercase()) runCatching { JsonText(t).pretty() }.getOrDefault(t) else t
    }
}

/**
 * The only place in EverKit that connects to anything. Each function does one thing that was asked for, to the one computer that was named,
 * and sends nothing about the owner, the phone or the vault. `OnlineTest` checks that no other file opens a connection.
 */
object Online {
    /** Holds what is open, so that Stop can close it from outside. */
    class Line : Closeable {
        private val open = mutableListOf<() -> Unit>(); private var shut = false
        @Synchronized private fun add(c: () -> Unit) { if (shut) { c(); throw IOException("Stopped") }; open += c }
        internal fun <T : Closeable> hold(c: T): T { add { runCatching { c.close() } }; return c }
        internal fun hold(c: HttpURLConnection) = c.also { add { runCatching { it.disconnect() } } }
        val stopped @Synchronized get() = shut
        override fun close() { val l = synchronized(this) { shut = true; open.toList().also { open.clear() } }; l.forEach { it() } }
    }
    const val AGENT = "EverKit"
    private const val WAIT = 5000
    const val MOST = 2 shl 20

    /** What went wrong, in words. */
    fun why(e: Throwable, host: String): String = when (e) {
        is InputError -> e.message!!
        is UnknownHostException -> "No address was found for “$host”. This phone may not be connected, or the name may be misspelt."
        is SocketTimeoutException -> "“$host” did not answer in time."
        is NoRouteToHostException -> PortState.UNREACHABLE.says + "."
        is SSLException -> "A secure connection could not be made: ${(generateSequence<Throwable>(e) { it.cause }.last().message ?: "no reason given").trimEnd('.')}."
        is ConnectException -> if (refused(e)) "“$host” answered, but nothing is listening on that port." else "“$host” could not be reached. Check that this phone is connected."
        else -> "The connection failed: ${(e.message ?: "no reason given").trimEnd('.')}."
    }
    private fun refused(e: Throwable) = generateSequence(e) { it.cause }.any { it.message?.contains("refused", true) == true }
    private fun find(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()

    /** Every address for a name, the way this phone finds them itself. */
    fun addresses(host: String): List<String> = find(host).map { it.hostAddress!! }.distinct()

    /** Asks one name server directly. Null for [server] is not possible: the page fills in the one this phone uses. */
    fun lookup(name: String, type: Dns.Type, server: String, line: Line, port: Int = 53): Dns.Answer {
        val t = Target.of(name); val s = Target.of(server); val number = t.host.matches(Regex("[0-9.]+")) || Target.isSix(t.host)
        if (type == Dns.Type.PTR && !number) throw InputError("Type an address to find its name."); if (type != Dns.Type.PTR && number) throw InputError("That is an address. Pick ${Dns.Type.PTR.says} to look it up.")
        val id = SecureRandom().nextInt(65536); val q = Dns.ask(id, if (number) Dns.reverse(InetAddress.getByName(t.host).address) else t.host, type); val to = InetSocketAddress(find(s.host).first(), s.port ?: port)
        repeat(2) { round ->
            val u = line.hold(DatagramSocket())
            try {
                // Once it is connected, only answers from that server are taken.
                u.connect(to); u.soTimeout = WAIT / 2; u.send(DatagramPacket(q, q.size))
                val p = DatagramPacket(ByteArray(4096), 4096); u.receive(p); val a = Dns.read(p.data.copyOf(p.length), id)
                if (!a.cut) return a
                val tcp = line.hold(Socket()); tcp.use { c -> c.connect(to, WAIT); c.soTimeout = WAIT; c.getOutputStream().write(byteArrayOf((q.size shr 8).toByte(), q.size.toByte()) + q); val i = DataInputStream(c.getInputStream()); val b = ByteArray(i.readUnsignedShort()); i.readFully(b); return Dns.read(b, id) }
            } catch (e: SocketTimeoutException) { if (round == 1) throw e } finally { u.close() }
        }
        throw SocketTimeoutException()
    }

    /** Five tries. Null stands for one that was not answered. */
    fun reach(host: String, line: Line, tries: Int = 5, wait: Int = 2000, each: (List<Long?>) -> Unit = {}): Pair<String, List<Long?>> {
        val a = find(host).first(); val l = mutableListOf<Long?>()
        repeat(tries) { i -> if (line.stopped) throw IOException("Stopped"); if (i > 0) Thread.sleep(200); val t = System.nanoTime(); val ok = try { a.isReachable(wait) } catch (e: IOException) { false }; l += if (ok) (System.nanoTime() - t) / 1_000_000 else null; each(l.toList()) }
        return a.hostAddress!! to l
    }

    fun ports(host: String, ports: List<Int>, line: Line, wait: Int = 3000): Pair<String, List<PortCheck>> {
        val a = find(host).first()
        return a.hostAddress!! to ports.map { p ->
            if (line.stopped) throw IOException("Stopped")
            val t = System.nanoTime(); val s = line.hold(Socket())
            val state = try { s.connect(InetSocketAddress(a, p), wait); PortState.OPEN } catch (e: SocketTimeoutException) { PortState.SILENT } catch (e: NoRouteToHostException) { PortState.UNREACHABLE } catch (e: SocketException) { if (refused(e)) PortState.REFUSED else if (e.message?.contains("timed out", true) == true) PortState.SILENT else PortState.UNREACHABLE } finally { s.close() }
            PortCheck(p, state, (System.nanoTime() - t) / 1_000_000)
        }
    }

    fun wake(mac: ByteArray, to: String, port: Int, line: Line) {
        val b = Wake.packet(mac); val a = find(Target.of(to).host).first(); if (a is Inet6Address) throw InputError("Use an IPv4 address, such as 192.168.1.255.")
        line.hold(DatagramSocket()).use { s -> s.broadcast = true; repeat(3) { s.send(DatagramPacket(b, b.size, a, port)) } }
    }

    /** Splits a web address, and puts https in front when nothing was typed there. */
    fun web(text: String): URL {
        val t = text.trim(); if (t.isEmpty()) throw InputError("Type a web address."); val full = if ("://" in t) t else "https://$t"
        val scheme = full.substringBefore("://").lowercase(); if (scheme != "http" && scheme != "https") throw InputError("The address should start with http:// or https://.")
        val rest = full.substringAfter("://"); val host = rest.takeWhile { it !in "/?#" }
        if ('@' in host) throw InputError("Leave the name and password out of the address. Put them in an Authorization header instead.")
        if (full.any { it <= ' ' || it == '\\' }) throw InputError("There is a space or a \\ in the address. Write a space as %20.")
        val at = Target.of(host); val h = if (Target.isSix(at.host)) "[${at.host}]" else at.host; val path = rest.drop(host.length).substringBefore('#')
        return URL("$scheme://$h${at.port?.let { ":$it" }.orEmpty()}${if (path.startsWith("/")) path else "/$path"}")
    }

    fun request(ask: WebAsk, line: Line): WebAnswer {
        val url = web(ask.url); val extra = ask.lines(); val start = System.nanoTime()
        val c = line.hold(url.openConnection() as HttpURLConnection)
        try {
            c.instanceFollowRedirects = false; c.useCaches = false; c.connectTimeout = ask.seconds * 1000; c.readTimeout = ask.seconds * 1000; c.requestMethod = ask.method
            // Android would otherwise put the model of the phone in here.
            c.setRequestProperty("User-Agent", AGENT); c.setRequestProperty("Accept", "*/*"); c.setRequestProperty("Accept-Encoding", "identity"); c.setRequestProperty("Connection", "close")
            extra.groupBy { it.first.lowercase() }.values.forEach { l -> c.setRequestProperty(l[0].first, l[0].second); l.drop(1).forEach { c.addRequestProperty(it.first, it.second) } }
            if (ask.body.isNotEmpty()) {
                if (ask.method in listOf("GET", "HEAD", "OPTIONS")) throw InputError("${ask.method} does not send a body. Clear it, or pick another method.")
                val b = ask.body.toByteArray(); if (extra.none { it.first.equals("Content-Type", true) }) c.setRequestProperty("Content-Type", if (runCatching { JsonText(ask.body).small() }.isSuccess) "application/json" else "text/plain; charset=utf-8")
                c.doOutput = true; c.setFixedLengthStreamingMode(b.size); c.outputStream.use { it.write(b) }
            }
            val code = c.responseCode; if (code < 0) throw IOException("the answer was not HTTP")
            val out = ByteArrayOutputStream(); var cut = false
            (if (code >= 400) c.errorStream else c.inputStream)?.use { i -> val b = ByteArray(16384); while (true) { if (line.stopped) throw IOException("Stopped"); val n = i.read(b); if (n < 0) break; if (out.size() + n > MOST) { out.write(b, 0, MOST - out.size()); cut = true; break }; out.write(b, 0, n) } }
            // HttpURLConnection keeps the first line of the answer under no name, and Android adds notes of its own.
            val heads = c.headerFields.entries.filter { it.key != null && !it.key.startsWith("X-Android-") }.flatMap { (k, v) -> v.reversed().map { k to it } }
            return WebAnswer(code, c.responseMessage.orEmpty(), (System.nanoTime() - start) / 1_000_000, heads, out.toByteArray(), cut)
        } finally { c.disconnect() }
    }

    /** Follows a site to where it ends up, a step at a time, and reads its certificate. */
    fun site(text: String, line: Line): SiteCheck {
        var url = web(text); val hops = mutableListOf<Hop>(); var cert: Certificate? = null; var certFor: String? = null
        while (true) {
            val host = url.host.removeSurrounding("[", "]")
            try {
                if (url.protocol == "https" && certFor != url.authority) { cert = null; cert = certificate(host, if (url.port > 0) url.port else 443, line); certFor = url.authority; cert.fault?.let { return SiteCheck(hops, cert, it) } }
                var a = request(WebAsk("HEAD", "$url"), line); if (a.code == 405 || a.code == 501) a = request(WebAsk("GET", "$url"), line)
                hops += Hop("$url", a.code, a.reason, a.headers)
                val next = a.goesTo ?: return SiteCheck(hops, cert, null)
                if (hops.size > 9) return SiteCheck(hops, cert, "It sent us on more than 9 times, so EverKit stopped.")
                url = web("${URL(url, next)}")
            } catch (e: IOException) { if (hops.isEmpty() || line.stopped) throw e; return SiteCheck(hops, cert, why(e, host)) } catch (e: InputError) { if (hops.isEmpty()) throw e; return SiteCheck(hops, cert, e.message) }
        }
    }

    /** Only shakes hands, so that a certificate can be read even when it cannot be trusted. Nothing is sent over the connection. */
    fun certificate(host: String, port: Int, line: Line): Certificate {
        val judge = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>().first()
        var chain = emptyArray<X509Certificate>(); var fault: CertificateException? = null
        val look = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = judge.acceptedIssuers
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = judge.checkClientTrusted(c, a)
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { chain = c; try { judge.checkServerTrusted(c, a) } catch (e: CertificateException) { fault = e } }
        }
        val plain = line.hold(Socket()); plain.connect(InetSocketAddress(find(host).first(), port), WAIT); plain.soTimeout = WAIT
        val s = line.hold(SSLContext.getInstance("TLS").apply { init(null, arrayOf(look), null) }.socketFactory.createSocket(plain, host, port, true) as SSLSocket)
        s.use {
            it.startHandshake(); val c = chain.firstOrNull() ?: throw SSLException("the server sent no certificate"); val now = Instant.now()
            val names = c.subjectAlternativeNames.orEmpty().filter { n -> n[0] == 2 || n[0] == 7 }.map { n -> "${n[1]}" }; val same = c.subjectX500Principal == c.issuerX500Principal
            val f = when {
                c.notAfter.toInstant() < now -> "The certificate has run out."
                c.notBefore.toInstant() > now -> "The certificate is not valid yet. Check the date on this phone."
                !Certificate.covers(names, host) -> "The certificate is for another name, not “$host”."
                fault != null -> if (same) "The certificate was signed by the server itself, so this phone cannot tell who it belongs to. That is usual for equipment at home." else "This phone does not trust whoever signed the certificate."
                else -> null
            }
            return Certificate(c.subjectX500Principal.name, c.issuerX500Principal.name, c.notBefore.toInstant(), c.notAfter.toInstant(), names, MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString(":") { b -> "%02X".format(b) }, it.session.protocol, it.session.cipherSuite, f)
        }
    }
}

/** A web request that was kept. Passwords and keys are taken out first, because the vault's lists are ordinary files. */
@kotlinx.serialization.Serializable data class SavedAsk(val id: String, val name: String, val method: String, val url: String, val headers: String = "", val body: String = "")
@kotlinx.serialization.Serializable data class Requests(val all: List<SavedAsk> = emptyList()) {
    companion object {
        private val SECRET = Regex("(?i)auth|cookie|token|secret|passw|pwd|credential|session|signature|\\bsig\\b|key")
        /** What may be kept, and what was left out. */
        fun safe(id: String, name: String, a: WebAsk): Pair<SavedAsk, List<String>> {
            val out = mutableListOf<String>()
            val heads = a.headers.lines().filter { l -> !SECRET.containsMatchIn(l.substringBefore(':')).also { if (it) out += "the header ${l.substringBefore(':').trim()}" } }.joinToString("\n")
            val q = a.url.substringAfter('?', ""); val url = if (q.isEmpty()) a.url else a.url.substringBefore('?') + "?" + q.split('&').joinToString("&") { p -> val n = p.substringBefore('='); if ('=' in p && SECRET.containsMatchIn(n)) { out += "the value of $n"; "$n=" } else p }
            val body = if (SECRET.containsMatchIn(a.body)) { out += "the body, which may hold a password or key"; "" } else a.body
            return SavedAsk(id, name, a.method, url, heads, body) to out
        }
    }
}

/** The channel of a Wi-Fi frequency in MHz. */
fun wifiChannel(mhz: Int): Pair<String, Int>? = when (mhz) { 2484 -> "2.4 GHz" to 14; in 2412..2472 -> "2.4 GHz" to (mhz - 2407) / 5; in 5955..7115 -> "6 GHz" to (mhz - 5950) / 5; in 5160..5895 -> "5 GHz" to (mhz - 5000) / 5; else -> null }
