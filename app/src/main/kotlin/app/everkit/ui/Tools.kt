package app.everkit.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.everkit.R
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.everkit.BuildConfig
import app.everkit.core.Calculators
import com.fileforge.core.Forge
import app.everkit.core.Dates
import app.everkit.core.Expression
import app.everkit.core.Knowledge
import app.everkit.core.ListFile
import app.everkit.core.OwnCalculator
import app.everkit.core.PublicHolidays
import app.everkit.core.Quantity
import app.everkit.core.Tool
import app.everkit.core.Units
import app.everkit.core.matches
import app.everkit.data.Timers
import app.everkit.data.VaultState
import java.math.BigInteger
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.delay

/** Pages that can be put in the bottom menu, with the name each is saved under. Home and More are always there. */
internal val PLACES = linkedMapOf("tools" to Screen.Tools, "knowledge" to Screen.Library, "vault" to Screen.Vault, "notes" to Screen.Notes, "tasks" to Screen.Tasks,
    "budget" to Screen.Budget, "projects" to Screen.Projects, "equipment" to Screen.Equipment, "inventory" to Screen.Inventory, "network" to Screen.Network)
internal fun tabs(s: VaultState.Open): List<Screen> = listOf(Screen.Home) + s.menu.filter { it !in s.off }.mapNotNull { PLACES[it] } + Screen.More

internal fun toolAbout(id: String, s: VaultState.Open): String? = Tool.entries.firstOrNull { it.id == id }?.about ?: Calculators.of(id)?.about ?: fileTool(id)?.description ?: s.lists[ListFile.CALCULATORS].items.firstOrNull { it.item == id }?.about
internal class ToolEntry(val id: String, val title: String, val group: String, val note: String? = null)
internal fun toolTitle(id: String, s: VaultState.Open?): String? = Tool.entries.firstOrNull { it.id == id }?.title ?: Calculators.of(id)?.title ?: s?.lists?.get(ListFile.CALCULATORS)?.items?.firstOrNull { it.item == id }?.name ?: fileTool(id)?.name
/** Tools and calculators, and the formulas inside built-in articles, which open on their article. Those with the words in their name come first. */
internal fun toolEntries(words: List<String> = emptyList(), articles: Boolean = true, made: List<OwnCalculator> = emptyList()): List<ToolEntry> {
    val all = Tool.entries.filter { it.matches(words) }.map { ToolEntry(it.id, it.title, it.group, it.about) } +
        Calculators.all.filter { it.matches(words) }.map { ToolEntry(it.id, it.title, it.group, it.about) } +
        Forge.tools.filter { t -> words.all { it.lowercase() in "${t.name} ${t.description} ${t.category.title} ${shelfOf(t.category)}".lowercase() } }.map { ToolEntry(FILE_TOOL + it.id, it.name, shelfOf(it.category), it.description) } +
        made.filter { c -> words.all { c.name.contains(it, true) || c.about.contains(it, true) } }.map { ToolEntry(it.item, it.name, MADE, it.about) } +
        if (!articles) emptyList() else Knowledge.articles.flatMap { a -> a.formulas.filter { f -> words.all { w -> f.title.contains(w, true) || a.title.contains(w, true) || a.also.any { it.contains(w, true) } } }.map { ToolEntry(a.id, it.title, IN_ARTICLES, "In: ${a.title}") } }
    return if (words.isEmpty()) all else all.sortedByDescending { e -> words.count { e.title.contains(it, true) } * 2 + if (e.title.startsWith(words[0], true)) 1 else 0 }
}
@Composable
internal fun ToolRow(e: ToolEntry, m: AppViewModel, s: VaultState.Open) = ThingRow(iconFor(e.id), e.title, e.note?.ifBlank { null }, starred = e.id in s.stars, star = { m.star(e.id, e.id !in s.stars) }) { m.openItem(e.id) }

/** What is starred or was opened lately, as big buttons. */
@Composable
internal fun Lately(m: AppViewModel, s: VaultState.Open, tools: Boolean) {
    fun name(id: String) = if (tools) toolTitle(id, s) else Knowledge.title(id)
    fun tile(id: String) = Tile(name(id).orEmpty(), iconFor(id)) { m.openItem(id) }
    val stars = s.stars.filter { name(it) != null }; val recent = m.look.recent.filter { name(it) != null && it !in stars }.take(6)
    if (stars.isNotEmpty()) TileStrip("Favourites", stars.map(::tile))
    if (recent.isNotEmpty()) TileStrip("Used lately", recent.map(::tile))
}

@Composable
internal fun FindBox(value: String, hint: String, set: (String) -> Unit) = OutlinedTextField(value, set, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), placeholder = { Text(hint) }, leadingIcon = { Icon(Icons.Filled.Search, null) },
    trailingIcon = if (value.isEmpty()) null else { { IconButton({ set("") }) { Icon(Icons.Filled.Clear, "Clear search") } } }, singleLine = true)

@Composable
fun ToolList(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val find = m.toolQuery
    val found = remember(find, s.off, s.lists) { toolEntries(find.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }, "knowledge" !in s.off, s.lists[ListFile.CALCULATORS].items) }
    LazyColumn(modifier.fillMaxSize(), m.toolList, contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "find") { FindBox(find, "Search tools") { m.toolQuery = it } }
        if (find.isNotBlank()) {
            items(found) { ToolRow(ToolEntry(it.id, it.title, it.group, listOfNotNull(it.group, it.note?.ifEmpty { null }).joinToString(" · ")), m, s) }
            if (found.isEmpty()) item { Quiet("Nothing found for “${find.trim()}”.", Modifier.padding(16.dp)) }
            return@LazyColumn
        }
        item(key = "files") { FileStart(m) }
        item(key = "lately") { Column { Lately(m, s, true) } }
        val inside = found.groupBy { it.group }; val shelves = TOOL_SHELVES.filter { it.name in inside }
        for ((part, list) in shelves.groupBy { it.part }) {
            item(key = "part $part") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Heading(part) }
                    if (part == shelves[0].part) { val any = shelves.any { m.look.isOpen(it.name) }; TextButton({ m.look.set(shelves.map { it.name }, !any) }, Modifier.padding(top = 14.dp, end = 8.dp)) { Text(if (any) "Close all" else "Open all") } }
                }
            }
            for (x in list) shelf(x, inside.getValue(x.name).size, m.look.isOpen(x.name), { m.look.toggle(x.name) }) {
                items(inside.getValue(x.name)) { ToolRow(it, m, s) }
                if (x.name == PHONE_FILES) item { FileMore(m) }
            }
        }
    }
}

@Composable
fun ToolScreen(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val id = m.item ?: return
    if (fileTool(id) != null) return FileToolPage(m, id, modifier)
    val scroll = rememberScrollState()
    // A form that takes the place of a page starts at its top.
    LaunchedEffect(m.toTop) { if (m.toTop > 0) scroll.scrollTo(0) }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(horizontal = 16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
        when (Tool.entries.firstOrNull { it.id == id }) {
            Tool.CALCULATOR -> Scientific(m)
            Tool.CONVERTER -> Converter(m)
            Tool.TORCH -> TorchPage(m)
            Tool.READER -> ReaderPage(m, s)
            Tool.MAKER -> MakerPage(m)
            Tool.NFC -> NfcPage(m)
            Tool.SNIPPETS -> SnippetPage(m, s)
            Tool.INTERVALS -> IntervalPage(m)
            Tool.COUNTDOWNS -> DaysPage(m, s)
            Tool.TIMERS -> TimerPage(m)
            Tool.STOPWATCH -> StopwatchPage(m)
            Tool.DATES -> DatesPage(m, s)
            Tool.SHOPPING -> ShoppingPage(m, s)
            Tool.SKILLS -> SkillPage(m, s)
            Tool.HABITS -> HabitPage(m, s)
            Tool.JOURNAL -> JournalPage(m, s)
            Tool.RECORDER -> RecorderPage(m, s)
            Tool.WORK -> WorkPage(m, s)
            Tool.PAY -> PayPage(m, s)
            Tool.CLOCKS -> ClocksPage(m, s)
            Tool.CALENDAR -> CalendarPage(m, s)
            Tool.GRAPH -> GraphPage(m)
            Tool.OWN -> OwnPage(m, s)
            Tool.CODING -> CodingPage(m)
            Tool.TEXT -> TextPage(m)
            Tool.COMPARE -> ComparePage(m)
            Tool.REGEX -> RegexPage(m)
            Tool.JSON -> JsonPage(m)
            Tool.HASH -> HashPage(m)
            Tool.IDS -> IdPage(m)
            Tool.UNIX -> UnixPage(m)
            Tool.CRON -> CronPage(m)
            Tool.SUBNET -> SubnetPage(m)
            Tool.CONFIG -> ConfigPage(m)
            Tool.RESISTOR -> ResistorPage(m)
            Tool.LOGIC -> LogicPage(m)
            Tool.HOLES -> HolePage(m)
            Tool.PC -> PcPage(m, s)
            Tool.HOSTS -> HostPage(m, s)
            Tool.SQL -> SqlPage(m)
            Tool.CONNECTION -> ConnectionPage(m)
            Tool.REACH -> ReachPage(m, s)
            Tool.LOOKUP -> LookupPage(m)
            Tool.SITE -> SitePage(m)
            Tool.REQUEST -> RequestPage(m, s)
            Tool.WAKE -> WakePage(m, s)
            Tool.BASES -> BasesPage(m)
            Tool.MESH -> MeshPage(m)
            Tool.FILES, Tool.PDF -> Unit // these scroll by themselves, so Root opens them
            Tool.AI, Tool.MEDIA, Tool.REMOTE, Tool.BURNER, Tool.SLEEP, Tool.CARD, Tool.SENSORS, Tool.LEVEL, Tool.RULER -> Unit // these open as screens of their own
            null -> if (id.startsWith(OwnCalculator.PREFIX)) OwnCalculatorPage(m, s, id) else Calculators.of(id)?.let { c ->
                Quiet(c.about)
                Calculator(c.formula, showTitle = false) { m.newNote(c.title, it) }
                c.see?.takeIf { "knowledge" !in s.off }?.let { see -> TextButton({ m.openItem(see) }) { Text("Read: ${Knowledge.title(see)}") } }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Copy and save, for any result. */
@Composable
internal fun Keep(text: String, save: () -> Unit) {
    val c = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Result", text)) }) { Text("Copy") }
        OutlinedButton(save) { Text("Save to a note") }
    }
}
private val numeric = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false)

// ---- calculator ----

/** Brackets left open at the end are closed, as pocket calculators do. */
private fun closed(sum: String) = sum + ")".repeat((sum.count { it == '(' } - sum.count { it == ')' }).coerceIn(0, 100))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Scientific(m: AppViewModel) {
    var field by remember { mutableStateOf(TextFieldValue(m.sum, TextRange(m.sum.length))) }
    fun set(f: TextFieldValue) { field = f; m.sum = f.text }
    fun type(t: String) = set(field.text.let { TextFieldValue(it.replaceRange(field.selection.min, field.selection.max, t), TextRange(field.selection.min + t.length)) })
    val last = m.sums.firstOrNull()?.second?.first
    val worked = remember(field.text, m.degrees, last) { if (field.text.isBlank()) null else runCatching { Expression(closed(field.text).replace("√", "sqrt").replace("π", "pi")).evaluate(if (last == null) emptyMap() else mapOf("Ans" to last), m.degrees) } }
    var asked by remember { mutableStateOf(false) }
    OutlinedTextField(field, { asked = false; set(it) }, Modifier.fillMaxWidth(), label = { Text("Sum") }, textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace), keyboardOptions = numeric)
    Box(Modifier.heightIn(min = 40.dp), Alignment.CenterStart) {
        worked?.onSuccess { SelectionContainer { Text("= " + Quantity.show(it, 12), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary) } }
            // An unfinished sum is not a mistake, so only say so once = is pressed.
            ?.onFailure { if (asked) Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(m.degrees, { m.degrees = true }, { Text("Degrees") }); FilterChip(!m.degrees, { m.degrees = false }, { Text("Radians") }) }
    val rows = listOf("sin cos tan √ ^", "ln log π ! %", "7 8 9 ÷ (", "4 5 6 × )", "1 2 3 − ⌫", "0 . Ans + =").map { it.split(' ') }
    rows.forEach { row ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
            row.forEach { k ->
                val press = {
                    asked = false
                    when (k) {
                        "=" -> { asked = true; worked?.onSuccess { v -> m.sums = (listOf(closed(field.text) to (v to m.degrees)) + m.sums).take(50); set(TextFieldValue(Quantity.show(v, 12).let { if ('×' in it) "($it)" else it }).let { it.copy(selection = TextRange(it.text.length)) }) }; Unit }
                        "⌫" -> { val f = field; if (!f.selection.collapsed) type("") else if (f.selection.min > 0) set(TextFieldValue(f.text.removeRange(f.selection.min - 1, f.selection.min), TextRange(f.selection.min - 1))) }
                        "sin", "cos", "tan", "ln", "log", "√" -> type("$k(")
                        else -> type(k)
                    }
                }
                val mod = Modifier.weight(1f).height(48.dp)
                val pad = PaddingValues(0.dp)
                if (k == "=") Button(press, mod, contentPadding = pad) { Text(k, style = MaterialTheme.typography.titleMedium) }
                else FilledTonalButton(press, if (k == "⌫") mod.semantics { contentDescription = "Delete" } else mod, contentPadding = pad) { Text(k, style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
    TextButton({ set(TextFieldValue("")); asked = false }, enabled = field.text.isNotEmpty()) { Text("Clear") }
    if (m.sums.isNotEmpty()) {
        Text("Earlier sums", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        val lines = m.sums.map { (t, r) -> "$t = ${Quantity.show(r.first, 12)}" + if (Regex("sin|cos|tan").containsMatchIn(t)) if (r.second) " (degrees)" else " (radians)" else "" }
        m.sums.forEachIndexed { i, (t, _) -> Text(lines[i], Modifier.fillMaxWidth().clickable { set(TextFieldValue(t, TextRange(t.length))) }.padding(vertical = 10.dp), fontFamily = FontFamily.Monospace) }
        Keep(lines.joinToString("\n")) { m.newNote("Sums", lines.joinToString("\n") { "- `$it`" }) }
        TextButton({ m.sums = emptyList() }) { Text("Clear earlier sums") }
        Quiet("Earlier sums are forgotten when EverKit closes. 200 − 10% is 180.")
    }
}

// ---- converter ----

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Converter(m: AppViewModel) {
    var gid by rememberSaveable { mutableStateOf("length") }
    val g = Units.group(gid)
    var from by rememberSaveable(gid) { mutableStateOf(g.units[0].id) }
    var text by rememberSaveable { mutableStateOf("1") }
    val value = Quantity.parse(text)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Units.groups.forEach { FilterChip(gid == it.id, { gid = it.id }, { Text(it.name) }) } }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Amount, ${g.unit(from).name}") }, suffix = { Text(g.unit(from).symbol) }, isError = value == null && text.isNotBlank(), singleLine = true, keyboardOptions = numeric)
    val rows = g.units.map { u -> u to value?.let { v -> runCatching { Units.convert(g, v, g.unit(from), u) } } }
    val problem = rows.firstNotNullOfOrNull { it.second?.exceptionOrNull() }
    if (value == null) Quiet("Type a number, such as 1200, 4.5 or 4.7k.") else if (problem != null) Text(problem.message.orEmpty(), color = MaterialTheme.colorScheme.error)
    Quiet("Tap a unit to convert from it.")
    Column {
        rows.forEach { (u, r) ->
            Row(Modifier.fillMaxWidth().clickable { from = u.id }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(u.name, Modifier.weight(1f), color = if (u.id == from) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                Text(r?.getOrNull()?.let { "${Quantity.show(it)} ${u.symbol}" } ?: "")
            }
            HorizontalDivider()
        }
    }
    g.note?.let { Quiet(it) }
    if (value != null && problem == null) {
        val all = rows.joinToString("\n") { (u, r) -> "- ${Quantity.show(r!!.getOrThrow())} ${u.symbol}" }
        Keep(all) { m.newNote("${Quantity.show(value)} ${g.unit(from).symbol} converted", all) }
    }
}

@Composable
private fun BasesPage(m: AppViewModel) {
    var value by remember { mutableStateOf<BigInteger?>(BigInteger.valueOf(255)) }
    var typed by remember { mutableStateOf<Pair<Int, String>?>(null) }
    Quiet("Type in any box. Whole numbers only, and a minus sign is allowed.")
    val bases = listOf("Decimal" to 10, "Hexadecimal" to 16, "Binary" to 2, "Octal" to 8)
    bases.forEach { (name, base) ->
        val mine = typed?.takeIf { it.first == base }?.second
        OutlinedTextField(mine ?: value?.toString(base)?.uppercase().orEmpty(), { t ->
            typed = base to t
            value = t.replace(" ", "").removePrefix(if (base == 16) "0x" else "").takeIf { it.length <= 256 }?.toBigIntegerOrNull(base)
        }, Modifier.fillMaxWidth(), label = { Text(name) }, isError = mine != null && value == null && mine.isNotBlank(), keyboardOptions = numeric, textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace))
    }
    value?.let { v ->
        Quiet("Needs ${count(v.abs().bitLength().coerceAtLeast(1), "bit")}" + if (v.signum() < 0) ", not counting the sign." else ".")
        val text = bases.joinToString("\n") { (n, b) -> "- $n: ${v.toString(b).uppercase()}" }
        Keep(text) { m.newNote("$v in other bases", text) }
    }
}

// ---- time ----

private val longDate = DateTimeFormatter.ofPattern("EEE d MMM yyyy")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DatesPage(m: AppViewModel, s: VaultState.Open) {
    val off = remember(s.lists) { s.lists[ListFile.HOLIDAYS].all() }
    var a by rememberSaveable { mutableStateOf(LocalDate.now()) }
    var b by rememberSaveable { mutableStateOf(LocalDate.now().plusDays(30)) }
    var picking by remember { mutableStateOf(0) }
    Text("Between two dates", style = MaterialTheme.typography.titleMedium)
    Choice("From", a.format(longDate), { picking = 1 }, null) {}
    Choice("To", b.format(longDate), { picking = 2 }, null) {}
    val g = Dates.between(a, b)
    val spelled = listOfNotNull(count(g.years, "year").takeIf { g.years > 0 }, count(g.months, "month").takeIf { g.months > 0 }, count(g.rest, "day").takeIf { g.rest > 0 }).joinToString(", ").ifEmpty { "the same day" }
    val text = "${count(g.days.toInt(), "day")}, which is $spelled" + if (g.days >= 7) " or ${count((g.days / 7).toInt(), "week")}" + (if (g.days % 7 > 0) " and ${count((g.days % 7).toInt(), "day")}" else "") else ""
    Text(count(g.days.toInt(), "day"), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
    if (g.days > 6) Text(text.substringAfter("which is ").start())
    val free = Dates.holidays(a, b, off)
    // Built-in lists cover certain years, so say so when the dates go beyond them.
    val beyond = s.lists[ListFile.HOLIDAYS].state.isNotEmpty() && (minOf(a, b).year < PublicHolidays.years.first || maxOf(a, b).year > PublicHolidays.years.last)
    Text(count(g.weekdays.toInt() - free, "working day") + if (free > 0) ", after taking out ${count(free, "public holiday or day off", "public holidays and days off")}" else "")
    if (beyond) Text("Public holidays are only known for ${PublicHolidays.years.first} and ${PublicHolidays.years.last}, so this may be too many.", color = MaterialTheme.colorScheme.error)
    Quiet("The first day is counted and the last is not." + if (off.isEmpty()) " Choose your state below to take out public holidays." else "")
    Keep(text) { m.newNote("${a.format(longDate)} to ${b.format(longDate)}", "$text. ${count(g.weekdays.toInt() - free, "working day")}.") }
    HorizontalDivider()
    Text("Add to a date", style = MaterialTheme.typography.titleMedium)
    var start by rememberSaveable { mutableStateOf(LocalDate.now()) }
    var amount by rememberSaveable { mutableStateOf("14") }
    var unit by rememberSaveable { mutableStateOf("Days") }
    Choice("Start", start.format(longDate), { picking = 3 }, null) {}
    OutlinedTextField(amount, { amount = it }, Modifier.fillMaxWidth(), label = { Text("How many, or a minus to go back") }, singleLine = true, keyboardOptions = numeric)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Days", "Working days", "Weeks", "Months", "Years").forEach { FilterChip(unit == it, { unit = it }, { Text(it) }) } }
    val n = amount.trim().replace('−', '-').toLongOrNull()?.takeIf { it in -100_000..100_000 }
    if (n == null) Text("Type a whole number up to 100,000.", color = MaterialTheme.colorScheme.error) else {
        val end = when (unit) { "Days" -> start.plusDays(n); "Working days" -> Dates.addWeekdays(start, n, off); "Weeks" -> start.plusWeeks(n); "Months" -> start.plusMonths(n); else -> start.plusYears(n) }
        Text(end.format(longDate), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
    }
    HorizontalDivider()
    HolidayChoice(m, s)
    if (picking > 0) DateDialog(when (picking) { 1 -> a; 2 -> b; else -> start }, { picking = 0 }) { when (picking) { 1 -> a = it; 2 -> b = it; else -> start = it } }
}

@Composable
private fun ClocksPage(m: AppViewModel, s: VaultState.Open) {
    val here = ZoneId.systemDefault()
    var fixed by rememberSaveable { mutableStateOf<LocalDateTime?>(null) }
    var pickDay by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(LocalDateTime.now(here)) }
    LaunchedEffect(Unit) { while (true) { tick = LocalDateTime.now(here); delay(1000) } }
    val at: ZonedDateTime = (fixed ?: tick).atZone(here)
    val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    Text(at.format(clock), style = MaterialTheme.typography.displaySmall)
    Quiet("${city(here.id)}, ${at.format(longDate)}")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ pickTime = true }) { Text("Another time") }
        OutlinedButton({ pickDay = true }) { Text("Another day") }
        if (fixed != null) TextButton({ fixed = null }) { Text("Now") }
    }
    s.clocks.forEach { id ->
        val z = at.withZoneSameInstant(ZoneId.of(id))
        val gap = (z.offset.totalSeconds - at.offset.totalSeconds) / 60
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(city(id)); Quiet(z.format(longDate) + if (gap == 0) ", same time" else ", ${hours(kotlin.math.abs(gap))} ${if (gap > 0) "ahead" else "behind"}") }
            Text(z.format(clock), style = MaterialTheme.typography.titleLarge)
            IconButton({ m.setClocks(s.clocks - id) }) { Icon(Icons.Filled.Clear, "Remove ${city(id)}") }
        }
    }
    var find by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(), label = { Text("Add a city") }, singleLine = true, keyboardOptions = sentences)
    if (find.trim().length >= 2) {
        val found = remember(find, s.clocks) { ZoneId.getAvailableZoneIds().filter { (it == "UTC" || '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/")) && it !in s.clocks && it.replace('_', ' ').contains(find.trim(), true) }.sortedBy(::city).take(12) }
        if (found.isEmpty()) Quiet("No city by that name. Try a bigger one in the same time zone.")
        found.forEach { id -> Text("${city(id)} (${id.substringBefore('/')})", Modifier.fillMaxWidth().clickable { m.setClocks(s.clocks + id); find = "" }.padding(vertical = 12.dp)) }
    }
    Quiet("Daylight saving is worked out from the time zone rules on this phone, which Android updates keep current.")
    if (pickDay) DateDialog(at.toLocalDate(), { pickDay = false }) { fixed = LocalDateTime.of(it, at.toLocalTime()) }
    if (pickTime) TimeDialog("Time in ${city(here.id)}", at.toLocalTime(), { pickTime = false }) { fixed = LocalDateTime.of(at.toLocalDate(), it) }
}
private fun city(id: String) = id.substringAfterLast('/').replace('_', ' ')
private fun hours(minutes: Int) = listOfNotNull(count(minutes / 60, "hour").takeIf { minutes >= 60 }, "${minutes % 60} min".takeIf { minutes % 60 > 0 }).joinToString(" ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerPage(m: AppViewModel) {
    val list by m.timers.list.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(m.timers.now()) }
    LaunchedEffect(list) { now = m.timers.now(); while (list.any { it.endsAt > 0 }) { delay(200); now = m.timers.now() } }
    var name by rememberSaveable { mutableStateOf("") }
    var h by rememberSaveable { mutableStateOf("") }; var min by rememberSaveable { mutableStateOf("") }; var sec by rememberSaveable { mutableStateOf("") }
    if (list.isNotEmpty()) ReminderAccess()
    list.forEach { t ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 4.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.name.ifBlank { "Timer" } + " · " + Timers.show(t.length), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (t.rang) "Time is up" else Timers.show(t.remaining(now)), style = MaterialTheme.typography.headlineMedium)
                    }
                    IconButton({ m.timers.remove(t.id) }) { Icon(Icons.Filled.Clear, "Remove timer ${t.name}") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (t.endsAt > 0) TextButton({ m.timers.pause(t.id) }) { Text("Pause") } else TextButton({ m.timers.start(t.id) }) { Text(if (t.rang) "Start again" else "Start") }
                    TextButton({ m.timers.minute(t.id) }) { Text("1 more minute") }
                    if (t.rang || t.remaining(now) != t.length) TextButton({ m.timers.reset(t.id) }) { Text(if (t.rang) "Stop" else "Reset") }
                }
            }
        }
    }
    Text("New timer", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name, if you want one") }, singleLine = true, keyboardOptions = sentences)
    fun begin(ms: Long) { m.timers.add(name, ms); name = "" }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(1, 3, 5, 10, 15, 20, 30, 45, 60).forEach { n -> AssistChip({ begin(n * 60_000L) }, { Text("$n min") }) } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Triple("Hours", h) { v: String -> h = v }, Triple("Minutes", min) { v: String -> min = v }, Triple("Seconds", sec) { v: String -> sec = v }).forEach { (l, v, set) ->
            OutlinedTextField(v, { t -> if (t.length <= 3 && t.all(Char::isDigit)) set(t) }, Modifier.weight(1f), label = { Text(l) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
    }
    val own = ((h.toLongOrNull() ?: 0) * 3600 + (min.toLongOrNull() ?: 0) * 60 + (sec.toLongOrNull() ?: 0)) * 1000
    Button({ begin(own) }, enabled = own > 0) { Text("Start") }
    Quiet("Timers keep going when EverKit is closed, and ring at your alarm volume, even when the phone is on vibrate.")
}

@Composable
private fun StopwatchPage(m: AppViewModel) {
    val w by m.timers.watch.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(m.timers.now()) }
    LaunchedEffect(w) { now = m.timers.now(); while (w.startedAt > 0) { delay(100); now = m.timers.now() } }
    val total = w.elapsed(now)
    Text(Timers.showTenths(total), style = MaterialTheme.typography.displayMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (w.startedAt > 0) { Button(m.timers::watchStop) { Text("Stop") }; OutlinedButton(m.timers::watchLap) { Text("Lap") } }
        else { Button(m.timers::watchStart) { Text(if (total > 0) "Carry on" else "Start") }; if (total > 0) OutlinedButton(m.timers::watchReset) { Text("Reset") } }
    }
    val laps = w.laps.mapIndexed { i, t -> "Lap ${i + 1}: ${Timers.showTenths(t - (w.laps.getOrNull(i - 1) ?: 0))}, total ${Timers.showTenths(t)}" }
    laps.asReversed().forEach { Text(it) }
    if (total > 0 && w.startedAt == 0L) (listOf("Total ${Timers.showTenths(total)}") + laps).joinToString("\n").let { t -> Keep(t) { m.newNote("Stopwatch", t.lines().joinToString("\n") { "- $it" }) } }
    Quiet("It keeps counting when EverKit is closed.")
}

// ---- more ----

@Composable
internal fun PlaceRow(name: String, note: String, icon: Int, about: String? = null, open: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 56.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    Picture(icon)
    Column(Modifier.weight(1f)) { Text(name, style = MaterialTheme.typography.titleMedium); about?.let { Quiet(it) } }
    Quiet(note)
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
}

/** The picture for a page, the same wherever it is shown. */
internal fun Screen.picture() = when (this) {
    Screen.Home -> R.drawable.i_home; Screen.Notes -> R.drawable.i_description; Screen.Tasks -> R.drawable.i_task_alt; Screen.Tools -> R.drawable.i_construction; Screen.Library -> R.drawable.i_menu_book
    Screen.Projects -> R.drawable.i_assignment; Screen.Equipment -> R.drawable.i_handyman; Screen.Inventory -> R.drawable.i_inventory_2; Screen.Network -> R.drawable.i_hub; Screen.Budget -> R.drawable.i_account_balance_wallet
    Screen.Inbox -> R.drawable.i_inbox; Screen.Private -> R.drawable.i_lock; Screen.Trash -> R.drawable.i_delete; Screen.More -> R.drawable.i_apps
    else -> R.drawable.i_folder_open
}

/** Every page as a big button, and the settings. */
@Composable
fun More(m: AppViewModel, s: VaultState.Open, modifier: Modifier) = Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(8.dp)) {
    val shown = tabs(s)
    TileGrid(buildList {
        PLACES.filter { (k, v) -> k !in s.off && v !in shown }.forEach { (_, v) -> add(Tile(v.title, v.picture()) { m.push(v) }) }
        add(Tile("Inbox", Screen.Inbox.picture(), s.notes.count { it.inInbox }.let { if (it == 0) null else "$it to sort" }) { m.push(Screen.Inbox) })
        add(feedbackTile(m, s))
        if ("private" !in s.off) add(Tile("Private notes", Screen.Private.picture()) { m.push(Screen.Private) })
    })
    Spacer(Modifier.height(8.dp))
    PlaceRow("Back up or restore", "", R.drawable.i_backup, "Keep a locked copy somewhere safe") { m.push(Screen.Backup) }
    PlaceRow("Your server", "", R.drawable.i_dns, "Send, sync and archive projects") { m.push(Screen.Server) }
    PlaceRow("Change the home page", "", R.drawable.i_space_dashboard, "What it shows, and in what order") { m.push(Screen.HomeEditor) }
    PlaceRow("Change the bottom menu", "", R.drawable.i_tab, "The three pages between Home and More") { m.push(Screen.MenuEditor) }
    PlaceRow("Choose sections", "", R.drawable.i_view_agenda, "Hide the parts you do not use") { m.push(Screen.Sections) }
    PlaceRow("Help", "", R.drawable.i_help, "What everything does") { m.push(Screen.Help) }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Picture(R.drawable.i_palette)
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            Text("Appearance", style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow { listOf("system" to "Auto", "light" to "Light", "dark" to "Dark").forEachIndexed { i, (k, label) -> SegmentedButton(s.theme == k, { m.setTheme(k) }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) } } }
        }
    }
    Quiet("EverKit ${BuildConfig.VERSION_NAME}")
}

@Composable
fun MenuEditor(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    var on by remember { mutableStateOf(s.menu) }
    fun set(l: List<String>) { on = l; m.setMenu(l) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Quiet("Choose up to three pages to go between Home and More, in the order you turn them on. The rest are always under More.", Modifier.padding(bottom = 8.dp)) }
        items(on + (PLACES.keys - on.toSet())) { k ->
            val place = PLACES[k] ?: return@items
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(place.title); if (k in s.off) Quiet("Its section is switched off") }
                Switch(k in on, { set(if (it) on + k else on - k) }, enabled = k in on || on.size < 3)
            }
        }
        item { TextButton({ set(VaultState.MENU) }) { Text("Reset") } }
    }
}
