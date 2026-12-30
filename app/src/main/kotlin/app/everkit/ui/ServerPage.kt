package app.everkit.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.everkit.R
import app.everkit.core.Keep
import app.everkit.core.Kind
import app.everkit.core.Markdown
import app.everkit.core.Money
import app.everkit.data.VaultState
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant

// The pages for the owner's own server. Nothing here connects until a button is tapped, and a test checks that.

private fun at(iso: String?) = iso?.let { runCatching { day(Instant.parse(it)) }.getOrNull() }
@Composable private fun Title(t: String) = Text(t, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServerPage(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val k = m.desk; val place = k.server
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
        if (showProgress(m)) { k.outcomes.forEach { Quiet("${it.title}: ${it.said}") }; return@Column }
        k.said?.let { Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(if (k.bad) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer)) { Text(it, Modifier.padding(16.dp)) } }
        if (place == null) return@Column ConnectForm(k)
        k.outcomes.forEach { o -> key(o) { OutcomeCard(m, o) } }
        val book = k.book ?: return@Column Quiet("The list of what was sent could not be read. Look at Files to check on the Vault page.")
        val sent = book.projects.filter { it.value.archived == null }.toList().sortedBy { it.second.title.lowercase() }
        Title("In step with the server")
        if (sent.isEmpty()) Quiet("None right now. Open a project and tap Send to server. Only projects you send are ever synced.")
        else {
            Button({ k.all() }) { Text("Sync all") }
            sent.forEach { (id, p) -> Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { m.openItem(id) }.padding(vertical = 8.dp)) { Text(p.title); Quiet(at(p.synced)?.let { "Synced $it" } ?: "Not finished yet") }
                TextButton({ k.run(Way.SYNC, id, p.title) }) { Text("Sync") }
            } }
        }
        val away = book.projects.filter { it.value.archived != null }.toList().sortedByDescending { it.second.archived!!.at }
        Title("Archived on the server")
        if (away.isEmpty()) Quiet("Finished projects can move to the server to free space here. Open one and tap Archive to server.")
        else Quiet("These are no longer on this phone. You can look at them, or bring them back, whenever the server can be reached.")
        away.forEach { (id, p) -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable { k.look(id) }.padding(vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val pic = remember(id, k.outcomes) { small(k.coverFile(id), 240)?.asImageBitmap() }
                if (pic != null) Image(pic, null, Modifier.size(56.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop) else Box(Modifier.size(56.dp), Alignment.Center) { Picture(R.drawable.i_assignment) }
                Column { Text(p.title); Quiet("${at(p.archived!!.at)}, ${size(p.archived!!.bytes)} freed") }
            }
            TextButton({ k.run(Way.BRING, id, p.title) }) { Text("Bring back") }
        } }
        Title("Other projects on the server")
        val others = k.there?.filter { x -> x.id !in book.projects && s.byId[x.id] == null }
        if (others == null) Quiet("Projects made on the computer can be brought here too.") else if (others.isEmpty()) Quiet("There are none that this phone does not know.")
        others?.forEach { x -> Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { k.look(x.id) }.padding(vertical = 8.dp)) { Text(x.title); Quiet("${Kind.PROJECT.fields[0].choices[x.status] ?: "No status"}, ${count(x.items, "item")}, ${size(x.bytes)}") }
            TextButton({ k.run(Way.BRING, x.id, x.title) }) { Text("Bring to phone") }
        } }
        OutlinedButton({ k.list() }) { Text(if (others == null) "See what is there" else "Look again") }
        HorizontalDivider()
        Title("Backup")
        s.lastBackup?.let { Quiet("Last backup from this phone: ${day(it)}") }
        OutlinedButton({ m.push(Screen.Backup) }) { Text("Send backup to server") }
        HorizontalDivider()
        Title("Connection"); Quiet(place.address)
        var changing by rememberSaveable { mutableStateOf(false) }; var leaving by remember { mutableStateOf(false) }
        if (changing) { var a by rememberSaveable { mutableStateOf(place.address) }; Address(a) { a = it }; Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ changing = false; k.move(a) }, enabled = a.isNotBlank()) { Text("Use this address") }; TextButton({ changing = false }) { Text("Cancel") } } }
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton({ changing = true }) { Text("Change address") }; TextButton({ leaving = true }) { Text("Disconnect") } }
        if (leaving) AlertDialog({ leaving = false }, title = { Text("Disconnect from the server?") }, text = { Text("This phone's access key is cancelled. Everything stays where it is, on the phone and on the server. To sync or see archived projects again, connect with a new code.") },
            confirmButton = { TextButton({ leaving = false; k.disconnect() }) { Text("Disconnect") } }, dismissButton = { TextButton({ leaving = false }) { Text("Cancel") } })
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Address(v: String, set: (String) -> Unit) = OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text("Server address") }, placeholder = { Text("100.64.0.5:8095") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri))

@Composable
private fun ConnectForm(k: ServerDesk) {
    Text("Connect to EverKit on your server", style = MaterialTheme.typography.titleMedium)
    Text("1. On the computer, open EverKit in the browser and go to Backup and settings.\n2. Under Phones, choose Connect a phone. It shows a code.\n3. Type the address and the code here.")
    Address(k.typedAddress) { k.typedAddress = it }
    Quiet("With the server's Tailscale address, this works wherever you are. Its home network address works only at home.")
    OutlinedTextField(k.typedCode, { k.typedCode = it }, Modifier.fillMaxWidth(), label = { Text("Code") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false))
    Button({ k.connect(k.typedAddress, k.typedCode) }, enabled = k.typedAddress.isNotBlank() && k.typedCode.isNotBlank()) { Text("Connect") }
    Quiet("Nothing is sent by connecting. Only the projects and backups you choose go to the server.")
}

@Composable
private fun OutcomeCard(m: AppViewModel, o: Outcome) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(if (o.bad) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer)) {
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Text(o.title, style = MaterialTheme.typography.titleSmall); Text(o.said)
        val picked = remember { mutableStateMapOf<String, Keep>() }
        o.questions.forEach { q ->
            HorizontalDivider()
            Text("${q.item}: ${q.what}", style = MaterialTheme.typography.titleSmall)
            Quiet("On this phone: ${q.phone.ifBlank { "nothing" }}"); Quiet("On the computer: ${q.server.ifBlank { "nothing" }}")
            q.choices.forEach { (c, label) -> Row(Modifier.fillMaxWidth().clickable { picked[q.key] = c }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(picked[q.key] == c, { picked[q.key] = c }); Text(label) } }
        }
        if (o.questions.isNotEmpty()) Button({ m.desk.answer(o, picked.toMap()) }, enabled = picked.isNotEmpty()) { Text(if (picked.size < o.questions.size) "Use ${picked.size} of ${o.questions.size}" else "Use these") }
        Row {
            if (o.gone) TextButton({ scope.launch { m.desk.forget(o.id) } }) { Text("Take it off this list") }
            TextButton({ m.desk.dismiss(o) }) { Text(if (o.questions.isEmpty()) "OK" else "Decide later") }
        }
    }
}

/** On a project's own page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServerPart(m: AppViewModel, d: RecordDraft) {
    val k = m.desk; val id = d.id ?: return; val title = d.record.title.ifBlank { "Untitled" }; var asking by remember { mutableStateOf(false) }
    Text("Your server", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    if (k.server == null) return OutlinedButton({ m.push(Screen.Server) }) { Text("Connect to send it") }
    fun go(w: Way) { m.push(Screen.Server); k.run(w, id, title) }
    val sent = k.book?.projects?.get(id)
    sent?.let { Quiet(at(it.synced)?.let { t -> "Synced $t" } ?: "Sending was not finished. Sync carries on where it stopped.") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ go(Way.SYNC) }, enabled = m.long == null && m.busy == null) { Text(if (sent == null) "Send to server" else "Sync project") }
        OutlinedButton({ asking = true }, enabled = m.long == null && m.busy == null) { Text("Archive to server") }
    }
    if (asking) AlertDialog({ asking = false }, title = { Text("Archive “$title” to the server?") },
        text = { Text("It is synced first. Then every item, photo and file on the server is checked, and only then is the project removed from this phone, with its to-dos and notes.\n\nEquipment, inventory, locations and network devices stay here, and so do notes that something else uses. Photos that are also in the phone's gallery are not touched.\n\nYou can look at it over the network, or bring it back, from the server page.") },
        confirmButton = { TextButton({ asking = false; go(Way.ARCHIVE) }) { Text("Archive") } }, dismissButton = { TextButton({ asking = false }) { Text("Cancel") } })
}

/** At the top of the list of projects. */
@Composable
internal fun ServerRow(m: AppViewModel) { val (away, sent) = m.desk.book?.projects?.values.orEmpty().partition { it.archived != null }
    ThingRow(R.drawable.i_dns, "Your server", if (m.desk.server == null) "Connect it to send, sync and archive projects" else listOfNotNull("${sent.size} in step".takeIf { sent.isNotEmpty() }, "${away.size} archived".takeIf { away.isNotEmpty() }).joinToString(", ").ifEmpty { "Send, sync and archive projects" }) { m.push(Screen.Server) } }

/** A project that is only looked at. Nothing on this page changes anything. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServerProjectPage(m: AppViewModel, modifier: Modifier) {
    val k = m.desk; val p = k.far ?: return; val r = p.project; val c = LocalContext.current; val archived = k.book?.projects?.get(r.id)?.archived != null
    fun open(path: String) = k.openFile(path) { f: File -> if (path.endsWith(".pdf", true)) m.readPdf(f) else show(c, cameraUri(c, f), path, m) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(10.dp)) {
        if (m.long != null) showProgress(m) else k.said?.let { Text(it, color = if (k.bad) MaterialTheme.colorScheme.error else LocalContentColor.current) }
        Text(r.title, style = MaterialTheme.typography.headlineSmall)
        Quiet("You are looking at the copy on the server. To change it, ${if (archived) "bring it back" else "bring it to this phone"} first.")
        Button({ m.push(Screen.Server); k.run(Way.BRING, r.id, r.title) }, enabled = m.long == null) { Text(if (archived) "Bring back to phone" else "Bring to phone") }
        r.kind.fields.forEach { f -> r.fields[f.key]?.takeIf { it.isNotBlank() }?.let { v -> Column { Quiet(f.label); Text(f.choices[v] ?: r.date(f.key)?.let { date(it).start() } ?: r.money(f.key)?.takeIf { f.key == "budget" }?.let(Money::show) ?: v) } } }
        r.custom.forEach { (l, v) -> Column { Quiet(l); Text(v) } }
        if (r.notes.isNotBlank()) { Title("Notes"); Text(r.notes) }
        if (p.tasks.isNotEmpty()) { Title("To-dos, ${p.tasks.count { it.done }} of ${p.tasks.size} done"); p.tasks.sortedBy { it.done }.forEach { t -> Column { Text((if (t.done) "✓ " else "• ") + t.title); t.steps.forEach { Quiet("     ${if (it.done) "✓" else "–"} ${it.text}") } } } }
        if (r.log.isNotEmpty()) { Title("Log and costs" + if (r.spent > 0) ", ${Money.show(r.spent)}" else ""); r.log.sortedByDescending { it.date }.forEach { l -> Column { Quiet(listOfNotNull(date(l.date).start(), l.amount?.let(Money::show)).joinToString(", ")); if (l.text.isNotBlank()) Text(l.text) } } }
        p.notes.forEach { n -> Title(n.title); Text(Markdown.lines(n.body)) }
        if (p.things.isNotEmpty()) { Title("Linked"); p.things.forEach { Text("${it.kind.label}: ${it.title}") } }
        val pics = p.pictures
        if (pics.isNotEmpty()) {
            Title(count(pics.size, "photo")); val left = pics.filter { it !in k.pictures }
            if (left.isNotEmpty()) OutlinedButton({ k.showPictures() }, enabled = m.long == null) { Text("Show photos, ${size(left.sumOf { p.files[it]!!.size })}") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { pics.forEach { x -> k.pictures[x]?.let { f -> val b by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, f) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { small(f, 400)?.asImageBitmap() } }
                Box(Modifier.size(104.dp).clip(MaterialTheme.shapes.small).clickable(onClickLabel = "Open") { open(x) }) { b?.let { Image(it, AppViewModel.fileName(x), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } } } } }
        }
        val rest = p.files.filter { (x, f) -> f != null && x !in pics }
        if (rest.isNotEmpty()) { Title("Files"); rest.forEach { (x, f) -> Row(Modifier.fillMaxWidth().clickable(enabled = m.long == null) { open(x) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Text(AppViewModel.fileName(x), Modifier.weight(1f)); Quiet(size(f!!.size)) } } }
        Spacer(Modifier.height(24.dp))
    }
}
