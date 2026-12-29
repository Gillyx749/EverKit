package com.fileforge.app

import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fileforge.core.*
import com.fileforge.media.FFmpegEngine
import com.fileforge.pdf.Pages
import kotlinx.coroutines.*
import java.io.File

/** A private copy for previews, removed when the preview closes. */
suspend fun preview(u: Uri): File = withContext(Dispatchers.IO) { Storage.copyIn(u, Storage.info(u).first, File(Forge.app.cacheDir, "preview/${System.nanoTime()}")) }

/** Something with pages to look at: a PDF, or a single picture. */
private interface Leaves : AutoCloseable { val count: Int; fun render(i: Int, scale: Float, max: Long): Bitmap }
private fun leaves(f: File): Leaves = if (Names.ext(f.name) == "pdf") Pages(f).let { p -> object : Leaves { override val count get() = p.count; override fun render(i: Int, scale: Float, max: Long) = p.render(i, scale, max); override fun close() = p.close() } }
    else com.fileforge.ocr.Scan.load(f, 2000).let { b -> object : Leaves { override val count = 1; override fun render(i: Int, scale: Float, max: Long) = b; override fun close() = Unit } }
private class Doc(val pages: Leaves?, val error: String?)
@Composable private fun openDoc(u: Uri): Doc? { var d by remember(u) { mutableStateOf<Doc?>(null) }
    DisposableEffect(u) { var f: File? = null; val s = CoroutineScope(Dispatchers.IO); s.launch { d = try { f = preview(u); Doc(leaves(f!!), null) } catch (e: ToolException) { Doc(null, e.message) } }
        onDispose { s.cancel(); val p = d?.pages; CoroutineScope(Dispatchers.IO).launch { runCatching { p?.close() }; f?.parentFile?.deleteRecursively() } } }
    return d }
@Composable fun Sheet(title: String, close: () -> Unit, done: (() -> Unit)?, body: @Composable ColumnScope.() -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) { Surface(Modifier.fillMaxSize()) { Column(Modifier.safeDrawingPadding().padding(16.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { TextButton(close) { Text("Cancel") }; Text(title, Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center); Button({ done?.invoke() }, enabled = done != null) { Text("Done") } }; body() } } }

@Composable fun PagePicker(u: Uri, start: String, close: () -> Unit, done: (String) -> Unit) { val doc = openDoc(u); val chosen = remember { mutableStateListOf<Int>() }; val pages = doc?.pages
    LaunchedEffect(pages) { if (pages != null && start.isNotBlank()) runCatching { chosen.addAll(PageSpec.parse(start, pages.count).map { it + 1 }) } }
    Sheet("Tap pages in order", close, if (chosen.isEmpty()) null else ({ done(compact(chosen)) })) { if (doc == null) LinearProgressIndicator(Modifier.fillMaxWidth()); doc?.error?.let { Text(it) }
        if (pages != null) { Row { TextButton({ chosen.clear(); chosen.addAll(1..pages.count) }) { Text("All") }; TextButton({ chosen.clear() }) { Text("None") }; TextButton({ chosen.reverse() }) { Text("Reverse") } }
            LazyVerticalGrid(GridCells.Adaptive(100.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { items(pages.count) { i -> val at = chosen.indexOf(i + 1); val img by produceState<Bitmap?>(null, i) { value = withContext(Dispatchers.IO) { runCatching { pages.render(i, .3f, 90_000) }.getOrNull() } }
                Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable { if (at >= 0) chosen.removeAt(at) else chosen.add(i + 1) }.border(if (at >= 0) 3.dp else 1.dp, if (at >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)).padding(6.dp).semantics { selected = at >= 0 }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(120.dp)) { img?.let { Image(it.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxSize()) } }; Text(if (at >= 0) "Page ${i + 1}  ·  #${at + 1}" else "Page ${i + 1}", style = MaterialTheme.typography.labelSmall) } } } } } }
private fun compact(l: List<Int>): String { val o = mutableListOf<String>(); var i = 0; while (i < l.size) { var j = i; while (j + 1 < l.size && l[j + 1] == l[j] + 1) j++; o += if (j - i >= 1) "${l[i]}-${l[j]}" else "${l[i]}"; i = j + 1 }; return o.joinToString(",") }

@Composable fun RegionPicker(u: Uri, start: String, multiple: Boolean, close: () -> Unit, done: (String) -> Unit) { val doc = openDoc(u); val pages = doc?.pages; val list = remember { mutableStateListOf<Region>().apply { runCatching { addAll(Region.parse(start)) } } }; var page by remember { mutableIntStateOf((list.firstOrNull()?.page ?: 1) - 1) }; var live by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }; val ink = MaterialTheme.colorScheme.primary
    Sheet("Drag to draw", close, if (list.isEmpty()) null else ({ done(list.joinToString("|")) })) { if (doc == null) LinearProgressIndicator(Modifier.fillMaxWidth()); doc?.error?.let { Text(it) }
        if (pages != null) { page = page.coerceIn(0, pages.count - 1); Row(verticalAlignment = Alignment.CenterVertically) { TextButton({ page-- }, enabled = page > 0) { Text("Previous") }; Text("${page + 1} / ${pages.count}"); TextButton({ page++ }, enabled = page < pages.count - 1) { Text("Next") }; Spacer(Modifier.weight(1f)); TextButton({ list.removeAt(list.lastIndex) }, enabled = list.isNotEmpty()) { Text("Undo") } }
            val img by produceState<Bitmap?>(null, page) { value = null; value = withContext(Dispatchers.IO) { runCatching { pages.render(page, 2f, 4_000_000) }.getOrNull() } }
            img?.let { b -> Box(Modifier.fillMaxSize(), Alignment.Center) { Box(Modifier.aspectRatio(b.width / b.height.toFloat())) { Image(b.asImageBitmap(), "Page ${page + 1}", Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize().pointerInput(page) { detectDragGestures({ live = it to it }, { live?.let { (a, c) -> val l = (minOf(a.x, c.x) / size.width).coerceIn(0f, 1f); val t = (minOf(a.y, c.y) / size.height).coerceIn(0f, 1f); val r = (maxOf(a.x, c.x) / size.width).coerceIn(0f, 1f); val d = (maxOf(a.y, c.y) / size.height).coerceIn(0f, 1f); if (r - l > .005f && d - t > .003f) { if (!multiple) list.clear(); list.add(Region(page + 1, l, t, r - l, d - t)) } }; live = null }, { live = null }) { e, _ -> live = live?.first?.let { it to e.position } } }) {
                    list.filter { it.page == page + 1 }.forEach { g -> val o = Offset(g.x * size.width, g.y * size.height); val s = Size(g.w * size.width, g.h * size.height); drawRect(ink, o, s, .3f); drawRect(ink, o, s, style = Stroke(4f)) }; live?.let { (a, c) -> drawRect(ink, Offset(minOf(a.x, c.x), minOf(a.y, c.y)), Size(Math.abs(a.x - c.x), Math.abs(a.y - c.y)), style = Stroke(4f)) } } } } } } } }

fun clock(s: Double) = "%d:%06.3f".format(java.util.Locale.ROOT, (s / 60).toInt(), s % 60)
@Composable fun RangeField(p: RangeP, v: String, error: String?, u: Uri?, set: (String) -> Unit) { var wave by remember(u) { mutableStateOf<Pair<Double, FloatArray>?>(null) }; var playing by remember { mutableStateOf(false) }; val c = LocalContext.current; val scope = rememberCoroutineScope(); val player = remember(u) { MediaPlayer() }; val ink = MaterialTheme.colorScheme.primary; val dim = MaterialTheme.colorScheme.outline
    LaunchedEffect(u) { if (u != null) { var f: File? = null; try { f = preview(u); wave = withContext(Dispatchers.IO) { FFmpegEngine.waveform(f, 400) } } catch (_: ToolException) {} finally { withContext(NonCancellable + Dispatchers.IO) { f?.parentFile?.deleteRecursively() } } } }
    DisposableEffect(u) { onDispose { player.release() } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(p.label, style = MaterialTheme.typography.labelLarge); val w = wave; val d = w?.first ?: 0.0; if (u != null && w == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (w != null && d > 0) { val r = runCatching { TimeRange.parse(v) }.getOrNull() ?: TimeRange(0.0, null); val a = r.start.coerceIn(0.0, d); val b = (r.end ?: d).coerceIn(a, d)
            Canvas(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).semantics { contentDescription = "Waveform, ${clock(d)} long" }) { val n = w.second.size; val s = size.width / n; w.second.forEachIndexed { i, x -> val t = d * i / n; val h = (x * size.height * .9f).coerceAtLeast(2f); drawRect(if (t in a..b) ink else dim, Offset(i * s, (size.height - h) / 2), Size((s * .7f).coerceAtLeast(1f), h)) } }
            RangeSlider(a.toFloat()..b.toFloat(), { x -> if (x.endInclusive - x.start > .02f) set("${clock(x.start.toDouble())}-${clock(x.endInclusive.toDouble())}") }, valueRange = 0f..d.toFloat())
            Row(verticalAlignment = Alignment.CenterVertically) { OutlinedButton({ if (playing) { runCatching { player.pause() }; playing = false } else scope.launch { try { withContext(Dispatchers.IO) { player.reset(); player.setDataSource(c, u!!); player.prepare() }; player.seekTo((a * 1000).toLong(), MediaPlayer.SEEK_CLOSEST); player.start(); playing = true; while (playing && player.isPlaying && player.currentPosition < b * 1000) delay(30); if (playing) { player.pause(); playing = false } } catch (e: java.io.IOException) { playing = false } } }) { Text(if (playing) "Stop" else "Play section") }; Text("  ${clock(b - a)} selected") } }
        OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text("Start-end") }, placeholder = { Text("0:10-1:25.5") }, isError = error != null, singleLine = true, supportingText = { Text(error ?: p.help.ifEmpty { "Minutes:seconds, or plain seconds" }) }) } }
