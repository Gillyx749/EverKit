package app.everkit.data

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import app.everkit.core.InputError
import app.everkit.core.RegexMatch
import app.everkit.core.RegexResult
import app.everkit.core.RegexTool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.thread

data class PatternAsk(val pattern: String, val ignoreCase: Boolean, val lines: Boolean, val dots: Boolean, val text: String, val replacement: String?)

/**
 * Some patterns take longer than anyone will wait, and Android offers no way to stop one. So they run in a process of their own,
 * which is ended if it does not answer in time.
 */
class PatternRunner(private val context: Context) {
    suspend fun run(ask: PatternAsk): RegexResult {
        if (ask.text.length > MOST) throw InputError("Use at most ${"%,d".format(MOST)} letters of text here.")
        val answer = CompletableDeferred<Bundle>(); var pid = 0
        val back = Messenger(Handler(Looper.getMainLooper()) { if (it.what == HELLO) pid = it.arg1 else answer.complete(it.data); true })
        val link = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName, b: IBinder) {
                val m = Message.obtain(); m.replyTo = back
                m.data = Bundle().apply { putString("p", ask.pattern); putBoolean("i", ask.ignoreCase); putBoolean("l", ask.lines); putBoolean("d", ask.dots); putString("t", ask.text); putString("r", ask.replacement) }
                try { Messenger(b).send(m) } catch (e: android.os.RemoteException) { answer.complete(fault("The pattern could not be tried. Try again.")) }
            }
            override fun onServiceDisconnected(n: ComponentName) { answer.complete(fault("This pattern is too much work for this text.")) }
        }
        if (!context.bindService(Intent(context, PatternService::class.java), link, Context.BIND_AUTO_CREATE)) throw InputError("The pattern could not be tried.")
        var done = false
        try {
            val r = withTimeoutOrNull(LIMIT) { answer.await() } ?: throw InputError("Stopped after ${LIMIT / 1000} seconds. Patterns such as (a+)+ can try more ways than there is time for.")
            done = true
            r.getString("e")?.let { throw InputError(it) }
            val at = r.getIntArray("at")!!; val g = r.getStringArray("g")!!; val each = r.getInt("each")
            return RegexResult((0 until at.size / 2).map { i -> RegexMatch(at[2 * i], at[2 * i + 1], g[i * each].orEmpty(), g.slice(i * each + 1 until (i + 1) * each)) }, r.getBoolean("more"), r.getString("r"))
        } finally { context.unbindService(link); if (!done && pid != 0 && pid != Process.myPid()) Process.killProcess(pid) }
    }
    companion object {
        const val MOST = 100_000; private const val LIMIT = 4000L; internal const val HELLO = 1
        internal fun fault(s: String) = Bundle().apply { putString("e", s) }
    }
}

class PatternService : Service() {
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { m ->
        val to = m.replyTo; val b = m.data
        to.send(Message.obtain(null, PatternRunner.HELLO, Process.myPid(), 0))
        thread {
            val out = try {
                val r = RegexTool.run(b.getString("p")!!, b.getBoolean("i"), b.getBoolean("l"), b.getBoolean("d"), b.getString("t")!!, b.getString("r"))
                if ((r.replaced?.length ?: 0) > 2 * PatternRunner.MOST) PatternRunner.fault("The text is too long after replacing.")
                else Bundle().apply {
                    putIntArray("at", r.matches.flatMap { listOf(it.start, it.end) }.toIntArray()); putInt("each", 1 + (r.matches.firstOrNull()?.groups?.size ?: 0)); putBoolean("more", r.more); putString("r", r.replaced)
                    putStringArray("g", r.matches.flatMap { x -> (listOf(x.text) + x.groups).map { it?.take(100) } }.toTypedArray())
                }
            } catch (e: InputError) { PatternRunner.fault(e.message!!) } catch (e: Throwable) { PatternRunner.fault("This pattern is too much work for this text.") }
            runCatching { to.send(Message.obtain().apply { data = out }) }
        }
        true
    })
    override fun onBind(intent: Intent?): IBinder = messenger.binder
}
