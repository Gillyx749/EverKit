package app.everkit

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.launch
import app.everkit.core.FileStorage
import app.everkit.core.VaultStorage
import app.everkit.core.RegexResult
import app.everkit.data.PatternAsk
import app.everkit.data.PatternRunner
import app.everkit.data.Recorder
import app.everkit.data.SafStorage
import app.everkit.data.Timers
import app.everkit.data.Torch
import app.everkit.data.VaultRepository
import java.io.File

class EverKitApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (com.gillcentre.Features.burnerOnly(this)) return
        // The pattern tester has a process of its own and needs none of this.
        if (getProcessName() == packageName) { com.fileforge.app.startForge(this); com.budgethq.app.startBudget(this); com.gillcentre.Features.start(this); com.gillcentre.Features.listen(::hear) }
    }
    /** Feedback written on a page that came from GillCentre. False when there is no vault to put it in. */
    private fun hear(place: String, kind: Int, text: String): Boolean {
        if (repository.state.value !is app.everkit.data.VaultState.Open) return false
        repository.scope.launch { runCatching { repository.change(app.everkit.core.ListFile.FEEDBACK) { it.copy(items = it.items + app.everkit.ui.newFeedback(place, text, app.everkit.core.FeedbackKind.entries[kind])) } } }
        return true
    }
    val timers by lazy { Timers(this) }
    val recorder by lazy { Recorder(this) }
    val torch by lazy { Torch(this) }
    val practice by lazy { app.everkit.data.Practice(this) }
    /** Replaced in automated tests, where Android does not start a second process. */
    var patterns: suspend (PatternAsk) -> RegexResult = { PatternRunner(this).run(it) }
    val repository by lazy { VaultRepository(this, ::storageFor) }

    private fun storageFor(uri: Uri): VaultStorage =
        if (BuildConfig.DEBUG && uri.scheme == "file") FileStorage(File(uri.path!!)) // automated tests only
        else SafStorage(contentResolver, uri)
}
