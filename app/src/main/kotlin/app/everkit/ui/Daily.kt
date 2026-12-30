package app.everkit.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.everkit.core.Habit
import app.everkit.core.Holidays
import app.everkit.core.ListFile
import app.everkit.core.Money
import app.everkit.core.OwnDay
import app.everkit.core.PayPer
import app.everkit.core.PublicHolidays
import app.everkit.core.Quantity
import app.everkit.core.Shift
import app.everkit.core.SKILL_LEVELS
import app.everkit.core.Skill
import app.everkit.core.TaxChoice
import app.everkit.core.TaxYear
import app.everkit.core.Work
import app.everkit.data.RecordService
import app.everkit.data.Timers
import app.everkit.data.VaultState
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.TemporalAdjusters
import java.util.UUID

private val dayText = DateTimeFormatter.ofPattern("EEE d MMM")
private val fullDay = DateTimeFormatter.ofPattern("EEE d MMM yyyy")
private fun clock(t: LocalTime) = t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
internal fun hms(s: Int) = "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
private fun hm(minutes: Int) = "${minutes / 60} h ${"%02d".format(minutes % 60)} min"
private val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)
private val WEEK = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
@Composable private fun Big(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)

// ---- shopping ----

@Composable
internal fun ShoppingPage(m: AppViewModel, s: VaultState.Open) {
    val c = LocalContext.current
    val list = s.lists[ListFile.SHOPPING]
    var text by rememberSaveable { mutableStateOf("") }
    fun add() { if (text.isNotBlank()) { val t = text; m.change(ListFile.SHOPPING) { it.add(t) }; text = "" } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it }, Modifier.weight(1f), label = { Text("Add something") }, keyboardOptions = sentences.copy(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { add() }, maxLines = 4)
        Button(::add, enabled = text.isNotBlank()) { Text("Add") }
    }
    if (list.items.isEmpty()) Quiet("Paste a list with one thing on each line to add them all at once.")
    Column {
        (list.items.filter { !it.got } + list.items.filter { it.got }).forEach { b ->
            Row(Modifier.fillMaxWidth().toggleable(b.got, role = Role.Checkbox) { m.change(ListFile.SHOPPING) { it.tick(b) } }.heightIn(min = 52.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Checkbox(b.got, null)
                Text(b.name, Modifier.weight(1f), textDecoration = if (b.got) TextDecoration.LineThrough else null, color = if (b.got) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                IconButton({ m.change(ListFile.SHOPPING) { it.copy(items = it.items - b) } }) { Icon(Icons.Filled.Clear, "Remove ${b.name}") }
            }
        }
    }
    val left = list.items.filter { !it.got }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (left.size < list.items.size) OutlinedButton({ m.change(ListFile.SHOPPING) { l -> l.copy(items = l.items.filter { !it.got }) } }) { Text("Clear ticked") }
        if (left.isNotEmpty()) OutlinedButton({ runCatching { c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, left.joinToString("\n") { it.name }), null)) } }) { Text("Share") }
    }
    if (list.items.isNotEmpty()) Quiet("Ticked things stay at the bottom, so you can put them back next time.")
}

// ---- habits ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HabitPage(m: AppViewModel, s: VaultState.Open) {
    val today = LocalDate.now()
    val all = s.lists[ListFile.HABITS].habits
    fun change(h: Habit) = m.change(ListFile.HABITS) { l -> l.copy(habits = l.habits.map { if (it.id == h.id) h else it }) }
    all.filter { !it.stopped }.forEach { h ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.name, style = MaterialTheme.typography.titleSmall)
                        Quiet(listOf(if (h.days.size == 7) "Every day" else h.days.sorted().joinToString(", ") { WEEK[it - 1] }, "${h.streak(today)} in a row", "${count(h.done.size, "time")} in all").joinToString(" · "))
                    }
                    TextButton({ change(h.copy(stopped = true)) }) { Text("Stop") }
                }
                // The last seven days, today at the right, so a day that was missed can still be ticked.
                Row(Modifier.fillMaxWidth()) {
                    (6L downTo 0L).map(today::minusDays).forEach { d ->
                        Column(Modifier.weight(1f).toggleable(d in h.done, role = Role.Checkbox) { m.change(ListFile.HABITS) { l -> l.copy(habits = l.habits.map { if (it.id == h.id) it.tick(d) else it }) } }
                            .semantics { contentDescription = "${h.name}, ${d.format(dayText)}" }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (d == today) "Today" else WEEK[d.dayOfWeek.value - 1], style = MaterialTheme.typography.labelSmall, maxLines = 1, color = if (h.due(d)) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                            Checkbox(d in h.done, null, Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
        }
    }
    Part("New habit")
    var name by rememberSaveable { mutableStateOf("") }
    var days by rememberSaveable { mutableStateOf((1..7).toList()) }
    OutlinedTextField(name, { name = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("What do you want to do?") }, keyboardOptions = sentences)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { WEEK.forEachIndexed { i, w -> FilterChip(i + 1 in days, { days = if (i + 1 in days) days - (i + 1) else days + (i + 1) }, { Text(w) }) } }
    Button({ val h = Habit(UUID.randomUUID().toString(), name.trim(), days.toSet()); m.change(ListFile.HABITS) { it.copy(habits = it.habits + h) }; name = ""; days = (1..7).toList() }, enabled = name.isNotBlank() && days.isNotEmpty()) { Text("Add") }
    Quiet("Days a habit is not meant for do not break a run. Today's habits also show on the home page.")
    val stopped = all.filter { it.stopped }
    if (stopped.isNotEmpty()) {
        Part("Stopped")
        stopped.forEach { h ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(h.name); Quiet("${count(h.done.size, "time")} in all") }
                TextButton({ change(h.copy(stopped = false)) }) { Text("Start again") }
                IconButton({ m.change(ListFile.HABITS) { l -> l.copy(habits = l.habits.filter { it.id != h.id }) } }) { Icon(Icons.Filled.Clear, "Delete ${h.name} and its history") }
            }
        }
    }
}

// ---- skills ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SkillPage(m: AppViewModel, s: VaultState.Open) {
    val today = LocalDate.now()
    val all = s.lists[ListFile.SKILLS].items
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    fun change(k: Skill) = m.change(ListFile.SKILLS) { l -> l.copy(items = l.items.map { if (it.id == k.id) k else it }) }
    all.sortedWith(compareBy({ it.level >= it.aim }, { it.name.lowercase() })).forEach { k ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.clickable { open = if (open == k.id) null else k.id }.padding(16.dp), Arrangement.spacedBy(6.dp)) {
                Text(k.name, style = MaterialTheme.typography.titleSmall)
                Quiet(SKILL_LEVELS[k.level.coerceIn(0, 5)] + if (k.level < k.aim) ". Aiming for: ${SKILL_LEVELS[k.aim.coerceIn(0, 5)].lowercase()}" else ". You are there.")
                LinearProgressIndicator({ if (k.aim <= 0) 1f else (k.level.toFloat() / k.aim).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), drawStopIndicator = {})
                if (k.next.isNotBlank() && open != k.id) Text("Next: ${k.next}")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Quiet(if (k.practised.isEmpty()) "Not practised yet" else "Practised ${k.recent(today)} of the last 30 days", Modifier.weight(1f))
                    CardChip(today in k.practised, "Practised today") { change(k.practise(today)) }
                }
                if (open == k.id) {
                    Text("Level now")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { SKILL_LEVELS.forEachIndexed { i, l -> CardChip(k.level == i, l) { change(k.copy(level = i)) } } }
                    Text("Aiming for")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { (1..5).forEach { i -> CardChip(k.aim == i, SKILL_LEVELS[i]) { change(k.copy(aim = i)) } } }
                    var next by remember { mutableStateOf(k.next) }
                    OutlinedTextField(next, { next = it }, Modifier.fillMaxWidth(), label = { Text("What to work on next") }, keyboardOptions = sentences)
                    var sure by remember { mutableStateOf(false) }
                    Row {
                        TextButton({ change(k.copy(next = next.trim())); open = null }) { Text("Done") }
                        TextButton({ if (sure) m.change(ListFile.SKILLS) { l -> l.copy(items = l.items.filter { it.id != k.id }) } else sure = true }) { Text(if (sure) "Delete for good" else "Delete") }
                    }
                }
            }
        }
    }
    var name by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(name, { name = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("A skill to learn or keep up") }, keyboardOptions = sentences)
    Button({ val k = Skill(UUID.randomUUID().toString(), name.trim()); m.change(ListFile.SKILLS) { it.copy(items = it.items + k) }; name = ""; open = k.id }, enabled = name.isNotBlank()) { Text("Add") }
}

// ---- journal ----

@Composable
internal fun JournalPage(m: AppViewModel, s: VaultState.Open) {
    val pages = s.notes.filter { it.path.startsWith(AppViewModel.JOURNAL + "/") }.sortedByDescending { it.note.title }
    Button(m::journal) { Text("Today's page") }
    if (pages.isEmpty()) Quiet("One page for each day. Pages are ordinary notes in the Notes/Journal folder of your vault, so photos, links and search all work.")
    Column { pages.forEach { n -> NoteRow(n) { m.openItem(n.note.id) } } }
}

// ---- voice recorder ----

@Composable
internal fun RecorderPage(m: AppViewModel, s: VaultState.Open) {
    val c = LocalContext.current
    fun can() = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val r by m.recorder.now.collectAsStateWithLifecycle()
    val news by m.recorder.news.collectAsStateWithLifecycle()
    LaunchedEffect(news) { news?.let { m.message = it; m.recorder.heard(); m.lookForRecordings() } }
    LifecycleResumeEffect(Unit) { m.lookForRecordings(); onPauseOrDispose {} }
    var high by rememberSaveable { mutableStateOf(false) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refused = !it; if (it) m.recorder.start(high) }
    val now = r
    if (now != null) {
        var at by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(now) { at = System.currentTimeMillis(); while (now.startedAt > 0) { delay(250); at = System.currentTimeMillis() } }
        Text(if (now.startedAt > 0) "Recording" else "Paused", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
        Text(Timers.show(now.length(at)), style = MaterialTheme.typography.displayLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ m.recorder.send(RecordService.STOP) }) { Text("Stop and save") }
            if (now.startedAt > 0) OutlinedButton({ m.recorder.send(RecordService.PAUSE) }) { Text("Pause") } else OutlinedButton({ m.recorder.send(RecordService.RESUME) }) { Text("Carry on") }
            OutlinedButton(m.recorder::mark) { Text("Mark") }
        }
        now.marks.forEachIndexed { i, t -> Text("Mark ${i + 1} at ${Timers.show(t)}") }
        Quiet("It keeps going with the screen off, and a notice shows the whole time. Marks are written in the note.")
        return
    }
    Button({ if (can()) m.recorder.start(high) else ask.launch(Manifest.permission.RECORD_AUDIO) }, Modifier.fillMaxWidth().heightIn(min = 96.dp)) { Text("Record", style = MaterialTheme.typography.headlineSmall) }
    if (refused) {
        Text("EverKit needs the microphone to record. It is used only between Record and Stop.", color = MaterialTheme.colorScheme.error)
        OutlinedButton({ runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) } }) { Text("Open settings") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(!high, { high = false }, { Text("Voice") }); FilterChip(high, { high = true }, { Text("High quality") }) }
    Quiet(if (high) "Stereo where the phone has it, about 85 MB an hour." else "Clear speech, about 30 MB an hour.")
    if (m.unsaved.isNotEmpty()) {
        Part("Not in your vault yet")
        m.unsaved.forEach { f ->
            Text(f.nameWithoutExtension)
            Row { TextButton({ m.saveRecording(f) }, enabled = m.busy == null) { Text("Save") }; var sure by remember(f) { mutableStateOf(false) }; TextButton({ if (sure) m.deleteRecording(f) else sure = true }) { Text(if (sure) "Delete for good" else "Delete") } }
        }
        Quiet("These were left when the phone or EverKit stopped. One that was cut off suddenly may not play.")
    }
    val old = s.notes.filter { n -> !n.inTrash && n.note.attachments.any { it.substringAfterLast('/').startsWith("Recording ") } }
    if (old.isNotEmpty()) { Part("Recordings"); Column { old.take(30).forEach { n -> NoteRow(n) { m.openItem(n.note.id) } } } }
    Quiet("Each recording goes into your inbox as a note with the sound attached.")
}

// ---- work hours ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkPage(m: AppViewModel, s: VaultState.Open) {
    val w = s.lists[ListFile.WORK]
    val zone = ZoneId.systemDefault()
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(w) { while (true) { now = LocalDateTime.now(); delay(if (w.now == null) 5000 else 1000L - System.currentTimeMillis() % 1000) } }
    val today = now.toLocalDate()
    fun change(f: (Work) -> Work) = m.change(ListFile.WORK, f)
    val on = w.now
    val live = w.soFar(now, zone)
    if (on != null && live != null) {
        Quiet(if (on.breakFrom != null) "On a break since ${clock(on.breakFrom!!.toLocalTime())}" else "Clocked on since ${clock(on.from.toLocalTime())}" + if (on.from.toLocalDate() != today) " on ${on.from.format(dayText)}" else "")
        Big(hms(w.seconds(now, zone)) + if (w.rate > 0) ", ${Money.show(live.pay(zone))}" else "")
        if (live.breaks > 0) Quiet("${hm(live.breaks)} of unpaid breaks taken off")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ change { it.off(LocalDateTime.now(), zone) } }) { Text("Clock off") }
            if (on.breakFrom == null) OutlinedButton({ change { it.breakStart(LocalDateTime.now()) } }) { Text("Start a break") } else OutlinedButton({ change { it.breakEnd(LocalDateTime.now(), zone) } }) { Text("Back to work") }
        }
    } else Button({ change { it.on(LocalDateTime.now()) } }, Modifier.fillMaxWidth().heightIn(min = 72.dp)) { Text("Clock on", style = MaterialTheme.typography.titleLarge) }
    w.next(now)?.let { (a, b) ->
        val times = "${clock(a.toLocalTime())} to ${clock(b.toLocalTime())}"
        if (a <= now) { val done = java.time.Duration.between(a, now).toMinutes().toFloat() / java.time.Duration.between(a, b).toMinutes(); Text("Rostered now, $times"); LinearProgressIndicator({ done }, Modifier.fillMaxWidth()) }
        else Text("Next shift: ${date(a.toLocalDate())}, $times")
    }
    w.payday(today)?.let { d -> val n = java.time.temporal.ChronoUnit.DAYS.between(today, d).toInt(); Text("Payday: " + if (n == 0) "today" else "${d.format(dayText)}, in ${count(n, "day")}") }
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    fun total(from: LocalDate, to: LocalDate) = w.shifts.filter { it.from.toLocalDate() >= from && it.from.toLocalDate() < to }.let { l -> hm(l.sumOf { it.minutes(zone) }) + if (l.any { it.rate > 0 }) ", ${Money.show(l.sumOf { it.pay(zone) })}" else "" }
    if (w.shifts.isNotEmpty()) { Text("This week: ${total(monday, monday.plusWeeks(1))}"); Text("Last week: ${total(monday.minusWeeks(1), monday)}") }

    var editing by remember { mutableStateOf<Shift?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    HorizontalDivider()
    Part("Shifts")
    if (adding) ShiftForm(null, w, { adding = false }) { n -> change { it.copy(shifts = (it.shifts + n).sortedBy { x -> x.from }) }; adding = false }
    else OutlinedButton({ adding = true }) { Text("Add one by hand") }
    w.shifts.asReversed().take(60).forEach { x ->
        if (editing == x) ShiftForm(x, w, { editing = null }, { change { it.copy(shifts = it.shifts - x) }; editing = null }) { n -> change { it.copy(shifts = (it.shifts - x + n).sortedBy { y -> y.from }) }; editing = null }
        else Row(Modifier.fillMaxWidth().clickable { editing = x }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("${x.from.format(fullDay)}"); Quiet("${clock(x.from.toLocalTime())} to ${clock(x.to.toLocalTime())}" + (if (x.breaks > 0) ", ${x.breaks} min break" else "") + (if (x.overtime(zone) > 0) ", ${hm(x.overtime(zone))} overtime" else "") + if (x.note.isNotBlank()) ". ${x.note}" else "") }
            Text(hm(x.minutes(zone)) + if (x.rate > 0) "\n${Money.show(x.pay(zone))}" else "", textAlign = TextAlign.End)
        }
    }
    if (w.shifts.size > 60) Quiet("Showing the newest 60 of ${w.shifts.size}. The export has them all.")
    if (w.shifts.isNotEmpty()) OutlinedButton(m::exportHours) { Text("Save as a spreadsheet") }

    HorizontalDivider()
    var setting by rememberSaveable { mutableStateOf(false) }
    TextButton({ setting = !setting }) { Text(if (setting) "Hide pay rate and roster" else "Pay rate and roster") }
    if (setting) RosterForm(w, monday, ::change)
    Quiet("Pay is hours times your rate, before tax. Weekend and public holiday rates are not worked out: change the rate of that shift.")
}

@Composable
private fun ShiftForm(old: Shift?, w: Work, close: () -> Unit, delete: (() -> Unit)? = null, save: (Shift) -> Unit) = Card(Modifier.fillMaxWidth()) {
    var day by remember { mutableStateOf(old?.from?.toLocalDate() ?: LocalDate.now()) }
    var from by remember { mutableStateOf(old?.from?.toLocalTime() ?: LocalTime.of(9, 0)) }
    var to by remember { mutableStateOf(old?.to?.toLocalTime() ?: LocalTime.of(17, 0)) }
    var breaks by remember { mutableStateOf("${old?.breaks ?: 30}") }
    var pay by remember { mutableStateOf(Money.plain(old?.rate ?: w.rate)) }
    val over = remember { Overtime(old?.overAfter ?: w.overAfter, old?.overTimes ?: w.overTimes, old?.extra ?: w.extra) }
    var note by remember { mutableStateOf(old?.note.orEmpty()) }
    var pick by remember { mutableStateOf(0) }
    Column(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp)) {
        Choice("Day", day.format(fullDay), { pick = 1 }, null) {}
        Choice("From", clock(from), { pick = 2 }, null) {}
        Choice("To", clock(to) + if (to <= from) " next day" else "", { pick = 3 }, null) {}
        OutlinedTextField(breaks, { breaks = it }, Modifier.fillMaxWidth(), label = { Text("Unpaid break, in minutes") }, singleLine = true, keyboardOptions = number)
        OutlinedTextField(pay, { pay = it }, Modifier.fillMaxWidth(), label = { Text("Pay an hour") }, prefix = { Text("$") }, singleLine = true, keyboardOptions = number)
        OvertimeFields(over)
        OutlinedTextField(note, { note = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("Note") }, singleLine = true, keyboardOptions = sentences)
        val n = breaks.trim().ifEmpty { "0" }.toIntOrNull()?.takeIf { it in 0..1440 }; val p = Money.parse(pay.ifBlank { "0" })
        Row {
            TextButton({ save(Shift(day.atTime(from), (if (to <= from) day.plusDays(1) else day).atTime(to), n!!, p!!, note.trim(), over.minutes!!, over.rate!!, over.cents!!)) }, enabled = n != null && p != null && over.good) { Text("Save shift") }
            TextButton(close) { Text("Cancel") }
            if (delete != null) TextButton(delete) { Text("Delete shift") }
        }
    }
    when (pick) {
        1 -> DateDialog(day, { pick = 0 }) { day = it }
        2 -> TimeDialog("Started at", from, { pick = 0 }) { from = it }
        3 -> TimeDialog("Finished at", to, { pick = 0 }) { to = it }
    }
}

/** What is typed for overtime. Each value is null while it cannot be read. */
private class Overtime(after: Int, times: Double, extra: Long) {
    var afterText by mutableStateOf(if (after == 0) "" else Quantity.show(after / 60.0)); var timesText by mutableStateOf(Quantity.show(times)); var extraText by mutableStateOf(if (extra == 0L) "" else Money.plain(extra))
    val minutes get() = if (afterText.isBlank()) 0 else afterText.trim().toDoubleOrNull()?.takeIf { it in 0.0..24.0 }?.let { Math.round(it * 60).toInt() }
    val rate get() = timesText.trim().toDoubleOrNull()?.takeIf { it in 1.0..10.0 }
    val cents get() = Money.parse(extraText.ifBlank { "0" })
    val good get() = minutes != null && rate != null && cents != null
}
@Composable
private fun OvertimeFields(o: Overtime) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(o.afterText, { o.afterText = it }, Modifier.weight(1f), label = { Text("Overtime after") }, suffix = { Text("h") }, placeholder = { Text("None") }, isError = o.minutes == null, singleLine = true, keyboardOptions = number)
        OutlinedTextField(o.timesText, { o.timesText = it }, Modifier.weight(1f), label = { Text("It pays") }, suffix = { Text("times") }, isError = o.rate == null, singleLine = true, keyboardOptions = number)
    }
    OutlinedTextField(o.extraText, { o.extraText = it }, Modifier.fillMaxWidth(), label = { Text("Allowances for a shift") }, prefix = { Text("$") }, isError = o.cents == null, singleLine = true, keyboardOptions = number)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RosterForm(w: Work, monday: LocalDate, change: ((Work) -> Work) -> Unit) {
    var rate by remember { mutableStateOf(if (w.rate == 0L) "" else Money.plain(w.rate)) }
    var pick by remember { mutableStateOf(0) }
    var weekly by rememberSaveable { mutableStateOf(w.pattern.isEmpty() || w.pattern.length == 7) }
    var pattern by rememberSaveable { mutableStateOf(w.pattern) }
    OutlinedTextField(rate, { t -> rate = t; Money.parse(t.ifBlank { "0" })?.let { r -> change { it.copy(rate = r) } } }, Modifier.fillMaxWidth(), label = { Text("Pay an hour, before tax") }, prefix = { Text("$") }, isError = Money.parse(rate.ifBlank { "0" }) == null, singleLine = true, keyboardOptions = number)
    Quiet("A new rate is used for shifts from now on. Earlier ones keep theirs.")
    val over = remember { Overtime(w.overAfter, w.overTimes, w.extra) }
    OvertimeFields(over)
    if (over.good && (over.minutes != w.overAfter || over.rate != w.overTimes || over.cents != w.extra)) TextButton({ change { it.copy(overAfter = over.minutes!!, overTimes = over.rate!!, extra = over.cents!!) } }) { Text("Use for new shifts") }
    Text("Days you work")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(weekly, { weekly = true }, { Text("Same each week") }); FilterChip(!weekly, { weekly = false }, { Text("Rotating") }) }
    if (weekly) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        WEEK.forEachIndexed { i, d ->
            val on = w.works(monday.plusDays(i.toLong()))
            FilterChip(on, { change { x -> val p = (0..6).map { k -> if (k == i) !on else x.works(monday.plusDays(k.toLong())) }.joinToString("") { if (it) "w" else "-" }; x.copy(pattern = if ('w' in p) p else "", patternFrom = monday) } }, { Text(d) })
        }
    } else {
        OutlinedTextField(pattern, { t -> pattern = t.lowercase().filter { it == 'w' || it == '-' || it == 'o' }.replace('o', '-').take(366); val p = pattern; change { it.copy(pattern = if ('w' in p) p else "", patternFrom = it.patternFrom ?: LocalDate.now()) } }, Modifier.fillMaxWidth(), label = { Text("One letter a day: w for work, o for off") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false))
        Quiet("Four on and four off is wwwwoooo. It starts again when it runs out.")
        Choice("First day of the pattern", w.patternFrom?.format(fullDay) ?: "Choose", { pick = 3 }, null) {}
    }
    Choice("Shifts start", clock(LocalTime.of(w.start / 60, w.start % 60)), { pick = 1 }, null) {}
    Choice("Shifts end", clock(LocalTime.of(w.end / 60, w.end % 60)) + if (w.end <= w.start) " next day" else "", { pick = 2 }, null) {}
    Choice("A pay day", w.paid?.format(fullDay) ?: "Choose", { pick = 4 }, "Remove pay day".takeIf { w.paid != null }) { change { it.copy(paid = null) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(7 to "Paid weekly", 14 to "Every 2 weeks", 28 to "Every 4 weeks").forEach { (n, l) -> FilterChip(w.payEvery == n, { change { it.copy(payEvery = n) } }, { Text(l) }) } }
    when (pick) {
        1 -> TimeDialog("Shifts start at", LocalTime.of(w.start / 60, w.start % 60), { pick = 0 }) { t -> change { it.copy(start = t.hour * 60 + t.minute) } }
        2 -> TimeDialog("Shifts end at", LocalTime.of(w.end / 60, w.end % 60), { pick = 0 }) { t -> change { it.copy(end = t.hour * 60 + t.minute) } }
        3 -> DateDialog(w.patternFrom, { pick = 0 }) { d -> change { it.copy(patternFrom = d) } }
        4 -> DateDialog(w.paid, { pick = 0 }) { d -> change { it.copy(paid = d) } }
    }
}

// ---- pay and tax ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PayPage(m: AppViewModel, s: VaultState.Open) {
    val own = s.lists[ListFile.TAX].own
    val years = listOfNotNull(own) + TaxYear.builtIn
    var pickedYear by rememberSaveable { mutableStateOf<String?>(null) }
    val y = years.firstOrNull { it.name == pickedYear } ?: TaxYear.y2027
    var amount by rememberSaveable { mutableStateOf("80000") }
    var per by rememberSaveable { mutableStateOf(PayPer.YEAR) }
    var hours by rememberSaveable { mutableStateOf("38") }
    var withSuper by rememberSaveable { mutableStateOf(false) }
    var loan by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(amount, { amount = it }, Modifier.fillMaxWidth(), label = { Text("Pay before tax") }, prefix = { Text("$") }, singleLine = true, keyboardOptions = number)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { PayPer.entries.forEach { p -> FilterChip(per == p, { per = p }, { Text("A ${p.title.lowercase()}".replace("A hour", "An hour")) }) } }
    if (per == PayPer.HOUR) OutlinedTextField(hours, { hours = it }, Modifier.fillMaxWidth(), label = { Text("Hours a week") }, singleLine = true, keyboardOptions = number)
    Tick("That includes super", withSuper) { withSuper = it }
    Tick("I have a study loan, such as HELP", loan) { loan = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { years.forEach { FilterChip(y.name == it.name, { pickedYear = it.name }, { Text(it.name) }) } }
    fun num(t: String) = t.replace(",", "").replace("$", "").trim().toDoubleOrNull()?.takeIf { it in 0.0..1e9 }
    val a = num(amount); val h = if (per == PayPer.HOUR) num(hours)?.takeIf { it <= 168 } else 1.0
    if (a == null || h == null) Text("Type the pay" + (if (per == PayPer.HOUR) " and hours" else "") + " as plain numbers.", color = MaterialTheme.colorScheme.error) else {
        val package_ = a * h * per.aYear
        val gross = if (withSuper) package_ / (1 + y.superRate / 100) else package_
        val bill = y.on(gross, loan)
        val lines = listOfNotNull("Before tax" to gross, "Income tax" to -bill.tax, "Medicare levy" to -bill.medicare, ("Study loan" to -bill.loan).takeIf { loan }, "In your hand" to gross - bill.total, "Super on top" to gross * y.superRate / 100)
        Big("${whole(gross - bill.total)} a year in your hand")
        Row { Text("", Modifier.weight(1.2f)); listOf("Week", "Fortnight", "Year").forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium) } }
        lines.forEach { (l, v) ->
            Row { Text(l, Modifier.weight(1.2f)); listOf(52, 26, 1).forEach { n -> Text(whole(v / n), Modifier.weight(1f), textAlign = TextAlign.End) } }
        }
        if (bill.offset > 0) Quiet("Income tax is after a low income offset of ${whole(bill.offset)}.")
        val text = "Income year ${y.name}, a year:\n" + lines.joinToString("\n") { (l, v) -> "- $l: ${whole(v)}" }
        Keep(text) { m.newNote("Pay and tax estimate", text + "\n\nAn estimate made with EverKit, not advice.") }
    }
    Quiet("An estimate for an Australian resident with this income only, not advice. It leaves out other offsets, deductions, the Medicare levy surcharge and family reductions. Pay slips use the tax office's own tables, so they can differ a little." +
        if (y.name == TaxYear.y2027.name) " The Medicare levy threshold for 2026–27 was not out yet, so last year's is used." else "")
    HorizontalDivider()
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton({ open = !open }) { Text(if (open) "Hide rates" else "See or change the rates") }
    if (open) key(y) { RatesForm(m, y, own != null) }
    Sources(TaxYear.sources, "Rates change most Julys. When they do, put in the new ones above, or update EverKit.")
}
private fun whole(v: Double) = Quantity.money(Math.round(v).toDouble()).removeSuffix(".00")
@Composable private fun Tick(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = set).heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Checkbox(on, null); Text(label) }

@Composable
private fun RatesForm(m: AppViewModel, y: TaxYear, hasOwn: Boolean) {
    fun plain(v: Double) = java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
    fun lines(l: List<Pair<Double, Double>>) = l.joinToString("\n") { (a, b) -> "${plain(a)} ${plain(b)}" }
    var name by remember { mutableStateOf(if (y in TaxYear.builtIn) "My rates" else y.name) }
    var steps by remember { mutableStateOf(lines(y.steps)) }; var loan by remember { mutableStateOf(lines(y.loan)) }
    var medicare by remember { mutableStateOf(plain(y.medicare)) }; var from by remember { mutableStateOf(plain(y.medicareFrom)) }; var sup by remember { mutableStateOf(plain(y.superRate)) }
    var allFrom by remember { mutableStateOf(plain(y.loanAllFrom)) }; var all by remember { mutableStateOf(plain(y.loanAll)) }
    @Composable fun field(label: String, v: String, multi: Boolean = false, set: (String) -> Unit) = OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = !multi, keyboardOptions = if (multi) KeyboardOptions(autoCorrectEnabled = false) else number)
    OutlinedTextField(name, { name = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
    field("Income tax: income above, then percent", steps, true) { steps = it }
    field("Medicare levy, percent", medicare) { medicare = it }
    field("No Medicare levy up to", from) { from = it }
    field("Super, percent", sup) { sup = it }
    field("Study loan: income above, then percent", loan, true) { loan = it }
    field("Study loan: percent of all income above", allFrom) { allFrom = it }
    field("Study loan: that percent", all) { all = it }
    val n = listOf(medicare, from, sup, allFrom, all).map { it.replace(",", "").trim().toDoubleOrNull()?.takeIf { v -> v in 0.0..1e9 } }
    val a = TaxYear.steps(steps); val b = TaxYear.steps(loan)
    val good = a != null && b != null && n.all { it != null } && name.isNotBlank() && TaxYear.builtIn.none { it.name == name.trim() }
    if (a == null || b == null) Text("Each line needs an income and a percent, such as 45000 30, from lowest to highest.", color = MaterialTheme.colorScheme.error)
    Row {
        TextButton({ val t = TaxYear(name.trim(), a!!, n[0]!!, n[1]!!, n[2]!!, b!!, n[3]!!, n[4]!!); m.change(ListFile.TAX) { TaxChoice(t) }; m.message = "Saved as ${t.name}." }, enabled = good) { Text("Save as my own rates") }
        if (hasOwn) TextButton({ m.change(ListFile.TAX) { TaxChoice() } }) { Text("Remove mine") }
    }
    Quiet("The built-in years are never changed.")
}

// ---- public holidays, for date sums ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HolidayChoice(m: AppViewModel, s: VaultState.Open) {
    val h = s.lists[ListFile.HOLIDAYS]
    fun change(f: (Holidays) -> Holidays) = m.change(ListFile.HOLIDAYS, f)
    Part("Public holidays")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { (listOf("") + PublicHolidays.states.keys).forEach { k -> FilterChip(h.state == k, { change { it.copy(state = k) } }, { Text(k.ifEmpty { "None" }) }) } }
    if (h.state.isNotEmpty()) Quiet("${PublicHolidays.states[h.state]}, for ${PublicHolidays.years.first} and ${PublicHolidays.years.last} only. ${PublicHolidays.note(h.state)}".trim())
    h.own.sortedBy { it.date }.forEach { d ->
        Row(verticalAlignment = Alignment.CenterVertically) { Text("${d.date.format(fullDay)}, ${d.name}", Modifier.weight(1f)); IconButton({ change { it.copy(own = it.own - d) } }) { Icon(Icons.Filled.Clear, "Remove ${d.name}") } }
    }
    var name by rememberSaveable { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.weight(1f), label = { Text("Another day off") }, singleLine = true, keyboardOptions = sentences)
        OutlinedButton({ pick = true }, enabled = name.isNotBlank()) { Text("Choose day") }
    }
    if (h.state.isNotEmpty()) Sources(listOf(PublicHolidays.source), "Governments can add or move days. Add any that are missing here.")
    if (pick) DateDialog(null, { pick = false }) { d -> val n = name.trim(); change { it.copy(own = it.own + OwnDay(d, n)) }; name = "" }
}
