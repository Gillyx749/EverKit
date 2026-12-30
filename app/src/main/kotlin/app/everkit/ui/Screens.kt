package app.everkit.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.LifecycleStartEffect
import app.everkit.data.HomePart
import app.everkit.core.ListFile
import app.everkit.core.Capabilities
import app.everkit.core.Markdown
import app.everkit.core.NoteFile
import app.everkit.core.TaskFile
import app.everkit.data.VaultState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal fun day(i: Instant): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(i)
internal fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

@Composable internal fun Quiet(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
@Composable internal fun Heading(text: String) = Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
internal fun NoteRow(n: NoteFile, open: () -> Unit) = ListItem(
    modifier = Modifier.clickable(onClick = open),
    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
    headlineContent = { Text(n.note.title.ifBlank { "Untitled" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    supportingContent = {
        val preview = remember(n.note.body, n.note.title) { Markdown.plain(n.note.body.take(400)).removePrefix(n.note.title).trim() }
        if (preview.isNotEmpty()) Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis)
    },
    overlineContent = { Text((listOf(day(n.note.updated)) + n.note.tags).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis) },
)

@Composable
fun Home(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    // A new one each time the page is opened or come back to.
    var saying by remember { mutableStateOf("") }
    LifecycleStartEffect(Unit) { saying = m.look.saying(); onStopOrDispose {} }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (HomePart.SAYING in s.home && saying.isNotEmpty()) item(key = "saying") { Text("“$saying”", Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), fontStyle = FontStyle.Italic, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    item {
        OutlinedTextField(m.query, m::search, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("Search everything") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (m.query.isNotEmpty()) IconButton({ m.search("") }) { Icon(Icons.Filled.Clear, "Clear search") } }, singleLine = true)
    }
    if (m.query.isNotBlank()) searchResults(m, s) else {
        notices(m, s)
        homeParts(m, s)
    }
    }
}

private fun LazyListScope.searchResults(m: AppViewModel, s: VaultState.Open) {
    val records = m.query.trim().split(Regex("\\s+")).let { w -> s.records.filter { it.record.trashedAt == null && it.record.kind != app.everkit.core.Kind.PLACE && it.record.kind.section !in s.off && it.record.matches(w) } }
    val words = m.query.trim().split(Regex("\\s+"))
    val tasks = s.tasks.filter { t -> "tasks" !in s.off && t.task.trashedAt == null && words.all { t.task.title.contains(it, true) || t.task.details.contains(it, true) } }
    val tools = Capabilities.search(m.query, s.off)
    if (tools.isNotEmpty()) {
        item { Heading("In EverKit") }
        items(tools, key = { it.id }) { c ->
            ListItem({ Text(c.name) }, Modifier.clickable { when (c.id) { "tasks" -> m.go(Screen.Tasks); "knowledge" -> m.go(Screen.Library); "tools" -> m.go(Screen.Tools); "menu" -> m.push(Screen.MenuEditor); "feedback" -> m.push(Screen.Feedback); "projects" -> m.push(Screen.Projects); "equipment" -> m.push(Screen.Equipment); "network" -> m.push(Screen.Network); "inventory", "inventory.csv" -> m.push(Screen.Inventory); "inventory.sheets" -> m.push(Screen.CountSheets); "notes.attach", "links" -> m.push(Screen.Help); "notes.browse" -> m.go(Screen.Notes); "notes.trash" -> m.push(Screen.Trash); "private" -> m.push(Screen.Private); "backup" -> m.push(Screen.Backup); "server" -> m.push(Screen.Server); "sections" -> m.push(Screen.Sections); "inbox" -> m.push(Screen.Inbox); "home.edit" -> m.push(Screen.HomeEditor); "attachments.unused" -> m.push(Screen.Files); "widgets", "favourites" -> m.push(Screen.Help); else -> m.go(Screen.Vault) } },
                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent))
        }
    }
    if (m.results.isNotEmpty()) { item { Heading("Notes") }; items(m.results, key = { it.path }) { NoteRow(it) { m.openItem(it.note.id) } } }
    if (tasks.isNotEmpty()) { item { Heading("To-dos") }; items(tasks, key = { it.path }) { TaskRow(it, m) } }
    for ((kind, list) in records.groupBy { it.record.kind }) { item { Heading(kind.plural) }; items(list, key = { it.path }) { RecordRow(it, s, m) } }
    val library = if ("knowledge" in s.off) emptyList() else entries(words)
    if (library.isNotEmpty()) { item { Heading("Knowledge") }; items(library, key = { it.id }) { EntryRow(it, m, s) } }
    val sums = if ("tools" in s.off) emptyList() else toolEntries(words, articles = false, s.lists[ListFile.CALCULATORS].items)
    if (sums.isNotEmpty()) { item { Heading("Tools and calculators") }; items(sums, key = { it.id }) { ToolRow(it, m, s) } }
    if (sums.isEmpty() && library.isEmpty() && tools.isEmpty() && records.isEmpty() && tasks.isEmpty() && m.results.isEmpty()) item { Quiet("Nothing found for “${m.query.trim()}”.", Modifier.padding(16.dp)) }
}

private fun LazyListScope.notices(m: AppViewModel, s: VaultState.Open) {
    val lines = buildList {
        if (s.recovery.completed > 0) add("${count(s.recovery.completed, "save")} had been interrupted, and EverKit finished ${if (s.recovery.completed == 1) "it" else "them"}.")
        if (s.recovery.setAside.isNotEmpty()) add("${count(s.recovery.setAside.size, "unexpected file")} kept in AppData/Recovered for you to check.")
        s.copyCheck?.takeIf { !it.ok }?.let { add("This vault does not match its last checkpoint: ${it.missing.size} missing, ${it.changed.size} changed. See Vault for the list.") }
        if (s.problems.isNotEmpty()) add("${count(s.problems.size, "file")} could not be read. See Vault for the list.")
    }
    if (lines.isNotEmpty()) item {
        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable { m.go(Screen.Vault) }, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) { lines.forEach { Text(it) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Notes(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    var tag by remember { mutableStateOf<String?>(null) }
    val live = s.notes.filter { !it.inTrash && !it.inInbox }
    val inbox = s.notes.count { it.inInbox }
    val tags = live.flatMap { it.note.tags }.distinct().sortedBy { it.lowercase() }
    if (tag != null && tag !in tags) tag = null
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (tags.isNotEmpty()) item {
            FlowRow(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) { tags.forEach { t -> FilterChip(tag == t, { tag = if (tag == t) null else t }, { Text(t) }) } }
        }
        if (inbox > 0) item { TextButton({ m.push(Screen.Inbox) }, Modifier.padding(horizontal = 8.dp)) { Text("Inbox ($inbox)") } }
        val shown = live.filter { tag == null || tag in it.note.tags }
        if (shown.isEmpty()) item { Quiet("No notes yet.", Modifier.padding(16.dp)) }
        items(shown, key = { it.path }) { NoteRow(it) { m.openItem(it.note.id) } }
        if (s.binned > 0) item { TextButton({ m.push(Screen.Trash) }, Modifier.padding(8.dp)) { Text("Trash (${s.binned})") } }
    }
}

@Composable
fun History(m: AppViewModel, modifier: Modifier) = LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (m.revisions.isEmpty()) item { Quiet("No earlier versions. One is kept each time you change a saved note.") }
    items(m.revisions, key = { it.number }) { r ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                Text(r.note.title ?: "Untitled", style = MaterialTheme.typography.titleMedium)
                r.note.updated?.let { Quiet(day(it)) }
                Text(r.note.body.take(600), maxLines = 6, overflow = TextOverflow.Ellipsis)
                OutlinedButton({ m.useRevision(r) }) { Text("Use this version") }
            }
        }
    }
}

@Composable
fun Trash(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    var asking by remember { mutableStateOf<NoteFile?>(null) }
    asking?.let { n ->
        AlertDialog({ asking = null }, title = { Text("Delete “${n.note.title}” for good?") }, text = { Text("The note and its earlier versions are removed from your vault. Files attached to it stay in the Attachments folder. This cannot be undone.") },
            confirmButton = { TextButton({ m.deleteForever(n); asking = null }) { Text("Delete for good") } }, dismissButton = { TextButton({ asking = null }) { Text("Keep") } })
    }
    var askingTask by remember { mutableStateOf<TaskFile?>(null) }
    askingTask?.let { t ->
        AlertDialog({ askingTask = null }, title = { Text("Delete “${t.task.title}” for good?") }, text = { Text("The to-do is removed from your vault. This cannot be undone.") },
            confirmButton = { TextButton({ m.deleteForever(t); askingTask = null }) { Text("Delete for good") } }, dismissButton = { TextButton({ askingTask = null }) { Text("Keep") } })
    }
    val binned = s.notes.filter { it.inTrash }
    val tasks = s.tasks.filter { it.task.trashedAt != null }
    val records = s.records.filter { it.record.trashedAt != null }
    var askingRecord by remember { mutableStateOf<app.everkit.core.RecordFile?>(null) }
    askingRecord?.let { r ->
        AlertDialog({ askingRecord = null }, title = { Text("Delete “${r.record.title}” for good?") }, text = { Text("It is removed from your vault. Files attached to it stay in the Attachments folder. This cannot be undone.") },
            confirmButton = { TextButton({ m.deleteForever(r); askingRecord = null }) { Text("Delete for good") } }, dismissButton = { TextButton({ askingRecord = null }) { Text("Keep") } })
    }
    LazyColumn(modifier.fillMaxSize()) {
        if (binned.isEmpty() && tasks.isEmpty() && records.isEmpty()) item { Quiet("Trash is empty.", Modifier.padding(16.dp)) }
        items(binned, key = { it.path }) { n ->
            NoteRow(n) { asking = n }
            Row(Modifier.padding(horizontal = 8.dp)) { TextButton({ m.restore(n) }) { Text("Restore") }; TextButton({ asking = n }) { Text("Delete for good") } }
            HorizontalDivider()
        }
        items(records, key = { it.path }) { r ->
            ListItem({ Text(r.record.title) }, overlineContent = { Text(r.record.kind.label) }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background))
            Row(Modifier.padding(horizontal = 8.dp)) { TextButton({ m.restore(r) }) { Text("Restore") }; TextButton({ askingRecord = r }) { Text("Delete for good") } }
            HorizontalDivider()
        }
        items(tasks, key = { it.path }) { t ->
            ListItem({ Text(t.task.title) }, overlineContent = { Text("To-do") }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background))
            Row(Modifier.padding(horizontal = 8.dp)) { TextButton({ m.restore(t) }) { Text("Restore") }; TextButton({ askingTask = t }) { Text("Delete for good") } }
            HorizontalDivider()
        }
    }
}

@Composable
fun VaultScreen(m: AppViewModel, s: VaultState.Open, choose: () -> Unit, modifier: Modifier) =
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
        val idle = m.busy == null
        Text(s.location, style = MaterialTheme.typography.titleLarge)
        VaultSections(m, s)
        if (s.binned > 0) TextButton({ m.push(Screen.Trash) }) { Text("Trash (${s.binned})") }
        m.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) }
        HorizontalDivider()
        Text("Your server", style = MaterialTheme.typography.titleMedium)
        Quiet("Send projects to EverKit on your own server, keep both in step, and move finished ones off the phone.")
        OutlinedButton({ m.push(Screen.Server) }) { Text(if (m.desk.server == null) "Connect to your server" else "Open the server page") }
        HorizontalDivider()
        Text("Copy to another phone or a PC", style = MaterialTheme.typography.titleMedium)
        val c = s.copyCheck
        Text(when {
            c == null -> "Prepare the vault first. EverKit then records every file, so a copy can show whether it arrived whole."
            c.ok -> "Ready to copy. ${count(c.files, "file")} checked at ${day(c.checkedAt)}. Copy the whole folder before you change anything else."
            else -> "This vault does not match its last checkpoint, made ${day(c.checkedAt)}. If this is a copy, copy the missing files again."
        })
        c?.let { (it.missing.map { p -> "Missing: $p" } + it.changed.map { p -> "Changed: $p" }).let { l -> l.take(20).forEach { t -> Quiet(t) }; if (l.size > 20) Quiet("and ${l.size - 20} more") } }
        Button(m::prepareForCopy, enabled = idle) { Text("Prepare vault for copy") }
        HorizontalDivider()
        Text("Backup", style = MaterialTheme.typography.titleMedium)
        Quiet("Pack everything into one file, or bring a backup back.")
        OutlinedButton({ m.push(Screen.Backup) }) { Text("Back up or restore") }
        if (s.problems.isNotEmpty() || s.recovery.setAside.isNotEmpty()) {
            HorizontalDivider()
            Text("Files to check", style = MaterialTheme.typography.titleMedium)
            s.problems.forEach { Quiet("${it.path}: ${it.reason}") }
            s.recovery.setAside.forEach { Quiet("Kept aside: $it") }
        }
        HorizontalDivider()
        Text("Maintenance", style = MaterialTheme.typography.titleMedium)
        OutlinedButton({ m.rebuild() }, enabled = idle) { Text("Rebuild index") }
        OutlinedButton({ m.push(Screen.Files) }) { Text("Check attached files") }
        OutlinedButton(choose, enabled = idle) { Text("Open a different vault") }
        Quiet("Opening another vault leaves this one where it is.")
    }

@Composable
fun Help(s: VaultState.Open, modifier: Modifier) = LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    item { Text("EverKit works offline. Everything you make stays in the vault folder you chose. Only the network tools, downloads, language packs and your own server page ever connect to anything, and only when you tap their button.") }
    items(Capabilities.visible.filter { it.module !in s.off }, key = { it.id }) { c -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(c.name, style = MaterialTheme.typography.titleMedium); Text(c.help) } }
    item { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Moving to a new phone", style = MaterialTheme.typography.titleMedium)
        Text("1. On the Vault screen, tap Prepare vault for copy.\n2. Copy the whole vault folder to the new phone's Documents folder.\n3. Install EverKit there, tap Choose folder and pick the copy.")
    } }
}
