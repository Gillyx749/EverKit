package app.everkit.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.everkit.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import app.everkit.core.Kind
import app.everkit.data.VaultState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EverKitRoot(m: AppViewModel) {
    val state by m.vault.collectAsStateWithLifecycle()
    val theme = (state as? VaultState.Open)?.theme ?: "system"
    EverKitTheme(theme) {
        SystemBars(dark = theme == "dark" || theme == "system" && isSystemInDarkTheme())
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { m.folderChosen(it) }
        SaveAsYouGo(m)
        KeepOffRecents(m.screen == Screen.Private || m.screen == Screen.PrivateEditor || m.screen == Screen.Budget && m.budget?.demo != true && budgetSecure(m))
        KeepAwake(m.long != null)
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(m.message) { m.message?.let { snack.showSnackbar(it); m.message = null } }
        m.createIn?.let { (_, sub) ->
            AlertDialog(
                onDismissRequest = m::cancelCreate,
                title = { Text("Create a new vault here?") },
                text = {
                    Text(if (sub.isEmpty()) "There is no EverKit vault in this folder, and it is empty. EverKit will set it up as your vault."
                    else "There is no EverKit vault in this folder. EverKit will use a folder inside it called $sub and leave everything else alone.")
                },
                confirmButton = { Button(m::confirmCreate) { Text("Create vault") } },
                dismissButton = { TextButton(m::cancelCreate) { Text("Cancel") } },
            )
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when (val s = state) {
                VaultState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                is VaultState.None -> Scaffold(snackbarHost = { SnackbarHost(snack) }) { Setup(m, s.error, m.busy, { picker.launch(null) }, Modifier.padding(it)) }
                is VaultState.Open -> BoxWithConstraints {
                    // Only reads what this vault remembers about the server. It does not connect.
                    LaunchedEffect(s.id, m.desk.server) { m.desk.remember() }
                    val wide = maxWidth >= 600.dp
                    BackHandler(m.canGoBack, m::back)
                    val tabs = tabs(s)
                    // Other pages of the same kind also show the menu, with the tab they are found under marked.
                    val menu = m.screen in tabs || m.screen in PLACES.values
                    val marked = if (m.screen in PLACES.values && m.screen !in tabs) (if (Screen.Vault in tabs && m.screen in listOf(Screen.Projects, Screen.Equipment, Screen.Inventory, Screen.Network)) Screen.Vault else Screen.More) else m.screen
                    val top = m.screen in tabs
                    Row {
                        if (wide) NavigationRail {
                            Spacer(Modifier.weight(1f))
                            tabs.forEach { t -> NavigationRailItem(marked == t, { m.tap(t) }, { Picture(t.picture()) }, label = { TabLabel(t.title) }) }
                            Spacer(Modifier.weight(1f))
                        }
                        // The budget has a menu and title bar of its own.
                        val session = m.budget
                        if (m.screen == Screen.Budget && session != null) { key(session) { Box(Modifier.weight(1f)) { CompositionLocalProvider(com.budgethq.app.LocalExtra provides { page -> FeedbackButton({ "Budget: $page" }, m) }) { com.budgethq.app.BudgetPages(session) } } }; return@Row }
                        Scaffold(
                            Modifier.weight(1f),
                            snackbarHost = { SnackbarHost(snack) },
                            topBar = {
                                TopAppBar(
                                    title = { Text(if (m.screen == Screen.Home) "EverKit" else m.item?.takeIf { m.screen == Screen.Tool }?.let { toolTitle(it, s) } ?: (m.draft as? RecordDraft)?.takeIf { m.screen == Screen.RecordEditor }?.record?.kind?.label ?: m.screen.title) },
                                    navigationIcon = { if (!top) IconButton(m::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                                    actions = {
                                        if (m.screen == Screen.Editor || m.screen == Screen.TaskEditor || m.screen == Screen.RecordEditor || m.screen == Screen.PrivateEditor) EditorActions(m)
                                        if (m.screen == Screen.Private && s.privateNotes != null) TextButton(m::lockPrivate) { Text("Lock") }
                                        if (m.screen == Screen.Home && "tools" !in s.off) IconButton({ m.openItem(app.everkit.core.Tool.AI.id) }) { Icon(androidx.compose.ui.res.painterResource(R.drawable.i_smart_toy), "AI chat") }
                                        m.item?.let { Star(m, s, it) }
                                        if (m.screen != Screen.Feedback) FeedbackButton({ placeName(m, s) }, m)
                                        if (top) IconButton({ m.push(Screen.Help) }) { Icon(Icons.Filled.Info, "Help") }
                                    },
                                )
                            },
                            bottomBar = {
                                if (!wide && menu) NavigationBar {
                                    tabs.forEach { t -> NavigationBarItem(marked == t, { m.tap(t) }, { Picture(t.picture()) }, label = { TabLabel(t.title) }) }
                                }
                            },
                            floatingActionButton = {
                                val kind = when (m.screen) { Screen.Projects -> Kind.PROJECT; Screen.Equipment -> Kind.EQUIPMENT; Screen.Inventory -> Kind.ITEM; Screen.Network -> Kind.DEVICE; else -> null }
                                if (kind != null) NewButton("New ${kind.label.lowercase()}", { m.newRecord(kind) })
                                if (m.screen == Screen.Private && s.privateNotes != null)
                                    NewButton("New private note", { m.openPrivate(null) })
                                if (m.screen == Screen.Tasks)
                                    NewButton("New to-do", m::newTask)
                                if (m.screen == Screen.Home || m.screen == Screen.Inbox)
                                    NewButton("Add something new", { m.push(Screen.Add) })
                                if (m.screen == Screen.Feedback) NewButton("New feedback", { m.writeFeedback(null) })
                                if (m.screen == Screen.Library)
                                    NewButton("New article", m::newArticle)
                                if (m.screen == Screen.Notes)
                                    NewButton("New note", { m.newNote() })
                            },
                        ) { pad ->
                            val mod = Modifier.padding(pad).consumeWindowInsets(pad)
                            when (m.screen) {
                                Screen.Home -> Home(m, s, mod)
                                Screen.Notes -> Notes(m, s, mod)
                                Screen.Tasks -> Tasks(m, s, mod)
                                Screen.TaskEditor -> TaskEditor(m, s, mod)
                                Screen.Projects -> Projects(m, s, mod)
                                Screen.Equipment -> EquipmentList(m, s, mod)
                                Screen.Inventory -> InventoryList(m, s, mod)
                                Screen.Network -> NetworkList(m, s, mod)
                                Screen.FileMatch -> FileMatch(m, mod)
                                Screen.FileJobs -> FileJobs(m, snack, mod)
                                Screen.Engines -> Box(mod) { com.fileforge.app.MoreScreen(snack) }
                                Screen.Budget -> BudgetDoor(m, s, mod)
                                Screen.RecordEditor -> RecordEditor(m, s, mod)
                                Screen.PlacePicker -> PlacePicker(m, s, mod)
                                Screen.CountSheets -> CountSheets(m, s, mod)
                                Screen.LinkPicker -> LinkPicker(m, s, mod)
                                Screen.Vault -> VaultScreen(m, s, { picker.launch(null) }, mod)
                                Screen.Editor -> Editor(m, s, mod)
                                Screen.Trash -> Trash(m, s, mod)
                                Screen.Tools -> ToolList(m, s, mod)
                                Screen.Tool -> key(m.item) { when (m.item) { app.everkit.core.Tool.FILES.id -> PhoneFilesPage(m, mod); app.everkit.core.Tool.PDF.id -> PdfPage(m, mod); else -> ToolScreen(m, s, mod) } }
                                Screen.Report -> ReportPage(m, s, mod)
                                Screen.BringIn -> BringInPage(m, mod)
                                Screen.More -> More(m, s, mod)
                                Screen.MenuEditor -> MenuEditor(m, s, mod)
                                Screen.Library -> Library(m, s, mod)
                                // Keyed, so that following a link starts the next article at its top.
                                Screen.Article -> key(m.item) { ArticleScreen(m, s, mod) }
                                Screen.Guide -> key(m.item) { GuideScreen(m, s, mod) }
                                Screen.Reader -> Reader(m, mod)
                                Screen.History -> History(m, mod)
                                Screen.Feedback -> FeedbackPage(m, s, mod)
                                Screen.Add -> AddNew(m, s, mod)
                                Screen.Capture -> Capture(m, s, mod)
                                Screen.Inbox -> Inbox(m, s, mod)
                                Screen.HomeEditor -> HomeEditor(m, s, mod)
                                Screen.Files -> Files(m, mod)
                                Screen.Private -> PrivateNotes(m, s, mod)
                                Screen.PrivateEditor -> PrivateEditor(m, mod)
                                Screen.Backup -> BackupScreen(m, mod)
                                Screen.Server -> ServerPage(m, s, mod)
                                Screen.ServerProject -> ServerProjectPage(m, mod)
                                Screen.Sections -> Sections(m, s, mod)
                                Screen.Help -> Help(s, mod)
                            }
                        }
                    }
                    FeedbackBox(m)
                }
            }
        }
    }
}

/** Keeps private notes out of screenshots and out of the picture Android shows in the list of recent apps. */
@Composable
private fun KeepOffRecents(on: Boolean) {
    val window = LocalActivity.current?.window ?: return
    SideEffect { if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
}

/** A sleeping phone drops the line, and a backup or sync can take a while. */
@Composable
private fun KeepAwake(on: Boolean) {
    val window = LocalActivity.current?.window ?: return
    SideEffect { if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
}

@Composable
private fun SystemBars(dark: Boolean) {
    val window = LocalActivity.current?.window ?: return
    SideEffect {
        WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
}

/** Shrinks to stay on one line, so that large text does not break a word in two. */
@Composable
private fun TabLabel(text: String) = Text(text, autoSize = TextAutoSize.StepBased(6.sp, LocalTextStyle.current.fontSize, 0.5.sp), maxLines = 1, softWrap = false)

/** Saves every few seconds while something is being changed, so that a crash or a flat battery costs very little. */
@Composable
private fun SaveAsYouGo(m: AppViewModel) {
    val d = m.draft
    LaunchedEffect(d) {
        if (d != null) snapshotFlow { d.content }.drop(1).conflate().collect { delay(2500); m.saveDraft(d, auto = true) }
    }
}

@Composable
private fun Setup(m: AppViewModel, error: String?, busy: String?, choose: () -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 520.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("EverKit", style = MaterialTheme.typography.displaySmall)
        Text("Build once. Use for life.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (error != null) Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) { Text(error, Modifier.padding(16.dp)) }
        Text("Everything you make is kept in one folder that you choose, called your vault. You can open it in a file manager and copy it to another phone.")
        Text("Choose Documents, or a folder inside it, to start a new vault. To open one you already have, choose the folder it is in. Android does not allow Downloads itself or the top of phone storage.")
        Button(choose, enabled = busy == null, modifier = Modifier.heightIn(min = 48.dp)) { Text(busy ?: "Choose folder") }
        HorizontalDivider()
        RestoreSection(m)
    }
}

/** The label is on the picture as well, because the button leaves its text out of what a screen reader hears. */
@Composable
private fun NewButton(label: String, go: () -> Unit) = ExtendedFloatingActionButton(text = { Text(label) }, icon = { Icon(Icons.Filled.Add, label) }, onClick = go)
