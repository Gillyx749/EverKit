package app.everkit.core

import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.KeyStore
import java.time.Instant
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread

/** Everything here talks to this computer only. */
class OnlineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val here = InetAddress.getByName("127.0.0.1")
    private fun line() = Online.Line()
    private fun says(work: () -> Unit) = assertThrows(InputError::class.java) { work() }.message!!

    /** The promise in the app is that nothing connects unless the owner starts it. */
    @Test fun `only two files can open a connection, and only a tap starts them`() {
        val roots = listOf(File("src/main"), File("../app/src/main")).onEach { assertTrue(it.isDirectory) }
        val code = roots.flatMap { it.walk() }.filter { it.extension == "kt" }; assertTrue(code.size > 50)
        val risky = Regex("Socket\\(|SocketAddress|URLConnection|openConnection|openStream|InetAddress|WebView|DownloadManager|java\\.net\\.(?!URI)|javax\\.net|android\\.net\\.http|okhttp|SocketChannel|SipManager|MediaPlayer\\(\\)\\.setDataSource\\(\"http")
        assertEquals(setOf("Online.kt", "ServerLink.kt"), code.filter { risky.containsMatchIn(it.readText()) }.map { it.name }.toSet())
        assertEquals(setOf("Online.kt", "ServerLink.kt", "AppViewModel.kt", "ServerDesk.kt", "Net.kt"), code.filter { Regex("\\bOnline\\.").containsMatchIn(it.readText()) || it.name == "Online.kt" }.map { it.name }.toSet())
        // The engines that came from FileForge: only the downloader connects, and it is started from a button.
        val forge = File("../forge").walk().filter { it.extension == "kt" && "/src/main/" in it.path }.toList(); assertTrue(forge.size > 15)
        assertEquals(listOf("YtDlp.kt"), forge.filter { risky.containsMatchIn(it.readText()) }.map { it.name })
        // The screens from GillCentre: the AI talks to its own engine on this phone, Wi-Fi sharing answers other devices once it is turned on, and Burner is a browser, which Features prepares.
        val centre = File("../gillcentre/src/main/java").walk().filter { it.extension == "java" }.toList(); assertTrue(centre.size > 30)
        assertEquals(setOf("Features.java", "Ai.java", "Server.java", "ServerService.java"), centre.filter { it.parentFile.name != "burner" && risky.containsMatchIn(it.readText()) }.map { it.name }.toSet())
        val ai = centre.single { it.name == "Ai.java" }.readText()
        assertEquals(listOf("http://127.0.0.1:"), Regex("https?://[^\"]*").findAll(ai).map { it.value }.toList())
        assertEquals("only its own page turns sharing on", setOf("ServerService.java", "MediaActivity.java"), centre.filter { "ServerService.start(" in it.readText() || "ServerService.class" in it.readText() }.map { it.name }.toSet())
        val page = code.single { it.name == "Net.kt" }.readText()
        assertFalse("nothing may start by itself", Regex("LaunchedEffect|SideEffect|DisposableEffect").containsMatchIn(page))
        // The owner's server: one class holds the connection, every method that connects goes through go(), and pages call those from buttons only.
        assertEquals(setOf("ServerLink.kt", "ServerDesk.kt"), code.filter { Regex("\\bServerLink\\(").containsMatchIn(it.readText()) }.map { it.name }.toSet())
        assertFalse(Regex("LaunchedEffect|SideEffect|DisposableEffect").containsMatchIn(code.single { it.name == "ServerPage.kt" }.readText()))
        val calls = code.filter { it.name != "ServerDesk.kt" }.flatMap { f -> Regex("\\bdesk\\.(\\w+)").findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        assertEquals(setOf("server", "book", "said", "remember", "sendBackup", "answer", "forget", "dismiss"), calls)
        assertFalse("reading what is remembered does not connect", "go(" in code.single { it.name == "ServerDesk.kt" }.readText().substringAfter("suspend fun remember()").substringBefore("\n"))
        assertEquals(listOf("Net.kt"), code.filter { Regex("\\bm\\.net\\(").containsMatchIn(it.readText()) }.map { it.name })
    }
    @Test fun `names, addresses and ports are read, and nonsense is refused`() {
        assertEquals(Target("example.com", null), Target.of(" https://example.com/a?b ")); assertEquals(Target("nas", 8080), Target.of("nas:8080"))
        assertEquals(Target("fe80::1%wlan0", null), Target.of("fe80::1%wlan0")); assertEquals(Target("::1", 443), Target.of("[::1]:443")); assertEquals("xn--bcher-kva.example", Target.of("bücher.example").host)
        for (bad in listOf("", "a b", "300.1.1.1", "nas:99999", "-x", "a..b", "x;rm")) says { Target.of(bad) }
        assertEquals(listOf(22, 80), Target.ports("22, 80 22")); says { Target.ports("1 2 3 4 5 6 7 8 9 10 11") }; says { Target.ports("0") }
        assertEquals("https://nas:8443/x?y=1", "${Online.web("nas:8443/x?y=1#z")}"); assertEquals("http://[::1]/", "${Online.web("http://[::1]")}"); assertEquals("https://a.b/?q", "${Online.web("a.b?q")}")
        assertTrue(says { Online.web("https://me:pw@nas/") }.contains("Authorization")); says { Online.web("ftp://nas") }; says { Online.web("nas/a b") }
        assertEquals("2.4 GHz" to 6, wifiChannel(2437)); assertEquals("5 GHz" to 36, wifiChannel(5180)); assertEquals("6 GHz" to 1, wifiChannel(5955)); assertEquals("2.4 GHz" to 14, wifiChannel(2484))
    }
    private fun bytes(hex: String) = hex.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    /** An answer for a.io, which starts at byte 12, written out by hand. */
    private val head = "0007 8180 0001 0003 0000 0000 01 61 02 696F 00 000F 0001"
    private val mail = bytes("$head C00C 000F 0001 0000 0E10 0009 000A 04 6D61696C C00C C00C 0010 0001 0000 003C 0006 02 6869 02 2121 C00C 0001 0001 0000 003C 0004 C0A8 0102")
    @Test fun `name server messages are written and read`() {
        assertArrayEquals(bytes("0007 0100 0001 0000 0000 0000 01 61 02 696F 00 000F 0001"), Dns.ask(7, "a.io.", Dns.Type.MX))
        val a = Dns.read(mail, 7); assertNull(a.says); assertEquals(listOf(Dns.Row("a.io", "MX", 3600, "mail.a.io, order 10"), Dns.Row("a.io", "TXT", 60, "hi!!"), Dns.Row("a.io", "A", 60, "192.168.1.2")), a.rows)
        assertEquals("4.3.2.1.in-addr.arpa", Dns.reverse(byteArrayOf(1, 2, 3, 4))); assertTrue(Dns.reverse(InetAddress.getByName("2001:db8::1").address).startsWith("1.0.0.0.")); assertTrue(Dns.reverse(InetAddress.getByName("2001:db8::1").address).endsWith("8.b.d.0.1.0.0.2.ip6.arpa"))
        assertEquals("There is no such name.", Dns.read(bytes("0007 8183 0000 0000 0000 0000"), 7).says); says { Dns.read(mail, 8) }
        for (n in 0 until mail.size) says { Dns.read(mail.copyOf(n), 7) }
        // A name that points at itself must not go round for ever.
        says { Dns.read(bytes("0007 8180 0000 0001 0000 0000 C00C 0001 0001"), 7) }
    }
    @Test fun `a name server is asked, again over TCP when the answer is cut short`() {
        val u = DatagramSocket(0, here); val t = ServerSocket(u.localPort, 5, here); val asked = mutableListOf<ByteArray>()
        thread(isDaemon = true) { val p = DatagramPacket(ByteArray(600), 600); u.receive(p); asked += p.data.copyOf(p.length); val b = bytes("0000 8380 0000 0000 0000 0000"); b[0] = p.data[0]; b[1] = p.data[1]; u.send(DatagramPacket(b, b.size, p.socketAddress)) }
        thread(isDaemon = true) { t.accept().use { s -> val i = java.io.DataInputStream(s.getInputStream()); val q = ByteArray(i.readUnsignedShort()); i.readFully(q); val b = mail.copyOf(); b[0] = q[0]; b[1] = q[1]; java.io.DataOutputStream(s.getOutputStream()).run { writeShort(b.size); write(b) } } }
        assertEquals(3, Online.lookup("a.io", Dns.Type.MX, "127.0.0.1:${u.localPort}", line()).rows.size); assertEquals(1, asked.size); u.close(); t.close()
        assertTrue(says { Online.lookup("1.2.3.4", Dns.Type.A, "127.0.0.1", line()) }.contains("Name of an address"))
    }
    @Test fun `ports, reachability and stopping`() {
        val s = ServerSocket(0, 5, here); val shut = ServerSocket(0, 5, here).run { close(); localPort }
        assertEquals(listOf(PortState.OPEN, PortState.REFUSED), Online.ports("127.0.0.1", listOf(s.localPort, shut), line()).second.map { it.state })
        assertEquals(3, Online.reach("127.0.0.1", line(), 3).second.count { it != null })
        // The server never answers. Stop has to end the wait.
        val l = line(); thread { Thread.sleep(300); l.close() }; val from = System.nanoTime()
        assertThrows(java.io.IOException::class.java) { Online.request(WebAsk("GET", "http://127.0.0.1:${s.localPort}/", seconds = 20), l) }
        assertTrue((System.nanoTime() - from) / 1_000_000_000 < 5); s.close()
    }
    @Test fun `a wake message is right and arrives`() {
        assertArrayEquals(Wake.mac("00:11:22:aa:BB:cc"), Wake.mac("0011.22AA.BBCC")); says { Wake.mac("00:11:22") }
        val u = DatagramSocket(0, here).apply { soTimeout = 3000 }; Online.wake(Wake.mac("00-11-22-AA-BB-CC"), "127.0.0.1", u.localPort, line())
        val p = DatagramPacket(ByteArray(200), 200); u.receive(p); assertEquals(102, p.length); assertEquals("ff".repeat(6) + "001122aabbcc".repeat(16), p.data.copyOf(102).joinToString("") { "%02x".format(it) }); u.close()
    }
    @Test fun `a request sends what was typed and nothing about the phone`() {
        var got = ""; var heads = emptyMap<String, List<String>>()
        val h = HttpServer.create(InetSocketAddress(here, 0), 0).apply {
            createContext("/echo") { x -> got = x.requestMethod + " " + x.requestURI + " " + x.requestBody.readBytes().decodeToString(); heads = x.requestHeaders.toMap(); x.responseHeaders.add("Content-Type", "application/json"); val b = """{"a":[1,2]}""".toByteArray(); x.sendResponseHeaders(201, b.size.toLong()); x.responseBody.write(b); x.close() }
            createContext("/big") { x -> x.sendResponseHeaders(200, 0); runCatching { x.responseBody.use { o -> repeat(400) { o.write(ByteArray(16384) { 65 }) } } }; x.close() }
            createContext("/old") { x -> x.responseHeaders.add("Location", "/new"); x.sendResponseHeaders(301, -1); x.close() }
            createContext("/new") { x -> x.sendResponseHeaders(if (x.requestMethod == "HEAD") 405 else 200, -1); x.close() }
            createContext("/round") { x -> x.responseHeaders.add("Location", "/round"); x.sendResponseHeaders(302, -1); x.close() }
            createContext("/no") { x -> val b = "Not here".toByteArray(); x.sendResponseHeaders(404, b.size.toLong()); x.responseBody.write(b); x.close() }
            start()
        }
        val at = "http://127.0.0.1:${h.address.port}"
        val a = Online.request(WebAsk("POST", "$at/echo?q=1", "X-Test: yes\nAuthorization: Bearer abc", """{"hi":1}"""), line())
        assertEquals(201, a.code); assertEquals("POST /echo?q=1 {\"hi\":1}", got); assertEquals("{\n  \"a\": [\n    1,\n    2\n  ]\n}", a.text()); assertEquals(listOf("EverKit"), heads["User-agent"]); assertEquals(listOf("yes"), heads["X-test"]); assertEquals(listOf("application/json"), heads["Content-type"])
        assertEquals(setOf("Accept", "Accept-encoding", "Authorization", "Connection", "Content-length", "Content-type", "Host", "User-agent", "X-test"), heads.keys - setOf("Cache-control", "Pragma"))
        Online.request(WebAsk("GET", "$at/big"), line()).let { assertTrue(it.cut); assertEquals(Online.MOST, it.body.size) }
        Online.request(WebAsk("GET", "$at/no"), line()).let { assertEquals(404, it.code); assertEquals("Not here", it.text()) }
        assertEquals("/new", Online.request(WebAsk("GET", "$at/old"), line()).goesTo)
        Online.site("$at/old", line()).let { assertEquals(listOf(301, 200), it.hops.map { h -> h.code }); assertNull(it.certificate); assertNull(it.fault) }
        assertTrue(Online.site("$at/round", line()).fault!!.contains("more than 9"))
        says { Online.request(WebAsk("GET", at, body = "x"), line()) }; says { WebAsk("GET", at, "Host: other").lines() }; says { WebAsk("GET", at, "no colon").lines() }; h.stop(0)
    }
    @Test fun `a certificate that cannot be trusted is shown, and nothing is sent to that server`() {
        val f = File(tmp.root, "k.p12"); val p = ProcessBuilder("keytool", "-genkeypair", "-alias", "a", "-keyalg", "EC", "-dname", "CN=nas.home", "-ext", "san=dns:*.home,ip:127.0.0.1", "-validity", "90", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", "testing").redirectErrorStream(true).start(); assertEquals(p.inputStream.reader().readText(), 0, p.waitFor())
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, "testing".toCharArray()) } }, "testing".toCharArray()) }
        var asked = 0; val h = HttpsServer.create(InetSocketAddress(here, 0), 0).apply { httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }); createContext("/") { x -> asked++; x.sendResponseHeaders(200, -1); x.close() }; start() }
        val s = Online.site("https://127.0.0.1:${h.address.port}/", line()); val c = s.certificate!!
        assertEquals("CN=nas.home", c.who); assertEquals(listOf("*.home", "127.0.0.1"), c.names); assertTrue("${c.daysLeft(Instant.now())}", c.daysLeft(Instant.now()) in 88..90); assertTrue(s.fault!!, s.fault!!.contains("signed by the server itself")); assertEquals(emptyList<Hop>(), s.hops)
        val e = assertThrows(java.io.IOException::class.java) { Online.request(WebAsk("GET", "https://127.0.0.1:${h.address.port}/"), line()) }; assertTrue(Online.why(e, "x").startsWith("A secure connection could not be made")); assertEquals(0, asked)
        assertTrue(Certificate.covers(c.names, "web.home")); assertFalse(Certificate.covers(c.names, "a.web.home")); assertFalse(Certificate.covers(c.names, "home")); h.stop(0)
    }
    @Test fun `passwords and keys are never kept with a saved request`() {
        val (a, out) = Requests.safe("i", "n", WebAsk("POST", "http://nas/x?page=2&api_key=zz9", "Accept: a\nAuthorization: Bearer zz9\nX-Api-Key: zz9", """{"password":"zz9"}"""))
        assertEquals(4, out.size); assertFalse("$a".contains("zz9")); assertEquals("http://nas/x?page=2&api_key=", a.url); assertEquals("Accept: a", a.headers)
        assertEquals(emptyList<String>(), Requests.safe("i", "n", WebAsk("POST", "http://nas/x?page=2", "Accept: a", "hello")).second)
    }
}
