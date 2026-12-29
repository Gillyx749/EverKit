package app.everkit.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.everkit.BuildConfig
import app.everkit.R
import app.everkit.core.Feedback
import app.everkit.core.FeedbackKind
import app.everkit.core.ListFile
import app.everkit.data.VaultState

/** What is being written. It stays here until it is saved or cancelled, so touching beside the box does not lose it. */
internal class FeedbackDraft(val old: Feedback?, place: String) {
    var place by mutableStateOf(old?.place ?: place)
    var kind by mutableStateOf(old?.kind ?: FeedbackKind.BUG)
    var text by mutableStateOf(old?.text.orEmpty())
}

/** The name of the page on screen. Never what the user called something, because this list is made to be shared. */
internal fun placeName(m: AppViewModel, s: VaultState.Open): String = when (m.screen) {
    Screen.Tool -> m.item?.takeIf { id -> s.lists[ListFile.CALCULATORS].items.none { it.item == id } }?.let { toolTitle(it, s) } ?: "Your own calculator"
    Screen.Article, Screen.Guide -> m.item?.let(app.everkit.core.Knowledge::title) ?: m.screen.title
    Screen.RecordEditor -> "${(m.draft as? RecordDraft)?.record?.kind?.label ?: "Item"} page"
    Screen.Editor -> "Note editor"; Screen.TaskEditor -> "To-do editor"; Screen.Capture -> "Add something new, where it belongs"
    else -> m.screen.title
}

@Composable
internal fun FeedbackButton(place: () -> String, m: AppViewModel) = IconButton({ m.writeFeedback(null, place()) }) { Icon(androidx.compose.ui.res.painterResource(R.drawable.i_feedback), "Feedback about this page") }

/** Lies over the page it is about, which stays as it was underneath. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun FeedbackBox(m: AppViewModel) {
    val d = m.feedback ?: return
    if (!m.feedbackOpen) return
    val away = { m.feedbackOpen = false }
    BackHandler(onBack = away)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState())) {
            TopAppBar(title = { Text("App feedback") }, navigationIcon = { IconButton(away) { Icon(Icons.Filled.Close, "Close") } }, windowInsets = WindowInsets(0, 0, 0, 0))
            Column(Modifier.padding(horizontal = 16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FeedbackKind.entries.forEach { k -> FilterChip(d.kind == k, { d.kind = k }, { Text(k.label) }) } }
                OutlinedTextField(d.text, { d.text = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp), label = { Text("What should change?") }, keyboardOptions = sentences)
                OutlinedTextField(d.place, { d.place = it }, Modifier.fillMaxWidth(), label = { Text("Where in the app") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ m.saveFeedback(d) }, enabled = d.text.isNotBlank()) { Text("Save") }
                    TextButton({ away(); m.feedback = null }) { Text("Cancel") }
                }
                Quiet("It is kept in your vault, under App feedback. Nothing is sent.")
            }
        }
    }
}

@Composable
fun FeedbackPage(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    val c = LocalContext.current
    val (done, todo) = s.lists[ListFile.FEEDBACK].items.sortedByDescending { it.at }.partition { it.done }
    fun text() = Feedback.asText(todo, "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
    fun LazyListScope.rows(l: List<Feedback>) = items(l, key = { it.id }) { f ->
        Row(Modifier.fillMaxWidth().clickable { m.writeFeedback(f) }.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(f.done, { on -> m.change(ListFile.FEEDBACK) { l -> l.copy(items = l.items.map { if (it.id == f.id) it.copy(done = on) else it }) } }, Modifier.semantics { contentDescription = "Sorted out" })
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) { Text(f.text); Quiet("${f.kind.label} · ${f.place} · ${f.at.toLocalDate()} · ${f.version}") }
            IconButton({ m.dropFeedback(f) }) { Icon(Icons.Filled.Delete, "Delete this") }
        }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item { Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            Quiet("Tap the speech bubble at the top of any page to write down a bug or a change. It remembers which page you were on. When you are ready, copy or share the whole list.")
            m.dropped?.let { f -> TextButton({ m.change(ListFile.FEEDBACK) { l -> l.copy(items = l.items + f) }; m.dropped = null }) { Text("Undo delete") } }
            if (todo.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("EverKit feedback", text())); m.message = "Copied ${count(todo.size, "item")}." }) { Text("Copy all") }
                OutlinedButton({ try { c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "EverKit feedback").putExtra(Intent.EXTRA_TEXT, text()), null)) } catch (e: ActivityNotFoundException) { m.message = "No app here can take it. Use Copy all." } }) { Text("Share") }
            }
            if (todo.isEmpty()) Text("Nothing written down yet.", Modifier.padding(vertical = 8.dp))
        } }
        rows(todo)
        if (done.isNotEmpty()) { item { Heading("Sorted out") }; rows(done) }
    }
}
