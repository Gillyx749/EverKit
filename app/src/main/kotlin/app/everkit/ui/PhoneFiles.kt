package app.everkit.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.everkit.core.FileWork
import app.everkit.core.RenameRule
import app.everkit.data.PhoneFilesProvider
import java.io.File
import java.io.IOException

/** Kept while EverKit is open, so that coming back from a file finds the same folder. */
class PhoneFiles(private val context: Context, private val vault: () -> File?) {
    enum class Page { FOLDER, RENAME, LARGEST, BIN }
    enum class Order(val label: String) { NAME("Name"), NEW("Newest"), SIZE("Largest") }
    /** The phone's own storage first, then any memory card. */
    val places: List<Pair<String, File>> get() = listOf("Phone" to Environment.getExternalStorageDirectory()) + if (Build.VERSION.SDK_INT < 30) emptyList() else
        context.getSystemService(StorageManager::class.java).storageVolumes.filter { !it.isPrimary && it.state == Environment.MEDIA_MOUNTED }.mapNotNull { v -> v.directory?.let { v.getDescription(context) to it } }
    var work by mutableStateOf(FileWork(Environment.getExternalStorageDirectory(), vault)); private set
    var dir by mutableStateOf(work.root); private set
    var page by mutableStateOf(Page.FOLDER)
    var list by mutableStateOf<List<File>>(emptyList())
    var bin by mutableStateOf<List<FileWork.Binned>>(emptyList())
    var problem by mutableStateOf<String?>(null); private set
    var marked by mutableStateOf<Set<File>>(emptySet())
    var order by mutableStateOf(Order.NAME)
    /** Files waiting to be put somewhere, and whether they leave their old place. */
    var carried by mutableStateOf<Pair<List<File>, Boolean>?>(null)
    val allowed get() = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    fun open(d: File) { dir = d; page = Page.FOLDER; marked = emptySet(); look() }
    fun change(root: File) { work = FileWork(root, vault); open(root) }
    fun look() { problem = null; list = try { work.list(dir) } catch (e: IOException) { problem = e.message; emptyList() }; marked = marked.filter { it.exists() }.toSet() }
    fun back() { if (page != Page.FOLDER) open(dir) else dir.parentFile?.let(::open) }
    val top get() = page == Page.FOLDER && dir == work.root
}

internal fun phoneUri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, PhoneFilesProvider.AUTHORITY, f)
private fun typeOf(f: File) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
internal fun start(c: Context, m: AppViewModel, i: Intent, none: String) { try { c.startActivity(i) } catch (e: ActivityNotFoundException) { m.message = none } }
internal fun share(c: Context, m: AppViewModel, files: List<File>) {
    val uris = ArrayList(files.map { phoneUri(c, it) })
    val i = (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris))
        .setType(files.map(::typeOf).distinct().singleOrNull() ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = ClipData.newRawUri(null, uris[0]).also { d -> uris.drop(1).forEach { d.addItem(ClipData.Item(it)) } }
    start(c, m, Intent.createChooser(i, null), "No app on this phone can take that.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhoneFilesPage(m: AppViewModel, modifier: Modifier) {
    val c = LocalContext.current; val p = m.phone
    var allowed by remember { mutableStateOf(p.allowed) }
    LifecycleResumeEffect(Unit) { allowed = p.allowed; if (allowed && p.page == PhoneFiles.Page.FOLDER) p.look(); onPauseOrDispose {} }
    if (!allowed) return Column(modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        if (Build.VERSION.SDK_INT < 30) Quiet("This page needs Android 11 or later.")
        else {
            Text("To show your folders, EverKit needs Android's permission to manage all files. Nothing is sent anywhere, and you can turn it off again in Android's settings.")
            Button({ start(c, m, Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${c.packageName}")), "Android's page for this could not be opened. Look for All files access in its settings.") }) { Text("Open Android's settings") }
        }
    }
    BackHandler(!p.top && m.long == null) { p.back() }
    when (p.page) {
        PhoneFiles.Page.RENAME -> RenamePage(m, p, modifier)
        PhoneFiles.Page.BIN -> BinPage(m, p, modifier)
        else -> Folder(m, p, modifier)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Folder(m: AppViewModel, p: PhoneFiles, modifier: Modifier) {
    val c = LocalContext.current; val largest = p.page == PhoneFiles.Page.LARGEST
    var filter by rememberSaveable(p.dir.path, largest) { mutableStateOf("") }
    var naming by rememberSaveable { mutableStateOf(false) }; var deleting by remember { mutableStateOf(false) }; var opened by remember { mutableStateOf<File?>(null) }
    val shown = remember(p.list, p.order, filter, largest) {
        p.list.filter { it.name.contains(filter.trim(), true) }.let { l -> if (largest) l else when (p.order) { PhoneFiles.Order.NAME -> l; PhoneFiles.Order.NEW -> l.sortedByDescending { it.lastModified() }; PhoneFiles.Order.SIZE -> l.sortedByDescending { if (it.isFile) it.length() else -1 } } }
    }
    val marked = p.list.filter { it in p.marked }; val idle = m.long == null
    LazyColumn(modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                val places = remember { p.places }
                if (places.size > 1 && p.top) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { places.forEach { (n, d) -> FilterChip(p.work.root == d, { p.change(d) }, { Text(n) }) } }
                Text(if (largest) "The largest files in ${where(p, p.dir)}" else where(p, p.dir), style = MaterialTheme.typography.titleMedium)
                showProgress(m)
                if (marked.isNotEmpty()) {
                    Quiet("${marked.size} chosen, ${size(marked.sumOf { if (it.isFile) it.length() else 0 })}" + if (marked.any { it.isDirectory }) " and what is in the folders" else "")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ p.carried = marked to false; p.open(p.dir) }, enabled = idle) { Text("Copy") }
                        OutlinedButton({ p.carried = marked to true; p.open(p.dir) }, enabled = idle) { Text("Move") }
                        if (marked.map { it.parentFile }.distinct().size == 1) OutlinedButton({ p.list = marked; p.page = PhoneFiles.Page.RENAME }, enabled = idle) { Text("Rename") }
                        OutlinedButton({ deleting = true }, enabled = idle) { Text("Delete") }
                        if (marked.all { it.isFile }) {
                            OutlinedButton({ m.useFiles(marked.map { phoneUri(c, it) }) }) { Text("File tools") }
                            OutlinedButton({ m.shared("", "", marked.map { phoneUri(c, it) }) }) { Text("Put in a note") }
                            OutlinedButton({ share(c, m, marked) }) { Text("Share") }
                        }
                        TextButton({ p.marked = emptySet() }) { Text("Choose none") }
                    }
                } else p.carried?.let { (files, leave) ->
                    Quiet("${if (files.size == 1) files[0].name else "${files.size} things"} to ${if (leave) "move" else "copy"}. Open the folder they should go in.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ m.put(files, p.dir, leave) }, enabled = idle && !largest) { Text(if (leave) "Move here" else "Copy here") }
                        TextButton({ p.carried = null }) { Text("Cancel") }
                    }
                }
                if (marked.isEmpty() && p.carried == null && !largest) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ naming = true }) { Text("New folder") }
                    OutlinedButton({ m.findLargest() }, enabled = idle) { Text("Find the largest files") }
                    TextButton({ m.fileJob { p.bin = p.work.binned(); p.page = PhoneFiles.Page.BIN } }) { Text("Bin") }
                }
                if (p.list.size > 8) OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), label = { Text("Find by name in this list") }, singleLine = true)
                if (!largest && p.list.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhoneFiles.Order.entries.forEach { o -> FilterChip(p.order == o, { p.order = o }, { Text(o.label) }) }
                    if (marked.isEmpty()) TextButton({ p.marked = shown.toSet() }) { Text("Choose all") }
                }
                p.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (p.list.isEmpty() && p.problem == null) Quiet("This folder is empty.")
            }
        }
        items(shown, key = { it.path }) { f ->
            ListItem({ Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }, Modifier.clickable { if (f.isDirectory) p.open(f) else opened = f },
                supportingContent = { Text((if (f.isDirectory) "Folder" else size(f.length())) + " · " + FileWork.day(f.lastModified()) + if (largest) "\n" + where(p, f.parentFile!!) else "") },
                leadingContent = { Checkbox(f in p.marked, { on -> p.marked = if (on) p.marked + f else p.marked - f }, Modifier.semantics { contentDescription = "Choose ${f.name}" }) })
        }
    }
    opened?.let { f ->
        AlertDialog({ opened = null }, { TextButton({ opened = null }) { Text("Close") } }, title = { Text(f.name) }, text = {
            Column {
                Text("${size(f.length())}, changed ${FileWork.day(f.lastModified())}")
                @Composable fun act(name: String, go: () -> Unit) = TextButton({ opened = null; go() }) { Text(name) }
                if (f.extension.equals("pdf", true)) act("Read it here") { m.readPdf(f) }
                act("Open in another app") { start(c, m, Intent(Intent.ACTION_VIEW).setDataAndType(phoneUri(c, f), typeOf(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "No app on this phone can open ${f.name}.") }
                act("Use a file tool on it") { m.useFiles(listOf(phoneUri(c, f))) }
                act("Put a copy in a note") { m.shared("", "", listOf(phoneUri(c, f))) }
                act("Share") { share(c, m, listOf(f)) }
            }
        })
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog({ naming = false }, { TextButton({ naming = false; m.fileJob { p.work.newFolder(p.dir, name) } }, enabled = name.isNotBlank()) { Text("Make it") } }, dismissButton = { TextButton({ naming = false }) { Text("Cancel") } },
            title = { Text("New folder") }, text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) })
    }
    if (deleting) AlertDialog({ deleting = false }, { TextButton({ deleting = false; val l = marked; m.fileJob { try { p.work.delete(l) } finally { if (largest) p.list = p.list.filter { it.exists() } } } }) { Text("Move to the bin") } }, dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } },
        title = { Text(if (marked.size == 1) "Delete ${marked[0].name}?" else "Delete ${marked.size} things?") }, text = { Text("They go to EverKit's bin, where you can put them back. The space is free once you empty the bin.") })
}
private fun where(p: PhoneFiles, d: File) = d.relativeTo(p.work.root).path.ifEmpty { p.places.firstOrNull { it.second == p.work.root }?.first ?: "Phone" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenamePage(m: AppViewModel, p: PhoneFiles, modifier: Modifier) {
    val files = p.list; val one = files.size == 1
    var rule by remember { mutableStateOf(RenameRule(name = if (one) files[0].nameWithoutExtension else "")) }; var start by remember { mutableStateOf("1") }
    val made = remember(rule, files) { if (files.any { it.isDirectory }) runCatching { files.map { f -> rule.apply(listOf(f.name)).getOrThrow()[0] } } else rule.apply(files.map { it.name }) }
    LazyColumn(modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable fun box(label: String, v: String, set: (String) -> Unit) = OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
                box(if (one) "New name, without the ending" else "One name for all of them, if you like", rule.name) { rule = rule.copy(name = it) }
                if (!one) {
                    box("Change this", rule.find) { rule = rule.copy(find = it) }; box("To this", rule.replace) { rule = rule.copy(replace = it) }
                    box("Put in front", rule.before) { rule = rule.copy(before = it) }; box("Put at the end", rule.after) { rule = rule.copy(after = it) }
                    Pick(RenameRule.Case.entries, rule.case, { it.label }) { rule = rule.copy(case = it) }
                    Row(verticalAlignment = Alignment.CenterVertically) { FilterChip(rule.number, { rule = rule.copy(number = !rule.number) }, { Text("Number them") }); if (rule.number) OutlinedTextField(start, { start = it; rule = rule.copy(start = it.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 1) }, Modifier.padding(start = 12.dp).width(120.dp), label = { Text("From") }, singleLine = true) }
                }
                made.exceptionOrNull()?.let { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ m.fileJob { p.work.renameAll(files, made.getOrThrow()); p.open(files[0].parentFile!!) } }, enabled = made.isSuccess && made.getOrNull() != files.map { it.name } && m.long == null) { Text(if (one) "Rename" else "Rename ${files.size}") }
                    TextButton({ p.open(p.dir) }) { Text("Cancel") }
                }
                if (!one) Heading("What they will be called")
            }
        }
        if (!one) items(files.size) { i -> ListItem({ Text(made.getOrNull()?.get(i) ?: "–") }, supportingContent = { Text(files[i].name) }) }
    }
}

@Composable
private fun BinPage(m: AppViewModel, p: PhoneFiles, modifier: Modifier) {
    var sure by remember { mutableStateOf<List<FileWork.Binned>?>(null) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            Text("Bin", style = MaterialTheme.typography.titleMedium)
            if (p.bin.isEmpty()) Quiet("Nothing is in the bin.") else { Quiet("These still take up space on the phone. They stay here until you empty the bin."); OutlinedButton({ sure = p.bin }) { Text("Empty the bin") } }
        } }
        items(p.bin, key = { it.file.path }) { b ->
            ListItem({ Text(b.from.name) }, supportingContent = { Text("Deleted ${FileWork.day(b.at.toEpochMilli())} from ${where(p, b.from.parentFile!!)}") },
                trailingContent = { Row { TextButton({ m.fileJob { p.work.restore(b); p.bin = p.work.binned() } }) { Text("Put back") }; TextButton({ sure = listOf(b) }) { Text("Remove") } } })
        }
    }
    sure?.let { l -> AlertDialog({ sure = null }, { TextButton({ sure = null; m.fileJob { p.work.forget(l); p.bin = p.work.binned() } }) { Text("Remove for good") } }, dismissButton = { TextButton({ sure = null }) { Text("Cancel") } },
        title = { Text(if (l.size == 1) "Remove ${l[0].from.name} for good?" else "Remove ${l.size} things for good?") }, text = { Text("This cannot be undone.") }) }
}
