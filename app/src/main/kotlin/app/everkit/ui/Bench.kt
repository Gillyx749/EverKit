package app.everkit.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.everkit.EverKitApp
import app.everkit.core.Block
import app.everkit.core.Coding
import app.everkit.core.Cron
import app.everkit.core.Csv
import app.everkit.core.Diff
import app.everkit.core.FileKind
import app.everkit.core.InputError
import app.everkit.core.JsonText
import app.everkit.core.LineTool
import app.everkit.core.RegexResult
import app.everkit.core.RegexTool
import app.everkit.core.Subnet
import app.everkit.core.Sums
import app.everkit.core.UnixTime
import app.everkit.core.countText
import app.everkit.data.PatternAsk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal val codeKeys = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false)
@Composable private fun mono() = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace)
@Composable internal fun Wrong(e: Throwable) = Text((e as? InputError)?.message ?: "This could not be worked out.", color = MaterialTheme.colorScheme.error)
@Composable internal fun Part(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

/** A box to type or paste into. What is in it lasts until EverKit closes, and is not in the vault. */
@Composable
internal fun Paper(m: AppViewModel, key: String, label: String, file: Boolean = true, start: String = "", named: (String) -> Unit = {}) {
    val c = LocalContext.current
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) m.readText(it, named) { t -> m.bench[key] = t } }
    val text = m.bench[key] ?: start
    if (text.length <= SHOWN) OutlinedTextField(text, { m.bench[key] = it }, Modifier.fillMaxWidth().heightIn(max = 260.dp), label = { Text(label) }, minLines = 3, keyboardOptions = codeKeys, textStyle = mono())
    else { Text(label); Quiet("%,d letters. That is too long to change here, but it is all used.".format(text.length)) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton({ m.bench[key] = c.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(c)?.toString().orEmpty() }) { Text("Paste") }
        if (file) TextButton({ open.launch(arrayOf("*/*")) }) { Text("Open a file") }
        if (text.isNotEmpty()) TextButton({ m.bench[key] = "" }) { Text("Clear") }
    }
}
private const val SHOWN = 20_000

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Outcome(m: AppViewModel, text: String, name: String, ending: String = "txt", preview: Boolean = true) {
    val c = LocalContext.current
    if (preview) SelectionContainer(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small)) { Text(text.take(5000), Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium) }
    if (preview && text.length > 5000) Quiet("Showing the start of %,d letters. Copy and save take all of it.".format(text.length))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ if (text.length > 200_000) m.message = "That is too long to copy. Save it as a file instead." else c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name, text)) }) { Text("Copy") }
        OutlinedButton({ m.newNote(name, "```\n$text\n```") }, enabled = text.length <= 200_000) { Text("Save to a note") }
        OutlinedButton({ m.saveText(name, ending, text) }) { Text("Save as a file") }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Pick(all: List<T>, now: T, name: (T) -> String, set: (T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { all.forEach { FilterChip(it == now, { set(it) }, { Text(name(it)) }) } }

@Composable
internal fun CodingPage(m: AppViewModel) {
    var coding by rememberSaveable { mutableStateOf(Coding.BASE64) }
    var back by rememberSaveable { mutableStateOf(false) }
    Paper(m, "coding", if (back) "To decode" else "Text to encode")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(!back, { back = false }, { Text("Encode") }); FilterChip(back, { back = true }, { Text("Decode") }) }
    Pick(Coding.entries, coding, { it.title }) { coding = it }
    Quiet(coding.about)
    val text = m.bench["coding"].orEmpty()
    if (text.isNotEmpty()) remember(text, coding, back) { runCatching { if (back) coding.decode(text) else coding.encode(text) } }.fold({ r ->
        Outcome(m, r, "${coding.title}, ${if (back) "decoded" else "encoded"}")
        TextButton({ m.bench["coding"] = r; back = !back }) { Text("Swap over") }
    }, { Wrong(it) })
    Quiet("Encoding is not a lock. Anyone can decode it.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextPage(m: AppViewModel) {
    val text = m.bench["text"].orEmpty()
    var before by remember { mutableStateOf<List<String>>(emptyList()) }
    fun set(t: String) { before = (before + text).takeLast(20); m.bench["text"] = t; m.toTop++ }
    Paper(m, "text", "Text")
    if (before.isNotEmpty()) TextButton({ m.bench["text"] = before.last(); before = before.dropLast(1) }) { Text("Undo") }
    if (text.isNotEmpty()) {
        val n = remember(text) { countText(text) }
        Text("${count(n.words, "word")}, ${count(n.lines, "line")}, ${count(n.letters, "letter")} with spaces, ${"%,d".format(n.noSpaces)} without")
        Quiet("${count(n.bytes, "byte")} as UTF-8")
    }
    Part("Change it")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { LineTool.entries.forEach { t -> OutlinedButton({ set(t.run(text)) }, enabled = text.isNotEmpty()) { Text(t.title) } } }
    var find by rememberSaveable { mutableStateOf("") }; var put by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(), label = { Text("Find") }, singleLine = true, keyboardOptions = codeKeys)
    OutlinedTextField(put, { put = it }, Modifier.fillMaxWidth(), label = { Text("Replace with") }, singleLine = true, keyboardOptions = codeKeys)
    val hits = remember(text, find) { if (find.isEmpty()) 0 else text.windowedSequence(find.length).count { it == find }.takeIf { find.length < 200 } ?: 0 }
    OutlinedButton({ set(text.replace(find, put)) }, enabled = hits > 0) { Text(if (find.isEmpty()) "Replace all" else "Replace all ($hits)") }
    if (text.isNotEmpty()) { HorizontalDivider(); Outcome(m, text, "Text") }
}

@Composable
internal fun ComparePage(m: AppViewModel) {
    var spaces by rememberSaveable { mutableStateOf(false) }
    Paper(m, "left", "Before"); Paper(m, "right", "After")
    FilterChip(spaces, { spaces = !spaces }, { Text("Ignore spaces at the ends") })
    val a = m.bench["left"].orEmpty(); val b = m.bench["right"].orEmpty()
    if (a.isEmpty() || b.isEmpty()) return
    val r by produceState<Result<List<app.everkit.core.DiffLine>>?>(null, a, b, spaces) { value = null; value = withContext(Dispatchers.Default) { runCatching { Diff.lines(a.lines(), b.lines()) { if (spaces) it.trim() else it.trimEnd('\r') } } } }
    r?.fold({ d ->
        val out = d.count { it.right == null }; val put = d.count { it.left == null }
        if (out + put == 0) { Text(if (a == b) "They are the same." else "They differ only in spaces or line endings."); return@fold }
        Text("${count(out, "line")} taken out, ${count(put, "line")} put in")
        val red = MaterialTheme.colorScheme.errorContainer; val green = MaterialTheme.colorScheme.primaryContainer
        val text = remember(d) { Diff.show(d) }
        val lines = remember(text) { text.lines() }
        Column(Modifier.fillMaxWidth()) { lines.take(500).forEach { l -> Text(l, Modifier.fillMaxWidth().background(if (l.startsWith("+")) green else if (l.startsWith("-")) red else MaterialTheme.colorScheme.background).padding(horizontal = 4.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } }
        if (lines.size > 500) Quiet("Showing the first 500 of ${lines.size} lines.")
        Outcome(m, text, "Comparison", "diff", preview = false)
    }, { Wrong(it) }) ?: LinearProgressIndicator(Modifier.fillMaxWidth())
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RegexPage(m: AppViewModel) {
    val app = LocalContext.current.applicationContext as EverKitApp
    var pattern by rememberSaveable { mutableStateOf("(\\w+)@(\\w+)\\.com") }; var change by rememberSaveable { mutableStateOf("") }
    var ignore by rememberSaveable { mutableStateOf(true) }; var lines by rememberSaveable { mutableStateOf(true) }; var dots by rememberSaveable { mutableStateOf(false) }; var replace by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(pattern, { pattern = it }, Modifier.fillMaxWidth(), label = { Text("Pattern") }, keyboardOptions = codeKeys, textStyle = mono())
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(ignore, { ignore = !ignore }, { Text("Ignore capitals") }); FilterChip(lines, { lines = !lines }, { Text("^ and $ at each line") }); FilterChip(dots, { dots = !dots }, { Text("Dot takes new lines") }); FilterChip(replace, { replace = !replace }, { Text("Replace") })
    }
    if (replace) OutlinedTextField(change, { change = it }, Modifier.fillMaxWidth(), label = { Text("Replace with, \$1 for the first group") }, keyboardOptions = codeKeys, textStyle = mono())
    Paper(m, "regex", "Try it on", start = SAMPLE)
    val text = m.bench["regex"] ?: SAMPLE
    val ask = PatternAsk(pattern, ignore, lines, dots, text, change.takeIf { replace })
    // Each answer is kept with its question, so that an old one is never drawn over new text.
    val r by produceState<Pair<PatternAsk, Result<RegexResult>>?>(null, ask) { if (pattern.isEmpty()) { value = null; return@produceState }; delay(350); value = ask to runCatching { app.patterns(ask) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it } }
    if (pattern.isEmpty()) return
    val now = r?.takeIf { it.first == ask }?.second
    if (now == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    now.fold({ x ->
        Text(if (x.matches.isEmpty()) "No match" else count(x.matches.size, "match", "matches") + if (x.more) ", and more" else "", style = MaterialTheme.typography.titleMedium)
        val shade = MaterialTheme.colorScheme.primaryContainer
        if (x.matches.isNotEmpty()) Text(buildAnnotatedString {
            var at = 0; val end = minOf(text.length, 5000)
            for (f in x.matches) { if (f.start >= end) break; if (f.start > at) append(text, at, f.start); withStyle(SpanStyle(background = shade)) { append(text, f.start, minOf(f.end, end)) }; at = maxOf(at, minOf(f.end, end)) }
            if (at < end) append(text, at, end)
        }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
        x.matches.take(50).forEachIndexed { i, f -> if (f.groups.isNotEmpty()) Quiet("${i + 1}. ${f.text}: " + f.groups.mapIndexed { g, t -> "\$${g + 1} = ${t ?: "nothing"}" }.joinToString(", ")) }
        x.replaced?.let { Part("After replacing"); Outcome(m, it, "Replaced text") }
    }, { Wrong(it) })
    Quiet("Uses the kind of pattern that Android and Java have. Others differ in small ways.")
}
private const val SAMPLE = "Write to ann@example.com\nor bob@example.com."

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JsonPage(m: AppViewModel) {
    val kinds = listOf("Lay out", "Make small", "To a table", "From a table")
    var what by rememberSaveable { mutableStateOf(kinds[0]) }
    var numbers by rememberSaveable { mutableStateOf(true) }
    Pick(kinds, what, { it }) { what = it }
    val table = what == kinds[3]
    Paper(m, if (table) "csv" else "json", if (table) "CSV, with names in the first row" else "JSON")
    if (table) FilterChip(numbers, { numbers = !numbers }, { Text("Numbers as numbers") })
    val text = m.bench[if (table) "csv" else "json"].orEmpty()
    if (text.isBlank()) { Quiet(if (table) "Commas, semicolons, tabs and | are all understood. Codes such as 007 stay text, so that no zeros are lost." else "Faults are shown with their line. Nothing is changed but the layout."); return }
    val r by produceState<Result<Triple<String, List<String>, List<List<String>>?>>?>(null, text, what, numbers) {
        value = null
        value = withContext(Dispatchers.Default) { runCatching { when (what) {
            kinds[2] -> Csv.fromJson(text).let { Triple(it, emptyList(), Csv.read(it, ',')) }
            kinds[3] -> Triple(Csv.toJson(text, numbers), emptyList(), Csv.read(text))
            else -> JsonText(text).let { Triple(if (what == kinds[0]) it.pretty() else it.small(), it.repeats.toList(), null) }
        } } }
    }
    r?.fold({ (out, repeats, rows) ->
        Text("No faults found.", color = MaterialTheme.colorScheme.primary)
        if (repeats.isNotEmpty()) Text("Used twice in the same object: ${repeats.joinToString(", ")}. Most programs keep only the last.", color = MaterialTheme.colorScheme.error)
        if (rows != null && rows.size > 1 && rows[0].size <= 30) { val w = rows[0].size; TableView(Block.Table(rows[0].map { it.take(60) }, rows.drop(1).take(30).map { x -> List(w) { x.getOrElse(it) { "" }.take(60) } })); if (rows.size > 31) Quiet("Showing 30 of ${rows.size - 1} rows.") }
        Outcome(m, out, if (what == kinds[2]) "Table" else "Data", if (what == kinds[2]) "csv" else "json")
    }, { Wrong(it) }) ?: LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
internal fun HashPage(m: AppViewModel) {
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) m.checkFile(it) }
    if (showProgress(m)) return
    Button({ file.launch(arrayOf("*/*")) }) { Text("Choose a file") }
    val done = m.checked
    if (done == null) Paper(m, "hash", "Or type some text", file = false)
    val text = m.bench["hash"].orEmpty()
    val (name, s) = done ?: if (text.isEmpty()) { Quiet("The file is only read. It is not copied into your vault."); return } else "This text" to remember(text) { Sums.of(text.toByteArray().inputStream()) }
    Part(name); Quiet(size(s.bytes) + " (${"%,d".format(s.bytes)} bytes)")
    if (done != null) {
        Text(FileKind.of(s.head) ?: "Not a kind of file EverKit knows.")
        FileKind.mismatch(s.head, name)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    val wanted = m.bench["sum"].orEmpty()
    OutlinedTextField(wanted, { m.bench["sum"] = it }, Modifier.fillMaxWidth(), label = { Text("Checksum it should have") }, keyboardOptions = codeKeys, textStyle = mono())
    if (wanted.isNotBlank()) s.matching(wanted).let { k -> if (k != null) Text("It matches the $k.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium) else Text("It does not match any of these. The file is different, or that is not its checksum.", color = MaterialTheme.colorScheme.error) }
    val lines = s.list.joinToString("\n") { (k, v) -> "$k  $v" }
    Outcome(m, lines, "Checksums of $name")
    Quiet("CRC-32, MD5 and SHA-1 catch damage, but files can be made to fool them. Trust SHA-256 or SHA-512 against tampering.")
    if (s.bytes > 0) {
        Part("First bytes")
        SelectionContainer { Text(s.head.take(64).chunked(8).withIndex().joinToString("\n") { (i, b) -> "%04x  ".format(i * 8) + b.joinToString(" ") { "%02x".format(it) }.padEnd(25) + b.map { if (it in 32..126) it.toInt().toChar() else '.' }.joinToString("") }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        Quiet("Randomness: %.2f of 8 bits a byte. Packed or encrypted files are close to 8.".format(s.entropy))
    }
    if (done != null) TextButton({ m.checked = null }) { Text("Finish with this file") }
}

@Composable
internal fun IdPage(m: AppViewModel) {
    var many by rememberSaveable { mutableStateOf(1) }
    var list by rememberSaveable { mutableStateOf(listOf(UUID.randomUUID().toString())) }
    fun make(n: Int) { many = n; list = List(n) { UUID.randomUUID().toString() } }
    Pick(listOf(1, 5, 20, 100), many, { "$it" }) { make(it) }
    Button({ make(many) }) { Text("Make new ones") }
    Outcome(m, list.joinToString("\n"), "Unique IDs")
    Quiet("Random UUIDs (version 4). The chance of the same one twice is too small to matter.")
}

@Composable
internal fun UnixPage(m: AppViewModel) {
    val zone = ZoneId.systemDefault()
    var text by rememberSaveable { mutableStateOf("${System.currentTimeMillis() / 1000}") }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("A count, or a date and time") }, singleLine = true, keyboardOptions = codeKeys)
    OutlinedButton({ text = "${System.currentTimeMillis() / 1000}" }) { Text("Now") }
    remember(text) { runCatching { UnixTime.show(UnixTime.read(text, zone), zone) } }.fold({ l ->
        Facts(l); val t = l.joinToString("\n") { (k, v) -> "- $k: $v" }; Keep(t) { m.newNote("Computer time", t) }
    }, { Wrong(it) })
    Quiet("Computers count seconds, or thousandths of one, from the start of 1970 in UTC. A date without a zone is taken as the time here, ${zone.id}.")
}
@Composable private fun Facts(l: List<Pair<String, String>>) = SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { l.forEach { (k, v) -> Row { Quiet(k, Modifier.width(132.dp)); Text(v, Modifier.weight(1f)) } } } }

@Composable
internal fun CronPage(m: AppViewModel) {
    var text by rememberSaveable { mutableStateOf("30 6 * * 1-5") }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Minute, hour, day, month, weekday") }, singleLine = true, keyboardOptions = codeKeys, textStyle = mono())
    Pick(listOf("*/15 * * * *", "0 * * * *", "0 2 * * *", "0 2 * * 0", "0 2 1 * *"), text, { when (it) { "*/15 * * * *" -> "Every 15 minutes"; "0 * * * *" -> "Hourly"; "0 2 * * *" -> "Nightly"; "0 2 * * 0" -> "Weekly"; else -> "Monthly" } }) { text = it }
    remember(text) { runCatching { Cron(text).let { it.describe() to it.next(LocalDateTime.now(), 5) } } }.fold({ (says, next) ->
        Text(says, style = MaterialTheme.typography.titleMedium)
        Part("Next times")
        if (next.isEmpty()) Text("Never. There is no such date.", color = MaterialTheme.colorScheme.error)
        next.forEach { Text(it.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm"))) }
        val t = "`$text`\n\n$says"; Keep(t) { m.newNote("Cron: $says".trimEnd('.'), t) }
    }, { Wrong(it) })
    Quiet("* is every, */5 is every fifth, 1-5 is a range and 1,15 a list. If a day and a weekday are both given, either one is enough. Times follow the computer that runs it, and can be skipped or doubled when its clock changes for summer.")
}

@Composable
internal fun SubnetPage(m: AppViewModel) {
    var text by rememberSaveable { mutableStateOf("192.168.1.10/24") }
    var needs by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Address and size, or address and mask") }, singleLine = true, keyboardOptions = codeKeys)
    val net = remember(text) { runCatching { Subnet.of(text) } }
    net.fold({ n ->
        val l = n.facts(); Facts(l)
        val t = l.joinToString("\n") { (k, v) -> "- $k: $v" }; Keep(t) { m.newNote("Network ${n.network}", t) }
        if (!n.six && n.prefix <= 30) {
            HorizontalDivider(); Part("Split it up")
            OutlinedTextField(needs, { needs = it }, Modifier.fillMaxWidth(), label = { Text("One on each line, with how many devices") }, placeholder = { Text("Office 100\nPhones 20") }, minLines = 2, keyboardOptions = codeKeys)
            if (needs.isNotBlank()) runCatching {
                n.plan(needs.lines().filter { it.isNotBlank() }.map { w -> val k = w.trim().substringAfterLast(' ').toLongOrNull(); if (k == null || ' ' !in w.trim()) throw InputError("“${w.trim()}” needs a number at the end."); w.trim().substringBeforeLast(' ').trim() to k })
            }.fold({ p ->
                TableView(Block.Table(listOf("For", "Network", "Room"), p.map { (k, s) -> listOf(k, s.network, "%,d".format(s.room())) }))
                val plan = "| For | Network | Room |\n|---|---|---|\n" + p.joinToString("\n") { (k, s) -> "| $k | ${s.network} | ${s.room()} |" }; Keep(plan) { m.newNote("Plan for ${n.network}", plan) }
            }, { Wrong(it) })
        }
    }, { Wrong(it) })
}
