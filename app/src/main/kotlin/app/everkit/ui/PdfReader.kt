package app.everkit.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.fileforge.pdf.Pages
import com.fileforge.pdf.pagesWith
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The PDF being read. Kept while EverKit is open, so the page is not lost by looking something up. */
class OpenPdf(val file: File, val name: String) { val place = LazyListState(); var zoom by mutableFloatStateOf(1f) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PdfPage(m: AppViewModel, modifier: Modifier) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(m::readPdf) }
    val pdf = m.pdf
    Column(modifier.fillMaxSize()) {
        if (pdf == null) return@Column Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text("Read a PDF from anywhere on this phone. To join, split, sign or change one, use the file tools."); Button({ pick.launch(arrayOf("application/pdf")) }, enabled = m.busy == null) { Text("Choose a PDF") }
        }
        key(pdf) { Reading(m, pdf) { pick.launch(arrayOf("application/pdf")) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Reading(m: AppViewModel, pdf: OpenPdf, other: () -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    val doc by produceState<Pages?>(null) {
        var d: Pages? = null
        try { d = withContext(Dispatchers.IO) { Pages(pdf.file) }; value = d } catch (e: com.fileforge.core.ToolException) { problem = e.message } catch (e: java.io.IOException) { problem = "This PDF could not be opened." }
        awaitDispose { d?.let { x -> Thread { x.close() }.start() } }
    }
    var tools by remember { mutableStateOf(false) }; var find by remember { mutableStateOf("") }; var hits by remember { mutableStateOf<Pair<Boolean, List<Int>>?>(null) }; var looking by remember { mutableStateOf(false) }
    val now by remember { derivedStateOf { pdf.place.firstVisibleItemIndex } }
    fun goTo(i: Int) { scope.launch { pdf.place.scrollToItem(i) } }
    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(pdf.name, maxLines = 1); doc?.let { Quiet("Page ${now + 1} of ${it.count}") } }
        TextButton({ pdf.zoom = (pdf.zoom / 1.5f).coerceAtLeast(1f) }, enabled = pdf.zoom > 1f) { Text("−") }; TextButton({ pdf.zoom = (pdf.zoom * 1.5f).coerceAtMost(MOST) }, enabled = pdf.zoom < MOST) { Text("+") }
        TextButton({ tools = !tools }) { Text(if (tools) "Less" else "More") }
    }
    if (tools) Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        fun search() { val d = doc ?: return; if (find.isBlank() || looking) return
            keys?.hide()
            find.trim().toIntOrNull()?.let { n -> if (n in 1..d.count) { hits = null; return goTo(n - 1) } else m.message = "This PDF has ${count(d.count, "page")}. Looking for $n in the words instead." }
            looking = true; scope.launch { try { hits = withContext(Dispatchers.IO) { pagesWith(pdf.file, find.trim()) { ensureActive() } }; hits?.second?.let { l -> l.firstOrNull { it >= now } ?: l.firstOrNull() }?.let(::goTo) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; m.message = "The words in this PDF could not be read." } finally { looking = false } } }
        OutlinedTextField(find, { find = it; hits = null }, Modifier.fillMaxWidth(), label = { Text("Words to find, or a page number") }, singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { search() },
            trailingIcon = { TextButton({ search() }, enabled = !looking) { Text("Go") } })
        if (looking) LinearProgressIndicator(Modifier.fillMaxWidth())
        hits?.let { (words, l) ->
            if (!words) Quiet("The pages are pictures, so there are no words to find. File tools has one that reads them.") else if (l.isEmpty()) Quiet("Not found.") else Row(verticalAlignment = Alignment.CenterVertically) {
                Quiet("On ${count(l.size, "page")}", Modifier.weight(1f)); TextButton({ goTo(l.lastOrNull { it < now } ?: l.last()) }) { Text("Previous") }; TextButton({ goTo(l.firstOrNull { it > now } ?: l.first()) }) { Text("Next") }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ m.useFiles(listOf(phoneUri(c, pdf.file))) }) { Text("File tools") }; OutlinedButton({ m.shared("", "", listOf(phoneUri(c, pdf.file))) }) { Text("Put in a note") }
            OutlinedButton({ share(c, m, listOf(pdf.file)) }) { Text("Share") }; OutlinedButton(other) { Text("Open another") }
        }
    }
    problem?.let { Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) { Text(it, color = MaterialTheme.colorScheme.error); OutlinedButton({ m.useFiles(listOf(phoneUri(c, pdf.file))) }) { Text("File tools") }; OutlinedButton(other) { Text("Open another") } } }
    val d = doc ?: return
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest).pointerInput(Unit) {
        // Two fingers zoom. One finger is left alone, so that it scrolls.
        awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); do { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.changes.count { it.pressed } > 1) { pdf.zoom = (pdf.zoom * e.calculateZoom()).coerceIn(1f, MOST); e.changes.forEach { it.consume() } } } while (e.changes.any { it.pressed }) }
    }) {
        val wide = maxWidth * pdf.zoom; val px = with(LocalDensity.current) { maxWidth.toPx() }
        // Drawn again only when the zoom has changed enough to see.
        val sharp by remember { derivedStateOf { kotlin.math.ceil(pdf.zoom * 2) / 2 } }
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            LazyColumn(Modifier.width(wide).fillMaxHeight(), pdf.place, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(d.count) { i ->
                    var shape by remember { mutableFloatStateOf(d.shape(i)) }
                    val picture by produceState<Bitmap?>(null, sharp) {
                        withContext(Dispatchers.IO) { runCatching { val (w, h) = d.size(i); shape = w / h.toFloat(); d.render(i, px * sharp / w, 9_000_000) }.getOrNull() }?.let { value = it }
                    }
                    Box(Modifier.fillMaxWidth().aspectRatio(shape).background(Color.White)) { picture?.let { Image(it.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxSize()) } }
                }
            }
        }
    }
}
private const val MOST = 5f
