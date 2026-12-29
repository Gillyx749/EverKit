package app.everkit.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.everkit.core.Article
import app.everkit.core.Block
import app.everkit.core.ExpressionError
import app.everkit.core.Formula
import app.everkit.core.Guide
import app.everkit.core.Knowledge
import app.everkit.core.Markdown
import app.everkit.core.Quantity
import app.everkit.core.Source
import app.everkit.data.VaultState
import java.time.format.DateTimeFormatter
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.launch
import app.everkit.R

/** Everything built in, and what is inside each. */
internal class Entry(val id: String, val title: String, val pack: String, val about: String, val marks: List<Mark>)
internal fun entries(words: List<String> = emptyList()): List<Entry> =
    (Knowledge.guides.filter { it.matches(words) }.map { Entry(it.id, it.title, it.pack, it.about, listOf(Mark.STEPS)) } +
        Knowledge.articles.filter { it.matches(words) }.map { a -> Entry(a.id, a.title, a.pack, a.about, listOfNotNull(Mark.CALCULATOR.takeIf { a.formulas.isNotEmpty() }, Mark.TABLE.takeIf { a.hasTable }, Mark.COMMANDS.takeIf { a.hasCommands })) })
        .sortedByDescending { e -> words.count { e.title.contains(it, true) } }

@Composable
internal fun EntryRow(e: Entry, m: AppViewModel, s: VaultState.Open) = ThingRow(iconFor(e.id), e.title, e.about, e.marks, e.id in s.stars, { m.star(e.id, e.id !in s.stars) }) { m.openItem(e.id) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Library(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val find = m.libraryQuery; val only = m.libraryMark
    val words = find.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val mine = s.notes.filter { n -> n.path.startsWith(Knowledge.FOLDER + "/") && words.all { n.note.title.contains(it, true) || n.note.body.contains(it, true) || n.note.tags.any { t -> t.contains(it, true) } } }
    val found = remember(find, only) { entries(words).filter { only == null || only in it.marks } }
    LazyColumn(modifier.fillMaxSize(), m.libraryList, contentPadding = PaddingValues(bottom = 96.dp)) {
        item(key = "find") { FindBox(find, "Search knowledge") { m.libraryQuery = it } }
        item(key = "kinds") { FlowRow(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            for (k in listOf(Mark.STEPS, Mark.CALCULATOR, Mark.TABLE, Mark.COMMANDS)) FilterChip(only == k, { m.libraryMark = if (only == k) null else k }, { Text(k.label) }, leadingIcon = { Picture(k.icon) })
        } }
        // Searching or choosing a kind gives a short plain list, with nothing left to open.
        if (words.isNotEmpty() || only != null) {
            if (only == null) items(mine, key = { it.path }) { NoteRow(it) { m.openItem(it.note.id) } }
            items(found, key = { it.id }) { EntryRow(it, m, s) }
            if (found.isEmpty() && (mine.isEmpty() || only != null)) item { Quiet("Nothing found" + (if (words.isEmpty()) "." else " for “${find.trim()}”."), Modifier.padding(16.dp)) }
            return@LazyColumn
        }
        item(key = "lately") { Column { Lately(m, s, false) } }
        item(key = "browse") { Heading("Browse") }
        fun key(name: String) = "knowledge $name"
        if (mine.isNotEmpty()) shelf(Shelf("Yours", "", "Articles you wrote or copied", R.drawable.i_edit_note), mine.size, m.look.isOpen(key("Yours")), { m.look.toggle(key("Yours")) }) { items(mine, key = { it.path }) { NoteRow(it) { m.openItem(it.note.id) } } }
        val (guides, articles) = found.partition { Mark.STEPS in it.marks }
        shelf(Shelf(GUIDES, "", "Answer a few questions to fix a problem", R.drawable.i_checklist), guides.size, m.look.isOpen(key(GUIDES)), { m.look.toggle(key(GUIDES)) }) { items(guides, key = { it.id }) { EntryRow(it, m, s) } }
        for ((pack, list) in articles.groupBy { it.pack }) shelf(packShelf(pack), list.size, m.look.isOpen(key(pack)), { m.look.toggle(key(pack)) }) { items(list, key = { it.id }) { EntryRow(it, m, s) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArticleScreen(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val a = m.item?.let(Knowledge::articleOf) ?: return
    val scroll = rememberScrollState(); val scope = rememberCoroutineScope(); var sums by remember { mutableIntStateOf(0) }
    Column(modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(horizontal = 16.dp).widthIn(max = 720.dp), Arrangement.spacedBy(12.dp)) {
        Text(a.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        a.applies?.let { Quiet(it) }
        if (a.formulas.isNotEmpty()) AssistChip({ scope.launch { scroll.animateScrollTo(sums) } }, { Text(if (a.formulas.size == 1) "Go to the calculator" else "Go to the ${a.formulas.size} calculators") }, leadingIcon = { Picture(R.drawable.i_calculate) })
        MarkdownView(a.body)
        if (a.formulas.isNotEmpty()) Spacer(Modifier.onPlaced { sums = it.positionInParent().y.toInt() })
        a.formulas.forEach { key(it.id) { Calculator(it) } }
        Mine(m, s, a.id)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ m.noteAbout(a.id) }) { Text("Add a note") }
            OutlinedButton({ m.copyArticle(a) }) { Text("Make my own copy") }
        }
        if (a.see.isNotEmpty()) {
            Label("See also")
            a.see.forEach { id -> Text(Knowledge.title(id).orEmpty(), Modifier.fillMaxWidth().clickable { m.openItem(id) }.padding(vertical = 12.dp)) }
        }
        Sources(a.sources, "Revision ${a.revision}. Built in, so it cannot be changed. Written for EverKit from these sources.")
    }
}

@Composable private fun Label(t: String) = Text(t, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

/** The owner's notes and copies that belong to a built-in article or guide. */
@Composable
private fun Mine(m: AppViewModel, s: VaultState.Open, id: String) {
    val notes = s.notes.filter { !it.inTrash && (id in it.note.links || Knowledge.origin(it.note)?.first == id) }
    val others = s.tasks.filter { id in it.task.links && it.task.trashedAt == null && "tasks" !in s.off }.map { it.task.id to "To-do: ${it.task.title}" } +
        s.records.filter { id in it.record.links && it.record.trashedAt == null && it.record.kind.section !in s.off }.map { it.record.id to "${it.record.kind.label}: ${it.record.title}" }
    if (notes.isEmpty() && others.isEmpty()) return
    Label("Yours")
    (notes.map { it.note.id to it.note.title + if (Knowledge.origin(it.note)?.first == id) " (your copy)" else "" } + others).forEach { (k, t) ->
        Text(t, Modifier.fillMaxWidth().clickable { m.openItem(k) }.padding(vertical = 12.dp))
    }
}

@Composable
internal fun Sources(list: List<Source>, about: String) {
    Label("Sources")
    val open = handler()
    list.forEach {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Open in browser") { open.openUri(it.url) }.padding(vertical = 8.dp)) {
            Text(it.title, color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline, style = MaterialTheme.typography.bodyMedium)
            Quiet("${it.by}. Read ${it.seen.format(DateTimeFormatter.ofPattern("d MMM yyyy"))}.")
        }
    }
    Quiet(about, Modifier.padding(bottom = 24.dp))
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun Calculator(f: Formula, showTitle: Boolean = true, keep: Boolean = true, save: ((String) -> Unit)? = null) {
    val typed = remember { mutableStateMapOf<String, String>().apply { f.example.forEach { (k, v) -> put(k, Quantity.show(v, 12)) } } }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            if (showTitle) Text(f.title, style = MaterialTheme.typography.titleMedium)
            if (showTitle) Text(f.expression, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
            f.variables.forEach { v ->
                if (v.choices.isNotEmpty()) {
                    Text(v.name)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { v.choices.forEach { (n, x) -> val t = Quantity.show(x, 12); CardChip(typed[v.symbol] == t, n) { typed[v.symbol] = t } } }
                    return@forEach
                }
                val bad = Quantity.parse(typed[v.symbol].orEmpty()) == null
                OutlinedTextField(typed[v.symbol].orEmpty(), { typed[v.symbol] = it }, Modifier.fillMaxWidth(), label = { Text(if (showTitle) "${v.name} (${v.symbol})" else v.name) }, isError = bad && typed[v.symbol]?.isNotEmpty() == true,
                    prefix = if (v.unit == "$") { { Text("$") } } else null, suffix = if (v.unit == "$" || v.unit.isEmpty()) null else { { Text(v.unit) } }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false))
            }
            val answer = runCatching {
                f.answers(f.variables.mapNotNull { v ->
                    val t = typed[v.symbol].orEmpty()
                    if (t.isBlank()) null else v.symbol to (Quantity.parse(t) ?: throw ExpressionError("${v.name} is not a number EverKit can read."))
                }.toMap())
            }
            answer.onSuccess { lines ->
                lines.forEachIndexed { i, (l, v) -> Text("$l: $v", style = if (i == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge, color = if (i == 0) MaterialTheme.colorScheme.primary else Color.Unspecified) }
                if (save != null && keep) {
                    val text = (f.variables.map { it.name to typed[it.symbol].orEmpty().let { t -> it.choices.firstOrNull { c -> Quantity.show(c.second, 12) == t }?.first ?: if (it.unit == "$") "$$t" else "$t ${it.unit}".trim() } } + lines).joinToString("\n") { (l, v) -> "- $l: $v" }
                    Keep(text) { save(text) }
                    var how by rememberSaveable { mutableStateOf(false) }
                    TextButton({ how = !how }) { Text(if (how) "Hide how it is worked out" else "How it is worked out") }
                    if (how) { Text("${f.result} = ${f.expression}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium); f.variables.forEach { Quiet("${it.symbol} is ${it.name.replaceFirstChar(Char::lowercase)}") } }
                }
            }
                .onFailure { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** A choice inside a card, where the usual shade of a chosen chip can hardly be seen. */
@Composable
internal fun CardChip(on: Boolean, label: String, pick: () -> Unit) = FilterChip(on, pick, { Text(label) }, leadingIcon = if (on) { { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } } else null)

// ---- troubleshooting ----

@Composable
fun GuideScreen(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val g = m.item?.let(Knowledge::guideOf) ?: return
    // What was answered so far. The step on screen follows from it, so going back is dropping the last answer.
    var given by rememberSaveable(g.id) { mutableStateOf(listOf<Int>()) }
    val path = trail(g, given)
    val now = g.steps.getValue(path.last().first)
    // Back undoes the last answer first, so that one press cannot lose the whole guide.
    BackHandler(given.isNotEmpty()) { given = given.dropLast(1) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).widthIn(max = 720.dp), Arrangement.spacedBy(12.dp)) {
        Text(g.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                SelectionContainer { Text(now.text, style = MaterialTheme.typography.bodyLarge) }
                now.why?.let { Quiet(it) }
                now.answers.forEachIndexed { i, a -> Button({ given = given + i }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(a.text) } }
            }
        }
        if (given.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ given = given.dropLast(1) }) { Text("Previous step") }
                TextButton({ given = emptyList() }) { Text("Start again") }
            }
            Button({ m.saveFindings(g, findings(g, given)) }) { Text("Save as a note") }
            Label("So far")
            path.dropLast(1).forEach { (id, answer) -> Column { Quiet(g.steps.getValue(id).text.substringBefore("\n")); Text(answer.orEmpty()) } }
        }
        Mine(m, s, g.id)
        Sources(g.sources, "Revision ${g.revision}. Written for EverKit from ${if (g.sources.size == 1) "this source" else "these sources"}.")
    }
}

/** Each step reached and the answer given there. The last has no answer yet. */
internal fun trail(g: Guide, given: List<Int>): List<Pair<String, String?>> = buildList {
    var at = g.start
    for (i in given) { val a = g.steps.getValue(at).answers[i]; add(at to a.text); at = a.next }
    add(at to null)
}
internal fun findings(g: Guide, given: List<Int>): String = trail(g, given).joinToString("\n\n") { (id, answer) ->
    val t = g.steps.getValue(id).text
    if (answer != null) "- $t\n  **$answer**".replace("\n\n", "\n") else if (g.steps.getValue(id).answers.isEmpty()) "## Result\n$t" else "## Stopped at\n$t"
}

// ---- reading Markdown ----

/** The note being edited, set out for reading. */
@Composable
fun Reader(m: AppViewModel, modifier: Modifier) {
    val d = m.draft as? NoteDraft ?: return
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).widthIn(max = 720.dp), Arrangement.spacedBy(12.dp)) {
        Text(d.title.ifBlank { "Untitled" }, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        MarkdownView(d.body)
        Spacer(Modifier.height(24.dp))
    }
}

/** Web links open in the browser. Without one, nothing happens instead of a crash. */
@Composable
private fun handler(): UriHandler {
    val real = LocalUriHandler.current
    return remember(real) { object : UriHandler { override fun openUri(uri: String) { runCatching { real.openUri(uri) } } } }
}
private fun AnnotatedString.Builder.link(text: String, url: String, colour: Color, open: UriHandler) =
    if (url.startsWith("https://") || url.startsWith("http://")) withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = colour, textDecoration = TextDecoration.Underline))) { open.openUri(url) }) { append(text) }
    else append("$text ($url)")

@Composable
private fun inline(text: String): AnnotatedString {
    val link = MaterialTheme.colorScheme.primary
    val shade = MaterialTheme.colorScheme.surfaceContainerHighest
    val open = handler()
    return remember(text, link, shade) {
        buildAnnotatedString {
            for (p in Markdown.spans(text)) withStyle(SpanStyle(fontWeight = if (p.bold) FontWeight.SemiBold else null, fontStyle = if (p.italic) FontStyle.Italic else null,
                fontFamily = if (p.code) FontFamily.Monospace else null, background = if (p.code) shade else Color.Unspecified)) {
                p.link?.let { link(p.text, it, link, open) } ?: append(p.text)
            }
        }
    }
}

@Composable
fun MarkdownView(source: String) {
    val blocks = remember(source) { Markdown.parse(source) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (b in blocks) when (b) {
            is Block.Heading -> Text(inline(b.text), Modifier.padding(top = 8.dp).semantics { heading() }, style = if (b.level <= 2) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
            is Block.Text -> SelectionContainer { Text(inline(b.text)) }
            is Block.Point -> Row(Modifier.padding(start = (b.depth.coerceAtMost(6) * 20).dp)) {
                Text(when (b.done) { null -> b.mark; true -> "☑"; false -> "☐" }, Modifier.widthIn(min = 24.dp)); Text(inline(b.text))
            }
            is Block.Code -> CodeBlock(b.text)
            is Block.Quote -> Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) { Text(inline(b.text), Modifier.padding(16.dp)) }
            is Block.Table -> TableView(b)
            Block.Rule -> HorizontalDivider()
        }
    }
}

@Composable
private fun CodeBlock(text: String) {
    val c = LocalContext.current
    var copied by remember(text) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small), verticalAlignment = Alignment.CenterVertically) {
        // Long lines wrap. If they ran off the side, the part of a command that matters most could go unseen.
        val shown = remember(text) { Regex("(?<=\\s)/(?=\\S)").replace(text, "/\u2060") } // keeps a switch such as /E whole at the end of a line. Copy gives the text without it.
        Box(Modifier.weight(1f)) { Text(shown, Modifier.semantics { contentDescription = text }.padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium.copy(textIndent = TextIndent(restLine = 16.sp))) }
        TextButton({
            c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Command", text))
            copied = Build.VERSION.SDK_INT < 33 // newer versions of Android show their own notice
        }) { Text(if (copied) "Copied" else "Copy") }
    }
}

/** No column is narrower than its longest word. What is left is shared by how much is in each, and a table that still does not fit scrolls sideways. */
@Composable
internal fun TableView(t: Block.Table) = BoxWithConstraints {
    val measure = rememberTextMeasurer(0)
    val density = LocalDensity.current
    val plain = MaterialTheme.typography.bodyMedium
    val bold = plain.copy(fontWeight = FontWeight.SemiBold)
    val widths = remember(t, maxWidth, density, plain) {
        val columns = t.head.indices.map { i -> listOf(t.head[i]) + t.rows.map { it[i] } }
        val least = columns.map { c -> c.maxOf { cell -> with(density) { measure.measure(cell.split(' ').maxBy { it.length }.replace("`", "").replace("**", ""), bold).size.width.toDp() } }.coerceAtMost(240.dp) + 14.dp }
        val share = columns.map { c -> c.maxOf { it.length }.coerceIn(3, 40).toFloat() }
        val spare = (maxWidth - least.fold(0.dp) { a, b -> a + b }).coerceAtLeast(0.dp)
        least.mapIndexed { i, w -> w + spare * (share[i] / share.sum()) }
    }
    val slide = rememberScrollState()
    Column {
    if (slide.maxValue in 1 until Int.MAX_VALUE) Quiet("Slide the table sideways to see the rest.", Modifier.padding(bottom = 4.dp))
    Column(Modifier.horizontalScroll(slide)) {
        val total = Modifier.width(widths.fold(0.dp) { a, b -> a + b })
        (listOf(t.head) + t.rows).forEachIndexed { n, row ->
            Row(if (n == 0) total.background(MaterialTheme.colorScheme.surfaceContainerHigh) else total) {
                widths.forEachIndexed { i, w -> Text(inline(row[i]), Modifier.width(w).padding(horizontal = 6.dp, vertical = 8.dp), style = if (n == 0) bold else plain) }
            }
            HorizontalDivider(total)
        }
    }
    }
}
