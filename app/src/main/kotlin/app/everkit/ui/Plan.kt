package app.everkit.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.everkit.core.CalendarEvent
import app.everkit.core.ExpressionError
import app.everkit.core.Graph
import app.everkit.core.ListFile
import app.everkit.core.OwnCalculator
import app.everkit.core.OwnInput
import app.everkit.core.OwnResult
import app.everkit.core.Quantity
import app.everkit.core.Repeat
import app.everkit.core.calendarUid
import app.everkit.core.dates
import app.everkit.data.VaultState
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val plainKeys = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false)
private fun hour(t: LocalTime) = t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

// ---- calendar ----

@Composable
internal fun CalendarPage(m: AppViewModel, s: VaultState.Open) {
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) m.pickCalendar(it) }
    m.events?.let { ImportPage(m, s, it); return }
    val today = LocalDate.now()
    var shown by rememberSaveable { mutableStateOf(today.toString()) }
    val day = LocalDate.parse(shown); val month = YearMonth.from(day)
    fun show(d: LocalDate) { shown = d.toString() }
    val first = month.atDay(1).let { it.minusDays((it.dayOfWeek.value - 1).toLong()) }
    val weeks = ((month.atEndOfMonth().toEpochDay() - first.toEpochDay()) / 7 + 1).toInt()
    val tasks = remember(s.tasks, month) {
        s.tasks.filter { it.task.trashedAt == null }.flatMap { t -> t.task.dates(first, first.plusDays(weeks * 7L)).map { it to t } }.groupBy({ it.first }, { it.second })
    }
    val work = s.lists[ListFile.WORK]; val off = remember(s.lists) { s.lists[ListFile.HOLIDAYS].all() }
    fun own(d: LocalDate) = s.days.filter { if (it.yearly) it.next(d) == d else it.date == d }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ show(day.minusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Month before") }
        Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        IconButton({ show(day.plusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Month after") }
    }
    Column {
        Row { listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center) } }
        for (w in 0 until weeks) Row {
            for (i in 0..6) {
                val d = first.plusDays(w * 7L + i)
                val n = tasks[d].orEmpty().size + own(d).size
                val holiday = d in off
                val says = d.format(DateTimeFormatter.ofPattern("EEEE d MMMM")) + (if (n > 0) ", ${count(n, "thing")}" else "") + (if (work.works(d)) ", work" else "") + if (holiday) ", day off" else ""
                Column(Modifier.weight(1f).height(52.dp).clip(MaterialTheme.shapes.small).background(if (d == day) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .selectable(d == day, role = Role.Button) { show(d) }.clearAndSetSemantics { contentDescription = says }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("${d.dayOfMonth}", color = when { d == today -> MaterialTheme.colorScheme.primary; holiday -> MaterialTheme.colorScheme.error; YearMonth.from(d) != month -> MaterialTheme.colorScheme.outline; else -> MaterialTheme.colorScheme.onSurface },
                        style = if (d == today) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
                    Row(Modifier.height(8.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
                        if (n > 0) Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                        if (work.works(d)) Box(Modifier.size(10.dp, 3.dp).background(MaterialTheme.colorScheme.tertiary))
                    }
                }
            }
        }
    }
    Part(day.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")))
    if (day in off) Text(s.lists[ListFile.HOLIDAYS].own.firstOrNull { it.date == day }?.name ?: "Public holiday", color = MaterialTheme.colorScheme.error)
    work.planned(day)?.let { (a, b) -> Text("Work, ${hour(a.toLocalTime())} to ${hour(b.toLocalTime())}") }
    own(day).forEach { Text(it.name) }
    Column { tasks[day].orEmpty().sortedBy { it.task.remind ?: LocalTime.MIN }.forEach { TaskRow(it, m) } }
    if (day !in off && work.planned(day) == null && own(day).isEmpty() && tasks[day] == null) Quiet("Nothing on this day.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ m.newTask(day) }) { Text("New to-do") }
        if (day != today) OutlinedButton({ show(today) }) { Text("Today") }
    }
    HorizontalDivider()
    Part("Other calendars")
    Quiet("Google Calendar, Outlook and others can save a calendar file, which ends in .ics. EverKit can bring its events in as to-dos, and can save yours for other calendars to open.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ file.launch(arrayOf("text/calendar", "application/ics", "application/octet-stream", "text/plain")) }, enabled = m.busy == null) { Text("Bring in a file") }
        OutlinedButton(m::exportCalendar, enabled = m.busy == null && s.tasks.any { it.task.due != null && !it.task.done && it.task.trashedAt == null }) { Text("Save mine") }
    }
}

@Composable
private fun ImportPage(m: AppViewModel, s: VaultState.Open, found: AppViewModel.Events) {
    val today = LocalDate.now()
    val here = remember(s.tasks) { s.tasks.filter { it.task.trashedAt == null }.mapNotNull { it.task.calendarUid() }.toSet() }
    fun over(e: CalendarEvent) = e.date < today && e.repeat == Repeat.NONE
    val fresh = found.list.filter { it.uid !in here }
    val chosen = remember(found) { mutableStateMapOf<Int, Boolean>().apply { fresh.forEachIndexed { i, e -> this[i] = !over(e) } } }
    var past by rememberSaveable { mutableStateOf(false) }
    val n = fresh.indices.count { chosen[it] == true }
    BackHandlerFor { m.events = null }
    Part("${count(found.list.size, "event")} in this file")
    if (found.failed > 0) Text("${count(found.failed, "event")} could not be understood and will be left out.", color = MaterialTheme.colorScheme.error)
    if (fresh.size < found.list.size) Quiet("${found.list.size - fresh.size} already here.")
    val old = fresh.count(::over)
    if (old > 0) CheckRow("Show ${count(old, "event")} already over", past) { past = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ m.addEvents(fresh.filterIndexed { i, _ -> chosen[i] == true }) }, enabled = n > 0 && m.busy == null) { Text("Add ${count(n, "to-do")}") }
        TextButton({ m.events = null }) { Text("Cancel") }
    }
    val rows = fresh.indices.filter { past || !over(fresh[it]) }
    Column {
        rows.take(LONG).forEach { i ->
            val e = fresh[i]
            Row(Modifier.fillMaxWidth().toggleable(chosen[i] == true, role = Role.Checkbox) { chosen[i] = it }.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Checkbox(chosen[i] == true, null)
                Column {
                    Text(e.title)
                    Quiet(date(e.date) + (e.time?.let { ", ${hour(it)}" } ?: "") + if (e.repeat != Repeat.NONE) ", ${e.repeat.name.lowercase()}" else "")
                    e.caution?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    if (rows.size > LONG) Quiet("Showing the first $LONG of ${rows.size}. The rest are added too, unless they are over.")
    if (rows.isEmpty() && fresh.isNotEmpty()) Quiet(if (fresh.size < found.list.size) "Everything else in it is already over." else "Everything in it is already over.")
}
private const val LONG = 200
@Composable internal fun BackHandlerFor(back: () -> Unit) = androidx.activity.compose.BackHandler(onBack = back)
@Composable private fun CheckRow(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = set).heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Checkbox(on, null); Text(label) }

// ---- graphs ----

private val names = listOf("First", "Second", "Third")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GraphPage(m: AppViewModel) {
    val texts = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver({ it.toList() }, { it.toMutableStateList() })) { mutableStateListOf("x^2 - 4", "") }
    var from by rememberSaveable { mutableStateOf("-10") }; var to by rememberSaveable { mutableStateOf("10") }
    var low by rememberSaveable { mutableStateOf("") }; var high by rememberSaveable { mutableStateOf("") }
    var degrees by rememberSaveable { mutableStateOf(false) }
    var at by rememberSaveable { mutableStateOf<Double?>(null) }
    val colours = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.tertiary)
    val dashes = listOf(null, floatArrayOf(24f, 12f), floatArrayOf(6f, 10f)) // told apart without colour too
    val made = texts.map { t -> remember(t, degrees) { if (t.isBlank()) null else runCatching { Graph.curve(t, degrees) } } }
    texts.forEachIndexed { i, t ->
        OutlinedTextField(t, { texts[i] = it; at = null }, Modifier.fillMaxWidth(), label = { Text("${names[i]}, y =") }, singleLine = true, keyboardOptions = plainKeys, textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
            isError = made[i]?.isFailure == true, supportingText = made[i]?.exceptionOrNull()?.message?.let { { Text(it) } }, trailingIcon = { Canvas(Modifier.size(28.dp, 12.dp)) { drawLine(colours[i], Offset(0f, center.y), Offset(size.width, center.y), 3.dp.toPx(), pathEffect = dashes[i]?.let { d -> PathEffect.dashPathEffect(d) }) } })
    }
    if (texts.size < 3) TextButton({ texts += "" }) { Text("Add a third") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(from, { from = it }, Modifier.weight(1f), label = { Text("x from") }, singleLine = true, keyboardOptions = plainKeys)
        OutlinedTextField(to, { to = it }, Modifier.weight(1f), label = { Text("to") }, singleLine = true, keyboardOptions = plainKeys)
    }
    val a = Quantity.parse(from); val b = Quantity.parse(to)
    val curves = made.map { it?.getOrNull() }
    if (a == null || b == null || b - a < 1e-9 * maxOf(1.0, kotlin.math.abs(a), kotlin.math.abs(b)) || b - a > 1e12) Text("The first x has to be smaller than the second.", color = MaterialTheme.colorScheme.error)
    else if (curves.any { it != null }) {
        val samples = remember(curves, a, b) { curves.map { c -> c?.let { Graph.sample(it, a, b, 600) } } }
        val auto = remember(samples) { Graph.height(samples.filterNotNull()) }
        val y0 = Quantity.parse(low) ?: auto.first; val y1 = (Quantity.parse(high) ?: auto.second).let { if (it > y0) it else y0 + 1 }
        val ink = MaterialTheme.colorScheme.onSurfaceVariant; val grid = MaterialTheme.colorScheme.outlineVariant
        val pen = rememberTextMeasurer(); val small = MaterialTheme.typography.labelSmall.copy(color = ink)
        Canvas(Modifier.fillMaxWidth().height(320.dp).semantics { contentDescription = "Graph from x = ${Quantity.show(a)} to ${Quantity.show(b)}" }.pointerInput(a, b) { detectTapGestures { p -> at = a + (b - a) * (p.x / size.width) } }) {
            fun px(x: Double) = ((x - a) / (b - a) * size.width).toFloat()
            fun py(y: Double) = ((y1 - y) / (y1 - y0) * size.height).toFloat()
            Graph.ticks(a, b).forEach { t -> drawLine(if (t == 0.0) ink else grid, Offset(px(t), 0f), Offset(px(t), size.height), 1.dp.toPx()) }
            Graph.ticks(y0, y1, 8).forEach { t -> drawLine(if (t == 0.0) ink else grid, Offset(0f, py(t)), Offset(size.width, py(t)), 1.dp.toPx()) }
            clipRect {
                samples.forEachIndexed { i, s ->
                    if (s == null) return@forEachIndexed
                    val path = Path(); var pen1 = false
                    s.forEachIndexed { k, y ->
                        // Lifted at a gap, so that no upright line is drawn where the curve jumps from one end to the other.
                        val jump = k > 0 && (y > y1 && s[k - 1] < y0 || y < y0 && s[k - 1] > y1)
                        if (!y.isFinite() || jump) pen1 = false
                        if (y.isFinite()) { val p = Offset(size.width * k / (s.size - 1), py(y.coerceIn(y0 - (y1 - y0), y1 + (y1 - y0)))); if (pen1) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y); pen1 = true }
                    }
                    drawPath(path, colours[i], style = Stroke(2.5.dp.toPx(), pathEffect = dashes[i]?.let { PathEffect.dashPathEffect(it) }))
                }
            }
            Graph.ticks(a, b).forEach { t -> val l = pen.measure(Quantity.show(t, 4), small); val x = px(t) + 4; if (x + l.size.width < size.width) drawText(l, topLeft = Offset(x, size.height - l.size.height)) }
            Graph.ticks(y0, y1, 8).forEach { t -> val l = pen.measure(Quantity.show(t, 4), small); val y = py(t); if (y > l.size.height && y < size.height - 2 * l.size.height) drawText(l, topLeft = Offset(4f, y - l.size.height)) }
            at?.takeIf { it in a..b }?.let { x ->
                drawLine(ink, Offset(px(x), 0f), Offset(px(x), size.height), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                curves.forEachIndexed { i, c -> c?.at(x)?.takeIf { it.isFinite() && it in y0..y1 }?.let { drawCircle(colours[i], 5.dp.toPx(), Offset(px(x), py(it))) } }
            }
        }
        fun value(c: Graph.Curve, x: Double) = c.at(x).let { if (it.isFinite()) Quantity.show(it) else "no value" }
        val x = at?.takeIf { it in a..b }
        Text(if (x == null) "Tap the graph to read a point." else "At x = ${Quantity.show(x, 4)}: " + curves.mapIndexedNotNull { i, c -> c?.let { (if (curves.count { it != null } > 1) names[i] + " " else "y = ") + value(it, x) } }.joinToString(", "))
        fun move(k: Double, zoom: Double) { val mid = (a + b) / 2 + (b - a) * k; val half = (b - a) / 2 * zoom; from = Quantity.show(mid - half).replace(" × 10^", "e"); to = Quantity.show(mid + half).replace(" × 10^", "e"); low = ""; high = "" }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ move(-0.25, 1.0) }) { Text("Left") }; OutlinedButton({ move(0.25, 1.0) }) { Text("Right") }; OutlinedButton({ move(0.0, 0.5) }) { Text("Closer") }; OutlinedButton({ move(0.0, 2.0) }) { Text("Wider") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(low, { low = it }, Modifier.weight(1f), label = { Text("y from") }, placeholder = { Text("Automatic") }, singleLine = true, keyboardOptions = plainKeys)
            OutlinedTextField(high, { high = it }, Modifier.weight(1f), label = { Text("to") }, placeholder = { Text("Automatic") }, singleLine = true, keyboardOptions = plainKeys)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(!degrees, { degrees = false }, { Text("Radians") }); FilterChip(degrees, { degrees = true }, { Text("Degrees") }) }

        val facts = remember(curves, a, b) {
            val with = curves.withIndex().filter { it.value != null }
            fun list(l: List<Double>) = when { l.isEmpty() -> "none found here"; l.size > 12 -> l.take(12).joinToString(", ") { Quantity.show(it) } + " and more"; else -> l.joinToString(", ") { Quantity.show(it) } }
            with.map { (i, c) -> (if (with.size > 1) "${names[i]} is 0 at x = " else "y is 0 at x = ") + list(Graph.crossings(a, b) { c!!.at(it) }) } +
                with.flatMapIndexed { n, p -> with.drop(n + 1).map { q -> "${names[p.index]} meets ${names[q.index]} at x = " + list(Graph.crossings(a, b) { p.value!!.at(it) - q.value!!.at(it) }) } }
        }
        facts.forEach { Text(it) }
        Quiet("Found by looking for a change of side, so a curve that only touches the line is missed.")
        val table = Graph.ticks(a, b, 10)
        val shown = curves.withIndex().filter { it.value != null }
        Part("Table")
        Column {
            Row { Text("x", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium); shown.forEach { Text(if (shown.size > 1) names[it.index] else "y", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End) } }
            table.forEach { t -> Row(Modifier.padding(vertical = 4.dp)) { Text(Quantity.show(t), Modifier.weight(1f)); shown.forEach { Text(value(it.value!!, t), Modifier.weight(1f), textAlign = TextAlign.End) } } }
        }
        val text = shown.joinToString("\n") { "- ${names[it.index]}: `y = ${it.value!!.text.trim()}`" } + "\n\n| x | " + shown.joinToString(" | ") { names[it.index] } + " |\n|---" + "|---".repeat(shown.size) + "|\n" + table.joinToString("\n") { t -> "| ${Quantity.show(t)} | " + shown.joinToString(" | ") { value(it.value!!, t) } + " |" } + "\n\n" + facts.joinToString("\n") { "- $it" }
        Keep(text) { m.newNote("Graph", text) }
    }
    Quiet("Write sums as in the calculator: 2x, x^2, sin(x), sqrt(x), 1/x. A choice is if(x > 0, x, 0).")
}

// ---- calculators you make ----

/** What is typed while a calculator is being made. Kept as text until it is saved. */
private class InputDraft(i: OwnInput?) {
    var symbol by mutableStateOf(i?.symbol.orEmpty()); var name by mutableStateOf(i?.name.orEmpty()); var unit by mutableStateOf(i?.unit.orEmpty())
    var value by mutableStateOf(i?.value?.let { Quantity.show(it, 12) } ?: ""); var min by mutableStateOf(i?.min?.let { Quantity.show(it, 12) }.orEmpty()); var max by mutableStateOf(i?.max?.let { Quantity.show(it, 12) }.orEmpty())
    var choices by mutableStateOf(i?.choices.orEmpty().joinToString("\n") { "${it.name} ${Quantity.show(it.value, 12)}" }); var picked by mutableStateOf(!i?.choices.isNullOrEmpty())
}
private class ResultDraft(r: OwnResult?) { var name by mutableStateOf(r?.name.orEmpty()); var sum by mutableStateOf(r?.sum.orEmpty()); var unit by mutableStateOf(r?.unit.orEmpty()) }

@Composable
internal fun OwnPage(m: AppViewModel, s: VaultState.Open) {
    val c = LocalContext.current
    val own = s.lists[ListFile.CALCULATORS].items
    var making by remember { mutableStateOf<OwnCalculator?>(null) }
    making?.let { d -> key(d) { OwnForm(m, d, { making = null }) { n -> m.saveCalculator(n); making = null } }; return }
    Quiet("Name the things to fill in, write the sums, and EverKit does the rest. Your calculators appear with the others on the Tools page.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ making = OwnCalculator("", "", inputs = emptyList(), results = emptyList()) }) { Text("Start a new one") }
        OutlinedButton({ making = OwnCalculator.example }) { Text("Start from an example") }
    }
    OutlinedButton({ m.pasteCalculator(c.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(c)?.toString().orEmpty()) }) { Text("Paste one that was shared") }
    if (own.isNotEmpty()) { Part("Yours"); Column { own.forEach { ToolRow(ToolEntry(it.item, it.name, "", it.about), m, s) } } }
}

@Composable
internal fun OwnCalculatorPage(m: AppViewModel, s: VaultState.Open, id: String) {
    val c = LocalContext.current
    val own = s.lists[ListFile.CALCULATORS].items.firstOrNull { it.item == id } ?: run { Quiet("This calculator has been deleted."); return }
    var changing by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    if (changing) { OwnForm(m, own, { changing = false }) { m.saveCalculator(it); changing = false }; return }
    if (own.about.isNotBlank()) Quiet(own.about)
    val fault = remember(own) { own.fault() }
    if (fault == null) key(own) { Calculator(own.formula(), showTitle = false) { m.newNote(own.name, it) } } else Text(fault, color = MaterialTheme.colorScheme.error)
    Row { TextButton({ changing = true }) { Text("Change") }; TextButton({ c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Calculator", own.share())); m.message = "Copied. Paste it into EverKit on another phone." }) { Text("Copy to share") }
        TextButton({ if (sure) m.deleteCalculator(own) else sure = true }) { Text(if (sure) "Delete for good" else "Delete") } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnForm(m: AppViewModel, start: OwnCalculator, close: () -> Unit, save: (OwnCalculator) -> Unit) {
    LaunchedEffect(Unit) { m.toTop++ }
    var name by remember { mutableStateOf(start.name) }; var about by remember { mutableStateOf(start.about) }
    val inputs = remember { (start.inputs.map { InputDraft(it) }.ifEmpty { listOf(InputDraft(null)) }).toMutableStateList() }
    val results = remember { (start.results.map { ResultDraft(it) }.ifEmpty { listOf(ResultDraft(null)) }).toMutableStateList() }
    var leaving by remember { mutableStateOf(false) }
    BackHandlerFor { if (leaving) close() else leaving = true }
    fun number(t: String, what: String): Double? = if (t.isBlank()) null else Quantity.parse(t) ?: throw ExpressionError("“$t” in “$what” is not a number.")
    val made = runCatching {
        OwnCalculator(start.id, name.trim(), about.trim(), inputs.map { i ->
            val list = if (!i.picked) emptyList() else OwnCalculator.picks(i.choices)?.ifEmpty { null } ?: throw ExpressionError("“${i.name}” needs one choice on each line, with its number at the end, such as Pine 12.5.")
            OwnInput(i.symbol.trim(), i.name.trim(), if (i.picked) "" else i.unit.trim(), if (i.picked) list[0].value else number(i.value, i.name) ?: 0.0, if (i.picked) null else number(i.min, i.name), if (i.picked) null else number(i.max, i.name), list)
        }, results.map { OwnResult(it.name.trim(), it.sum.trim(), it.unit.trim()) })
    }
    val fault = made.exceptionOrNull()?.message ?: made.getOrNull()?.fault()
    OutlinedTextField(name, { name = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), label = { Text("Name of the calculator") }, keyboardOptions = sentences)
    OutlinedTextField(about, { about = it }, Modifier.fillMaxWidth(), label = { Text("What it is for, if you want") }, keyboardOptions = sentences)
    Part("Things to fill in")
    inputs.forEachIndexed { n, i ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(i.name, { i.name = it }, Modifier.weight(1f), label = { Text("Name") }, singleLine = true, keyboardOptions = sentences)
                    OutlinedTextField(i.symbol, { i.symbol = it }, Modifier.width(96.dp), label = { Text("Short") }, singleLine = true, keyboardOptions = plainKeys)
                    IconButton({ inputs.removeAt(n) }) { Icon(Icons.Filled.Clear, "Remove ${i.name}") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { CardChip(!i.picked, "Number") { i.picked = false }; CardChip(i.picked, "Choices") { i.picked = true }; if (i.picked && i.choices.isEmpty()) TextButton({ i.choices = "Yes 1\nNo 0" }) { Text("Yes or no") } }
                if (i.picked) OutlinedTextField(i.choices, { i.choices = it }, Modifier.fillMaxWidth(), label = { Text("One on each line, with its number") }, minLines = 2)
                else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(i.value, { i.value = it }, Modifier.weight(1f), label = { Text("Starts at") }, singleLine = true, keyboardOptions = plainKeys)
                        OutlinedTextField(i.unit, { i.unit = it }, Modifier.weight(1f), label = { Text("Unit, or $") }, singleLine = true, keyboardOptions = plainKeys)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(i.min, { i.min = it }, Modifier.weight(1f), label = { Text("Smallest") }, singleLine = true, keyboardOptions = plainKeys)
                        OutlinedTextField(i.max, { i.max = it }, Modifier.weight(1f), label = { Text("Largest") }, singleLine = true, keyboardOptions = plainKeys)
                    }
                }
            }
        }
    }
    OutlinedButton({ inputs += InputDraft(null) }) { Text("Add another thing to fill in") }
    Part("Answers")
    Quiet("Write each sum with the short names, such as m*(1+u/100)+h*r. min, max and if(h > 8, a, b) also work.")
    results.forEachIndexed { n, r ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(r.name, { r.name = it }, Modifier.weight(1f), label = { Text(if (n == 0) "Main answer" else "Name") }, singleLine = true, keyboardOptions = sentences)
                    OutlinedTextField(r.unit, { r.unit = it }, Modifier.width(96.dp), label = { Text("Unit") }, singleLine = true, keyboardOptions = plainKeys)
                    IconButton({ results.removeAt(n) }) { Icon(Icons.Filled.Clear, "Remove ${r.name}") }
                }
                OutlinedTextField(r.sum, { r.sum = it }, Modifier.fillMaxWidth(), label = { Text("Sum") }, keyboardOptions = plainKeys, textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace))
            }
        }
    }
    OutlinedButton({ results += ResultDraft(null) }) { Text("Add another answer") }
    HorizontalDivider()
    if (fault != null) Quiet(fault) else {
        Part("Try it"); val c = made.getOrThrow()
        key(c) { Calculator(c.formula(), showTitle = false, keep = false) {} }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ save(made.getOrThrow()) }, enabled = fault == null) { Text("Save calculator") }
        TextButton({ if (leaving) close() else leaving = true }) { Text(if (leaving) "Leave without saving" else "Cancel") }
    }
    if (leaving) Text("Your changes here are not saved. Press again to leave without them.", color = MaterialTheme.colorScheme.error)
}
