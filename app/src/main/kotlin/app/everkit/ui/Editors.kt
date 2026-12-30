package app.everkit.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.everkit.core.Kind
import app.everkit.core.Knowledge
import app.everkit.core.Priority
import app.everkit.core.Repeat
import app.everkit.core.TaskFile
import app.everkit.core.TaskStep
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import app.everkit.data.Reminders
import app.everkit.data.VaultState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.everkit.ui.AppViewModel.Companion.label
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal fun date(d: LocalDate): String = when (d) {
    LocalDate.now() -> "today"; LocalDate.now().plusDays(1) -> "tomorrow"; LocalDate.now().minusDays(1) -> "yesterday"
    else -> d.format(DateTimeFormatter.ofPattern(if (d.year == LocalDate.now().year) "EEE d MMM" else "EEE d MMM yyyy"))
}
private fun time(t: LocalTime): String = t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
internal fun String.start() = replaceFirstChar { it.uppercase() }
private val Repeat.label get() = when (this) { Repeat.NONE -> "Never"; Repeat.DAILY -> "Daily"; Repeat.WEEKLY -> "Weekly"; Repeat.MONTHLY -> "Monthly"; Repeat.YEARLY -> "Yearly" }
internal val sentences = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)

@Composable
fun EditorActions(m: AppViewModel) {
    val d = m.draft ?: return
    if (d is NoteDraft && d.body.isNotBlank()) TextButton({ m.push(Screen.Reader) }) { Text("Read") }
    if (d.id == null) return
    if (d is NoteDraft) TextButton({ d.base?.let(m::openHistory) }) { Text("History") }
    if (d !is PrivateDraft) (m.vault.collectAsStateWithLifecycle().value as? VaultState.Open)?.let { Star(m, it, d.id!!) }
    IconButton(m::trashDraft) { Icon(Icons.Filled.Delete, "Move to Trash") }
}

@Composable
internal fun Star(m: AppViewModel, s: VaultState.Open, id: String) {
    val on = id in s.stars
    IconButton({ m.star(id, !on) }) { Icon(Icons.Filled.Star, if (on) "Remove from favourites" else "Add to favourites", tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant) }
}

// ---- notes ----

@Composable
fun Editor(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val d = m.draft as? NoteDraft ?: return
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        if (d.inbox && d.id != null) Triage(m, s, d)
        d.base?.note?.let(Knowledge::origin)?.let { (id, revision) ->
            val a = Knowledge.articleOf(id)
            if (a != null) {
                if (a.revision > revision) Text("The built-in article has changed since you copied it.", color = MaterialTheme.colorScheme.error)
                TextButton({ m.openItem(id) }) { Text("Copied from a built-in article. See the original") }
            }
        }
        OutlinedTextField(d.title, { d.title = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("Title") }, keyboardOptions = sentences)
        OutlinedTextField(d.body, { d.body = it }, Modifier.fillMaxWidth().heightIn(min = 200.dp), label = { Text("Note") }, keyboardOptions = sentences)
        OutlinedTextField(d.tags, { d.tags = it }, Modifier.fillMaxWidth(), label = { Text("Tags, separated by commas") }, singleLine = true)
        Attachments(m, d)
        Links(m, s, d)
        if (d.id != null && "private" !in s.off) MakePrivate(m, s, d)
        Quiet("Saved when you leave this screen.", Modifier.padding(bottom = 24.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Attachments(m: AppViewModel, d: HasFiles) {
    val context = LocalContext.current
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isEmpty()) m.nothingTaken(d) else m.attach(it) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { if (it.isEmpty()) m.nothingTaken(d) else m.attach(it) }
    var shotName by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val f = shotName?.let { File(context.cacheDir, "camera/$it") }
        if (f != null && taken) m.attach(listOf(cameraUri(context, f)), after = { f.delete() }) else { f?.delete(); m.nothingTaken(d) }
    }
    Text("Photos and files", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    d.attachments.forEach { path ->
        Card(Modifier.fillMaxWidth().clickable { m.view(path) { if (path.endsWith(".pdf", true)) m.readPdf(it) else show(context, it, path, m) } }) {
            Row(Modifier.padding(start = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val picture by produceState<Bitmap?>(null, path) { value = m.thumbnail(path, 240) }
                picture?.let { Image(it.asImageBitmap(), null, Modifier.padding(vertical = 8.dp).size(72.dp), contentScale = ContentScale.Crop) }
                Text(AppViewModel.fileName(path), Modifier.weight(1f).padding(vertical = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                IconButton({ d.attachments -= path; m.message = "Taken off. The file is still in your vault's Attachments folder." }) { Icon(Icons.Filled.Clear, "Take off ${AppViewModel.fileName(path)}") }
            }
        }
    }
    fun takePhoto() {
        val f = File(context.cacheDir, "camera").apply { mkdirs() }.let { File(it, "Photo ${DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss").format(java.time.LocalDateTime.now())}.jpg") }
        shotName = f.name
        try { camera.launch(cameraUri(context, f)) } catch (e: ActivityNotFoundException) { m.message = "No camera app was found." }
    }
    // Android wants this even for the phone's own camera app, because EverKit can also use the camera itself to read codes.
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) takePhoto() else m.message = "To take photos here, allow the camera for EverKit in Android's settings." }
    m.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) }
    fun camera() { if (hasCamera(context)) takePhoto() else allow.launch(Manifest.permission.CAMERA) }
    fun pick() = photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    LaunchedEffect(d) {
        val from = m.start; m.start = null
        when (from) { Start.PHOTO -> camera(); Start.PICTURES -> pick(); Start.FILES -> files.launch(arrayOf("*/*")); else -> {} }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ camera() }, enabled = m.busy == null) { Text("Take photo") }
        OutlinedButton({ pick() }, enabled = m.busy == null) { Text("Add photos") }
        OutlinedButton({ files.launch(arrayOf("*/*")) }, enabled = m.busy == null) { Text("Add files") }
    }
}

internal fun hasCamera(c: Context) = c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
internal fun cameraUri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, "app.everkit.camera", f)

internal fun show(c: Context, uri: Uri, path: String, m: AppViewModel) {
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(path.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    try {
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (e: ActivityNotFoundException) { m.message = "No app on this phone can open ${AppViewModel.fileName(path)}." }
    catch (e: SecurityException) { m.message = "Android did not allow ${AppViewModel.fileName(path)} to be opened from here. You can open it in a file manager." }
}

// ---- links ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Links(m: AppViewModel, s: VaultState.Open, d: Draft) {
    fun name(id: String) = Knowledge.title(id) ?: s.notes.firstOrNull { it.note.id == id }?.let { it.note.title + if (it.inTrash) " (in Trash)" else "" }
        ?: s.tasks.firstOrNull { it.task.id == id }?.let { "To-do: ${it.task.title}" + if (it.task.trashedAt != null) " (in Trash)" else "" }
        ?: s.byId[id]?.let { "${it.kind.label}: ${it.title}" + if (it.trashedAt != null) " (in Trash)" else "" }
    val from = linkedFrom(d, s).filter { it !in d.links }
    Text("Linked items", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    (d.links + from).forEach { id ->
        // To-dos can be ticked from here, which is most of what a project page is for.
        val todo = s.tasks.firstOrNull { it.task.id == id && it.task.trashedAt == null }
        if (todo != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { TaskRow(todo, m) }
                if (id in d.links) IconButton({ d.links -= id }) { Icon(Icons.Filled.Clear, "Remove link to ${todo.task.title}") }
            }
            return@forEach
        }
        val title = name(id)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = title != null) { m.openItem(id) }, verticalAlignment = Alignment.CenterVertically) {
            Text(title ?: "An item that is no longer in the vault", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (title == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            if (id in d.links) IconButton({ d.links -= id }) { Icon(Icons.Filled.Clear, "Remove link to ${title ?: "missing item"}") }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (d is RecordDraft) { OutlinedButton({ m.addLinked(true) }) { Text("New to-do") }; OutlinedButton({ m.addLinked(false) }) { Text("New note") } }
        OutlinedButton({ m.push(Screen.LinkPicker) }) { Text("Link an item") }
        d.id?.let { id -> OutlinedButton({ m.makeLabel(id, name(id).orEmpty().substringAfter(": ")) }) { Text("Make a label") } }
    }
}

/** Items that link to this one. */
private fun linkedFrom(d: Draft, s: VaultState.Open): List<String> = d.id?.let { me ->
    s.notes.filter { me in it.note.links && !it.inTrash }.map { it.note.id } + s.tasks.filter { me in it.task.links && it.task.trashedAt == null }.map { it.task.id } +
        s.records.filter { me in it.record.links && it.record.trashedAt == null }.map { it.record.id }
}.orEmpty()

/** A full screen and not a dialog, so there is room for the list above the keyboard. */
@Composable
fun LinkPicker(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val d = m.draft ?: return
    var find by rememberSaveable { mutableStateOf("") }
    // Projects and other things that hold notes come first.
    val all = s.records.filter { it.record.trashedAt == null && it.record.kind != Kind.PLACE && it.record.kind.section !in s.off }.sortedBy { it.record.kind }.map { it.record.id to "${it.record.kind.label}: ${it.record.title}" } +
        s.tasks.filter { it.task.trashedAt == null && "tasks" !in s.off }.map { it.task.id to "To-do: ${it.task.title}" } + s.notes.filter { !it.inTrash }.map { it.note.id to it.note.title } +
        if ("knowledge" in s.off) emptyList() else entries().map { it.id to "Article: ${it.title}" }
    val linked = d.links + linkedFrom(d, s)
    val shown = all.filter { (id, t) -> id != d.id && id !in linked && t.contains(find.trim(), true) }
    LazyColumn(modifier.fillMaxSize().imePadding()) {
        item { OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), label = { Text("Find by title") }, singleLine = true) }
        if (shown.isEmpty()) item { Quiet("Nothing to link.", Modifier.padding(16.dp)) }
        items(shown, key = { it.first }) { (id, t) ->
            Text(t, Modifier.fillMaxWidth().clickable { m.link(d, id, t) }.padding(16.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---- to-dos ----

@Composable
fun TaskRow(f: TaskFile, m: AppViewModel) {
    val t = f.task
    val late = !t.done && t.due?.isBefore(LocalDate.now()) == true
    ListItem(
        modifier = Modifier.clickable { m.openItem(t.id) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        leadingContent = { Checkbox(t.done, { m.tick(f) }) },
        headlineContent = { Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, textDecoration = if (t.done) TextDecoration.LineThrough else null) },
        supportingContent = {
            val parts = listOfNotNull(
                if (t.done) "Done ${day(t.doneAt!!)}" else t.due?.let { date(it).start() + (t.remind?.let { r -> ", ${time(r)}" } ?: "") },
                t.steps.takeIf { it.isNotEmpty() }?.let { l -> "${l.count { it.done }} of ${count(l.size, "step")}" },
                t.repeat.takeIf { it != Repeat.NONE }?.label, "High priority".takeIf { t.priority == Priority.HIGH }, "Low priority".takeIf { t.priority == Priority.LOW })
            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        },
    )
}

@Composable
fun Tasks(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    var showDone by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now()
    val live = s.tasks.filter { it.task.trashedAt == null }
    val (done, open) = live.partition { it.task.done }
    val groups = open.sortedWith(AppViewModel.PRIORITY_ORDER).groupBy {
        val d = it.task.due
        when { d == null -> "No date"; d < today -> "Overdue"; d == today -> "Today"; d <= today.plusDays(7) -> "Next 7 days"; else -> "Later" }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (live.isEmpty()) item { Quiet("Nothing to do yet.", Modifier.padding(16.dp)) }
        for ((name, list) in groups) { item(key = name) { Heading(name) }; items(list, key = { it.path }) { TaskRow(it, m) } }
        if (done.isNotEmpty()) {
            item(key = "done") { TextButton({ showDone = !showDone }, Modifier.padding(8.dp)) { Text(if (showDone) "Hide done" else "Show done (${done.size})") } }
            if (showDone) items(done.sortedByDescending { it.task.doneAt }, key = { it.path }) { TaskRow(it, m) }
        }
    }
}

/** The checklist inside a to-do. Pasting several lines makes a step of each. */
@Composable
private fun Steps(d: TaskDraft) {
    val steps = d.task.steps; var ask by remember(d) { mutableIntStateOf(-1) }
    fun set(l: List<TaskStep>) { d.task = d.task.copy(steps = l) }
    Text("Checklist" + if (steps.isEmpty()) "" else ", ${steps.count { it.done }} of ${steps.size}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    steps.forEachIndexed { i, x ->
        val focus = remember { FocusRequester() }
        LaunchedEffect(ask) { if (ask == i) { focus.requestFocus(); ask = -1 } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(x.done, { on -> set(steps.mapIndexed { n, y -> if (n == i) y.copy(done = on) else y }) }, Modifier.semantics { contentDescription = "Step ${i + 1} done" })
            OutlinedTextField(x.text, { t -> val lines = t.split('\n'); set(steps.flatMapIndexed { n, y -> if (n != i) listOf(y) else listOf(y.copy(text = lines[0])) + lines.drop(1).filter { it.isNotBlank() }.map { TaskStep(it.trim()) } }) },
                Modifier.weight(1f).focusRequester(focus), placeholder = { Text("Step ${i + 1}") }, textStyle = LocalTextStyle.current.copy(textDecoration = if (x.done) TextDecoration.LineThrough else null),
                keyboardOptions = sentences.copy(imeAction = ImeAction.Next), keyboardActions = KeyboardActions { if (x.text.isNotBlank()) { set(steps.take(i + 1) + TaskStep("") + steps.drop(i + 1)); ask = i + 1 } })
            IconButton({ set(steps.filterIndexed { n, _ -> n != i }) }) { Icon(Icons.Filled.Clear, "Remove step ${i + 1}") }
        }
    }
    OutlinedButton({ set(steps + TaskStep("")); ask = steps.size }) { Text("Add a step") }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskEditor(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val d = m.draft as? TaskDraft ?: return
    val t = d.task
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var pickAllocated by remember { mutableStateOf(false) }; var pickCompleted by remember { mutableStateOf(false) }
    if (pickAllocated) DateDialog(t.allocated, { pickAllocated = false }) { d.task = d.task.copy(allocated = it) }
    if (pickCompleted) DateDialog(t.completed, { pickCompleted = false }) { d.task = d.task.finishedOn(it, java.time.Instant.now()) }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(t.title, { d.task = d.task.copy(title = it.replace('\n', ' ')) }, Modifier.fillMaxWidth(), label = { Text("What needs doing") }, keyboardOptions = sentences)
        OutlinedTextField(t.details, { d.task = d.task.copy(details = it) }, Modifier.fillMaxWidth().heightIn(min = 96.dp), label = { Text("Details") }, keyboardOptions = sentences)
        Steps(d)
        Choice("Due date", t.due?.let { date(it).start() } ?: "None", { pickDate = true }, "Remove date".takeIf { t.due != null }) { d.task = d.task.withSchedule(null, null, Repeat.NONE) }
        if (t.due != null) {
            Choice("Reminder", t.remind?.let(::time) ?: "None", { pickTime = true }, "Remove reminder".takeIf { t.remind != null }) { d.task = d.task.withSchedule(t.due, null, t.repeat) }
            if (t.remind != null) ReminderAccess()
            if (t.reminderAt?.isBefore(java.time.LocalDateTime.now()) == true) Text("This time has already passed. You will only be reminded if you choose a later one.", color = MaterialTheme.colorScheme.error)
            Text("Repeat")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Repeat.entries.forEach { r -> FilterChip(t.repeat == r, { d.task = d.task.withSchedule(t.due, t.remind, r) }, { Text(r.label) }) } }
        }
        Choice("Allocated", t.allocated?.let { date(it).start() } ?: "None", { pickAllocated = true }, "Remove allocated date".takeIf { t.allocated != null }) { d.task = d.task.copy(allocated = null) }
        if (t.repeat == Repeat.NONE || t.completed != null) Choice("Completed", t.completed?.let { date(it).start() } ?: "None", { pickCompleted = true }, "Remove completed date".takeIf { t.completed != null }) { d.task = d.task.copy(completed = null) }
        Text("Priority")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Priority.entries.forEach { p -> FilterChip(t.priority == p, { d.task = d.task.copy(priority = p) }, { Text(p.label) }) } }
        Links(m, s, d)
        Quiet("Saved when you leave this screen.", Modifier.padding(bottom = 24.dp))
    }
    if (pickDate) {
        DateDialog(t.due, { pickDate = false }) { d.task = d.task.withSchedule(it, t.remind, t.repeat) }
    }
    if (pickTime) {
        TimeDialog("Remind me at", t.remind ?: LocalTime.of(9, 0), { pickTime = false }) { d.task = d.task.withSchedule(t.due, it, t.repeat) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeDialog(title: String, start: LocalTime, close: () -> Unit, set: (LocalTime) -> Unit) {
    val long = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    var at by remember { mutableStateOf(start.withSecond(0).withNano(0)) }
    // Plain buttons. Typing went wrong with Samsung's keyboard, and Material's clock only stops at every fifth minute and points its hand at the hour when it is moved from outside.
    @Composable fun Grid(all: List<Int>, now: Int?, name: (Int) -> String, says: String, pick: (Int) -> Unit) = all.chunked(6).forEach { row ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) { row.forEach { n ->
            val on = n == now
            Surface(onClick = { pick(n) }, Modifier.weight(1f).heightIn(min = 44.dp).semantics { contentDescription = "${name(n)} $says"; selected = on }, shape = MaterialTheme.shapes.small, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest) {
                Box(Modifier.padding(vertical = 10.dp), Alignment.Center) { Text(name(n), maxLines = 1, softWrap = false) }
            }
        } }
    }
    AlertDialog(close, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
            Text(at.format(java.time.format.DateTimeFormatter.ofPattern(if (long) "HH:mm" else "h:mm a")), Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
            Quiet("Hour")
            if (long) Grid((0..23).toList(), at.hour, { "%02d".format(it) }, "hours") { at = at.withHour(it) }
            else {
                Grid((1..12).toList(), (at.hour + 11) % 12 + 1, { "$it" }, "o'clock") { at = at.withHour(it % 12 + if (at.hour >= 12) 12 else 0) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(at.hour < 12, { at = at.withHour(at.hour % 12) }, { Text("AM") }); FilterChip(at.hour >= 12, { at = at.withHour(at.hour % 12 + 12) }, { Text("PM") }) }
            }
            Quiet("Minutes")
            Grid((0..55 step 5).toList(), at.minute, { "%02d".format(it) }, "minutes") { at = at.withMinute(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("− 1 minute" to -1L, "+ 1 minute" to 1L).forEach { (n, by) -> OutlinedButton({ at = at.plusMinutes(by) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) { Text(n, textAlign = androidx.compose.ui.text.style.TextAlign.Center) } } }
        }
    }, confirmButton = { TextButton({ set(at); close() }) { Text("Set time") } }, dismissButton = { TextButton(close) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateDialog(start: LocalDate?, close: () -> Unit, set: (LocalDate) -> Unit) {
    // The picker works in UTC days, so convert through UTC and not the phone's zone.
    val state = rememberDatePickerState((start ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(close, confirmButton = {
        TextButton({ state.selectedDateMillis?.let { set(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; close() }) { Text("Set date") }
    }, dismissButton = { TextButton(close) { Text("Cancel") } }) { DatePicker(state) }
}

@Composable
internal fun Choice(name: String, value: String, change: () -> Unit, clearLabel: String?, clear: () -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f))
        OutlinedButton(change) { Text(value) }
        // The room is always kept, so that the cross never lands where the button was a moment ago.
        if (clearLabel != null) IconButton(clear) { Icon(Icons.Filled.Clear, clearLabel) } else Spacer(Modifier.size(48.dp))
    }

/** Says so when Android would hide or delay the reminder, and offers the way to fix it. */
@Composable
internal fun ReminderAccess() {
    val c = LocalContext.current
    var canShow by remember { mutableStateOf(Reminders.canShow(c)) }
    var exact by remember { mutableStateOf(Reminders.exact(c)) }
    LifecycleResumeEffect(Unit) { canShow = Reminders.canShow(c); exact = Reminders.exact(c); onPauseOrDispose {} }
    val settings = { c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> canShow = Reminders.canShow(c); if (!ok) settings() }
    if (!canShow) {
        Text("Notifications are off for EverKit, so this reminder would not show.", color = MaterialTheme.colorScheme.error)
        OutlinedButton({ if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else settings() }) { Text("Allow notifications") }
    } else if (!exact && Build.VERSION.SDK_INT >= 31) {
        Quiet("Android may be late with this unless EverKit is allowed to set exact alarms.")
        OutlinedButton({ c.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${c.packageName}"))) }) { Text("Allow exact alarms") }
    }
}
