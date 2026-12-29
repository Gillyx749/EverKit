package com.fileforge.app

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fileforge.core.*
import com.fileforge.core.Shape
import com.fileforge.ocr.*
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.*

private fun DrawScope.outline(q: List<Float>, ink: Color, wide: Float) { val p = Path(); for (i in 0..3) { val x = q[i * 2] * size.width; val y = q[i * 2 + 1] * size.height; if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }; p.close(); drawPath(p, ink, .14f); drawPath(p, ink, style = Stroke(wide)) }

private fun frame(img: ImageProxy): Triple<ByteArray, Int, Int> { val y = img.planes[0]; val b = y.buffer; return Edges.frame({ b.get(it).toInt() and 255 }, img.width, img.height, y.rowStride, y.pixelStride, img.imageInfo.rotationDegrees) }

val hasCamera get() = Forge.app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/** Live camera with the detected page outlined. Pictures go to private storage and are deleted once the scan is saved. */
@Composable fun Scanner(close: () -> Unit, done: (List<Uri>) -> Unit) { val c = LocalContext.current; val owner = LocalLifecycleOwner.current; val scope = rememberCoroutineScope()
    var allowed by remember { mutableStateOf(c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }; var error by remember { mutableStateOf<String?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; if (!it) error = "EverKit needs the camera to scan. Allow it in Android's settings for this app, or close this and choose pictures you already have." }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    val shots = remember { mutableStateListOf<File>() }; var quad by remember { mutableStateOf<List<Float>?>(null) }; var shape by remember { mutableFloatStateOf(.75f) }; var auto by remember { mutableStateOf(false) }; var light by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var steady by remember { mutableIntStateOf(0) }; var used by remember { mutableStateOf<List<Float>?>(null) }
    val four3 = remember { ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY) }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setResolutionSelector(four3.build()).build() }
    val view = remember { PreviewView(c).apply { scaleType = PreviewView.ScaleType.FIT_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    var camera by remember { mutableStateOf<Camera?>(null) }; var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }; val worker = remember { Executors.newSingleThreadExecutor() }; val turn = LocalConfiguration.current.orientation
    fun apart(a: List<Float>?, b: List<Float>?) = if (a == null || b == null) 1f else a.zip(b).maxOf { (x, y) -> abs(x - y) }
    fun shoot() { if (busy || camera == null) return; busy = true; val f = File(Storage.scansDir.apply { mkdirs() }, "scan-${System.currentTimeMillis()}.jpg"); used = quad
        capture.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(c), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) { shots += f; busy = false; steady = 0 }
            override fun onError(e: ImageCaptureException) { f.delete(); busy = false; error = "The picture could not be taken. Try again." } }) }
    LaunchedEffect(allowed, turn) { if (!allowed) return@LaunchedEffect; error = null
        try { val p = ProcessCameraProvider.awaitInstance(c); provider = p; val see = Preview.Builder().setResolutionSelector(four3.build()).build().also { it.surfaceProvider = view.surfaceProvider }; view.display?.let { capture.targetRotation = it.rotation }
            val look = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).setResolutionStrategy(ResolutionStrategy(android.util.Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
            look.setAnalyzer(worker) { img -> val (b, w, h) = img.use(::frame); val q = Edges.find(b, w, h); scope.launch { shape = w / h.toFloat(); steady = if (q != null && apart(q, quad) < .02f) steady + 1 else 0; quad = q; if (q == null) used = null
                // Wait until the page holds still, and do not photograph the same page twice.
                if (auto && steady >= 10 && !busy && apart(q, used) > .08f) shoot() } }
            p.unbindAll(); camera = p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, see, capture, look); light = false
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = "The camera could not be opened. Another app may be using it." } }
    DisposableEffect(Unit) { onDispose { provider?.unbindAll(); worker.shutdown() } }
    val quit = { shots.forEach { it.delete() }; close() }
    Sheet(if (shots.isEmpty()) "Scan" else "${shots.size} ${if (shots.size == 1) "page" else "pages"}", quit, if (shots.isEmpty() || busy) null else ({ done(shots.map(Uri::fromFile)) })) {
        error?.let { Text(it, Modifier.padding(vertical = 8.dp), MaterialTheme.colorScheme.error) }; if (!allowed && error != null) OutlinedButton({ ask.launch(Manifest.permission.CAMERA) }) { Text("Ask again") }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { if (allowed) Box(Modifier.aspectRatio(shape).clip(RoundedCornerShape(12.dp))) { AndroidView({ view }, Modifier.fillMaxSize()); val ink = MaterialTheme.colorScheme.primary; Canvas(Modifier.fillMaxSize()) { quad?.let { outline(it, ink, 6f) } } } }
        if (allowed) { Text(when { busy -> "Hold still"; quad == null -> "Point the camera at a page"; auto -> "Page found. Hold still"; else -> "Page found" }, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { FilterChip(auto, { auto = !auto; used = null }, { Text("Automatic") }); Button({ shoot() }, Modifier.height(56.dp), !busy && camera != null) { Text("Take picture") }
                if (camera?.cameraInfo?.hasFlashUnit() == true) FilterChip(light, { light = !light; camera?.cameraControl?.enableTorch(light) }, { Text("Light") }) else Spacer(Modifier.width(64.dp)) }
            TextButton({ shots.removeAt(shots.lastIndex).delete() }, Modifier.align(Alignment.CenterHorizontally), shots.isNotEmpty() && !busy) { Text("Remove last picture") } } } }

private suspend fun <T> withCopy(u: Uri, use: suspend (File) -> T): T { val f = preview(u); return try { withContext(Dispatchers.Default) { use(f) } } finally { withContext(NonCancellable + Dispatchers.IO) { f.parentFile?.deleteRecursively() } } }

/** Thumbnails of the pages as they will be saved. Tapping one opens the corner editor. */
@Composable fun PagesField(files: List<Uri>, shapes: MutableMap<Uri, String>, mode: String, shadows: Boolean) { var edit by remember { mutableStateOf<Uri?>(null) }; if (files.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text("Pages", style = MaterialTheme.typography.labelLarge); Text("Tap a page to adjust its corners or turn it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(files.size) { i -> val u = files[i]; val s = shapes[u] ?: "auto"; var found by remember(u) { mutableStateOf(true) }
            val img by produceState<Result<Bitmap>?>(null, u, s, mode, shadows) { value = try { Result.success(withCopy(u) { f -> val b = Scan.load(f, 1100); val p = Shape.parse(s); val c = p.corners ?: Scan.corners(b).also { found = it != null } ?: Shape.FULL; Scan.flatten(b, c, p.turn ?: 0, 520).also { b.recycle(); Scan.clean(it, mode, shadows, false) } }) } catch (e: ToolException) { Result.failure(e) } }
            Column(Modifier.width(120.dp).clip(RoundedCornerShape(8.dp)).clickable { edit = u }.background(MaterialTheme.colorScheme.surfaceContainer).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(140.dp).fillMaxWidth(), Alignment.Center) { val r = img; if (r == null) CircularProgressIndicator() else r.getOrNull()?.let { Image(it.asImageBitmap(), "Page ${i + 1}, tap to adjust", Modifier.fillMaxSize()) } ?: Text("Cannot be read", style = MaterialTheme.typography.bodySmall) }
                Text(if (s == "auto" && !found) "Page ${i + 1}: no edges found" else "Page ${i + 1}", style = MaterialTheme.typography.labelSmall, maxLines = 2) } } } }
    edit?.let { u -> CornerEditor(u, shapes[u] ?: "auto", mode, shadows, { edit = null }) { shapes[u] = it; edit = null } } }

@Composable private fun CornerEditor(u: Uri, start: String, mode: String, shadows: Boolean, close: () -> Unit, done: (String) -> Unit) { val s = remember { Shape.parse(start) }; var q by remember { mutableStateOf(s.corners) }; var turn by remember { mutableStateOf(s.turn) }; var show by remember { mutableStateOf(false) }; var note by remember { mutableStateOf<String?>(null) }; val scope = rememberCoroutineScope()
    val img by produceState<Bitmap?>(null, u) { try { value = withCopy(u) { Scan.load(it, 1600) }.also { b -> if (q == null) q = withContext(Dispatchers.Default) { Scan.corners(b) } ?: Shape.FULL.also { note = "No page edges were found. Drag the corners onto the page." } } } catch (e: ToolException) { note = e.message } }
    val ok = q?.let(Scan::usable) == true
    Sheet("Adjust page", close, if (!ok) null else ({ done(Shape(q, turn).toString()) })) { val b = img; val c = q; note?.let { Text(it, Modifier.padding(vertical = 4.dp)) }; if (!ok && c != null) Text("The corners cross over each other.", color = MaterialTheme.colorScheme.error)
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp), Alignment.Center) { if (b == null || c == null) { if (note == null) CircularProgressIndicator() } else if (show && ok) { val r by produceState<Bitmap?>(null, c, turn, mode, shadows) { value = withContext(Dispatchers.Default) { Scan.flatten(b, c, turn ?: 0, 1500).also { Scan.clean(it, mode, shadows, false) } } }; r?.let { Image(it.asImageBitmap(), "Result", Modifier.fillMaxSize()) } ?: CircularProgressIndicator() }
            else Box(Modifier.aspectRatio(b.width / b.height.toFloat())) { val ink = MaterialTheme.colorScheme.primary; var held by remember { mutableIntStateOf(-1) }; Image(b.asImageBitmap(), "Picture with the page outline", Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize().pointerInput(b) { detectDragGestures({ at -> val now = q!!; held = (0..3).minBy { hypot(now[it * 2] * size.width - at.x, now[it * 2 + 1] * size.height - at.y) } }, { held = -1 }, { held = -1 }) { e, by -> e.consume(); if (held >= 0) q = q!!.toMutableList().also { l -> l[held * 2] = (l[held * 2] + by.x / size.width).coerceIn(0f, 1f); l[held * 2 + 1] = (l[held * 2 + 1] + by.y / size.height).coerceIn(0f, 1f) } } }) {
                    outline(c, ink, 5f); for (i in 0..3) { val o = Offset(c[i * 2] * size.width, c[i * 2 + 1] * size.height); drawCircle(Color.White, if (i == held) 40f else 28f, o, if (i == held) .3f else .6f); drawCircle(ink, if (i == held) 40f else 28f, o, style = Stroke(5f)) } } } }
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { FilterChip(show, { show = !show }, { Text("Preview") }, enabled = ok); OutlinedButton({ turn = ((turn ?: 0) + 90) % 360; show = true }) { Text("Turn") }
            OutlinedButton({ if (b != null) scope.launch { val f = withContext(Dispatchers.Default) { Scan.corners(b) }; if (f == null) note = "No page edges were found." else { q = f; note = null }; show = false } }) { Text("Find page") }; OutlinedButton({ q = Shape.FULL; show = false; note = null }) { Text("Whole picture") } }
        Text(if (turn == null) "Turned upright automatically when saved, if that option is on." else "Turned ${turn}° by hand.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }

@OptIn(ExperimentalLayoutApi::class)
@Composable fun LangField(p: LangP, v: String, error: String?, set: (String) -> Unit) { var more by remember { mutableStateOf(false) }; var n by remember { mutableIntStateOf(0) }; val have by produceState(emptyList<String>(), n) { value = withContext(Dispatchers.IO) { Packs.installed() } }; val on = v.split('+').filter { it.isNotEmpty() }
    LaunchedEffect(have) { if (have.isNotEmpty()) on.filter { it in have }.let { if (it.size != on.size || it.isEmpty()) set(it.ifEmpty { listOf(have.first()) }.joinToString("+")) } }
    Column { Text(p.label, style = MaterialTheme.typography.labelLarge); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { have.forEach { c -> FilterChip(c in on, { set((if (c in on) (on - c).ifEmpty { on } else on + c).joinToString("+")) }, { Text(Packs.name(c)) }) }; TextButton({ more = true }) { Text("More languages") } }
        Text(error ?: "Choosing only the languages you need is faster and more accurate.", style = MaterialTheme.typography.bodySmall, color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
    if (more) Languages { more = false; n++ } }

/** Add, import and remove language packs. */
@Composable fun Languages(close: () -> Unit) { val scope = rememberCoroutineScope(); var n by remember { mutableIntStateOf(0) }; var q by remember { mutableStateOf("") }; var busy by remember { mutableStateOf<String?>(null) }; var part by remember { mutableFloatStateOf(0f) }; var note by remember { mutableStateOf<String?>(null) }
    val have by produceState(emptyList<String>(), n) { value = withContext(Dispatchers.IO) { Packs.installed() } }
    fun go(what: String, f: suspend () -> String) { busy = what; part = 0f; note = null; scope.launch { note = try { withContext(Dispatchers.IO) { f() } } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message ?: "Failed" }; busy = null; n++ } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) go("Checking the file") { "${Packs.name(Packs.import(it))} was added." } }
    Sheet("Languages", close, close) { Text(if (Packs.fetch != null) "Languages are downloaded from the Tesseract project and checked before use." else "This edition cannot use the internet. To add a language, get its .traineddata file from the Tesseract project (tessdata_fast) and add it here.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton({ pick.launch(arrayOf("*/*")) }, enabled = busy == null) { Text("Add from a file") }; OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Search languages") }, singleLine = true)
        busy?.let { Text(it, Modifier.padding(top = 8.dp)); if (part > 0) LinearProgressIndicator({ part }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }; note?.let { Text(it, Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
        val rest = Packs.catalogue.filter { it.code !in have && Packs.canRestore(it) }; fun hit(s: String) = q.trim().lowercase() in s.lowercase()
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) { items(have.filter { hit(Packs.name(it)) }, { "have/$it" }) { c -> Row(verticalAlignment = Alignment.CenterVertically) { Text(Packs.name(c), Modifier.weight(1f), fontWeight = FontWeight.Medium); TextButton({ go("Removing") { Packs.remove(c); "${Packs.name(c)} was removed." } }, enabled = busy == null && have.size > 1) { Text("Remove") } } }
            items(rest.filter { hit(it.name) }, { it.code }) { p -> Row(verticalAlignment = Alignment.CenterVertically) { Text(p.name, Modifier.weight(1f)); Text(bytes(p.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); TextButton({ go("Adding ${p.name}") { Packs.download(p) { x -> part = x }; "${p.name} was added." } }, enabled = busy == null) { Text("Add") } } } } } }

/** Shows a text result for reading, correcting and copying. */
@Composable fun TextSheet(u: Uri, name: String, close: () -> Unit) { val c = LocalContext.current; val scope = rememberCoroutineScope(); var t by remember { mutableStateOf<String?>(null) }; var first by remember { mutableStateOf("") }; var note by remember { mutableStateOf<String?>(null) }; var leave by remember { mutableStateOf(false) }
    LaunchedEffect(u) { try { t = withContext(Dispatchers.IO) { Storage.readText(u, 400_000) }.also { first = it } } catch (e: ToolException) { note = e.message } catch (e: Exception) { note = "The file could not be opened. It may have been moved or deleted." } }
    val quit = { if (t != null && t != first) leave = true else close() }
    if (leave) AlertDialog({ leave = false }, { TextButton(close) { Text("Discard") } }, dismissButton = { TextButton({ leave = false }) { Text("Keep editing") } }, title = { Text("Discard your changes?") })
    Sheet(name, quit, quit) { note?.let { Text(it, Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) }; val s = t ?: return@Sheet
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Text", s)); note = "Copied." }) { Text("Copy all") }
            OutlinedButton({ scope.launch { note = try { withContext(Dispatchers.IO) { val d = File(c.cacheDir, "preview/${System.nanoTime()}").apply { mkdirs() }; try { "Saved as ${Storage.publish(File(d, "${Names.safe(Names.stem(name))} edited.txt").apply { writeText(s) }, null).second}." } finally { d.deleteRecursively() } }.also { first = s } } catch (e: Exception) { e.message ?: "Could not save." } } }, enabled = s != first) { Text("Save edited copy") } }
        OutlinedTextField(s, { t = it }, Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) } }
