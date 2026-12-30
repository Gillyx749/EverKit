package com.fileforge.app

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fileforge.core.*
import kotlinx.coroutines.*

@Composable fun Heading(t: String, sub: String? = null) = Column(Modifier.padding(top = 20.dp, bottom = 8.dp)) { Text(t, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() }); if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable private fun ToolRow(t: ToolSpec, fav: Boolean, onFav: (() -> Unit)?, open: () -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = open).background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(t.category.badge, Modifier.width(44.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(vertical = 6.dp).clearAndSetSemantics {}, MaterialTheme.colorScheme.onSecondaryContainer, fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 4.dp)) { Text(t.name, fontWeight = FontWeight.Medium); Text(t.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    if (onFav != null) TextButton(onFav, Modifier.semantics { contentDescription = if (fav) "Remove ${t.name} from favourites" else "Add ${t.name} to favourites" }) { Text(if (fav) "★" else "☆", fontSize = 18.sp) } }

@Composable fun MatchScreen(uris: List<Uri>, open: (ToolSpec) -> Unit) { val names by produceState<List<String>?>(null, uris) { value = withContext(Dispatchers.IO) { uris.map { Storage.info(it).first } } }; val n = names ?: return
    val l = remember(n) { Forge.forFiles(n).sortedBy { "*" in it.accepts } }; var q by remember { mutableStateOf("") }; val words = q.lowercase().split(' ').filter { it.isNotBlank() }
    LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { item { Heading(if (n.size == 1) n[0] else "${n.size} files", "${l.size} tools can use ${if (n.size == 1) "this file" else "these files"}"); if (l.size > 8) OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Search these tools") }, singleLine = true) }; items(l.filter { t -> words.all { it in "${t.name} ${t.description}".lowercase() } }, { it.id }) { ToolRow(it, false, null) { open(it) } } } }

@OptIn(ExperimentalLayoutApi::class)
@Composable fun ToolScreen(s: Open, queued: () -> Unit) {
    val t = s.spec; val files = remember { mutableStateListOf<Uri>().apply { addAll(s.uris) } }; val v = remember { mutableStateMapOf<String, String>().apply { putAll(t.defaults() + s.preset); t.params.filterIsInstance<LangP>().forEach { put(it.id, com.fileforge.ocr.Packs.last) } } }; val shapes = remember { mutableStateMapOf<Uri, String>() }; val snaps = t.params.any { it is ShapesP }; var camera by remember { mutableStateOf(s.camera) }
    var out by remember { mutableStateOf("") }; var adv by remember { mutableStateOf(false) }; var tried by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope(); val multi = t.batch || t.maxInputs > 1; val names = remember { mutableStateMapOf<Uri, Pair<String, Long>>() }
    LaunchedEffect(files.toList()) { files.filter { it !in names }.forEach { u -> names[u] = withContext(Dispatchers.IO) { Storage.info(u) } } }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files.addAll(it) }; val one = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) { files.clear(); files.add(it) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun values() = if (snaps) v + ("shapes" to files.joinToString("|") { shapes[it] ?: "auto" }) else v.toMap()
    if (camera) Scanner({ camera = false }) { files.addAll(it); camera = false }
    val bad = t.problems(v); val enough = files.size >= t.minInputs
    LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(t.description, Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
        if (t.accepts.isNotEmpty()) { items(files.size) { i -> val f = names[files[i]]; Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(f?.first ?: "…", maxLines = 1, overflow = TextOverflow.MiddleEllipsis); if (f != null && f.second >= 0) Text(bytes(f.second), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (i > 0) TextButton({ files.add(i - 1, files.removeAt(i)) }, Modifier.semantics { contentDescription = "Move ${f?.first} up" }) { Text("↑") }; TextButton({ files.removeAt(i) }, Modifier.semantics { contentDescription = "Remove ${f?.first}" }) { Text("✕") } } }
            if (snaps && hasCamera) item { Button({ camera = true }, Modifier.fillMaxWidth()) { Text(if (files.isEmpty()) "Scan with the camera" else "Scan more pages") } }
            item { OutlinedButton({ if (multi) many.launch(arrayOf("*/*")) else one.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text(if (files.isEmpty()) (if (multi) "Choose files" else "Choose file") else if (multi) "Add more" else "Change file") }
                if ("*" !in t.accepts) Text("Accepts ${t.accepts.joinToString(", ") { it.uppercase() }}" + if (t.batch) ". Several files run as separate jobs." else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) } }
        items(t.params.filter { !it.advanced || adv }, { it.id }) { p -> if (p is ShapesP) PagesField(files, shapes, v["mode"] ?: "color", v["shadows"] == "true") else ParamField(p, v[p.id].orEmpty(), if (tried) bad[p.id] else null, files.firstOrNull { u -> names[u]?.first?.let { n -> if (p is RangeP || p is RegionP) true else Names.ext(n) == "pdf" } == true }) { v[p.id] = it } }
        if (t.params.any { it.advanced }) item { TextButton({ adv = !adv }) { Text(if (adv) "Hide advanced options" else "Advanced options") } }
        item { OutlinedTextField(out, { out = it }, Modifier.fillMaxWidth(), label = { Text("Output name (optional)") }, singleLine = true); Text("Saved to ${if (Storage.outputTree == null) "Downloads/EverKit" else "your chosen folder"}. The original is never changed.", Modifier.padding(top = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
            Button({ tried = true; if (bad.any { b -> t.params.first { it.id == b.key }.advanced }) adv = true
                error = if (!enough) "Choose ${if (t.minInputs > 1) "at least ${t.minInputs} files" else "a file"} first." else bad.values.firstOrNull()
                if (error == null) { busy = true; if ((android.os.Build.VERSION.SDK_INT >= 33)) ask.launch(Manifest.permission.POST_NOTIFICATIONS); scope.launch { try { withContext(Dispatchers.IO) { Jobs.enqueue(t, files.toList(), values(), out); t.params.filterIsInstance<LangP>().forEach { com.fileforge.ocr.Packs.last = v[it.id]!! } }; queued() } catch (e: ToolException) { error = e.message } finally { busy = false } } } }, Modifier.fillMaxWidth().padding(top = 12.dp).height(52.dp), !busy) { Text(if (t.network) "Download" else "Start") } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ParamField(p: Param, v: String, error: String?, file: Uri?, set: (String) -> Unit) { val help = error ?: p.help.ifEmpty { null }
    @Composable fun hint() { if (help != null) Text(help, style = MaterialTheme.typography.bodySmall, color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
    when (p) {
        is BoolP -> Row(Modifier.fillMaxWidth().toggleableRow(v == "true") { set(it.toString()) }, verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(p.label); hint() }; Switch(v == "true", null) }
        is ChoiceP -> Column { Text(p.label, style = MaterialTheme.typography.labelLarge); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { p.options.forEach { (k, n) -> FilterChip(v == k, { set(k) }, { Text(n) }) } }; hint() }
        is NumP -> OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(p.label) }, isError = error != null, singleLine = true, supportingText = help?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = if (p.min < 0) KeyboardType.Text else KeyboardType.Decimal))
        is TextP -> OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(p.label) }, isError = error != null, minLines = p.lines, singleLine = p.lines == 1, supportingText = help?.let { { Text(it) } }, visualTransformation = if (p.secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None, keyboardOptions = if (p.secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default)
        is PagesP -> { var pick by remember { mutableStateOf(false) }; OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(p.label) }, isError = error != null, singleLine = true, supportingText = help?.let { { Text(it) } }, trailingIcon = { if (file != null) TextButton({ pick = true }) { Text("Pick") } }); if (pick && file != null) PagePicker(file, v, { pick = false }) { set(it); pick = false } }
        is RegionP -> { var pick by remember { mutableStateOf(false) }; Column { OutlinedButton({ pick = true }, Modifier.fillMaxWidth(), file != null) { val n = v.split('|').count { it.isNotBlank() }; Text(if (file == null) "${p.label}: choose a file first" else if (n == 0) "${p.label}: draw on the page" else "${p.label}: $n selected, tap to change") }; hint() }; if (pick && file != null) RegionPicker(file, v, p.multiple, { pick = false }) { set(it); pick = false } }
        is LangP -> LangField(p, v, error, set)
        is ShapesP -> Unit // drawn by the tool screen, which knows all the files
        is RangeP -> RangeField(p, v, error, file, set)
    } }
private fun Modifier.toggleableRow(on: Boolean, set: (Boolean) -> Unit) = toggleable(on, role = Role.Switch, onValueChange = set)

@Composable fun JobScreen(jobs: List<JobRow>, snack: SnackbarHostState, keep: (List<Uri>) -> Unit) { val scope = rememberCoroutineScope(); val c = LocalContext.current; var ask by remember { mutableStateOf(false) }
    fun launch(i: Intent) { try { c.startActivity(i) } catch (e: Exception) { scope.launch { snack.showSnackbar("No app on this device can open that file.") } } }
    if (ask) AlertDialog({ ask = false }, { TextButton({ ask = false; scope.launch { Forge.db.jobs().clear() } }) { Text("Clear") } }, dismissButton = { TextButton({ ask = false }) { Text("Keep") } }, title = { Text("Clear history?") }, text = { Text("Finished jobs are removed from this list. Your saved files are not deleted.") })
    LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Row(verticalAlignment = Alignment.CenterVertically) { Spacer(Modifier.weight(1f)); if (jobs.any { it.state.done }) TextButton({ ask = true }) { Text("Clear history") } }; if (jobs.isEmpty()) Text("Nothing yet. Jobs you start appear here, with their results.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(jobs, { it.id }) { j -> var more by remember { mutableStateOf(false) }; Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), Arrangement.spacedBy(6.dp)) {
            Row { Text(Forge.tool(j.tool)?.name ?: j.tool, Modifier.weight(1f), fontWeight = FontWeight.Medium); Text(when (j.state) { JobState.PENDING -> "Waiting"; JobState.RUNNING -> "Running"; JobState.COMPLETED -> "Done"; JobState.WARNINGS -> "Done, with notes"; JobState.FAILED -> "Failed"; JobState.CANCELLED -> "Cancelled"; JobState.INTERRUPTED -> "Interrupted" }, color = when (j.state) { JobState.FAILED, JobState.INTERRUPTED -> MaterialTheme.colorScheme.error; JobState.COMPLETED, JobState.WARNINGS -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurfaceVariant }, style = MaterialTheme.typography.labelLarge) }
            if (j.inputNames.isNotEmpty()) Text(if (j.inputNames.size == 1) j.inputNames[0] else "${j.inputNames[0]} and ${j.inputNames.size - 1} more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (j.state == JobState.RUNNING) { if (j.progress > 0) LinearProgressIndicator({ j.progress }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }; val m = j.error.ifEmpty { j.message }; if (m.isNotEmpty()) Text(m, style = MaterialTheme.typography.bodyMedium)
            if (j.outputNames.isNotEmpty()) Text((if (j.outputNames.size == 1) j.outputNames[0] else "${j.outputNames.size} files") + "  ·  ${bytes(j.outSize)}" + (if (j.inSize > 0) " (was ${bytes(j.inSize)})" else ""), style = MaterialTheme.typography.bodyMedium)
            if (j.state.done && j.finished > 0) Text(DateUtils.getRelativeTimeSpanString(j.finished).toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (!j.state.done) OutlinedButton({ scope.launch { Jobs.cancel(j.id) } }) { Text("Cancel") }
                if (j.outputs.isNotEmpty()) { val u = j.outputs.map(Uri::parse); var text by remember { mutableStateOf(false) }; if (text) TextSheet(u[0], j.outputNames[0]) { text = false }; if (u.size == 1 && Names.ext(j.outputNames[0]) == "txt") Button({ text = true }) { Text("View text") } else Button({ launch(Intent(Intent.ACTION_VIEW).setDataAndType(u[0], Storage.mime(j.outputNames[0])).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }) { Text(if (u.size > 1) "Open first" else "Open") }
                    OutlinedButton({ val i = (if (u.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, u[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(u))).setType(if (u.size == 1) Storage.mime(j.outputNames[0]) else "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); i.clipData = ClipData.newRawUri("", u[0]).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } }; launch(Intent.createChooser(i, null)) }) { Text("Share") }; OutlinedButton({ keep(u) }) { Text("Keep in vault") } }
                if (j.detail.isNotEmpty()) TextButton({ more = !more }) { Text(if (more) "Hide details" else "Details") } }
            if (more) androidx.compose.foundation.text.selection.SelectionContainer { Text(j.detail, fontFamily = FontFamily.Monospace, fontSize = 10.sp) } } } } }
}

@Composable fun MoreScreen(snack: SnackbarHostState) { val c = LocalContext.current; var tree by remember { mutableStateOf(Storage.outputTree) }; val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) { Storage.outputTree = it; tree = it } }
    LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { item { Text("The parts that do the work, and where results go.", Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
        items(Forge.engines.sortedBy { if (it.updater != null) 0 else if (it.id == "tesseract") 1 else 2 }, { it.id }) { EngineCard(it, snack) }
        item { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) { Text("Output folder", fontWeight = FontWeight.Medium); Text(tree?.lastPathSegment?.substringAfter(':')?.ifEmpty { "Storage root" } ?: "Downloads/EverKit"); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton({ pick.launch(null) }) { Text("Change") }; if (tree != null) TextButton({ Storage.outputTree = null; tree = null }) { Text("Use default") } } } } }
    }
}

/** Looks for the newest downloader and installs it, in one tap. A download that is not right is never put in use. */
@Composable fun DownloaderUpdate() { val scope = rememberCoroutineScope(); val u = remember { Forge.engines.firstNotNullOfOrNull { it.updater } } ?: return; val e = remember { Forge.engines.first { it.updater != null } }
    var n by remember { mutableIntStateOf(0) }; var note by rememberSaveable { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var p by remember { mutableFloatStateOf(0f) }
    val ver by produceState("…", n) { value = withContext(Dispatchers.IO) { runCatching { e.version() }.getOrElse { "not working" } } }
    fun go() { busy = true; p = 0f; note = "Looking for a newer version"; scope.launch { note = try { withContext(Dispatchers.IO) { val top = u.releases().firstOrNull(); val now = e.version()
        if (top == null) "No releases were found." else if (top.version == now) "You already have the newest version." else { u.install(top) { x, m -> p = x; note = m }; "Updated from $now to ${top.version}." } } } catch (x: CancellationException) { throw x } catch (x: Exception) { x.message ?: "The update failed. The version you had still works." }; busy = false; n++ } }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { Column(Modifier.padding(12.dp), Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("Downloader (yt-dlp)", fontWeight = FontWeight.Medium); Text(ver, style = MaterialTheme.typography.bodySmall) }; OutlinedButton({ go() }, enabled = !busy) { Text("Update to newest") } }
        if (busy) { if (p > 0) LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }; note?.let { Text(it, style = MaterialTheme.typography.bodySmall) } } } }

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun EngineCard(e: Engine, snack: SnackbarHostState) { val scope = rememberCoroutineScope(); var n by remember { mutableIntStateOf(0) }; var note by rememberSaveable { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var p by remember { mutableFloatStateOf(0f) }; var list by remember { mutableStateOf<List<Release>?>(null) }; var log by remember { mutableStateOf(false) }; var ch by remember { mutableStateOf(e.updater?.channel) }; var langs by remember { mutableStateOf(false) }; if (langs) Languages { langs = false }
    val ver by produceState("…", n) { value = withContext(Dispatchers.IO) { runCatching { e.version() }.getOrElse { "not working" } } }
    fun go(f: suspend () -> String) { busy = true; p = 0f; scope.launch { note = try { withContext(Dispatchers.IO) { f() } } catch (x: CancellationException) { throw x } catch (x: Exception) { x.message ?: "Failed" }; busy = false; n++ } }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) { Row { Text(e.name, Modifier.weight(1f), fontWeight = FontWeight.Medium); Text(ver) }; Text(e.about, style = MaterialTheme.typography.bodyMedium); Text("Licence: ${e.licence}\n${e.source}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val u = e.updater; if (u != null) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { u.channels.forEach { c -> FilterChip(ch == c, { u.channel = c; ch = c; list = null }, { Text(c.replaceFirstChar(Char::uppercase)) }) } }; Text("Last checked: ${if (u.lastCheck == 0L) "never" else DateUtils.getRelativeTimeSpanString(u.lastCheck)}" + (u.previous?.let { "\nPrevious version kept: $it" } ?: ""), style = MaterialTheme.typography.bodySmall) }
        if (busy) { if (p > 0) LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }; note?.let { Text(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (e.id == "tesseract") Button({ langs = true }) { Text("Languages") }; if (u != null) Button({ go { list = u.releases(); val top = list!!.firstOrNull(); if (top == null) "No releases were found." else if (top.version == ver) "You have the latest version." else "Version ${top.version} is available." } }, enabled = !busy) { Text("Check for update") }
            OutlinedButton({ go { e.health().let { (if (it.ok) "Working. " else "Problem: ") + it.detail } } }, enabled = !busy) { Text("Test") }; if (u?.previous != null) OutlinedButton({ go { u.rollback(); "Now using ${u.active}." } }, enabled = !busy) { Text("Roll back") }; if (u != null) { TextButton({ go { u.reset(); "Restored the version that came with the app." } }, enabled = !busy) { Text("Restore original") }; TextButton({ log = !log }) { Text("Update log") } } }
        list?.take(5)?.forEach { r -> Row(verticalAlignment = Alignment.CenterVertically) { Text(r.version, Modifier.weight(1f)); if (r.version == ver) Text("Installed") else TextButton({ go { u!!.install(r) { x, m -> p = x; note = m }; "Now using ${r.version}." } }, enabled = !busy) { Text("Install") } } }
        if (log && u != null) Text(u.log().ifEmpty { "No updates have been installed yet." }, fontFamily = FontFamily.Monospace, fontSize = 11.sp) } } }
