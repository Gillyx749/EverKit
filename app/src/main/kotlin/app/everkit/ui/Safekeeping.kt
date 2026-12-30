package app.everkit.ui

import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.everkit.core.BackupInfo
import app.everkit.core.Capabilities
import app.everkit.core.Part
import app.everkit.core.PrivateFile
import app.everkit.core.Sealing
import app.everkit.core.Vault
import app.everkit.data.VaultState
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable internal fun size(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
private fun Passphrase(value: String, set: (String) -> Unit, label: String, show: Boolean, problem: String? = null) = OutlinedTextField(
    value, set, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = problem != null, supportingText = problem?.let { { Text(it) } },
    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
    // The password type asks the keyboard not to learn or suggest what is typed.
    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
)

/** Asks for a new passphrase twice. [ready] is given it once both match, and null until then. Never saved with the screen's state. */
@Composable
private fun NewPassphrase(before: String = "", ready: (String?) -> Unit) {
    var one by remember { mutableStateOf(before) }
    var two by remember { mutableStateOf(before) }
    var show by remember { mutableStateOf(false) }
    val short = one.isNotEmpty() && one.length < Sealing.MIN_PASSPHRASE
    val differ = two.isNotEmpty() && one != two
    LaunchedEffect(one, two) { ready(one.takeIf { it.length >= Sealing.MIN_PASSPHRASE && it == two }) }
    Passphrase(one, { one = it }, "New passphrase", show, "Use at least ${Sealing.MIN_PASSPHRASE} characters. Four or five unrelated words work well.".takeIf { short })
    Passphrase(two, { two = it }, "New passphrase again", show, "These do not match".takeIf { differ })
    Toggle("Show passphrase", show) { show = it }
}

@Composable
private fun Toggle(name: String, on: Boolean, note: String? = null, set: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(name); note?.let { Quiet(it) } }
        Switch(on, null)
    }

// ---- backup ----

@Composable
internal fun showProgress(m: AppViewModel): Boolean {
    val j = m.long ?: return false
    val part = if (j.total > 0) (j.done.toFloat() / j.total).coerceIn(0f, 1f) else null
    Text(j.label + if (part != null) " · ${(part * 100).toInt()}%" else "")
    if (part != null) LinearProgressIndicator({ part }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
    Quiet("Keep EverKit open until this finishes.")
    OutlinedButton({ j.job.cancel() }) { Text("Stop") }
    return true
}

@Composable
private fun Contents(i: BackupInfo) {
    Text("Made ${day(i.created)}. ${count(i.files.size, "file")}, ${size(i.bytes)}.")
    val live = listOf("note" to Vault.NOTES, "to-do" to Vault.TASKS, "attachment" to Vault.ATTACHMENTS, "private note" to "Private").mapNotNull { (n, folder) ->
        // The private folder also holds the key, which is not a note.
        (i.count(folder) - if (folder == "Private") 1 else 0).takeIf { it > 0 }?.let { count(it, n) }
    }
    if (live.isNotEmpty()) Quiet("Includes ${live.joinToString(", ")}.")
    if (i.leftOut.isNotEmpty()) Quiet("Left out: ${i.leftOut.joinToString(", ") { it.label.lowercase() }}.")
    if (i.count("Private") > 1) Quiet("Private notes still need their own passphrase.")
}

/** Starts in Downloads. Android otherwise opens the last folder used, which is often the vault itself. */
private object SaveBackup : ActivityResultContracts.CreateDocument("application/octet-stream") {
    override fun createIntent(context: Context, input: String): Intent = super.createIntent(context, input)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"))
}

@Composable
fun BackupScreen(m: AppViewModel, modifier: Modifier) {
    LaunchedEffect(Unit) { m.loadSizes() }
    var leaveOut by rememberSaveable { mutableStateOf(listOf(Part.EXPORTS.name)) }
    var sealed by rememberSaveable { mutableStateOf(true) }
    var passphrase by remember { mutableStateOf<String?>(null) }
    val out = leaveOut.map { Part.valueOf(it) }.toSet()
    val save = rememberLauncherForActivityResult(SaveBackup) { if (it != null) m.backup(it, out, passphrase.takeIf { sealed }) }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
        if (showProgress(m)) return@Column
        Text("Make a backup", style = MaterialTheme.typography.titleMedium)
        m.backedUp?.let { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) { Text("Backup saved and checked.", style = MaterialTheme.typography.titleSmall); Contents(it) } } }
        val sizes = m.sizes
        if (sizes == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
            for (p in Part.entries) sizes[p]?.let { s ->
                Toggle(p.label, p !in out, "${count(s.files, "file")}, ${size(s.bytes)}") { on -> leaveOut = if (on) leaveOut - p.name else leaveOut + p.name }
            }
            Quiet("About ${size(sizes.filterKeys { it !in out }.values.sumOf { it.bytes })} before packing. Notes, to-dos, projects, equipment, inventory and settings are always included.")
        }
        Toggle("Protect with a passphrase", sealed) { sealed = it }
        if (sealed) {
            NewPassphrase(passphrase.orEmpty()) { passphrase = it } // still there after a place that was refused
            Quiet("Nobody can open the backup without this passphrase, and it cannot be recovered. Keep it somewhere safe.")
        } else Quiet("Anyone who gets this file can read it. Private notes in it stay encrypted.")
        Button({ save.launch("EverKit backup ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm"))}" + if (sealed) ".everkit" else ".zip") }, enabled = sizes != null && (!sealed || passphrase != null)) { Text("Choose where to save it") }
        if (m.desk.server == null) TextButton({ m.push(Screen.Server) }) { Text("Connect your server to send backups there") }
        else {
            OutlinedButton({ m.desk.sendBackup(out, passphrase!!) }, enabled = sizes != null && sealed && passphrase != null) { Text("Send it to your server") }
            if (!sealed) Quiet("Backups only go to the server with a passphrase.")
            m.desk.said?.let { Text(it) }
        }
        Quiet("Keep it on a computer or another device. A backup on this phone is lost with the phone.")
        HorizontalDivider()
        RestoreSection(m)
        Spacer(Modifier.height(24.dp))
    }
}

/** Also on the first screen, for a new phone that has no vault yet. */
@Composable
fun RestoreSection(m: AppViewModel) {
    // After a file has been looked at, the page was replaced by a progress bar and has gone back to the top. The answer is down here.
    val here = remember { BringIntoViewRequester() }
    val p = m.picked
    LaunchedEffect(p, m.long == null) { if (m.long == null && (p?.info != null || p?.problem != null)) { withFrameNanos {}; here.bringIntoView() } }
    Column(Modifier.bringIntoViewRequester(here), Arrangement.spacedBy(12.dp)) { RestoreParts(m) }
}
@Composable
private fun ColumnScope.RestoreParts(m: AppViewModel) {
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) m.pickBackup(it) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) m.restorePicked(it) }
    if (showProgress(m)) return
    Text("Restore a backup", style = MaterialTheme.typography.titleMedium)
    val p = m.picked
    val info = p?.info
    when {
        p == null -> {
            Quiet("Makes a new vault from a backup file. A vault you already have is not changed.")
            OutlinedButton({ file.launch(arrayOf("*/*")) }) { Text("Choose a backup file") }
        }
        info == null -> {
            var pass by remember(p.uri) { mutableStateOf("") }
            if (p.sealed) {
                // The page was replaced by a progress bar meanwhile, so it has gone back to the top.
                val here = remember { BringIntoViewRequester() }
                LaunchedEffect(p) { if (p.problem != null) { withFrameNanos {}; here.bringIntoView() } }
                Column(Modifier.bringIntoViewRequester(here), Arrangement.spacedBy(12.dp)) {
                    Passphrase(pass, { pass = it }, "Passphrase of this backup", false, p.problem)
                    Button({ m.checkPicked(pass) }, enabled = pass.isNotEmpty()) { Text("Open backup") }
                }
            } else Text(p.problem ?: "This file could not be used.", color = MaterialTheme.colorScheme.error)
            TextButton(m::forgetPicked) { Text("Choose another file") }
        }
        else -> {
            Contents(info)
            Text("Every file in it was checked. Now choose a folder for the new vault, such as Documents.")
            p.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button({ folder.launch(null) }) { Text("Choose folder and restore") }
            TextButton(m::forgetPicked) { Text("Cancel") }
        }
    }
}

// ---- private notes ----

@Composable
fun PrivateNotes(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val notes = s.privateNotes
    if (notes == null) return Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
        m.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) }
        if (s.hasPrivate) {
            var pass by remember { mutableStateOf("") }
            Passphrase(pass, { pass = it }, "Passphrase", false)
            Button({ m.unlockPrivate(pass) }, enabled = pass.isNotEmpty() && m.busy == null) { Text("Unlock") }
        } else {
            var pass by remember { mutableStateOf<String?>(null) }
            Text("Private notes are encrypted in your vault with a passphrase, so a copy of the folder does not give them away.")
            Text("If you forget the passphrase, nobody can open them again. Write it down and keep it somewhere safe.")
            NewPassphrase { pass = it }
            Button({ pass?.let(m::createPrivate) }, enabled = pass != null && m.busy == null) { Text("Set passphrase") }
        }
    }
    var asking by remember { mutableStateOf<PrivateFile?>(null) }
    asking?.let { n ->
        AlertDialog({ asking = null }, title = { Text("Delete “${n.note.title}” for good?") }, text = { Text("The note is removed from your vault. This cannot be undone.") },
            confirmButton = { TextButton({ m.deleteForever(n); asking = null }) { Text("Delete for good") } }, dismissButton = { TextButton({ asking = null }) { Text("Keep") } })
    }
    var changing by rememberSaveable { mutableStateOf(false) }
    val (binned, live) = notes.partition { it.note.trashedAt != null }
    LazyColumn(modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 96.dp)) {
        if (live.isEmpty()) item { Quiet("No private notes yet.", Modifier.padding(16.dp)) }
        items(live, key = { it.path }) { n ->
            ListItem({ Text(n.note.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, Modifier.clickable { m.openPrivate(n) }, overlineContent = { Text(day(n.note.updated)) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background))
        }
        if (binned.isNotEmpty()) {
            item { Heading("Trash") }
            items(binned, key = { it.path }) { n ->
                ListItem({ Text(n.note.title) }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background))
                Row(Modifier.padding(horizontal = 8.dp)) { TextButton({ m.restore(n) }) { Text("Restore") }; TextButton({ asking = n }) { Text("Delete for good") } }
            }
        }
        items(s.privateProblems, key = { it.path }) { Quiet("${it.path}: ${it.reason}", Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        item {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                TextButton({ changing = !changing }) { Text(if (changing) "Keep the current passphrase" else "Change passphrase") }
                if (changing) {
                    var old by remember { mutableStateOf("") }
                    var new by remember { mutableStateOf<String?>(null) }
                    Passphrase(old, { old = it }, "Current passphrase", false)
                    NewPassphrase { new = it }
                    Button({ new?.let { n -> m.changePassphrase(old, n) { changing = false } } }, enabled = old.isNotEmpty() && new != null && m.busy == null) { Text("Change it") }
                }
            }
        }
    }
}

@Composable
fun PrivateEditor(m: AppViewModel, modifier: Modifier) {
    val d = m.draft as? PrivateDraft ?: return
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        val quietKeys = KeyboardOptions(KeyboardCapitalization.Sentences, autoCorrectEnabled = false)
        OutlinedTextField(d.title, { d.title = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("Title") }, keyboardOptions = quietKeys)
        OutlinedTextField(d.body, { d.body = it }, Modifier.fillMaxWidth().heightIn(min = 200.dp), label = { Text("Private note") }, keyboardOptions = quietKeys)
        Quiet("Encrypted and saved when you leave this screen.", Modifier.padding(bottom = 24.dp))
    }
}

// ---- sections ----

@Composable
fun Sections(m: AppViewModel, s: VaultState.Open, modifier: Modifier) = LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
    item { Quiet("Switched-off sections leave the menus and search. Nothing in them is deleted, and they come back as they were.", Modifier.padding(bottom = 8.dp)) }
    items(Capabilities.modules, key = { it.id }) { c ->
        Toggle(c.name, c.id !in s.off, "Reminders stop while this is off.".takeIf { c.id == "tasks" }) { m.setSection(c.id, it) }
    }
}
