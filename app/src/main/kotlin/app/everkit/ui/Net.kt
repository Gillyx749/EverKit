package app.everkit.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.everkit.core.Block
import app.everkit.core.Certificate
import app.everkit.core.Dns
import app.everkit.core.Kind
import app.everkit.core.ListFile
import app.everkit.core.Online
import app.everkit.core.PortCheck
import app.everkit.core.PortState
import app.everkit.core.Requests
import app.everkit.core.SiteCheck
import app.everkit.core.Target
import app.everkit.core.Wake
import app.everkit.core.WebAnswer
import app.everkit.core.WebAsk
import app.everkit.data.Connection
import app.everkit.data.VaultState
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

// Nothing on these pages may start by itself: every connection comes from a button. OnlineTest looks for effects in this file.

@Composable
private fun Box1(m: AppViewModel, key: String, label: String, modifier: Modifier = Modifier.fillMaxWidth(), start: String = "", type: KeyboardType = KeyboardType.Uri) =
    OutlinedTextField(m.bench[key] ?: start, { m.bench[key] = it.replace('\n', ' ') }, modifier, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false))
/** The button that starts it, and Stop while it runs. */
@Composable
private fun Go(m: AppViewModel, key: String, label: String, enabled: Boolean, start: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(start, enabled = enabled && m.netBusy == null) { Text(label) }; if (m.netBusy == key) OutlinedButton({ m.netStop() }) { Text("Stop") } }
    if (m.netBusy == key) LinearProgressIndicator(Modifier.fillMaxWidth())
}
@Composable
private inline fun <reified T : Any> Came(m: AppViewModel, key: String, show: @Composable (T) -> Unit) { m.netOut[key]?.let { r -> val v = r.getOrNull(); if (v is T) show(v) else r.exceptionOrNull()?.let { Wrong(it) } } }
/** Devices from the network notebook, to fill in a box with one tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FromNotebook(s: VaultState.Open, value: (Map<String, String>) -> String?, pick: (String) -> Unit) {
    if ("network" in s.off) return
    val l = s.records.map { it.record }.filter { it.kind == Kind.DEVICE }.mapNotNull { r -> value(r.fields)?.takeIf { it.isNotBlank() }?.let { r.title to it.trim() } }.sortedBy { it.first.lowercase() }.take(12)
    if (l.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { l.forEach { (n, v) -> AssistChip({ pick(v) }, { Text(n) }) } }
}
@Composable private fun Facts(l: List<Pair<String, String>>) = TableView(Block.Table(listOf("What", "Value"), l.map { listOf(it.first, it.second) }))
private fun list(l: List<Pair<String, String>>) = l.joinToString("\n") { (k, v) -> "- $k: $v" }

@Composable
internal fun ConnectionPage(m: AppViewModel) {
    val c = LocalContext.current; var turn by remember { mutableIntStateOf(0) }
    val now = remember(turn) { Connection.now(c) }; val used = remember(turn) { Connection.used() }
    if (now == null) Text("This phone is not connected to a network.") else { Facts(now.facts); Keep(list(now.facts)) { m.newNote("Connection", list(now.facts)) } }
    TextButton({ turn++ }) { Text("Look again") }
    Part("What EverKit has used")
    Text(if (used == null) "Android does not count this on your phone." else "Since the phone started: ${size(used.first)} sent and ${size(used.second)} received.")
    Quiet("This page asks Android and sends nothing. EverKit connects only when you tap the button on one of the other network pages, start a download, look for a downloader update or add a language. The name of the Wi-Fi network is left out, because Android gives it only to apps that may see where you are.")
}

@Composable
internal fun LookupPage(m: AppViewModel) {
    val c = LocalContext.current; val own = remember { Connection.now(c)?.nameServer.orEmpty() }
    var type by rememberSaveable { mutableStateOf(Dns.Type.A) }
    Box1(m, "dns", "Name, or an address to find its name"); Pick(Dns.Type.entries.toList(), type, { if (it == Dns.Type.PTR) "Address to name" else it.name }) { type = it }; Quiet(type.says)
    Box1(m, "dnsServer", "Name server to ask", start = own)
    val name = m.bench["dns"].orEmpty(); val server = (m.bench["dnsServer"] ?: own).trim()
    Go(m, "dns", "Look up", name.isNotBlank() && server.isNotBlank()) { m.net("dns", server) { line -> Online.lookup(name, type, server, line) } }
    Came<Dns.Answer>(m, "dns") { a ->
        a.says?.let { Text(it) }
        if (a.rows.isNotEmpty()) { TableView(Block.Table(listOf("Name", "Kind", "Answer", "Kept for"), a.rows.map { listOf(it.name, it.type, it.text, "${it.ttl} s") })); val t = a.rows.joinToString("\n") { "- ${it.name} ${it.type}: ${it.text}" }; Keep(t) { m.newNote("Name lookup", t) } }
    }
    Quiet("The question goes straight to that server and is not encrypted, even if this phone uses private DNS.")
}

@Composable
internal fun ReachPage(m: AppViewModel, s: VaultState.Open) {
    Box1(m, "reach", "Name or address"); FromNotebook(s, { it["ip"]?.ifBlank { null } ?: it["host"] }) { m.bench["reach"] = it }
    val text = m.bench["reach"].orEmpty()
    Go(m, "reach", "See if it answers", text.isNotBlank()) { m.net("reach", text) { line -> Online.reach(Target.of(text).host, line) } }
    Came<Pair<*, *>>(m, "reach") { (at, l) ->
        val tries = (l as List<*>).map { it as Long? }; val good = tries.filterNotNull()
        Text(if (good.isEmpty()) "No answer" else "It answers", style = MaterialTheme.typography.titleLarge, color = if (good.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        val f = listOf("Address" to "$at", "Answered" to "${good.size} of ${tries.size}") + if (good.isEmpty()) emptyList() else listOf("Quickest" to "${good.min()} ms", "Usual" to "${good.sorted()[good.size / 2]} ms", "Slowest" to "${good.max()} ms")
        Facts(f); if (good.isEmpty()) Quiet("Many computers are set not to answer this, Windows among them. Try a port instead."); Keep(list(f)) { m.newNote("Reaching $at", list(f)) }
    }
    HorizontalDivider()
    Part("Ports"); Box1(m, "ports", "Ports, up to ${Target.MOST}", start = "80, 443", type = KeyboardType.Ascii); val ports = m.bench["ports"] ?: "80, 443"
    Go(m, "ports", "Check the ports", text.isNotBlank() && ports.isNotBlank()) { m.net("ports", text) { line -> Online.ports(Target.of(text).host, Target.ports(ports), line) } }
    Came<Pair<*, *>>(m, "ports") { (at, l) ->
        val all = (l as List<*>).map { it as PortCheck }; all.forEach { Text("${it.port}: ${it.state.says}" + if (it.state == PortState.OPEN) ", in ${it.ms} ms" else "", color = if (it.state == PortState.OPEN) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
        val t = all.joinToString("\n") { "- Port ${it.port}: ${it.state.says}" }; Keep(t) { m.newNote("Ports on $at", t) }
    }
    Quiet("This checks one computer that you name. Only check equipment that is yours or that you have been asked to look after.")
}

@Composable
internal fun WakePage(m: AppViewModel, s: VaultState.Open) {
    val c = LocalContext.current; val all = remember { Connection.now(c)?.broadcast ?: "255.255.255.255" }
    Text("Wakes a computer on your own network that is asleep or off, if it has Wake-on-LAN turned on.")
    Box1(m, "mac", "MAC address", type = KeyboardType.Ascii); FromNotebook(s, { it["mac"] }) { m.bench["mac"] = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box1(m, "wakeTo", "Send to", Modifier.weight(2f), all); Box1(m, "wakePort", "Port", Modifier.weight(1f), "9", KeyboardType.Number) }
    val mac = m.bench["mac"].orEmpty(); val to = m.bench["wakeTo"] ?: all; val port = m.bench["wakePort"] ?: "9"
    Go(m, "wake", "Wake it", mac.isNotBlank()) { m.net("wake", to) { line -> Online.wake(Wake.mac(mac), to, Target.ports(port).single(), line); "Sent" } }
    Came<String>(m, "wake") { Text("Sent. A computer never answers this, so give it a minute and then see if it can be reached.", color = MaterialTheme.colorScheme.primary) }
    Quiet("It has to be turned on in the computer's BIOS and in its system, and works best with a cable. The address to send to is the last one of your network, and is filled in when this phone is on Wi-Fi.")
}

private val day = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")
@Composable
internal fun SitePage(m: AppViewModel) {
    Box1(m, "site", "Web address, such as example.com"); val url = m.bench["site"].orEmpty()
    Go(m, "site", "Check it", url.isNotBlank()) { m.net("site", url) { line -> Online.site(url, line) } }
    Came<SiteCheck>(m, "site") { r ->
        r.fault?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        r.hops.lastOrNull()?.let { Text("${it.code} ${it.says}".trim(), style = MaterialTheme.typography.titleLarge); Text(it.address); if (it.address.startsWith("http:")) Quiet("This address is not encrypted.") }
        if (r.hops.size > 1) { Part("How it got there"); r.hops.forEach { Text("${it.code}  ${it.address}") } }
        val facts = r.certificate?.let { certificate(it) }.orEmpty()
        if (facts.isNotEmpty()) { Part("Certificate"); Facts(facts) }
        val heads = r.hops.lastOrNull()?.headers.orEmpty(); if (heads.isNotEmpty()) { Part("What the server says"); Facts(heads) }
        val t = list(r.hops.map { "Step" to "${it.code} ${it.address}" } + facts + heads); Keep(t) { m.newNote("Site check", t) }
    }
    Quiet("This asks for the top of the page and does not load it. The site sees your internet address, as it would in a browser.")
}
private fun certificate(c: Certificate): List<Pair<String, String>> {
    val left = c.daysLeft(Instant.now()); val z = ZoneId.systemDefault()
    return listOf("Trusted" to if (c.fault == null) "Yes" else "No", "Good until" to day.format(c.until.atZone(z)) + if (left >= 0) ", ${count(left.toInt(), "day")} left" else ", ${count(-left.toInt(), "day")} ago", "From" to day.format(c.from.atZone(z)), "Made out to" to c.who,
        "For" to (c.names.take(12).joinToString(", ") + if (c.names.size > 12) " and ${c.names.size - 12} more" else ""), "Signed by" to c.by, "Connection" to "${c.protocol}, ${c.cipher}", "SHA-256" to c.sha256)
}

@Composable
internal fun RequestPage(m: AppViewModel, s: VaultState.Open) {
    var method by rememberSaveable { mutableStateOf("GET") }; var wait by rememberSaveable { mutableIntStateOf(15) }; var name by rememberSaveable { mutableStateOf("") }
    Pick(listOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"), method, { it }) { method = it }
    Box1(m, "url", "Web address"); val url = m.bench["url"].orEmpty()
    if (url.trim().startsWith("http://", true)) Quiet("This address is not encrypted, so others on the way can read what you send, passwords included.")
    Paper(m, "heads", "Headers, one on each line, as Name: value", file = false)
    if (method !in listOf("GET", "HEAD", "OPTIONS")) Paper(m, "body", "Body")
    Quiet("Give up after"); Pick(listOf(5, 15, 30, 60), wait, { "$it s" }) { wait = it }
    val ask = WebAsk(method, url, m.bench["heads"].orEmpty(), if (method in listOf("GET", "HEAD", "OPTIONS")) "" else m.bench["body"].orEmpty(), wait)
    Go(m, "web", "Send", url.isNotBlank()) { m.net("web", url) { line -> Online.request(ask, line) } }
    Came<WebAnswer>(m, "web") { a ->
        Text("${a.code} ${a.reason}".trim(), style = MaterialTheme.typography.titleLarge, color = if (a.code < 400) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Quiet("${size(a.body.size.toLong())} in ${a.ms} ms" + if (a.cut) ". There was more, but EverKit stops at 2 MB." else "")
        a.goesTo?.let { Text("It sends you on to $it"); Quiet("EverKit does not follow by itself, so that a password is not sent to another place.") }
        val text = remember(a) { a.text() }
        if (a.body.isEmpty()) Quiet("There was no body.") else if (text == null) Quiet("The body is not text${if (a.type.isBlank()) "" else ", but ${a.type}"}, so it is not shown.") else Outcome(m, text, "Answer", when { "json" in a.type -> "json"; "html" in a.type -> "html"; "xml" in a.type -> "xml"; else -> "txt" })
        Part("Headers"); Facts(a.headers)
    }
    val kept = s.lists[ListFile.REQUESTS].all
    Part("Kept requests")
    kept.forEach { k ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ method = k.method; m.bench["url"] = k.url; m.bench["heads"] = k.headers; m.bench["body"] = k.body; name = k.name; m.toTop++ }, Modifier.weight(1f)) { Text("${k.name}: ${k.method} ${k.url.take(60)}", Modifier.fillMaxWidth()) }
            IconButton({ m.change(ListFile.REQUESTS) { l -> l.copy(all = l.all.filter { it.id != k.id }) } }) { Icon(Icons.Filled.Clear, "Remove ${k.name}") }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it.replace('\n', ' ') }, Modifier.weight(1f), label = { Text("Name to keep it under") }, singleLine = true)
        OutlinedButton({
            val n = name.trim(); val (safe, left) = Requests.safe(kept.firstOrNull { it.name == n }?.id ?: UUID.randomUUID().toString(), n, ask)
            m.change(ListFile.REQUESTS) { l -> Requests(l.all.filter { it.id != safe.id } + safe) }; m.message = if (left.isEmpty()) "Kept in your vault." else "Kept, but without ${left.joinToString(", ")}."
        }, enabled = name.isNotBlank() && url.isNotBlank()) { Text("Keep") }
    }
    Quiet("Passwords and keys are left out of what is kept, because it is an ordinary file in your vault. EverKit leaves out what looks like one, so check anything with an unusual name.")
}
