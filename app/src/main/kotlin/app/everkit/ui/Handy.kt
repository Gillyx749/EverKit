package app.everkit.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.Settings
import android.util.Size
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.everkit.core.BigDay
import app.everkit.core.CodeKind
import app.everkit.core.CodeShape
import app.everkit.core.Codes
import app.everkit.core.IntervalPlan
import app.everkit.core.Reading
import app.everkit.data.Pictures
import app.everkit.data.Tags
import app.everkit.data.Timers
import app.everkit.data.VaultState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

private fun copy(c: Context, text: String, secret: Boolean = false) = c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("EverKit", text).apply {
    // Asks Android not to show a password in the bubble that appears after copying.
    if (secret) description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
})
private fun start(c: Context, i: Intent, m: AppViewModel, nobody: String) = try { c.startActivity(i) } catch (e: ActivityNotFoundException) { m.message = nobody }
@Composable private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

// ---- torch ----

@Composable
internal fun TorchPage(m: AppViewModel) {
    val torch = m.torch
    if (!torch.present) { Text("This phone has no light that EverKit can switch on."); return }
    val on by torch.on.collectAsStateWithLifecycle()
    Button({ if (!torch.set(!on)) m.message = "The light is busy. Close the camera and try again." }, Modifier.fillMaxWidth().heightIn(min = 120.dp)) { Text(if (on) "Turn off" else "Turn on", style = MaterialTheme.typography.headlineMedium) }
    Quiet("The light stays on when you leave this page or turn the screen off.")
}

// ---- reading codes ----

@Composable
internal fun ReaderPage(m: AppViewModel, s: VaultState.Open) {
    val c = LocalContext.current
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) m.readPicture(it) }
    var allowed by remember { mutableStateOf(hasCamera(c)) }
    var refused by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { allowed = hasCamera(c); onPauseOrDispose {} }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; refused = !it }
    val r = m.reading
    if (r != null) {
        ReadingCard(m, s, r)
        Button({ m.reading = null }) { Text("Read another") }
        return
    }
    if (allowed) Scanner(m) else {
        Text("EverKit needs the camera to see a code. Pictures are looked at on this phone and are not kept.")
        Button({ ask.launch(Manifest.permission.CAMERA) }) { Text("Allow the camera") }
        if (refused) {
            Quiet("If Android does not ask, turn the camera on for EverKit in Android's settings.")
            OutlinedButton({ start(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")), m, "Android's settings could not be opened.") }) { Text("Open settings") }
        }
    }
    OutlinedButton({ picture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = m.busy == null) { Text(m.busy ?: "Read from a picture") }
    Quiet("Reads QR, Data Matrix, Aztec and PDF417 codes, and the usual shop and warehouse barcodes. Nothing is opened until you say so, except EverKit's own labels.")
}

@Composable
private fun Scanner(m: AppViewModel) {
    val c = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var light by remember { mutableStateOf(false) }
    val controller = remember {
        LifecycleCameraController(c).apply {
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            imageAnalysisResolutionSelector = ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
        }
    }
    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val screen = Handler(Looper.getMainLooper())
        var frame = 0
        var done = false
        controller.setImageAnalysisAnalyzer(worker) { image ->
            val r = image.use {
                if (done) return@setImageAnalysisAnalyzer
                val p = it.planes[0]
                val grey = ByteArray(p.buffer.remaining()).also(p.buffer::get)
                // Most pictures get a quick look, and every third a careful one.
                Codes.read(grey, it.width, it.height, p.rowStride, hard = frame++ % 3 == 2)
            }
            if (r != null) screen.post { if (!done) { done = true; m.found(r) } }
        }
        controller.bindToLifecycle(owner)
        onDispose { done = true; controller.clearImageAnalysisAnalyzer(); controller.unbind(); worker.shutdown() }
    }
    AndroidView({ PreviewView(it).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; this.controller = controller } }, Modifier.fillMaxWidth().aspectRatio(3f / 4f).clipToBounds())
    val torch by controller.torchState.let { live -> produceState(live.value, live) { val o = androidx.lifecycle.Observer<Int> { value = it }; live.observe(owner, o); awaitDispose { live.removeObserver(o) } } }
    light = torch == TorchState.ON
    OutlinedButton({ controller.enableTorch(!light) }) { Text(if (light) "Light off" else "Light on") }
    Quiet("Hold the code inside the picture. Pinch to zoom in on a small one, and tap to focus.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadingCard(m: AppViewModel, s: VaultState.Open, r: Reading) {
    val c = LocalContext.current
    var showSecret by remember(r) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Text(r.kind.title, style = MaterialTheme.typography.titleMedium)
            r.shape?.let { Quiet(it) }
            SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { r.lines.forEach { (k, v) -> Column { Quiet(k); Text(v) } } } }
            r.secret?.let { p ->
                Column { Quiet("Password"); Text(if (showSecret) p else "••••••••") }
                Row { TextButton({ showSecret = !showSecret }) { Text(if (showSecret) "Hide password" else "Show password") }; TextButton({ copy(c, p, secret = true); m.message = "Password copied." }) { Text("Copy password") } }
            }
            // A label from another vault, held to this phone.
            Codes.itemIn(r.text)?.let { id -> Button({ m.openItem(id) }) { Text("Open the item") } }
            r.open?.let { u ->
                val (label, action) = when (r.kind) { CodeKind.PHONE -> "Open the dialler" to Intent.ACTION_DIAL; CodeKind.EMAIL -> "Write an email" to Intent.ACTION_SENDTO; CodeKind.SMS -> "Write a message" to Intent.ACTION_SENDTO; CodeKind.PLACE -> "Open a map" to Intent.ACTION_VIEW; else -> "Open in browser" to Intent.ACTION_VIEW }
                if (u.startsWith("http://", true)) Quiet("This address is not encrypted, so others on the network could see or change the page.")
                Button({ start(c, Intent(action, Uri.parse(u)), m, "No app on this phone can open this.") }) { Text(label) }
            }
            if (r.kind == CodeKind.WIFI) OutlinedButton({ start(c, Intent(Settings.ACTION_WIFI_SETTINGS), m, "Wi-Fi settings could not be opened.") }) { Text("Open Wi-Fi settings") }
            val coded = s.records.filter { it.record.trashedAt == null && (it.record.fields["barcode"] == r.text || it.record.fields["serial"] == r.text) && it.record.kind.section !in s.off }
            coded.forEach { f -> Text("${f.record.kind.label}: ${f.record.title}", Modifier.fillMaxWidth().clickable { m.openItem(f.record.id) }.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.primary) }
            if (coded.isEmpty() && (r.kind == CodeKind.PRODUCT || r.kind == CodeKind.TEXT) && r.text.length in 1..80 && "inventory" !in s.off) OutlinedButton({ m.newItemWith(r.text) }) { Text("New inventory item with this code") }
            if (r.text.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ copy(c, r.text, secret = r.secret != null); m.message = "Copied." }) { Text("Copy") }
                // A password would sit in an ordinary file, so it is left out of the note.
                OutlinedButton({ m.newNote(r.lines.firstOrNull()?.second?.take(60) ?: r.kind.title, r.lines.joinToString("\n") { (k, v) -> "- $k: $v" }) }) { Text("Save to a note") }
                OutlinedButton({ m.writeTag(r.text) }) { Text("Copy to an NFC tag") }
            }
        }
    }
}

// ---- making codes ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MakerPage(m: AppViewModel) {
    val c = LocalContext.current
    val item = m.label
    var what by rememberSaveable { mutableStateOf("text") }
    var shape by rememberSaveable { mutableStateOf(CodeShape.QR) }
    var text by rememberSaveable { mutableStateOf("") }
    var caption by rememberSaveable(item?.first) { mutableStateOf(item?.second.orEmpty()) }
    var ssid by rememberSaveable { mutableStateOf("") }; var password by remember { mutableStateOf("") }; var hidden by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }; var phone by rememberSaveable { mutableStateOf("") }; var email by rememberSaveable { mutableStateOf("") }; var company by rememberSaveable { mutableStateOf("") }
    if (item != null) Text("This label opens “${item.second}” in EverKit.")
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("text" to "Text or link", "wifi" to "Wi-Fi", "contact" to "Contact").forEach { (k, l) -> FilterChip(what == k, { what = k }, { Text(l) }) } }
    val free = item == null && what == "text"
    if (item == null) when (what) {
        "text" -> OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Text or link") }, supportingText = { Text(shape.hint) })
        "wifi" -> {
            OutlinedTextField(ssid, { ssid = it }, Modifier.fillMaxWidth(), label = { Text("Network name") }, singleLine = true)
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password, or empty if there is none") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(hidden, { hidden = it }); Text("Hidden network") }
            Quiet("Anyone who sees this code can read the password.")
        }
        else -> {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
            OutlinedTextField(phone, { phone = it }, Modifier.fillMaxWidth(), label = { Text("Phone") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(company, { company = it }, Modifier.fillMaxWidth(), label = { Text("Company") }, singleLine = true)
        }
    }
    if (free) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { CodeShape.entries.forEach { FilterChip(shape == it, { shape = it }, { Text(it.title) }) } }
    OutlinedTextField(caption, { caption = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("Words underneath, if you want any") }, singleLine = true, keyboardOptions = sentences)
    val content = when { item != null -> Codes.link(item.first); what == "text" -> text; what == "wifi" -> if (ssid.isEmpty()) "" else Codes.wifi(ssid, password, hidden); else -> if (name.isBlank()) "" else Codes.contact(name, phone, email, company) }
    val shown = if (free) shape else CodeShape.QR
    val made by produceState<Result<Bitmap>?>(null, content, shown, caption) {
        if (content.isEmpty()) { value = null; return@produceState }
        delay(150) // lets quick typing finish
        value = withContext(Dispatchers.Default) { runCatching { Pictures.draw(Codes.make(content, shown), caption) } }
    }
    made?.onFailure { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) }
    made?.onSuccess { b ->
        Image(b.asImageBitmap(), "The code", Modifier.fillMaxWidth().widthIn(max = 360.dp).heightIn(max = 360.dp))
        fun png() = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                val f = File(c.cacheDir, "camera").apply { mkdirs() }.let { File(it, "code.png") }.apply { writeBytes(png()) }
                val uri = cameraUri(c, f)
                start(c, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).apply { clipData = ClipData.newRawUri("Code", uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null), m, "Nothing on this phone can take a picture.")
            }) { Text("Share or print") }
            OutlinedButton({ m.savePicture("Code ${caption.ifBlank { shown.title }}", png()) }) { Text("Save in vault") }
            if (!shown.striped) OutlinedButton({ m.writeTag(content) }) { Text("Put on an NFC tag") }
        }
        Quiet("Checked: EverKit read this code back and it matches." + if (item != null) " The label holds only the item's ID, so renaming the item does not matter. It opens on any phone that has EverKit and this vault." else "")
    }
}

// ---- NFC ----

@Composable
internal fun NfcPage(m: AppViewModel) {
    val c = LocalContext.current
    val activity = LocalActivity.current
    val nfc = remember { NfcAdapter.getDefaultAdapter(c) }
    if (nfc == null) { Text("This phone has no NFC."); return }
    var on by remember { mutableStateOf(nfc.isEnabled) }
    var found by remember { mutableStateOf<Tags.Found?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableStateOf(false) }
    /** Set once the user has agreed to lose what is on a tag. */
    var replace by remember(m.toWrite) { mutableStateOf(false) }
    var occupied by remember(m.toWrite) { mutableStateOf(false) }
    val now = rememberUpdatedState(m.toWrite to replace)
    LifecycleResumeEffect(activity) {
        on = nfc.isEnabled
        val screen = Handler(Looper.getMainLooper())
        if (on && activity != null) nfc.enableReaderMode(activity, { tag ->
            val (text, ok) = now.value
            val result = runCatching {
                val before = Tags.read(tag)
                if (text != null && (ok || before.readings.isEmpty())) { Tags.write(tag, text); Tags.read(tag) to true } else before to false
            }
            screen.post {
                result.onSuccess { (f, wrote) ->
                    found = f; wrong = false
                    occupied = text != null && !wrote
                    if (wrote) { m.toWrite = null; said = "Written and checked." } else said = null
                }.onFailure { wrong = true; said = (it as? Tags.Refused)?.message ?: "The tag moved away too soon. Hold it still against the back of the phone." }
            }
        }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V, null)
        onPauseOrDispose { if (activity != null && !activity.isDestroyed) nfc.disableReaderMode(activity) }
    }
    if (!on) { Text("NFC is switched off."); Button({ start(c, Intent(Settings.ACTION_NFC_SETTINGS), m, "NFC settings could not be opened.") }) { Text("Open NFC settings") }; return }
    val text = m.toWrite
    if (text != null) Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Text(if (occupied && !replace) "This tag already holds something" else "Ready to write. Hold a tag to the back of the phone.", style = MaterialTheme.typography.titleMedium)
            val r = Codes.understand(text)
            Quiet(if (r.secret != null) "${r.lines.first().second}, with its password. Anyone who touches the tag can read it." else text)
            if (occupied && !replace) { found?.readings?.forEach { f -> f.lines.ifEmpty { listOf("Holds" to f.kind.title) }.forEach { (k, v) -> Text("$k: $v") } }; Button({ replace = true }) { Text("Replace what is on it") } }
            TextButton({ m.toWrite = null; occupied = false }) { Text("Do not write") }
        }
    } else Text("Hold a tag to the back of the phone.", style = MaterialTheme.typography.titleMedium)
    said?.let { Text(it, color = if (wrong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
    if (text == null) found?.let { f ->
        val s = m.vault.collectAsStateWithLifecycle().value as? VaultState.Open
        if (f.readings.isEmpty()) Text("Nothing readable is on this tag.")
        if (s != null) f.readings.forEach { ReadingCard(m, s, it) }
        Quiet(listOfNotNull(f.about, "Holds up to ${f.space} bytes".takeIf { f.space > 0 }, if (f.writable) "Can be written" else "Cannot be written").joinToString(". ") + ".")
    }
    if (text == null) {
        var typed by rememberSaveable { mutableStateOf("") }
        Title("Write a tag")
        OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("Text or link") })
        Button({ said = null; found = null; m.toWrite = typed }, enabled = typed.isNotBlank()) { Text("Write this") }
        Quiet("To make a tag that opens something in EverKit, open the item and tap Make a label.")
    }
}

// ---- snippets ----

@Composable
internal fun SnippetPage(m: AppViewModel, s: VaultState.Open) {
    val c = LocalContext.current
    var find by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ m.newSnippet() }) { Text("New snippet") }
        OutlinedButton({
            val clip = c.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 && it.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") != true }?.getItemAt(0)?.coerceToText(c)?.toString()
            if (clip.isNullOrBlank()) m.message = "The clipboard has no text that can be saved." else m.newSnippet(clip)
        }) { Text("Paste as a snippet") }
    }
    val all = s.notes.filter { it.path.startsWith(AppViewModel.SNIPPETS + "/") }.sortedBy { it.note.title.lowercase() }
    if (all.isEmpty()) { Quiet("Text you use often, ready to copy: an address, a command, a standard reply. Do not keep passwords here. Use private notes for those."); return }
    if (all.size > 6) OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(), label = { Text("Find") }, singleLine = true)
    all.filter { n -> n.note.title.contains(find.trim(), true) || n.note.body.contains(find.trim(), true) || n.note.tags.any { it.contains(find.trim(), true) } }.forEach { n ->
        Card(Modifier.fillMaxWidth().clickable { m.openItem(n.note.id) }) {
            Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(n.note.title, style = MaterialTheme.typography.titleSmall); Text(n.note.body, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                TextButton({ copy(c, n.note.body.trimEnd('\n')); m.message = "Copied." }) { Text("Copy") }
                TextButton({ start(c, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, n.note.body), null), m, "Nothing on this phone can take text.") }) { Text("Share") }
            }
        }
    }
}

// ---- intervals ----

@Composable
internal fun IntervalPage(m: AppViewModel) {
    val run by m.timers.round.collectAsStateWithLifecycle()
    val r = run
    if (r != null) {
        var now by remember { mutableLongStateOf(m.timers.now()) }
        LaunchedEffect(r) { now = m.timers.now(); while (r.startedAt > 0) { delay(200); now = m.timers.now() } }
        // Kept on, because these are usually watched from across a room.
        val window = LocalActivity.current?.window
        DisposableEffect(window) { window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }
        ReminderAccess()
        Quiet(r.plan.name)
        val at = r.at(now)
        Text(when { at == null -> "All done"; at.phase.work -> "Go"; at.phase.long -> "Long rest"; else -> "Rest" }, style = MaterialTheme.typography.headlineMedium, color = if (at?.phase?.work == false) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
        if (at != null) {
            Text(Timers.show(at.left), style = MaterialTheme.typography.displayLarge)
            Text("Round ${at.phase.round} of ${r.plan.rounds}")
            LinearProgressIndicator({ (r.elapsed(now).toFloat() / r.plan.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
            Quiet("${Timers.show(r.plan.total - r.elapsed(now))} left altogether")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r.startedAt > 0) Button(m.timers::roundPause) { Text("Pause") } else Button(m.timers::roundResume) { Text("Carry on") }
            OutlinedButton(m.timers::roundSkip) { Text("Skip") }
            OutlinedButton(m.timers::roundStop) { Text("Stop") }
        }
        Quiet("It sounds at each change, also when EverKit is closed.")
        return
    }
    Title("Ready made")
    IntervalPlan.presets.forEach { p ->
        Row(Modifier.fillMaxWidth().clickable { m.timers.begin(p) }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(p.name); Quiet("${count(p.rounds, "round")}, ${Timers.show(p.total)} altogether") }
            Text("Start", color = MaterialTheme.colorScheme.primary)
        }
    }
    HorizontalDivider()
    Title("Your own")
    var work by rememberSaveable { mutableStateOf("1:00") }; var rest by rememberSaveable { mutableStateOf("0:30") }; var rounds by rememberSaveable { mutableStateOf("5") }
    listOf(Triple("Go for, as minutes:seconds", work) { v: String -> work = v }, Triple("Rest for, as minutes:seconds", rest) { v: String -> rest = v }, Triple("Rounds", rounds) { v: String -> rounds = v }).forEach { (l, v, set) ->
        OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(l) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
    }
    val plan = seconds(work)?.takeIf { it > 0 }?.let { w -> seconds(rest)?.let { q -> rounds.trim().toIntOrNull()?.takeIf { it in 1..99 }?.let { n -> IntervalPlan("Your own", w, q, n) } } }
    Button({ m.timers.begin(plan!!) }, enabled = plan != null) { Text("Start") }
    Quiet(if (plan == null) "Type times like 1:30, or 45 for seconds, and up to 99 rounds." else "${Timers.show(plan.total)} altogether.")
}
/** 1:30 or 90. */
internal fun seconds(s: String): Int? {
    val p = s.trim().split(':', '.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    return when (p.size) { 1 -> p[0]; 2 -> if (p[1] < 60) p[0] * 60 + p[1] else null; else -> null }?.takeIf { it <= 24 * 3600 }
}

// ---- days until ----

private val full = DateTimeFormatter.ofPattern("EEE d MMM yyyy")

@Composable
internal fun DayRow(d: BigDay, today: LocalDate, end: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
    val n = d.days(today).toInt()
    Column(Modifier.weight(1f)) { Text(d.name); Quiet(d.next(today).format(full) + if (d.yearly) ", every year" else "") }
    Text(when { n == 0 -> "Today"; n > 0 -> count(n, "day"); else -> "${count(-n, "day")} ago" }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    end()
}

@Composable
internal fun DaysPage(m: AppViewModel, s: VaultState.Open) {
    val today = LocalDate.now()
    var name by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var yearly by rememberSaveable { mutableStateOf(false) }
    var pick by remember { mutableStateOf(false) }
    s.days.sortedWith(compareBy({ it.days(today) < 0 }, { kotlin.math.abs(it.days(today)) })).forEach { d ->
        DayRow(d, today) { IconButton({ m.setDays(s.days - d) }) { Icon(Icons.Filled.Clear, "Remove ${d.name}") } }
    }
    Title("Add a day")
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("What is it?") }, singleLine = true, keyboardOptions = sentences)
    Choice("Date", date?.format(full) ?: "Choose", { pick = true }, null) {}
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(yearly, { yearly = it }); Text("Comes round every year") }
    Button({ m.setDays(s.days + BigDay(name.trim(), date!!, yearly)); name = ""; date = null; yearly = false }, enabled = name.isNotBlank() && date != null) { Text("Add") }
    Quiet("The nearest three also show on the home page. For a reminder, make a to-do with a date.")
    if (pick) DateDialog(date, { pick = false }) { date = it }
}
