package app.everkit.ui

import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.app.usage.StorageStatsManager
import android.os.storage.StorageManager
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.everkit.R
import app.everkit.core.Kind
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.everkit.core.Knowledge
import app.everkit.core.ListFile
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import app.everkit.core.Tool
import app.everkit.core.Quantity
import app.everkit.data.HomePart
import app.everkit.data.VaultState
import java.time.LocalDate

internal fun LazyListScope.homeParts(m: AppViewModel, s: VaultState.Open) {
    val parts = s.home.filter { it.module !in s.off }
    if (s.home != HomePart.usual && HomePart.TOOLS !in s.home && !m.look.wasOffered) item(key = "layout") { NewLayout(m) }
    for (p in parts) when (p) {
        HomePart.TODAY -> {
            // What is due first, then what is coming, so there is always something to pick up.
            val open = s.tasks.filter { it.task.trashedAt == null && !it.task.done }
            val today = LocalDate.now()
            val (due, later) = open.partition { it.task.due?.isAfter(today) == false }
            val shown = (due.sortedWith(AppViewModel.PRIORITY_ORDER) + later.sortedWith(compareBy(nullsLast()) { it.task.due })).take(maxOf(4, minOf(due.size, 6)))
            item { Titled(p.label + if (due.isEmpty()) "" else ", ${due.size} due", if (open.size > shown.size) "All ${open.size}" else "All") { m.go(Screen.Tasks) } }
            items(shown, key = { "t" + it.path }) { TaskRow(it, m) }
            if (open.isEmpty()) item { ThingRow(R.drawable.i_add_task, "Nothing to do", "Add a to-do") { m.newTask() } }
        }
        HomePart.SAYING -> {} // above the search box, in Home
        HomePart.SHOPPING -> {
            val buy = s.lists[ListFile.SHOPPING].items.filter { !it.got }
            if (buy.isNotEmpty()) {
                item { Titled("${p.label}, ${buy.size}", "All") { m.openItem(Tool.SHOPPING.id) } }
                items(buy.take(6), key = { "b" + it.name }) { b ->
                    Row(Modifier.fillMaxWidth().toggleable(false, role = Role.Checkbox) { m.change(ListFile.SHOPPING) { it.tick(b) } }.padding(horizontal = 16.dp).heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Checkbox(false, null); Text(b.name, Modifier.weight(1f)) }
                }
                if (buy.size > 6) item { TextButton({ m.openItem(Tool.SHOPPING.id) }, Modifier.padding(horizontal = 8.dp)) { Text("and ${buy.size - 6} more") } }
            }
        }
        HomePart.TOOLS -> item {
            val ids = (m.look.most.filter { toolTitle(it, s) != null } + USUAL_TOOLS).distinct().take(8)
            Titled(p.label, "All") { m.go(Screen.Tools) }
            TileRow(ids.map { id -> Tile(if (id == DOWNLOADER) "Video downloader" else toolTitle(id, s).orEmpty(), iconFor(id)) { m.openItem(id) } })
        }
        HomePart.FAVOURITES -> {
            // In the order they were starred. Trashed items and switched-off sections stay starred but are not shown.
            val shown = s.stars.filter { id ->
                s.notes.any { it.note.id == id && !it.inTrash } || "tasks" !in s.off && s.tasks.any { it.task.id == id && it.task.trashedAt == null } ||
                    "tools" !in s.off && toolTitle(id, s) != null || "knowledge" !in s.off && Knowledge.title(id) != null ||
                    s.byId[id]?.let { it.trashedAt == null && it.kind.section !in s.off } == true
            }
            if (shown.isNotEmpty()) item { Heading(p.label) }
            items(shown, key = { "f$it" }) { id ->
                entries().firstOrNull { it.id == id }?.let { EntryRow(it, m, s) }
                    ?: toolTitle(id, s)?.let { ToolRow(ToolEntry(id, it, "", toolAbout(id, s)), m, s) }
                    ?: s.notes.firstOrNull { it.note.id == id }?.let { NoteRow(it) { m.openItem(id) } }
                    ?: s.tasks.firstOrNull { it.task.id == id }?.let { TaskRow(it, m) }
                    ?: s.records.firstOrNull { it.record.id == id }?.let { RecordRow(it, s, m) }
            }
        }
        HomePart.INBOX -> {
            val inbox = s.notes.filter { it.inInbox }
            if (inbox.isNotEmpty()) {
                item { Heading("Inbox") }; items(inbox.take(3), key = { "i" + it.path }) { NoteRow(it) { m.openItem(it.note.id) } }
                item { TextButton({ m.push(Screen.Inbox) }, Modifier.padding(horizontal = 8.dp)) { Text("Sort ${count(inbox.size, "item")}") } }
            }
        }
        HomePart.HABITS -> {
            val today = LocalDate.now()
            val due = s.lists[ListFile.HABITS].habits.filter { !it.stopped && it.due(today) }
            if (due.isNotEmpty()) { item { Heading(p.label) }; items(due, key = { "h" + it.id }) { h ->
                Row(Modifier.fillMaxWidth().toggleable(today in h.done, role = Role.Checkbox) { m.change(ListFile.HABITS) { l -> l.copy(habits = l.habits.map { if (it.id == h.id) it.tick(today) else it }) } }.padding(horizontal = 16.dp).heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Checkbox(today in h.done, null); Text(h.name, Modifier.weight(1f)); h.streak(today).takeIf { it > 1 }?.let { Quiet("$it in a row") }
                }
            } }
        }
        HomePart.DAYS -> {
            val today = LocalDate.now()
            val days = s.days.filter { it.days(today) >= 0 }.sortedBy { it.days(today) }
            if (days.isNotEmpty()) { item { Heading(p.label) }; items(days.take(3)) { d -> Box(Modifier.clickable { m.openItem(Tool.COUNTDOWNS.id) }.padding(horizontal = 16.dp)) { DayRow(d, today) } } }
        }
        HomePart.PROJECTS -> {
            val active = s.records.filter { it.record.kind == Kind.PROJECT && it.record.trashedAt == null && it.record.fields["status"] == "active" }.sortedByDescending { it.record.updated }
            item { Titled(p.label, if (active.size > 4) "All ${active.size}" else "All") { m.push(Screen.Projects) } }
            items(active.take(4), key = { "p" + it.path }) { f ->
                val todo = s.tasks.filter { t -> t.task.trashedAt == null && !t.task.done && (f.record.id in t.task.links || t.task.id in f.record.links) }.sortedWith(compareBy(nullsLast()) { it.task.due })
                ThingRow(R.drawable.i_assignment, f.record.title, todo.firstOrNull()?.let { "${count(todo.size, "to-do")} left. Next: ${it.task.title}" } ?: "No to-dos left") { m.openItem(f.record.id) }
            }
            if (active.isEmpty()) item { ThingRow(R.drawable.i_assignment, "No active projects", "Start one") { m.newRecord(Kind.PROJECT) } }
        }
        HomePart.NOTES -> {
            val live = s.notes.filter { !it.inTrash && !it.inInbox }
            if (live.isEmpty()) item { Quiet("No notes yet. Your first one will appear here.", Modifier.padding(16.dp)) }
            else { item { Heading(p.label) }; items(live.take(8), key = { "n" + it.path }) { NoteRow(it) { m.openItem(it.note.id) } } }
        }
        HomePart.SHORTCUTS -> item { Shortcuts(m, s) }
        HomePart.BACKUP -> item {
            Heading(p.label)
            val at = s.lastBackup
            Row(Modifier.fillMaxWidth().clickable { m.push(Screen.Backup) }.padding(horizontal = 16.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (at == null) "No backup made from this app yet" else day(at))
            }
        }
        HomePart.PHONE -> item { Phone() }
    }
    if (parts.isEmpty()) item { TextButton({ m.push(Screen.HomeEditor) }, Modifier.padding(8.dp)) { Text("Choose what to show here") } }
}

/** The video and music downloader, which the owner asked to have close by. */
internal const val DOWNLOADER = FILE_TOOL + "dl.media"
/** Shown until there are enough tools with a history. */
private val USUAL_TOOLS = listOf(DOWNLOADER, Tool.CALCULATOR.id, Tool.CONVERTER.id, FILE_TOOL + "pdf.merge", Tool.READER.id, Tool.TORCH.id, Tool.AI.id, Tool.RECORDER.id)

/** A heading with a way to everything under it. */
@Composable
private fun Titled(title: String, all: String, open: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f)) { Heading(title) }
    TextButton(open, Modifier.padding(top = 14.dp, end = 8.dp).semantics { contentDescription = "$all, $title" }) { Text(all) }
}

internal fun feedbackTile(m: AppViewModel, s: VaultState.Open) = Tile(Screen.Feedback.title, R.drawable.i_feedback, s.lists[ListFile.FEEDBACK].items.count { !it.done }.let { if (it == 0) null else "$it noted" }) { m.push(Screen.Feedback) }
/** The pages that are not already in the bottom menu. */
@Composable
private fun Shortcuts(m: AppViewModel, s: VaultState.Open) = Column(Modifier.padding(top = 4.dp)) {
    val menu = tabs(s)
    TileRow((listOf(Screen.Notes) + PLACES.filter { (k, v) -> k !in s.off && v != Screen.Budget }.map { it.value }).distinct().filter { it !in menu }.map { v ->
        Tile(v.title, v.picture()) { m.push(v) }
    }.let { l -> l.take(1) + feedbackTile(m, s) + l.drop(1) })
}

/** Offered once to someone who arranged their own home page. Nothing changes unless they say so. */
@Composable
internal fun NewLayout(m: AppViewModel) = Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Column(Modifier.padding(16.dp, 12.dp)) {
        Text("There is a new home page, with your projects, to-dos and most used tools. You arranged your own, so it was left alone.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextButton({ m.look.offered(); m.setHome(HomePart.usual) }) { Text("Use the new one") }; TextButton({ m.look.offered() }) { Text("Keep mine") } }
    }
}

/** Read once each time the home page is shown. Nothing runs in the background. */
@Composable
private fun Phone() {
    val c = LocalContext.current
    val lines = remember {
        buildList {
            c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { b ->
                val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
                val heat = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                if (level >= 0 && scale > 0) add("Battery" to "${level * 100 / scale}%" + (if (b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) ", plugged in" else "") + if (heat > 0) ", ${heat / 10.0} °C" else "")
            }
            // The same figures as Android's own storage page, which count the space Android itself takes.
            runCatching { c.getSystemService(StorageStatsManager::class.java).run { getFreeBytes(StorageManager.UUID_DEFAULT) to getTotalBytes(StorageManager.UUID_DEFAULT) } }.getOrNull()?.takeIf { it.second > 0 }?.let { (free, all) -> 
                // Some phones count a GB as 1024 MB on that page, and give a whole number of them here. Others count in thousands.
                val gb = 1L shl 30
                add("Storage" to if (all % gb == 0L) "${Quantity.show(free * 10 / gb / 10.0)} GB free of ${all / gb} GB" else "${Formatter.formatShortFileSize(c, free)} free of ${Formatter.formatShortFileSize(c, all)}")
             }
            val ram = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            if (ram.totalMem > 0) add("Memory" to "${Formatter.formatShortFileSize(c, ram.availMem)} available of ${Formatter.formatShortFileSize(c, ram.totalMem)}")
        }
    }
    Heading(HomePart.PHONE.label)
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp)) { lines.forEach { (k, v) -> Row { Text(k, Modifier.width(96.dp)); Quiet(v) } } }
}

@Composable
fun HomeEditor(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    // Kept here as well, so that quick taps build on each other and not on the last save.
    var on by remember { mutableStateOf(s.home) }
    fun set(parts: List<HomePart>) { on = parts; m.setHome(parts) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Quiet("The saying and search always stay at the top. Parts with nothing in them take no space.", Modifier.padding(bottom = 8.dp)) }
        items(on + (HomePart.entries - on.toSet()), key = { it.key }) { p ->
            val i = on.indexOf(p)
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(p.label); if (p.module in s.off) Quiet("Its section is switched off") }
                if (i > 0 && p != HomePart.SAYING) IconButton({ set(on.toMutableList().apply { removeAt(i); add(i - 1, p) }) }) { Icon(Icons.Filled.KeyboardArrowUp, "Move ${p.label} up") }
                if (i >= 0 && i < on.lastIndex && p != HomePart.SAYING) IconButton({ set(on.toMutableList().apply { removeAt(i); add(i + 1, p) }) }) { Icon(Icons.Filled.KeyboardArrowDown, "Move ${p.label} down") }
                Switch(i >= 0, { set(if (it) on + p else on - p) })
            }
        }
        item { TextButton({ set(HomePart.usual) }) { Text("Reset") } }
    }
}

// ---- capture and inbox ----

/** The first question: what is it? */
enum class Start { NOTE, PHOTO, PICTURES, FILES, MEASUREMENT }

@Composable
fun AddNew(m: AppViewModel, s: VaultState.Open, modifier: Modifier) = Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
    Text("What do you want to add?", style = MaterialTheme.typography.titleMedium)
    val tools = "tools" !in s.off
    TileGrid(buildList {
        add(Tile("Note", R.drawable.i_edit_note) { m.addNew(Start.NOTE) })
        add(Tile("Take a photo", R.drawable.i_photo_camera) { m.addNew(Start.PHOTO) })
        add(Tile("Photos on this phone", R.drawable.i_image) { m.addNew(Start.PICTURES) })
        add(Tile("Measurement", R.drawable.i_straighten) { m.addNew(Start.MEASUREMENT) })
        add(Tile("File", R.drawable.i_attach_file) { m.addNew(Start.FILES) })
        if ("tasks" !in s.off) add(Tile("To-do", R.drawable.i_add_task) { m.instead { m.newTask() } })
        if (tools) {
            add(Tile("Voice recording", R.drawable.i_mic) { m.instead { m.openItem(Tool.RECORDER.id) } })
            add(Tile("Scan a code", R.drawable.i_qr_code_scanner) { m.instead { m.openItem(Tool.READER.id) } })
        }
        for ((k, v) in listOf(Kind.PROJECT to Screen.Projects, Kind.EQUIPMENT to Screen.Equipment, Kind.ITEM to Screen.Inventory)) if (k.section !in s.off) add(Tile(k.label, v.picture()) { m.instead { m.newRecord(k) } })
    })
    Quiet("Next you choose where it belongs. If you are not sure, it waits in your inbox.")
}

/** One value at a time, kept as a plain line in the note so that it can be read anywhere. */
@Composable
private fun Measure(d: NoteDraft) {
    var what by rememberSaveable { mutableStateOf("") }; var value by rememberSaveable { mutableStateOf("") }; var unit by rememberSaveable { mutableStateOf("mm") }
    fun add() { d.body = (d.body.trimEnd() + "\n- ${what.trim().ifEmpty { "Measurement" }}: ${if (value.isBlank()) "" else "${value.trim()} ${unit.trim()}"}".trimEnd()).trimStart('\n'); if (d.title.isBlank()) d.title = "Measurements"; what = ""; value = "" }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(what, { what = it }, Modifier.fillMaxWidth(), label = { Text("What did you measure?") }, singleLine = true, keyboardOptions = sentences)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value, { value = it }, Modifier.weight(1.4f), label = { Text("Value") }, singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
            OutlinedTextField(unit, { unit = it }, Modifier.weight(1f), label = { Text("Unit") }, singleLine = true)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(listOf("mm", "cm", "m", "inch", "kg", "g", "L", "°C", "V", "A")) { u -> FilterChip(unit == u, { unit = u }, { Text(u) }) } }
        OutlinedButton({ add() }, enabled = value.isNotBlank()) { Text("Add this measurement") }
    }
    // A value that was typed but not added is still wanted when the page is left.
    DisposableEffect(d) { d.finish = { if (value.isNotBlank() || what.isNotBlank()) add() }; onDispose { d.finish = null } }
}

@Composable
fun Capture(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val d = m.draft as? NoteDraft ?: return
    val c = LocalContext.current
    val focus = remember { FocusRequester() }
    // Not when something was shared in, because then there is usually nothing to type.
    LaunchedEffect(d) { if (!d.changed() && m.start in listOf(null, Start.NOTE)) focus.requestFocus() }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
        if (d.measuring) Measure(d)
        OutlinedTextField(d.body, { d.body = it }, Modifier.fillMaxWidth().heightIn(min = 120.dp).focusRequester(focus), label = { Text(if (d.measuring) "Measurements and notes" else "What do you want to keep?") }, keyboardOptions = sentences)
        OutlinedTextField(d.title, { d.title = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("Title, if you want one") }, keyboardOptions = sentences)
        Attachments(m, d)
        Belongs(m, s, d)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ m.leave(d) }, enabled = m.busy == null) { Text(if (d.id != null && !d.changed()) "Done" else "Decide later") }
            OutlinedButton(m::captureNext, enabled = d.changed() && m.busy == null) { Text("Save and add another") }
        }
        TextButton({
            val clip = c.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(c)?.toString()
            if (clip.isNullOrBlank()) m.message = "The clipboard has no text." else d.body = listOf(d.body, clip).filter { it.isNotBlank() }.joinToString("\n")
        }) { Text("Paste from clipboard") }
        Quiet("If you go back without choosing, it goes to your inbox.", Modifier.padding(bottom = 24.dp))
    }
}

/** The second question: where does it go? */
@Composable
internal fun Belongs(m: AppViewModel, s: VaultState.Open, d: NoteDraft) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("Where does it belong?", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    fun kept(go: () -> Unit): () -> Unit = { d.finish?.invoke(); if (d.id == null && !d.changed()) m.message = "Add something first." else if (m.busy == null) go() }
    TileGrid(buildList {
        if ("projects" !in s.off) add(Tile("Start a project", R.drawable.i_assignment, null, kept { m.promote(d, Kind.PROJECT) }))
        add(Tile("Add to something", R.drawable.i_link, null, kept { m.push(Screen.LinkPicker) }))
        if ("knowledge" !in s.off) add(Tile("Save to Knowledge", R.drawable.i_menu_book, null, kept { m.keepAs(d, Knowledge.FOLDER, "Saved to Knowledge, under Yours.") }))
        add(Tile("Just a note", R.drawable.i_description, null, kept { m.keepAs(d, app.everkit.core.Vault.NOTES, "Kept as a note.") }))
        if ("tasks" !in s.off) add(Tile("To-do", R.drawable.i_task_alt, null, kept { m.promote(d, null) }))
        for (k in listOf(Kind.EQUIPMENT to Screen.Equipment, Kind.ITEM to Screen.Inventory)) if (k.first.section !in s.off) add(Tile(k.first.label, k.second.picture(), null, kept { m.promote(d, k.first) }))
    })
}

/** What can be done with a captured note, above the note itself. */
@Composable
internal fun Triage(m: AppViewModel, s: VaultState.Open, d: NoteDraft) = Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { Quiet("In your inbox"); Belongs(m, s, d) } }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Inbox(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val all = s.notes.filter { it.inInbox }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    val chosen = all.filter { it.path in ticked }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (all.isEmpty()) item { Quiet("Nothing to sort.", Modifier.padding(16.dp)) }
        else item {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (chosen.isEmpty()) TextButton({ ticked = all.map { it.path }.toSet() }) { Text("Select all") }
                else {
                    OutlinedButton({ m.sort(chosen, true); ticked = emptySet() }) { Text("Keep ${chosen.size} as notes") }
                    OutlinedButton({ m.sort(chosen, false); ticked = emptySet() }) { Text("Trash ${chosen.size}") }
                }
            }
        }
        items(all, key = { it.path }) { n ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(n.path in ticked, { ticked = if (it) ticked + n.path else ticked - n.path })
                Box(Modifier.weight(1f)) { NoteRow(n) { m.openItem(n.note.id) } }
            }
        }
    }
}

@Composable
internal fun MakePrivate(m: AppViewModel, s: VaultState.Open, d: NoteDraft) {
    var asking by remember { mutableStateOf(false) }
    TextButton({
        when {
            d.attachments.isNotEmpty() -> m.message = "Private notes hold text only. Take the files off this note first."
            s.privateNotes == null -> { m.push(Screen.Private); m.message = if (s.hasPrivate) "Unlock private notes, then go back and tap Make private again." else "Set a passphrase, then go back and tap Make private again." }
            else -> asking = true
        }
    }) { Text("Make private") }
    if (asking) AlertDialog({ asking = false }, title = { Text("Make this note private?") },
        text = { Text("It is encrypted and leaves search. The readable note and its earlier versions are deleted, and its tags and links are dropped. Copies in backups or on other devices stay readable.") },
        confirmButton = { TextButton({ asking = false; m.makePrivate(d) }) { Text("Make private") } }, dismissButton = { TextButton({ asking = false }) { Text("Cancel") } })
}

// ---- attached files ----

@Composable
fun Files(m: AppViewModel, modifier: Modifier) {
    val c = LocalContext.current
    LaunchedEffect(Unit) { m.checkFiles() }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    var asking by remember { mutableStateOf(false) }
    val r = m.files
    val chosen = r?.unused.orEmpty().filter { it.first in ticked }
    fun size(l: List<Pair<String, Long>>) = Formatter.formatShortFileSize(c, l.sumOf { it.second })
    if (asking) AlertDialog({ asking = false }, title = { Text("Delete ${count(chosen.size, "file")} for good?") },
        text = { Text(chosen.take(8).joinToString("\n") { AppViewModel.fileName(it.first) } + (if (chosen.size > 8) "\nand ${chosen.size - 8} more" else "") + "\n\nThis frees ${size(chosen)} and cannot be undone.") },
        confirmButton = { TextButton({ asking = false; m.deleteUnused(chosen.map { it.first }); ticked = emptySet() }) { Text("Delete for good") } }, dismissButton = { TextButton({ asking = false }) { Text("Keep") } })
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        m.busy?.let { item { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) } }
        if (r == null) return@LazyColumn
        if (r.missing.isNotEmpty()) {
            item { Text("Missing", style = MaterialTheme.typography.titleMedium) }
            items(r.missing) { (title, path) -> Quiet("${AppViewModel.fileName(path)}, used by $title", Modifier.padding(vertical = 4.dp)) }
        }
        when {
            r.unreadable > 0 -> item { Text("${count(r.unreadable, "item")} in your vault could not be read, so EverKit cannot tell which files are unused. See Vault for the list.") }
            r.unused.isEmpty() -> item { Text("Every attached file is in use.") }
            else -> {
                item {
                    Text("Not used by anything", style = MaterialTheme.typography.titleMedium)
                    Quiet("${count(r.unused.size, "file")}, ${size(r.unused)}. A file you put in Attachments yourself also shows here.")
                    Button({ asking = true }, enabled = chosen.isNotEmpty() && m.busy == null) { Text(if (chosen.isEmpty()) "Delete" else "Delete ${chosen.size}") }
                }
                items(r.unused, key = { it.first }) { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(f.first in ticked, { ticked = if (it) ticked + f.first else ticked - f.first })
                        Column(Modifier.weight(1f)) { Text(AppViewModel.fileName(f.first)); Quiet(size(listOf(f))) }
                    }
                }
            }
        }
    }
}
