package app.everkit.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.everkit.core.Block
import app.everkit.core.Check
import app.everkit.core.Csv
import app.everkit.core.Guest
import app.everkit.core.HostPlan
import app.everkit.core.Kind
import app.everkit.core.ListFile
import app.everkit.core.Money
import app.everkit.core.Network
import app.everkit.core.PcPart
import app.everkit.core.PcPlan
import app.everkit.core.Quantity
import app.everkit.core.Slot
import app.everkit.core.Sql
import app.everkit.data.VaultState
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.UUID

private fun id() = UUID.randomUUID().toString()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetworkList(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val all = s.records.filter { it.record.kind == Kind.DEVICE && it.record.trashedAt == null }
    val files = all.associateBy { it.record.id }; val list = all.map { it.record }
    val tree = remember(list) { Network.tree(list) }; val faults = remember(list) { Network.faults(list) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                if (all.isEmpty()) Quiet("Write down each computer, router, virtual machine and container: its address, what runs on it, which cable goes where and how to bring it back. EverKit does not look at your network. You fill it in.")
                else {
                    faults.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ m.newNote("Recovery book ${LocalDate.now()}", Network.book(list, LocalDate.now())) }) { Text("Make a recovery book") }
                        OutlinedButton({ m.saveText("Recovery book ${LocalDate.now()}", "md", Network.book(list, LocalDate.now())) }) { Text("Save it as a file") }
                    }
                }
                Quiet("Keep passwords and keys in a private note, not here.")
            }
        }
        items(tree, key = { it.first.id }) { (r, depth) -> Box(Modifier.padding(start = (minOf(depth, 5) * 20).dp)) { RecordRow(files.getValue(r.id), s, m) } }
    }
}

/** Text being changed, saved a moment after typing stops and again on leaving. */
@Composable
private fun <T> kept(key: String, start: T, save: (T) -> Unit): MutableState<T> {
    val now = remember(key) { mutableStateOf(start) }; val saved = remember(key) { mutableStateOf(start) }
    val put by rememberUpdatedState(save)
    fun store() { if (now.value != saved.value) { saved.value = now.value; put(now.value) } }
    LaunchedEffect(now.value) { delay(800); store() }
    DisposableEffect(key) { onDispose { store() } }
    return now
}
@Composable
private fun Checks(l: List<Check>) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    l.sortedBy { when (it.ok) { false -> 0; null -> 1; else -> 2 } }.forEach { c ->
        Row { Text(when (c.ok) { true -> "✓"; false -> "✕"; null -> "?" }, Modifier.width(24.dp), color = if (c.ok == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary); Text(c.text, color = if (c.ok == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
    }
}
private fun written(name: String, l: List<Check>) = "## $name\n" + l.joinToString("\n") { "- ${when (it.ok) { true -> "OK"; false -> "Problem"; null -> "Not known" }}: ${it.text}" }
@Composable
private fun Remove(what: String, gone: () -> Unit) { var sure by remember { mutableStateOf(false) }; TextButton({ if (sure) gone() else sure = true }) { Text(if (sure) "Delete for good" else what) } }
@Composable
private fun NewPlan(label: String, make: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(name, { name = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text(label) }, keyboardOptions = sentences)
    Button({ make(name.trim()); name = "" }, enabled = name.isNotBlank()) { Text("Start") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PcPage(m: AppViewModel, s: VaultState.Open) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val all = s.lists[ListFile.PLANS].pcs; val at = all.firstOrNull { it.id == open }
    if (at == null) {
        Quiet("Type in the parts you are thinking about, with figures from the makers' pages. EverKit checks what fits, and says when it cannot tell.")
        all.forEach { p -> val bad = p.checks().count { it.ok == false }; ListItem({ Text(p.name) }, Modifier.clickableRow { open = p.id }, supportingContent = { Text("${Money.show(p.cost)}, ${count(p.parts.size, "part")}" + if (bad > 0) ", ${count(bad, "problem")}" else "") }, colors = plain()) }
        if (all.size > 1) Quiet("To compare, open each one. Start from a copy to change just one part.")
        NewPlan("Name of the build") { n -> val p = PcPlan(id(), n); m.change(ListFile.PLANS) { it.copy(pcs = it.pcs + p) }; open = p.id }
        return
    }
    BackHandlerFor { open = null }
    val draft = kept(at.id, at) { p -> m.change(ListFile.PLANS) { l -> l.copy(pcs = l.pcs.map { if (it.id == p.id) p else it }) } }
    var p by draft
    fun change(x: PcPart) { p = p.copy(parts = p.parts.map { if (it.id == x.id) x else it }) }
    OutlinedTextField(p.name, { p = p.copy(name = it.replace('\n', ' ')) }, Modifier.fillMaxWidth(), label = { Text("Name of the build") }, keyboardOptions = sentences)
    Text(Money.show(p.cost) + if (p.unpriced > 0) ", with ${count(p.unpriced, "part")} not priced" else "", style = MaterialTheme.typography.titleLarge)
    val checks = remember(p) { p.checks() }; Checks(checks)
    p.parts.sortedBy { it.slot }.forEach { x ->
        key(x.id) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(x.slot.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall); IconButton({ p = p.copy(parts = p.parts - x) }) { Icon(Icons.Filled.Clear, "Remove ${x.slot.title}") } }
                    OutlinedTextField(x.name, { change(x.copy(name = it.replace('\n', ' '))) }, Modifier.fillMaxWidth(), label = { Text("Make and model") }, keyboardOptions = sentences)
                    OutlinedTextField(x.price, { change(x.copy(price = it)) }, Modifier.fillMaxWidth(), label = { Text("Price") }, prefix = { Text("$") }, singleLine = true, isError = x.price.isNotBlank() && Money.parse(x.price) == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    x.slot.specs.forEach { f ->
                        val v = x.specs[f.key].orEmpty()
                        OutlinedTextField(v, { t -> change(x.copy(specs = if (t.isEmpty()) x.specs - f.key else x.specs + (f.key to t))) }, Modifier.fillMaxWidth(), label = { Text(f.label) }, suffix = if (f.unit.isEmpty()) null else { { Text(f.unit) } }, singleLine = true,
                            isError = f.number && v.isNotBlank() && Quantity.parse(v) == null, keyboardOptions = if (f.number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else codeKeys)
                    }
                }
            }
        }
    }
    Part("Add a part")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Slot.entries.forEach { k -> OutlinedButton({ p = p.copy(parts = p.parts + PcPart(id(), k)) }) { Text(k.title) } } }
    Row {
        TextButton({ val c = p.copy(id = id(), name = "${p.name} (copy)"); m.change(ListFile.PLANS) { it.copy(pcs = it.pcs + c) }; open = c.id }) { Text("Make a copy") }
        TextButton({ m.newNote(p.name, "Total ${Money.show(p.cost)}\n\n" + p.parts.sortedBy { it.slot }.joinToString("\n") { "- ${it.slot.title}: ${it.name}${if (it.price.isBlank()) "" else ", $" + it.price}" } + "\n\n" + written("Checks", checks)) }) { Text("Save to a note") }
        Remove("Delete") { val gone = p.id; draft.value = at; open = null; m.change(ListFile.PLANS) { l -> l.copy(pcs = l.pcs.filter { it.id != gone }) } }
    }
    Quiet("Saved as you go. This checks only the figures you typed. It cannot know about BIOS versions, cable clearance or parts that share lanes, so look at the board's own support list before you buy.")
}

@Composable
private fun NumberBox(v: Double?, label: String, unit: String, modifier: Modifier = Modifier.fillMaxWidth(), set: (Double?) -> Unit) {
    var text by remember { mutableStateOf(v?.let { Quantity.show(it, 12) }.orEmpty()) }
    val bad = text.isNotBlank() && Quantity.parse(text).let { it == null || it < 0 }
    OutlinedTextField(text, { text = it; set(Quantity.parse(it)?.takeIf { n -> n >= 0 }) }, modifier, label = { Text(label) }, suffix = if (unit.isEmpty()) null else { { Text(unit) } }, singleLine = true, isError = bad, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}
@Composable
internal fun HostPage(m: AppViewModel, s: VaultState.Open) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val all = s.lists[ListFile.PLANS].hosts; val at = all.firstOrNull { it.id == open }
    if (at == null) {
        Quiet("Share out one computer between virtual machines and containers before you build it. Leave blank what you do not know.")
        all.forEach { h -> val bad = h.checks().count { it.ok == false }; ListItem({ Text(h.name) }, Modifier.clickableRow { open = h.id }, supportingContent = { Text(count(h.guests.size, "machine") + if (bad > 0) ", ${count(bad, "problem")}" else "") }, colors = plain()) }
        NewPlan("Name of the plan") { n -> val h = HostPlan(id(), n); m.change(ListFile.PLANS) { it.copy(hosts = it.hosts + h) }; open = h.id }
        return
    }
    BackHandlerFor { open = null }
    val draft = kept(at.id, at) { h -> m.change(ListFile.PLANS) { l -> l.copy(hosts = l.hosts.map { if (it.id == h.id) h else it }) } }
    var h by draft
    key(at.id) {
        OutlinedTextField(h.name, { h = h.copy(name = it.replace('\n', ' ')) }, Modifier.fillMaxWidth(), label = { Text("Name of the plan") }, keyboardOptions = sentences)
        val checks = remember(h) { h.checks() }; Checks(checks)
        Part("The host")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { NumberBox(h.threads, "Threads", "", Modifier.weight(1f)) { h = h.copy(threads = it) }; NumberBox(h.ram, "Memory", "GB", Modifier.weight(1f)) { h = h.copy(ram = it) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { NumberBox(h.disk, "Disk", "GB", Modifier.weight(1f)) { h = h.copy(disk = it) }; NumberBox(h.gpus, "Graphics cards", "", Modifier.weight(1f)) { h = h.copy(gpus = it) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { NumberBox(h.keep, "Memory for itself", "GB", Modifier.weight(1f)) { h = h.copy(keep = it ?: 0.0) }; NumberBox(h.spare, "Disk left free", "%", Modifier.weight(1f)) { h = h.copy(spare = (it ?: 0.0).coerceAtMost(100.0)) } }
        NumberBox(h.share, "Virtual cores for each thread", "") { h = h.copy(share = it ?: 1.0) }
        Quiet("Up to about 3 suits machines that mostly wait. Use 1 for ones that are busy all the time.")
        h.guests.forEach { g ->
            key(g.id) {
                fun change(x: Guest) { h = h.copy(guests = h.guests.map { if (it.id == x.id) x else it }) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { CardChip(g.on, "Running") { change(g.copy(on = !g.on)) }; Spacer(Modifier.weight(1f)); IconButton({ h = h.copy(guests = h.guests.filter { it.id != g.id }) }) { Icon(Icons.Filled.Clear, "Remove ${g.name}") } }
                        OutlinedTextField(g.name, { change(g.copy(name = it.replace('\n', ' '))) }, Modifier.fillMaxWidth(), label = { Text("Machine or container") }, singleLine = true, keyboardOptions = sentences)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { NumberBox(g.cores, "Virtual cores", "", Modifier.weight(1f)) { change(g.copy(cores = it)) }; NumberBox(g.ram, "Memory", "GB", Modifier.weight(1f)) { change(g.copy(ram = it)) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { NumberBox(g.disk, "Disk", "GB", Modifier.weight(1f)) { change(g.copy(disk = it)) }; NumberBox(g.snapshots, "Snapshots add", "%", Modifier.weight(1f)) { change(g.copy(snapshots = it)) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { NumberBox(g.gpus, "Graphics cards", "", Modifier.weight(1f)) { change(g.copy(gpus = it)) }; OutlinedTextField(g.net, { change(g.copy(net = it)) }, Modifier.weight(1f), label = { Text("Network") }, singleLine = true, keyboardOptions = codeKeys) }
                    }
                }
            }
        }
        OutlinedButton({ h = h.copy(guests = h.guests + Guest(id())) }) { Text("Add a machine") }
        Row {
            TextButton({ val c = h.copy(id = id(), name = "${h.name} (copy)"); m.change(ListFile.PLANS) { it.copy(hosts = it.hosts + c) }; open = c.id }) { Text("Make a copy") }
            TextButton({ fun q(v: Double?, u: String) = v?.let { "${Quantity.show(it)} $u" } ?: "$u not known"
                m.newNote(h.name, h.guests.joinToString("\n") { "- ${it.name}: ${q(it.cores, "cores")}, ${q(it.ram, "GB memory")}, ${q(it.disk, "GB disk")}${if (it.net.isBlank()) "" else ", network ${it.net}"}${if (it.on) "" else ", off"}" } + "\n\n" + written("Checks", checks)) }) { Text("Save to a note") }
            Remove("Delete") { val gone = h.id; draft.value = at; open = null; m.change(ListFile.PLANS) { l -> l.copy(hosts = l.hosts.filter { it.id != gone }) } }
        }
        Quiet("Saved as you go.")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SqlPage(m: AppViewModel) {
    var undo by rememberSaveable { mutableStateOf(false) }; var sure by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) m.sqlLoad(it) }
    LaunchedEffect(Unit) { m.sqlLook() }
    val tables = m.sqlTables
    if (tables != null && tables.isEmpty()) {
        Quiet("A small SQLite database to practise in. It is separate from your vault and from everything else in EverKit, so nothing here can harm your data.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ m.sqlRun(Sql.SAMPLE, false) }) { Text("Add sample tables") }; OutlinedButton({ pick.launch(arrayOf("*/*")) }) { Text("Open a CSV file") } }
    }
    Paper(m, "sql", "SQL")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ m.sqlRun(m.bench["sql"].orEmpty(), undo) }, enabled = !m.sqlBusy && m.bench["sql"].orEmpty().isNotBlank()) { Text("Run") }
        FilterChip(undo, { undo = !undo }, { Text("Undo afterwards") })
    }
    if (m.sqlBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
    m.sqlOut?.fold({ l ->
        l.takeLast(20).forEachIndexed { i, a ->
            if (l.size > 1) Quiet("Answer ${i + 1 + maxOf(0, l.size - 20)}")
            a.note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            if (a.head.isNotEmpty() && a.rows.isNotEmpty()) {
                TableView(Block.Table(a.head.map { it.take(60) }, a.rows.take(50).map { r -> r.map { it.take(100) } }))
                Quiet(count(a.total, "row") + (if (a.total > 50) ", showing the first 50" else "") + if (a.total > a.rows.size) ". Save takes the first ${a.rows.size}." else "")
                if (i == minOf(l.size, 20) - 1) Outcome(m, remember(a) { Csv.write(listOf(a.head) + a.rows) }, "Query", "csv", preview = false)
            }
        }
        if (undo) Quiet("Nothing was kept.")
    }, { Wrong(it) })
    if (!tables.isNullOrEmpty()) {
        Part("Tables")
        tables.forEach { t -> Text("${t.name}, ${if (t.rows < 0) "cannot be read" else count(t.rows.toInt(), "row")}"); Quiet(t.columns.joinToString("; ")) }
        if (tables.any { it.name == "parts" } && tables.any { it.name == "makers" }) { Part("Examples"); FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Sql.examples.forEach { (n, q) -> AssistChip({ m.bench["sql"] = q; m.toTop++ }, { Text(n) }) } } }
        Row { TextButton({ pick.launch(arrayOf("*/*")) }) { Text("Open a CSV file") }; TextButton({ if (sure) { m.sqlClear(); sure = false } else sure = true }) { Text(if (sure) "Yes, empty it" else "Empty the database") } }
    }
    Quiet("A run stops after 5 seconds. Your tables stay on this phone until you empty them, and are not in the vault or its backups.")
}
private fun Modifier.clickableRow(go: () -> Unit) = this.clickable(onClick = go)
@Composable private fun plain() = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background)
