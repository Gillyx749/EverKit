package app.everkit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.everkit.core.Band
import app.everkit.core.Block
import app.everkit.core.BoltCircle
import app.everkit.core.Capacitor
import app.everkit.core.ConfigKind
import app.everkit.core.InputError
import app.everkit.core.Logic
import app.everkit.core.Quantity
import app.everkit.core.Resistor

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResistorPage(m: AppViewModel) {
    val kinds = listOf("Read the bands", "Find the bands", "Printed code")
    var what by rememberSaveable { mutableStateOf(kinds[0]) }
    var names by rememberSaveable { mutableStateOf(listOf(Band.BROWN, Band.BLACK, Band.RED, Band.GOLD).map { it.name }) }
    var at by rememberSaveable { mutableIntStateOf(0) }
    var typed by rememberSaveable { mutableStateOf("4.7k") }; var code by rememberSaveable { mutableStateOf("472") }; var cap by rememberSaveable { mutableStateOf(false) }
    Pick(kinds, what, { it }) { what = it }
    when (what) {
        kinds[0] -> {
            val bands = names.map { Band.valueOf(it) }
            Pick(listOf(4, 5), bands.size, { "$it bands" }) { n -> if (n != bands.size) { names = (if (n == 5) bands.take(2) + Band.BLACK + bands.drop(2) else bands.take(2) + bands.drop(3)).map { it.name }; at = 0 } }
            Drawing(bands, at) { at = it }
            Quiet("Tap a band, then its colour. Start from the end furthest from gold or silver.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Resistor.allowed(at, bands.size).forEach { b -> FilterChip(bands[at] == b, { names = names.toMutableList().also { it[at] = b.name }; if (at < bands.size - 1) at++ }, { Text(b.title) }, leadingIcon = { Spot(b) }) } }
            val v = Resistor.read(bands); Answer(m, "${Resistor.show(v.ohms)} ±${Quantity.show(v.tolerance)}%", "Between ${Resistor.show(v.ohms * (1 - v.tolerance / 100))} and ${Resistor.show(v.ohms * (1 + v.tolerance / 100))}", bands.joinToString(", ") { it.title.lowercase() })
        }
        kinds[1] -> {
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("Ohms, such as 4.7k or 1M") }, singleLine = true, keyboardOptions = codeKeys)
            val o = Quantity.parse(typed.replace("Ω", ""))
            if (o == null) { if (typed.isNotBlank()) Wrong(InputError("That is not a number.")); return }
            runCatching { Resistor.nearest(o) }.fold({ (a, b) ->
                if (a == b) Text("${Resistor.show(a)} is a common value.") else { Text("${Resistor.show(o)} is not a common value. The ones on either side are ${Resistor.show(a)} and ${Resistor.show(b)}.") }
            }, { Wrong(it) })
            for ((n, last) in listOf(4 to Band.GOLD, 5 to Band.BROWN)) runCatching { Resistor.bands(o, n, last) }.fold({ b -> Part("$n bands, ±${Quantity.show(last.tolerance!!)}%"); Drawing(b, -1) {}; Text(b.joinToString(", ") { it.title }) }, { Part("$n bands"); Quiet(it.message.orEmpty()) })
        }
        else -> {
            Pick(listOf(false, true), cap, { if (it) "Capacitor" else "Resistor" }) { cap = it; code = if (it) "104K" else "472" }
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("What is printed on it") }, singleLine = true, keyboardOptions = codeKeys)
            if (code.isNotBlank()) runCatching { if (cap) Capacitor.marking(code).let { (f, t) -> Capacitor.show(f) + (t?.let { " $it" } ?: "") } else Resistor.show(Resistor.marking(code)) }.fold({ Answer(m, it, null, code) }, { Wrong(it) })
            Quiet(if (cap) "Two digits and then how many zeros, in picofarads. A letter gives the tolerance." else "Digits and then how many zeros. R, K or M stands where the decimal point goes.")
        }
    }
}
@Composable private fun Answer(m: AppViewModel, text: String, more: String?, from: String) { Text(text, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary); more?.let { Quiet(it) }; Keep("$text ($from)") { m.newNote(text, "$text\n\nFrom: $from") } }
@Composable private fun Spot(b: Band) = Box(Modifier.size(18.dp).background(Color(b.argb), CircleShape).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
@Composable
private fun Drawing(bands: List<Band>, at: Int, pick: (Int) -> Unit) = Row(Modifier.fillMaxWidth().height(72.dp).background(Color(0xFFE8D3A9), RoundedCornerShape(20.dp)).padding(horizontal = 20.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
    bands.forEachIndexed { i, b ->
        Column(Modifier.width(44.dp).fillMaxHeight().then(if (at >= 0) Modifier.clickable { pick(i) } else Modifier).semantics(true) { contentDescription = "Band ${i + 1}, ${b.title}" }, Arrangement.Center, Alignment.CenterHorizontally) {
            Box(Modifier.width(22.dp).weight(1f).background(Color(b.argb)).border(0.5.dp, Color(0xFF6B5B3A)))
            if (at >= 0) Box(Modifier.width(44.dp).height(6.dp).background(if (i == at) Color(0xFF1B5E57) else Color.Transparent))
        }
    }
}

@Composable
internal fun LogicPage(m: AppViewModel) {
    var text by rememberSaveable { mutableStateOf("A and not (B or C)") }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Expression") }, keyboardOptions = codeKeys)
    Quiet("Use and, or, not, xor, nand, nor and xnor, or signs such as & | ! ^. Not comes first, then and, then xor, then or.")
    if (text.isBlank()) return
    remember(text) { runCatching { Logic(text).let { it to it.short() } } }.fold({ (l, short) ->
        val rows = (0 until l.rows).map { r -> l.names.indices.map { "${l.bit(r, it)}" } + if (l.at(r)) "1" else "0" }
        Text("Short form: $short", style = MaterialTheme.typography.titleMedium)
        TableView(Block.Table(l.names + "Result", rows))
        val out = "`$text`\n\nShort form: $short\n\n| ${(l.names + "Result").joinToString(" | ")} |\n|${"---|".repeat(l.names.size + 1)}\n" + rows.joinToString("\n") { "| ${it.joinToString(" | ")} |" }
        Keep(out) { m.newNote("Truth table", out) }
    }, { Wrong(it) })
}

@Composable
internal fun HolePage(m: AppViewModel) {
    var count by rememberSaveable { mutableStateOf("6") }; var across by rememberSaveable { mutableStateOf("100") }; var start by rememberSaveable { mutableStateOf("0") }
    @Composable fun Box(v: String, label: String, set: (String) -> Unit) = OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, keyboardOptions = codeKeys)
    Box(count, "Holes") { count = it }; Box(across, "Across the circle, middle to middle") { across = it }; Box(start, "Angle of the first hole, in degrees") { start = it }
    val n = Quantity.parse(count)?.takeIf { it % 1.0 == 0.0 && it in -1e6..1e6 }?.toInt(); val d = Quantity.parse(across); val s = Quantity.parse(start)
    if (n == null || d == null || s == null) { Wrong(InputError("Fill in all three with numbers. Holes has to be a whole one.")); return }
    runCatching { BoltCircle.holes(n, d, s) }.fold({ holes ->
        Text("${show2(BoltCircle.gap(n, d))} straight from one hole to the next", style = MaterialTheme.typography.titleMedium)
        val ink = MaterialTheme.colorScheme.onSurface; val mark = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxWidth().height(220.dp).semantics { contentDescription = "Drawing of $n holes round a circle" }) {
            val r = size.minDimension / 2 - 14.dp.toPx(); val c = center; val dot = minOf(7.dp.toPx(), (r * Math.PI / n * 0.8).toFloat())
            drawCircle(ink.copy(alpha = 0.3f), r, c, style = Stroke(1.dp.toPx())); drawLine(ink.copy(alpha = 0.3f), Offset(c.x - r, c.y), Offset(c.x + r, c.y)); drawLine(ink.copy(alpha = 0.3f), Offset(c.x, c.y - r), Offset(c.x, c.y + r))
            holes.forEach { h -> val p = Offset(c.x + (h.x / d * 2 * r).toFloat(), c.y - (h.y / d * 2 * r).toFloat()); if (h.n == 1) drawCircle(mark, dot, p) else drawCircle(mark, dot, p, style = Stroke(2.dp.toPx())) }
        }
        Quiet("The filled one is hole 1, and they go anticlockwise. X is to the right and Y is up, both from the middle.")
        val rows = holes.map { listOf("${it.n}", show2(it.x), show2(it.y), show2(it.angle) + "°") }; val head = listOf("Hole", "X", "Y", "Angle")
        TableView(Block.Table(head, rows))
        val out = "$count holes on a circle $across across, the first at $start°.\n\n| ${head.joinToString(" | ")} |\n|---|---|---|---|\n" + rows.joinToString("\n") { "| ${it.joinToString(" | ")} |" }
        Keep(out) { m.newNote("Bolt circle, $count holes", out) }
    }, { Wrong(it) })
}
private fun show2(v: Double) = java.math.BigDecimal(v).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().let { if (it.signum() == 0) "0" else it.toPlainString() }

@Composable
internal fun ConfigPage(m: AppViewModel) {
    val all = ConfigKind.entries.map { it.title } + "JSON to YAML"
    var what by rememberSaveable { mutableStateOf(all[0]) }
    Pick(all, what, { it }) { what = it }
    val kind = ConfigKind.entries.firstOrNull { it.title == what }
    // A broken TOML file can still pass as YAML, so the ending of its name decides.
    Paper(m, "config", if (kind == null) "JSON" else what) { n -> val end = n.substringAfterLast('.', "").lowercase(); (ConfigKind.entries.firstOrNull { end in it.ends }?.title ?: "JSON to YAML".takeIf { end == "json" })?.let { what = it } }
    val text = m.bench["config"].orEmpty()
    if (text.isBlank()) { Quiet("Checks that the file can be read, and names the line if not. It cannot tell whether a program will like the settings."); return }
    val r by produceState<Pair<String, Result<app.everkit.core.ConfigCheck>>?>(null, text, what) { value = null; value = what to kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { kind?.check(text) ?: app.everkit.core.ConfigCheck("Turned into YAML.", emptyList(), ConfigKind.toYaml(text)) } } }
    val now = r?.takeIf { it.first == what }?.second ?: run { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    now.fold({ c ->
        Text(c.says, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        c.notes.forEach { Text(it) }
        c.json?.let { Part(if (kind == null) "As YAML" else "As JSON"); Outcome(m, it, "Settings", if (kind == null) "yaml" else "json") }
    }, { Wrong(it) })
    Quiet("If there are passwords or keys in it, do not save it to an ordinary note. Use a private note instead.")
}
