package app.everkit.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.everkit.core.Card
import app.everkit.core.Field
import app.everkit.core.FieldType
import app.everkit.core.Inventory
import app.everkit.core.Kind
import app.everkit.core.LogKind
import app.everkit.core.LogLine
import app.everkit.core.Money
import app.everkit.core.Record
import app.everkit.core.RecordFile
import app.everkit.core.Task
import app.everkit.core.isInside
import app.everkit.core.pathOf
import app.everkit.data.VaultState
import java.time.LocalDate

/** The section switch this kind belongs to. Locations go with the inventory but are also used by equipment. */
internal val Kind.section get() = when (this) { Kind.PROJECT -> "projects"; Kind.EQUIPMENT -> "equipment"; Kind.ITEM -> "inventory"; Kind.PLACE -> ""; Kind.DEVICE -> "network" }
private fun VaultState.Open.of(kind: Kind) = records.filter { it.record.kind == kind && it.record.trashedAt == null }
/** To-dos linked to an item from either side. */
private fun VaultState.Open.todos(r: Record): List<Task> =
    if (r.id.isEmpty()) emptyList() else tasks.map { it.task }.filter { it.trashedAt == null && (it.id in r.links || r.id in it.links) }
private fun progress(s: VaultState.Open, r: Record) = s.todos(r).takeIf { it.isNotEmpty() }?.let { l -> "${l.count { it.done }} of ${count(l.size, "to-do")} done" }

@Composable
fun RecordRow(f: RecordFile, s: VaultState.Open, m: AppViewModel, showPlace: Boolean = true) {
    val r = f.record
    val parts = when (r.kind) {
        Kind.PROJECT -> listOfNotNull(progress(s, r), r.date("deadline")?.let { "Due ${date(it)}" })
        Kind.EQUIPMENT -> listOf(r.fields["brand"], r.fields["model"], pathOf(r.parent, s.byId))
        Kind.DEVICE -> listOf(Kind.DEVICE.fields[0].choices[r.fields["type"]], r.fields["host"], r.fields["ip"])
        else -> listOf(r.total?.let(Money::show) ?: "No price", if (showPlace) pathOf(r.parent, s.byId) else null)
    }.filterNot { it.isNullOrBlank() }
    ListItem(
        modifier = Modifier.clickable { m.openItem(r.id) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        headlineContent = { Text(if (r.kind == Kind.ITEM && r.qty != 1) "${r.title} × ${r.qty}" else r.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { if (parts.isNotEmpty()) Text(parts.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}

@Composable
fun VaultSections(m: AppViewModel, s: VaultState.Open) = Column {
    PlaceRow("Notes", "${s.notes.count { !it.inTrash && !it.inInbox }}", Screen.Notes.picture()) { m.push(Screen.Notes) }
    if ("tasks" !in s.off) PlaceRow("To-dos", "${s.tasks.count { it.task.trashedAt == null && !it.task.done }}", Screen.Tasks.picture()) { m.push(Screen.Tasks) }
    PlaceRow("Inbox", "${s.notes.count { it.inInbox }}", Screen.Inbox.picture()) { m.push(Screen.Inbox) }
    listOf(Kind.PROJECT to Screen.Projects, Kind.EQUIPMENT to Screen.Equipment, Kind.ITEM to Screen.Inventory, Kind.DEVICE to Screen.Network).filter { it.first.section !in s.off }.forEach { (kind, screen) ->
        PlaceRow(kind.plural, "${s.of(kind).size}", screen.picture()) { m.push(screen) }
    }
    if ("private" !in s.off) PlaceRow("Private notes", s.privateNotes?.let { l -> "${l.count { it.note.trashedAt == null }}" } ?: if (s.hasPrivate) "Locked" else "", Screen.Private.picture()) { m.push(Screen.Private) }
}

@Composable
fun Projects(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val all = s.of(Kind.PROJECT)
    val status = Kind.PROJECT.fields.first { it.key == "status" }.choices
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item { ServerRow(m) }
        if (all.isEmpty()) item { Quiet("No projects yet. A name is enough to start one.", Modifier.padding(16.dp)) }
        for (key in listOf("active", "idea", "hold", null, "done", "archived")) {
            val list = all.filter { val v = it.record.fields["status"]; if (key == null) v !in status else v == key }.sortedByDescending { it.record.updated }
            if (list.isNotEmpty()) { item(key = "h$key") { Heading(status[key] ?: "No status") }; items(list, key = { it.path }) { RecordRow(it, s, m) } }
        }
    }
}

@Composable
fun EquipmentList(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val all = s.of(Kind.EQUIPMENT).sortedBy { it.record.title.lowercase() }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (all.isEmpty()) item { Quiet("No equipment yet. Add a machine, tool or device to keep its details, manuals and history together.", Modifier.padding(16.dp)) }
        items(all, key = { it.path }) { RecordRow(it, s, m) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InventoryList(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    var unpriced by rememberSaveable { mutableStateOf(false) }
    val all = s.of(Kind.ITEM)
    val files = all.associateBy { it.record.id }
    val toPrice = Inventory.toPrice(all.map { it.record })
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                if (all.isEmpty()) Quiet("Nothing listed yet. Add items one at a time, or count everyday things with a count sheet.")
                else {
                    Text(Money.show(all.sumOf { it.record.total ?: 0 }), style = MaterialTheme.typography.headlineMedium)
                    Quiet("to replace ${count(all.size - toPrice.size, "priced entry", "priced entries")}" + if (toPrice.isEmpty()) "" else ". ${toPrice.size} still without a price.")
                }
                m.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ m.push(Screen.CountSheets) }) { Text("Count sheets") }
                    if (all.isNotEmpty()) OutlinedButton(m::exportInventory, enabled = m.busy == null) { Text("Export spreadsheet") }
                    if (all.isNotEmpty()) OutlinedButton({ m.push(Screen.Report) }) { Text("Report as PDF") }
                    OutlinedButton({ m.push(Screen.BringIn) }) { Text("Bring in from ContentsHQ") }
                }
                if (toPrice.isNotEmpty()) FilterChip(unpriced, { unpriced = !unpriced }, { Text("Without a price") })
            }
        }
        if (unpriced && toPrice.isNotEmpty()) items(toPrice, key = { it.id }) { RecordRow(files.getValue(it.id), s, m) }
        else for ((place, list) in all.groupBy { pathOf(it.record.parent, s.byId) }.toSortedMap(compareBy({ it.isEmpty() }, { it.lowercase() }, { it }))) {
            item(key = "p$place") {
                val total = list.sumOf { it.record.total ?: 0 }
                Heading(place.ifEmpty { "No location" } + if (total > 0) " · ${Money.show(total)}" else "")
            }
            items(list.sortedBy { it.record.title.lowercase() }, key = { it.path }) { RecordRow(it, s, m, showPlace = false) }
        }
    }
}

@Composable
fun CountSheets(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    var place by rememberSaveable { mutableStateOf("") }
    var sheet by rememberSaveable { mutableStateOf(Inventory.sheets.keys.first()) }
    val counts = remember { mutableStateMapOf<String, Int>() }
    LazyColumn(modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(place, { place = it }, Modifier.fillMaxWidth(), label = { Text("Location, such as Main bedroom") }, singleLine = true, keyboardOptions = sentences)
                Chips(Inventory.sheets.keys.associateWith { it }, sheet) { sheet = it }
                Button({ m.addCounted(place, counts.toMap()) }, enabled = counts.isNotEmpty() && m.busy == null) { Text(if (counts.isEmpty()) "Add to inventory" else "Add ${counts.size} to inventory") }
            }
        }
        items(Inventory.sheets.getValue(sheet), key = { it }) { name ->
            val n = counts[name] ?: 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f))
                TextButton({ if (n <= 1) counts.remove(name) else counts[name] = n - 1 }, enabled = n > 0) { Text("−") }
                Text("$n")
                TextButton({ counts[name] = n + 1 }) { Text("+") }
                TextButton({ counts[name] = n + 10 }) { Text("+10") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(options: Map<String, String>, chosen: String?, pick: (String) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { (k, label) -> FilterChip(chosen == k, { pick(k) }, { Text(label) }) } }

// ---- one record ----

@Composable
private fun Section(title: String) = Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
fun RecordEditor(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val d = m.draft as? RecordDraft ?: return
    val r = d.record
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(r.title, { d.record = d.record.copy(title = it.replace('\n', ' ')) }, Modifier.fillMaxWidth(), label = { Text("Name") }, keyboardOptions = sentences)
        // From what was saved and not from what is being typed, so that the fields below never move under a finger.
        if (r.kind == Kind.PROJECT) d.base?.let { ProjectSummary(s, it.record) }
        if (r.kind == Kind.EQUIPMENT) Cards(d)
        if (r.kind.hasPlace) Choice("Location", pathOf(r.parent, s.byId).ifEmpty { "None" }, { m.push(Screen.PlacePicker) }, "Remove location".takeIf { r.parent != null }) { d.record = d.record.copy(parent = null) }
        if (r.kind == Kind.PROJECT) Choice("Part of", pathOf(r.parent, s.byId).ifEmpty { "None" }, { m.push(Screen.PlacePicker) }, "Remove parent project".takeIf { r.parent != null }) { d.record = d.record.copy(parent = null) }
        if (r.kind == Kind.DEVICE) Choice("Runs on", pathOf(r.parent, s.byId).ifEmpty { "Nothing else" }, { m.push(Screen.PlacePicker) }, "Remove what it runs on".takeIf { r.parent != null }) { d.record = d.record.copy(parent = null) }
        val (claim, usual) = r.kind.fields.partition { it.claim }
        usual.forEach { FieldEditor(it, d) }
        if (claim.isNotEmpty()) {
            var asked by rememberSaveable { mutableStateOf(false) }
            if (asked || claim.any { d.field(it.key).isNotEmpty() }) { Text("For an insurance claim", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary); claim.forEach { FieldEditor(it, d) } }
            else OutlinedButton({ asked = true }) { Text("Damaged, lost or stolen") }
        }
        Own(d)
        OutlinedTextField(r.notes, { d.record = d.record.copy(notes = it) }, Modifier.fillMaxWidth().heightIn(min = 96.dp), label = { Text("Notes") }, keyboardOptions = sentences)
        if (r.kind.hasLog) Log(d) { m.saveDraft() }
        Attachments(m, d)
        if (r.kind == Kind.ITEM && r.title.isNotBlank()) {
            val gaps = Inventory.gaps(r, LocalDate.now())
            if (gaps.isEmpty()) Quiet("Has what a claim usually needs: a price, where it came from, and a photo.")
            else Quiet("For an insurance claim, still to fix: ${gaps.joinToString("; ") { it.replaceFirstChar(Char::lowercase) }}.")
        }
        Links(m, s, d)
        if (r.kind == Kind.PROJECT && d.id != null) { ServerPart(m, d); PdfPart(m, d) }
        if (r.kind == Kind.ITEM && d.id != null) TextButton({ d.record = d.record.copy(kind = Kind.EQUIPMENT); m.message = "Moved to Equipment. Its details came with it." }) { Text("Make this equipment, with a service log") }
        Quiet("Saved when you leave this screen.", Modifier.padding(bottom = 24.dp))
    }
}

@Composable
private fun ProjectSummary(s: VaultState.Open, r: Record) {
    val todos = s.todos(r)
    if (todos.isNotEmpty()) { LinearProgressIndicator({ todos.count { it.done } / todos.size.toFloat() }, Modifier.fillMaxWidth()); Quiet(progress(s, r)!!) }
    val budget = r.money("budget")
    if (r.spent > 0 || budget != null) {
        val over = budget != null && r.spent > budget
        Text("Spent ${Money.show(r.spent)}" + when { budget == null -> ""; over -> ", ${Money.show(r.spent - budget)} over budget"; else -> " of ${Money.show(budget)}" },
            color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FieldEditor(f: Field, d: RecordDraft) {
    val v = d.field(f.key)
    when (f.type) {
        FieldType.CHOICE -> { Text(f.label); Chips(f.choices, v) { d.set(f.key, if (it == v) "" else it) } }
        FieldType.DATE -> {
            var pick by remember { mutableStateOf(false) }
            val at = d.record.date(f.key)
            Choice(f.label, at?.let { date(it).start() } ?: v.ifEmpty { "None" }, { pick = true }, "Remove ${f.label.lowercase()}".takeIf { v.isNotEmpty() }) { d.set(f.key, "") }
            if (pick) DateDialog(at, { pick = false }) { d.set(f.key, it.toString()) }
        }
        else -> {
            val wrong = when { v.isBlank() -> null; f.type == FieldType.MONEY && Money.parse(v) == null -> "Not an amount, so it is not counted"
                f.key == "qty" && v.trim().toIntOrNull().let { it == null || it !in 0..1_000_000 } -> "Not a whole number, so it counts as 1"; else -> null }
            OutlinedTextField(v, { d.set(f.key, it) }, Modifier.fillMaxWidth(), label = { Text(f.label) }, isError = wrong != null,
                supportingText = wrong?.let { { Text(it) } }, singleLine = f.type != FieldType.LONG_TEXT, prefix = if (f.type == FieldType.MONEY) { { Text("$") } } else null,
                keyboardOptions = when (f.type) { FieldType.MONEY -> KeyboardOptions(keyboardType = KeyboardType.Decimal); FieldType.NUMBER -> KeyboardOptions(keyboardType = KeyboardType.Decimal); else -> sentences })
        }
    }
}

/** Quick cards come first on the page, because they are what you open it for. */
@Composable
private fun Cards(d: RecordDraft) {
    val cards = d.record.cards
    Section("Quick cards")
    if (cards.isEmpty()) Quiet("For things you keep forgetting, such as a button combination.")
    fun change(i: Int, c: Card?) { d.record = d.record.copy(cards = cards.toMutableList().also { if (c == null) it.removeAt(i) else it[i] = c }) }
    cards.forEachIndexed { i, c ->
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 12.dp)) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(c.title, { change(i, c.copy(title = it)) }, Modifier.fillMaxWidth(), label = { Text("Card title") }, singleLine = true, keyboardOptions = sentences)
                    OutlinedTextField(c.text, { change(i, c.copy(text = it)) }, Modifier.fillMaxWidth(), label = { Text("What to remember") }, keyboardOptions = sentences)
                }
                IconButton({ change(i, null) }) { Icon(Icons.Filled.Clear, "Remove card ${c.title}") }
            }
        }
    }
    OutlinedButton({ d.record = d.record.copy(cards = cards + Card("", "")) }) { Text("Add a card") }
}

/** Fields the user makes up. */
@Composable
private fun Own(d: RecordDraft) {
    val own = d.record.custom
    fun change(i: Int, v: Pair<String, String>?) { d.record = d.record.copy(custom = own.toMutableList().also { if (v == null) it.removeAt(i) else it[i] = v }) }
    own.forEachIndexed { i, (label, value) ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(label, { change(i, it to value) }, Modifier.weight(1f), label = { Text("Field name") }, singleLine = true, keyboardOptions = sentences)
            OutlinedTextField(value, { change(i, label to it) }, Modifier.weight(1f), label = { Text("Value") }, singleLine = true)
            IconButton({ change(i, null) }) { Icon(Icons.Filled.Clear, "Remove field $label") }
        }
    }
    TextButton({ d.record = d.record.copy(custom = own + ("" to "")) }) { Text("Add your own field") }
}

@Composable
private fun Log(d: RecordDraft, /** Saves at once, so that the total at the top is right. */ added: () -> Unit) {
    val kinds = d.record.kind.logKinds
    var kind by rememberSaveable { mutableStateOf(kinds.first()) }
    var on by rememberSaveable { mutableStateOf(LocalDate.now()) }
    var text by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    Section(if (d.record.kind == Kind.PROJECT) "Log and costs" else "Service and fault log")
    val log = d.record.log
    log.withIndex().sortedWith(compareByDescending<IndexedValue<LogLine>> { it.value.date }.thenByDescending { it.index }).forEach { (i, l) ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Quiet(listOfNotNull(date(l.date).start(), l.kind.label, l.amount?.let(Money::show)).joinToString(" · ")); if (l.text.isNotBlank()) Text(l.text) }
            IconButton({ d.record = d.record.copy(log = log.filterIndexed { n, _ -> n != i }) }) { Icon(Icons.Filled.Clear, "Remove log line ${l.text}") }
        }
    }
    Chips(kinds.associate { it.name to it.label }, kind.name) { kind = LogKind.valueOf(it) }
    Choice("Date", date(on).start(), { pick = true }, null) {}
    if (pick) DateDialog(on, { pick = false }) { on = it }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("What happened") }, keyboardOptions = sentences)
    val wrong = amount.isNotBlank() && Money.parse(amount) == null
    OutlinedTextField(amount, { amount = it }, Modifier.fillMaxWidth(), label = { Text("Cost, if any") }, prefix = { Text("$") }, singleLine = true, isError = wrong,
        supportingText = if (wrong) { { Text("Not an amount") } } else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    OutlinedButton({ d.record = d.record.copy(log = log + LogLine(on, if (kind == LogKind.NOTE && amount.isNotBlank() && LogKind.COST in kinds) LogKind.COST else kind, text.trim(), Money.parse(amount))); text = ""; amount = ""; added() }, enabled = !wrong && (text.isNotBlank() || amount.isNotBlank())) { Text("Add to log") }
}

/** Chooses a location, or for a project the project it belongs to. */
@Composable
fun PlacePicker(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val d = m.draft as? RecordDraft ?: return
    val kind = if (d.record.kind == Kind.PROJECT || d.record.kind == Kind.DEVICE) d.record.kind else Kind.PLACE
    var find by rememberSaveable { mutableStateOf("") }
    val all = s.of(kind).filter { !isInside(it.record.id, d.id, s.byId) }.map { it.record to pathOf(it.record.id, s.byId) }.sortedBy { it.second.lowercase() }
    val shown = all.filter { it.second.contains(find.trim(), true) }
    LazyColumn(modifier.fillMaxSize().imePadding()) {
        item { OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), label = { Text(if (kind == Kind.PLACE) "Find or name a new location" else if (kind == Kind.DEVICE) "Find a device" else "Find a project") }, singleLine = true, keyboardOptions = sentences) }
        if (kind == Kind.PLACE && find.isNotBlank() && all.none { it.first.title.equals(find.trim(), true) })
            item { TextButton({ m.choosePlace(d, find) }, Modifier.padding(horizontal = 8.dp)) { Text("Create “${find.trim()}”") } }
        if (shown.isEmpty() && find.isBlank()) item { Quiet(if (kind == Kind.PLACE) "No locations yet. Type a name to make one." else if (kind == Kind.DEVICE) "No other devices." else "No other projects.", Modifier.padding(16.dp)) }
        items(shown, key = { it.first.id }) { (r, path) ->
            Row(Modifier.fillMaxWidth().clickable { d.record = d.record.copy(parent = r.id); m.back() }, verticalAlignment = Alignment.CenterVertically) {
                Text(path, Modifier.weight(1f).padding(16.dp))
                if (kind == Kind.PLACE) TextButton({ m.openItem(r.id) }) { Text("Edit") }
            }
        }
    }
}

/** The project as a file to print or send. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PdfPart(m: AppViewModel, d: RecordDraft) {
    var asking by rememberSaveable { mutableStateOf(false) }
    var photos by rememberSaveable { mutableStateOf(true) }; var notes by rememberSaveable { mutableStateOf(true) }; var costs by rememberSaveable { mutableStateOf(true) }
    Section("Export")
    if (!asking) return OutlinedButton({ asking = true }) { Text("Export as PDF") }
    Quiet("What should be in it?")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(photos, { photos = !photos }, { Text("Photos") }); FilterChip(notes, { notes = !notes }, { Text("Linked notes") }); FilterChip(costs, { costs = !costs }, { Text("Costs") }) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ m.projectPdf(d.id!!, app.everkit.data.ProjectPdf.Options(photos, notes, costs)) }, enabled = m.busy == null) { Text("Make the PDF") }
        TextButton({ asking = false }) { Text("Cancel") }
    }
    m.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) }
}
