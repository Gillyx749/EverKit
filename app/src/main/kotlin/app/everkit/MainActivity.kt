package app.everkit

import android.content.Intent
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.everkit.core.Codes
import app.everkit.data.Reminders
import app.everkit.data.Widgets
import app.everkit.ui.AppViewModel
import app.everkit.ui.EverKitRoot

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels { viewModelFactory { initializer { AppViewModel(application) } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takeShared(intent)
        setContent { EverKitRoot(model) }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); takeShared(intent) }
    override fun onStart() { super.onStart(); model.onShown() }
    override fun onStop() { if (isChangingConfigurations) model.saveDraft() else model.onHidden(); super.onStop() }

    private fun takeShared(intent: Intent) {
        if (intent.action?.startsWith(Reminders.OPEN_TASK) == true) {
            model.fromOutside(); intent.getStringExtra(Reminders.ID)?.let(model::openItem)
            return
        }
        when (intent.action) {
            Widgets.CAPTURE -> { model.fromOutside(); model.capture(); return }
            com.gillcentre.Features.FEEDBACK -> { model.fromOutside(); model.writeFeedback(null, intent.getStringExtra("place").orEmpty().take(80)); return }
            Widgets.NEW_TASK -> { model.fromOutside(); model.newTask(); return }
            Intent.ACTION_VIEW, NfcAdapter.ACTION_NDEF_DISCOVERED -> {
                val pdf = intent.data?.takeIf { it.scheme == "content" && it.authority?.startsWith(packageName) != true }
                if (pdf != null) { model.fromOutside(); model.readPdf(pdf); return }
                val id = intent.dataString?.let(Codes::itemIn)
                if (id == null) model.message = "This label is damaged or was not made by EverKit." else { model.fromOutside(); model.openItem(id) }
                return
            }
        }
        val files = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
            // Only addresses another app offers through a provider. A file address could point at EverKit's own private files.
            .filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        if (text.isNotEmpty() || files.isNotEmpty()) { model.fromOutside(); model.shared(intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty(), text, files) }
    }
}
