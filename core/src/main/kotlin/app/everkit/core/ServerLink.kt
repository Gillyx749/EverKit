package app.everkit.core

import kotlinx.serialization.json.*
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.security.DigestOutputStream
import java.security.MessageDigest

/** What the server answered when it refused something, in its own words. */
class ServerSays(message: String, val status: Int) : IOException(message)

data class ServerHello(val vault: String, val epoch: String)
data class RemoteFile(val size: Long, val sha256: String)
/** A project as the server has it. [inside] are the items that belong to it, and [files] is null for a file that is gone. */
class RemoteBundle(val hello: ServerHello, val items: List<JsonObject>, val inside: Set<String>, val files: Map<String, RemoteFile?>)
data class RemoteProject(val id: String, val title: String, val status: String, val updated: String, val items: Int, val bytes: Long)
class Pushed(val id: String, val item: JsonObject?, val changed: Boolean, val error: String?)

/** The server as the sync sees it. */
interface Remote {
    fun projects(): Pair<ServerHello, List<RemoteProject>>
    fun bundle(project: String, ids: Collection<String>, fresh: Boolean = false): RemoteBundle
    fun push(items: List<Pair<JsonObject, Int?>>): List<Pushed>
    fun have(files: Collection<RemoteFile>): Map<String, String>
    /** Sends a file and returns its path on the server. [open] gives the content from a place on. */
    fun upload(name: String, file: RemoteFile, open: (from: Long) -> InputStream, sent: (Long) -> Unit): String
    /** Reads a file. [to] may be called again with a later start if the line dropped. */
    fun download(path: String, size: Long, to: (from: Long, content: InputStream) -> Unit)
}

/**
 * The connection to the owner's own EverKit server. With Online.kt, this is the only file that connects to anything,
 * and only while something runs that the owner started. The key goes to the address the owner typed and nowhere else.
 */
class ServerLink(val address: String, private val key: String?, private val line: Online.Line) : Remote {
    companion object {
        /** http://name:port, without anything after it. http is assumed, because that is how a server at home usually answers. */
        fun address(text: String): String {
            val t = text.trim(); val u = Online.web(if ("://" in t) t else "http://$t")
            return "${u.protocol}://${u.authority}"
        }
        private fun near(a: InetAddress): Boolean {
            val b = a.address
            return a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a is Inet6Address && b[0].toInt() and 0xfe == 0xfc || b.size == 4 && b[0].toInt() == 100 && b[1].toInt() and 0xc0 == 64
        }
        private const val TRIES = 4
        /** What went wrong, in words. */
        fun why(e: Throwable, address: String): String = when (e) {
            is ServerSays, is InputError, is VaultException -> e.message!!
            is java.net.UnknownHostException, is java.net.SocketTimeoutException, is java.net.ConnectException, is java.net.NoRouteToHostException -> Online.why(e, address.substringAfter("://")) + " If the server is reached through Tailscale, check that Tailscale is switched on here."
            is javax.net.ssl.SSLException -> Online.why(e, address)
            else -> e.message?.takeIf { it.endsWith(".") } ?: "The connection dropped. Nothing was lost, and it carries on from there when you try again."
        }
    }
    private val base = URL(address)
    /** Without https, the key may only travel inside the owner's own network or through Tailscale. */
    private fun safe() {
        if (base.protocol == "https") return
        val all = InetAddress.getAllByName(base.host.removeSurrounding("[", "]"))
        if (!all.all(::near)) throw InputError("That address is on the internet and is not encrypted, so EverKit will not send your projects there. Use the server's Tailscale address, or one that starts with https://.")
    }

    private fun open(method: String, path: String, wait: Int, set: (HttpURLConnection) -> Unit = {}): HttpURLConnection {
        if (line.stopped) throw IOException("Stopped")
        val c = line.hold(URL("$address/api/sync/$path").openConnection() as HttpURLConnection)
        c.instanceFollowRedirects = false; c.useCaches = false; c.connectTimeout = 15_000; c.readTimeout = wait; c.requestMethod = method
        c.setRequestProperty("User-Agent", "EverKit"); c.setRequestProperty("X-EverKit", "1"); c.setRequestProperty("Accept-Encoding", "identity"); c.setRequestProperty("Connection", "close")
        key?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        set(c); return c
    }
    private fun check(c: HttpURLConnection) {
        val code = c.responseCode; if (code in 200..299) return
        val text = c.errorStream?.use { it.readNBytesUpTo(20_000).decodeToString() }.orEmpty()
        val says = runCatching { Json.parseToJsonElement(text).jsonObject["error"]!!.jsonPrimitive.content }.getOrNull()
        throw ServerSays(when {
            says == "Sign in first." || says == "Not found." && key == null -> "That server runs an older EverKit that cannot sync yet. Update it first."
            says != null -> says
            code in 300..399 -> "That address sends us on to ${c.getHeaderField("Location")?.take(80) ?: "another one"}. Use that address instead."
            else -> "The server answered with fault $code. Check that the address is the one EverKit opens at on the computer."
        }, code)
    }
    private fun InputStream.readNBytesUpTo(n: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); while (o.size() < n) { val r = read(b, 0, minOf(b.size, n - o.size())); if (r < 0) break; o.write(b, 0, r) }; return o.toByteArray() }

    /** Tries again when the line drops, but not when the server has said no. */
    private fun <T> again(work: () -> T): T {
        var n = 0
        while (true) try { return work() } catch (e: ServerSays) { throw e } catch (e: IOException) { if (line.stopped || ++n >= TRIES) throw e; Thread.sleep(700L * n * n) }
    }
    private fun json(method: String, path: String, body: JsonElement? = null, wait: Int = 60_000): JsonObject {
        val bytes = body?.toString()?.toByteArray()
        val c = open(method, path, wait) { if (bytes != null) { it.doOutput = true; it.setRequestProperty("Content-Type", "application/json"); it.setFixedLengthStreamingMode(bytes.size) } }
        try {
            if (bytes != null) c.outputStream.use { it.write(bytes) }
            check(c); return try { Json.parseToJsonElement(c.inputStream.use { it.readBytes() }.decodeToString()).jsonObject } catch (e: IllegalArgumentException) { throw ServerSays("That address answers, but it is not EverKit.", 0) }
        } finally { c.disconnect() }
    }
    private fun JsonObject.text(k: String) = getValue(k).jsonPrimitive.content
    private fun hello(o: JsonObject): ServerHello {
        if (o["app"]?.jsonPrimitive?.contentOrNull != "everkit-web") throw ServerSays("That address answers, but it is not EverKit.", 0)
        if (o["sync"]?.jsonPrimitive?.intOrNull != 1) throw ServerSays("The server runs a newer EverKit. Update the app on this phone first.", 0)
        return ServerHello(o.text("vault"), o.text("epoch"))
    }

    /** Swaps the code shown on the computer for a key of this phone's own. */
    fun pair(code: String, name: String): Pair<ServerHello, String> { safe(); val o = json("POST", "pair", buildJsonObject { put("code", code); put("name", name) }); return hello(o) to o.text("key") }
    fun hello(): ServerHello { safe(); return again { hello(json("GET", "hello")) } }
    fun leave() { safe(); json("POST", "leave", JsonObject(emptyMap()), 10_000) }

    override fun projects(): Pair<ServerHello, List<RemoteProject>> { safe(); return again {
        val o = json("GET", "projects")
        hello(o) to o.getValue("projects").jsonArray.map { it.jsonObject }.map { RemoteProject(it.text("id"), it.text("title"), it.text("status"), it.text("updated"), it.getValue("items").jsonPrimitive.int, it.getValue("bytes").jsonPrimitive.long) }
    } }
    override fun bundle(project: String, ids: Collection<String>, fresh: Boolean): RemoteBundle { safe(); return again {
        // The server may have to read through gigabytes of video first.
        val o = json("POST", "bundle", buildJsonObject { put("project", project); put("ids", JsonArray(ids.map(::JsonPrimitive))); put("fresh", fresh) }, 1_800_000)
        RemoteBundle(hello(o), o.getValue("items").jsonArray.map { it.jsonObject }, o.getValue("inside").jsonArray.map { it.jsonPrimitive.content }.toSet(),
            o.getValue("files").jsonObject.mapValues { (_, f) -> (f as? JsonObject)?.let(::file) })
    } }
    private fun file(o: JsonObject) = RemoteFile(o.getValue("size").jsonPrimitive.long, o.text("sha256"))

    /** Not tried again by itself: if the answer was lost, the next look at the server shows whether the items arrived. */
    override fun push(items: List<Pair<JsonObject, Int?>>): List<Pushed> {
        safe(); val out = mutableListOf<Pushed>(); var some = mutableListOf<JsonElement>(); var size = 0
        fun send() { if (some.isEmpty()) return
            val o = json("POST", "items", buildJsonObject { put("items", JsonArray(some)) }, 300_000); some = mutableListOf(); size = 0
            o.getValue("results").jsonArray.map { it.jsonObject }.mapTo(out) { r -> Pushed(r.text("id"), r["item"] as? JsonObject, r["changed"] != null, r["error"]?.jsonPrimitive?.contentOrNull) } }
        for ((item, base) in items) { val o = buildJsonObject { put("item", item); put("base", base?.let(::JsonPrimitive) ?: JsonNull) }; val n = o.toString().length; if (some.size >= 100 || size + n > 4_000_000) send(); some += o; size += n }
        send(); return out
    }
    override fun have(files: Collection<RemoteFile>): Map<String, String> { if (files.isEmpty()) return emptyMap(); safe(); return again {
        json("POST", "have", buildJsonObject { put("files", JsonArray(files.map { buildJsonObject { put("size", it.size); put("sha256", it.sha256) } })) }, 1_800_000).getValue("files").jsonObject.mapValues { it.value.jsonPrimitive.content }
    } }

    override fun upload(name: String, file: RemoteFile, open: (Long) -> InputStream, sent: (Long) -> Unit): String {
        safe(); val at = "upload/${file.sha256}"
        return again {
            var there = json("GET", at).getValue("size").jsonPrimitive.long
            while (there < file.size) {
                val c = open("PUT", "$at?size=${file.size}&offset=$there", 120_000) { it.doOutput = true; it.setRequestProperty("Content-Type", "application/octet-stream"); it.setFixedLengthStreamingMode(file.size - there) }
                try {
                    c.outputStream.use { o -> open(there).use { i -> pump(i, o, there, sent) } }
                    check(c); val now = Json.parseToJsonElement(c.inputStream.use { it.readBytes() }.decodeToString()).jsonObject.getValue("size").jsonPrimitive.long
                    if (now <= there) throw IOException("The server took none of the file."); there = now
                } finally { c.disconnect() }
            }
            json("POST", at, buildJsonObject { put("name", name); put("size", file.size) }, 1_800_000)["path"]?.jsonPrimitive?.content ?: throw IOException("The file did not arrive whole.")
        }
    }
    private fun pump(from: InputStream, to: OutputStream, start: Long, at: (Long) -> Unit) {
        val b = ByteArray(65536); var n = start
        while (true) { if (line.stopped) throw IOException("Stopped"); val r = from.read(b); if (r < 0) return; to.write(b, 0, r); n += r; at(n) }
    }
    override fun download(path: String, size: Long, to: (Long, InputStream) -> Unit) {
        safe(); var got = 0L
        again {
            if (got < size || size == 0L) {
                val c = open("GET", "file?path=${URLEncoder.encode(path, "UTF-8")}", 60_000) { if (got > 0) it.setRequestProperty("Range", "bytes=$got-") }
                try {
                    check(c); if (got > 0 && c.responseCode != 206) got = 0
                    val start = got
                    c.inputStream.use { i -> to(start, object : InputStream() {
                        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
                        override fun read(b: ByteArray, off: Int, len: Int): Int { if (line.stopped) throw IOException("Stopped"); return i.read(b, off, len).also { if (it > 0) got += it } }
                    }) }
                    if (got < size) throw IOException("The line dropped.")
                } finally { c.disconnect() }
            }
        }
    }

    /** Sends a backup as it is made, so that the phone needs no room for a copy. The server's checksum has to match what was sent. */
    fun backup(about: Long, write: (OutputStream) -> Unit): Long {
        safe(); val sum = MessageDigest.getInstance("SHA-256")
        val c = open("PUT", "backup?about=$about", 1_800_000) { it.doOutput = true; it.setRequestProperty("Content-Type", "application/octet-stream"); it.setChunkedStreamingMode(65536) }
        try {
            val out = object : FilterOutputStream(DigestOutputStream(c.outputStream, sum)) {
                override fun close() = flush()
                fun end() = super.close()
                override fun write(b: ByteArray, off: Int, len: Int) { if (line.stopped) throw IOException("Stopped"); out.write(b, off, len) }
            }
            // Closed only when all of it is written. Closing after a fault would tell the server that this was the whole backup.
            write(out); out.end(); check(c)
            val o = Json.parseToJsonElement(c.inputStream.use { it.readBytes() }.decodeToString()).jsonObject
            if (o.text("sha256") != sum.digest().hex()) { runCatching { json("DELETE", "backup/${o.text("name")}") }; throw IOException("The backup did not arrive as it was sent, so it was removed. Try again.") }
            return o.getValue("size").jsonPrimitive.long
        } finally { c.disconnect() }
    }
}
