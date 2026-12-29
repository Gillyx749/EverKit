package app.everkit.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.everkit.core.Kind
import app.everkit.core.Mesh
import app.everkit.core.Money
import app.everkit.core.pathOf
import app.everkit.data.VaultState
import com.contentshq.Event
import com.contentshq.EventKind
import com.contentshq.Owner
import com.contentshq.ReportOptions
import java.time.LocalDate

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReportPage(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    LaunchedEffect(Unit) { m.loadOwner() }
    val saved = m.owner ?: return
    var kind by rememberSaveable { mutableStateOf(EventKind.INVENTORY) }; var title by rememberSaveable { mutableStateOf("") }; var reference by rememberSaveable { mutableStateOf("") }; var details by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable(saved) { mutableStateOf(saved.name) }; var address by rememberSaveable(saved) { mutableStateOf(saved.address) }; var contact by rememberSaveable(saved) { mutableStateOf(saved.contact) }
    var day by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }; var picking by remember { mutableStateOf(false) }; var room by rememberSaveable { mutableStateOf("") }
    var photos by rememberSaveable { mutableStateOf(true) }; var serials by rememberSaveable { mutableStateOf(true) }; var paid by rememberSaveable { mutableStateOf(false) }; var gaps by rememberSaveable { mutableStateOf(true) }
    fun top(parent: String?) = pathOf(parent, s.byId).substringBefore(" / ")
    val all = s.records.map { it.record }.filter { it.kind == Kind.ITEM && it.trashedAt == null }; val fits = all.filter { when (kind) { EventKind.INVENTORY -> true; EventKind.CLAIM -> !it.fields["damage"].isNullOrBlank() || !it.fields["outcome"].isNullOrBlank(); EventKind.MOVE -> !it.fields["box"].isNullOrBlank() } }
    val rooms = fits.map { top(it.parent) }.filter { it.isNotEmpty() }.distinct().sorted(); val items = fits.filter { room !in rooms || top(it.parent) == room }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
        Pick(EventKind.entries, kind, { it.label }) { kind = it }
        when (kind) { EventKind.INVENTORY -> Quiet("Everything you own, before anything happens."); EventKind.CLAIM -> Quiet("Items where you filled in what happened to them. Tap Damaged, lost or stolen on an item's page to add one."); EventKind.MOVE -> Quiet("Items with a moving box.") }
        if (rooms.size > 1) Pick(listOf("") + rooms, if (room in rooms) room else "", { it.ifEmpty { "Everywhere" } }) { room = it }
        Text(if (items.isEmpty()) "There is nothing to put in this report yet." else "${count(items.size, "entry", "entries")}, ${Money.show(items.sumOf { it.total ?: 0 })} to replace" + items.count { it.total == null }.let { if (it == 0) "" else ". $it without a price" })
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, placeholder = { Text(kind.label) }, singleLine = true)
        OutlinedTextField(reference, { reference = it }, Modifier.fillMaxWidth(), label = { Text("Claim or policy number") }, singleLine = true)
        Choice(when (kind) { EventKind.CLAIM -> "When it happened"; EventKind.MOVE -> "Moving on"; else -> "Date" }, date(LocalDate.parse(day)), { picking = true }, null) {}
        OutlinedTextField(details, { details = it }, Modifier.fillMaxWidth(), label = { Text("Anything else to say") })
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true); OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Address") }); OutlinedTextField(contact, { contact = it }, Modifier.fillMaxWidth(), label = { Text("Phone or email") }, singleLine = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(photos, { photos = !photos }, { Text("Photos") }); FilterChip(serials, { serials = !serials }, { Text("Serial numbers") }); FilterChip(paid, { paid = !paid }, { Text("What you paid") }); FilterChip(gaps, { gaps = !gaps }, { Text("What is still missing") })
        }
        Quiet("A photo is listed as a receipt, quote, price or damage if its file name has that word in it.")
        m.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) }
        Button({ m.makeReport(Event(kind = kind, name = title.trim().ifEmpty { kind.label }, reference = reference.trim(), date = LocalDate.parse(day), details = details.trim()), items, Owner(name.trim(), address.trim(), contact.trim()), ReportOptions(gaps, paid, serials, photos)) }, enabled = items.isNotEmpty() && m.busy == null) { Text("Make the PDF") }
        Quiet("The report has your name, address and what you own in it. It is saved in the Exports folder of your vault, and only you decide who gets it.", Modifier.padding(bottom = 24.dp))
    }
    if (picking) DateDialog(LocalDate.parse(day), { picking = false }) { day = it.toString() }
}

@Composable
internal fun BringInPage(m: AppViewModel, modifier: Modifier) {
    var from by rememberSaveable { mutableStateOf<Uri?>(null) }; var password by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) from = it }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
        Text("In ContentsHQ, make a backup and save it on this phone. Then choose that file here.")
        Quiet("Rooms become locations, and items keep their prices, photos and details. Each claim or move becomes a project linked to its items. Nothing you have here is changed, and the same item is not added twice.")
        OutlinedButton({ pick.launch(arrayOf("*/*")) }, enabled = m.busy == null) { Text(if (from == null) "Choose the backup" else "Choose another file") }
        if (from != null) {
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("The backup's password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Button({ m.bringIn(from!!, password) }, enabled = password.isNotEmpty() && m.busy == null) { Text("Bring it in") }
        }
        m.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) }
    }
}

@Composable
internal fun MeshPage(m: AppViewModel) {
    var unit by rememberSaveable { mutableDoubleStateOf(1.0) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) { unit = 1.0; m.openMesh(it) } }
    Text("Turn an STL, OBJ or 3MF file into one of the others, for 3D printing. Colours and textures are not kept.")
    Button({ pick.launch(arrayOf("*/*")) }, enabled = m.busy == null) { Text(if (m.mesh == null) "Choose a file" else "Choose another file") }
    m.busy?.let { LinearProgressIndicator(Modifier.fillMaxWidth()); Quiet(it) }
    val (name, mesh) = m.mesh ?: return
    val size = remember(mesh) { mesh.size }
    Text(name, style = MaterialTheme.typography.titleMedium)
    Text(size.joinToString(" × ") { "%,.1f".format(it * unit) } + " mm, %,d triangles".format(mesh.triangles))
    Quiet("STL and OBJ files do not say what their sizes are measured in. If this looks wrong, choose what the file was drawn in.")
    val units = listOf(1.0 to "mm", 10.0 to "cm", 25.4 to "inches", 1000.0 to "metres"); Pick(units, units.first { it.first == unit }, { it.second }) { unit = it.first }
    Text("Save as"); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Mesh.Type.entries.forEach { t -> OutlinedButton({ m.saveMesh(t, unit) }, enabled = m.busy == null) { Text(t.label) } } }
}
