package app.everkit.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.everkit.R
import com.fileforge.app.JobScreen
import com.fileforge.app.MatchScreen
import com.fileforge.app.Open
import com.fileforge.app.ToolScreen as EngineScreen
import com.fileforge.app.hasCamera
import com.fileforge.core.Forge

// The tools that came from the owner's FileForge app. Their engines and settings pages are in forge/, and this is where EverKit opens them.

internal const val FILE_TOOL = "tool:file."
internal fun fileTool(id: String) = if (id.startsWith(FILE_TOOL)) Forge.tool(id.removePrefix(FILE_TOOL)) else null

/** The top of the Tools page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FileStart(m: AppViewModel) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) m.useFiles(it) }
    val jobs by remember { Forge.db.jobs().all() }.collectAsState(emptyList()); val active = jobs.count { !it.state.done }
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ pick.launch(arrayOf("*/*")) }) { Text("Do something with a file") }
        if (hasCamera) OutlinedButton({ m.scanFirst = true; m.openFileTool("scan.document", emptyList()) }) { Text("Scan a document") }
        if (active > 0) OutlinedButton({ m.push(Screen.FileJobs) }) { Text("File jobs, $active running") }
    }
}
/** The rest of what belongs with files, at the end of their category. */
@Composable
internal fun FileMore(m: AppViewModel) = Column {
    ThingRow(R.drawable.i_checklist, "File jobs", "What is running, and what is finished") { m.push(Screen.FileJobs) }
    ThingRow(R.drawable.i_settings, "File tool settings", "Where results are saved, extra languages, and a check of each engine") { m.push(Screen.Engines) }
}
@Composable
internal fun FileMatch(m: AppViewModel, modifier: Modifier) = Box(modifier) { MatchScreen(m.inHand) { m.openFileTool(it.id, m.inHand) } }
@Composable
internal fun FileToolPage(m: AppViewModel, id: String, modifier: Modifier) {
    val t = fileTool(id) ?: return
    // What was picked is handed over once, so that opening the tool again later starts empty.
    val open = remember(id) { Open(t, m.inHand, camera = m.scanFirst).also { m.scanFirst = false } }
    Column(modifier.imePadding()) {
        if (id == DOWNLOADER) com.fileforge.app.DownloaderUpdate()
        Box(Modifier.weight(1f)) { key(id) { EngineScreen(open) { m.push(Screen.FileJobs) } } }
    }
}
@Composable
internal fun FileJobs(m: AppViewModel, snack: SnackbarHostState, modifier: Modifier) {
    val jobs by remember { Forge.db.jobs().all() }.collectAsState(emptyList())
    Box(modifier) { JobScreen(jobs, snack) { m.shared("", "", it) } }
}
