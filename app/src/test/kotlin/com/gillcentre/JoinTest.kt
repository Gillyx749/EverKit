package com.gillcentre

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.everkit.EverKitApp
import app.everkit.core.FileStorage
import app.everkit.core.Tool
import app.everkit.core.Vault
import app.everkit.data.VaultState
import com.gillcentre.burner.Wiper
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where the screens from GillCentre and Burner meet the rest of EverKit. The features themselves were tested in those apps. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w411dp-h869dp-420dpi")
class JoinTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<EverKitApp>()
    private fun words(v: View): String = if (v is ViewGroup) (0 until v.childCount).joinToString("\n") { words(v.getChildAt(it)) } else (v as? TextView)?.text?.toString().orEmpty()
    private fun until(done: () -> Boolean) { val end = System.currentTimeMillis() + 10_000; while (!done()) { assertTrue("waited too long", System.currentTimeMillis() < end); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) } }
    private fun vault(name: String): File = tmp.newFolder(name).also { Vault.create(FileStorage(it), "t") }
    private fun choose(dir: File) { runBlocking { app.repository.choose(Uri.fromFile(dir)) } }

    /** Robolectric cannot answer this one. */
    @org.robolectric.annotation.Implements(Environment::class) class Files : org.robolectric.shadows.ShadowEnvironment() {
        companion object { @JvmStatic @org.robolectric.annotation.Implementation fun isExternalStorageManager() = false }
    }

    @Config(shadows = [Files::class])
    @Test fun `every page opens from the tools list and says EverKit`() {
        choose(vault("v")); val pages = Tool.entries.mapNotNull { it.page }; assertEquals(9, pages.size)
        for (p in pages) {
            Features.open(app, p); val i = shadowOf(app).nextStartedActivity
            val info = app.packageManager.getActivityInfo(i.component!!, 0); assertFalse(p, info.exported)
            if (p == "burner") { assertEquals("app.everkit:burner", info.processName); continue } // needs Android's own web engine
            @Suppress("UNCHECKED_CAST") val a = Robolectric.buildActivity(Class.forName(i.component!!.className) as Class<Activity>, i).setup()
            a.get().setTheme(info.theme); val v = a.get().window.decorView; val said = words(v)
            assertFalse(said, "GillCentre" in said || "Gamepad" in said); if (p != "ruler") assertTrue(p, said.length > 20)
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); File("build/screens").mkdirs()
            File("build/screens/c-$p.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
            a.pause().stop().destroy()
        }
    }

    @Test fun `closing Burner erases its own traces and nothing of EverKit's`() {
        val home = app.dataDir
        fun make(path: String) = File(home, path).apply { parentFile!!.mkdirs(); writeText("x") }
        val keep = listOf("shared_prefs/vault.xml", "shared_prefs/gillcentre.xml", "shared_prefs/androidx.work.util.preferences.xml", "shared_prefs/away.xml", "files/ytdlp/active", "files/jobs/1/in.pdf", "databases/notes.db",
            "cache/share/copy.csv", "cache/info/a", "no_backup/androidx.work.workdb", "code_cache/x", "files/recordings/a.m4a").map(::make)
        val gone = listOf("app_webview_burner/Default/Cookies", "app_webview/x", "cache/WebView_burner/a", "cache/WebView/a", "cache/org.chromium.android_webview/a", "shared_prefs/WebViewChromiumPrefs.xml",
            "shared_prefs/AwOriginVisitLoggerPrefs.xml", "shared_prefs/WebViewProfilePrefsDefault.xml", "files/burner/7/film.mp4").map(::make)
        Wiper.wipeFiles(app)
        assertEquals(emptyList<File>(), keep.filterNot { it.exists() }); assertEquals(emptyList<File>(), gone.filter { it.exists() })
    }

    @Test fun `bots, chats and the card are kept in the vault, and each vault has its own`() {
        val one = vault("one"); val two = vault("two"); val f = File(one, "Records/Lists/Extras.json"); choose(one)
        Store.save(app, "card", JSONObject("""{"blood":"O+"}""")); Store.save(app, "bots", JSONArray("""[{"id":1,"name":"Rex"}]""")); Store.save(app, "music", JSONObject("""{"shuffle":true}"""))
        until { f.exists() && "O+" in f.readText() && "Rex" in f.readText() }; assertFalse("shuffle" in f.readText())
        choose(two); assertEquals(0, Store.get(app, "card").length()); assertEquals(0, Store.list(app, "bots").length()); assertTrue(Store.get(app, "music").getBoolean("shuffle"))
        Store.save(app, "card", JSONObject("""{"blood":"A-"}""")); until { File(two, "Records/Lists/Extras.json").let { it.exists() && "A-" in it.readText() } }
        choose(one); assertEquals("O+", Store.get(app, "card").getString("blood")); assertEquals("Rex", Store.list(app, "bots").getJSONObject(0).getString("name"))
        // A file that cannot be read is left alone, and what is on the phone stays.
        val good = f.readText(); f.writeText("{ broken"); choose(one); Store.save(app, "card", JSONObject("""{"blood":"B+"}""")); Thread.sleep(300); assertEquals("{ broken", f.readText())
        // The change that never got there is handed over once the file is right again.
        f.writeText(good); choose(one); assertEquals("B+", Store.get(app, "card").getString("blood")); until { "B+" in f.readText() && "Rex" in f.readText() }
        assertTrue((app.repository.state.value as VaultState.Open).problems.isEmpty())
    }

    @Test fun `sharing needs the PIN and never shows the vault`() {
        val root = Environment.getExternalStorageDirectory().canonicalFile; root.mkdirs()
        val open = File(root, "Documents/My vault").apply { mkdirs() }; Vault.create(FileStorage(open), "t"); val other = File(root, "Old").apply { mkdirs() }; Vault.create(FileStorage(other), "t")
        File(open, "secret.txt").writeText("secret"); File(root, "Documents/film.txt").writeText("film"); choose(open)
        val port = java.net.ServerSocket(0).use { it.localPort }; val s = Server(app, InetAddress.getByName("127.0.0.1"), port, "123456")
        try {
            var cookie: String? = null
            fun ask(path: String, post: String? = null, method: String? = null): Pair<Int, String> { val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
                cookie?.let { c.setRequestProperty("Cookie", it) }; method?.let { c.requestMethod = it }; if (post != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("X-Centre", "1"); c.outputStream.use { it.write(post.toByteArray()) } }
                val code = c.responseCode; c.getHeaderField("Set-Cookie")?.let { cookie = it.substringBefore(';') }; return code to (if (code < 400) c.inputStream else c.errorStream).use { it?.readBytes()?.decodeToString().orEmpty() } }
            assertTrue("EverKit" in ask("/").second.replace("<b>", "").replace("</b>", "")); assertEquals(401, ask("/api/list?path=").first); assertEquals(401, ask("/login", """{"pin":"000000"}""").first)
            assertEquals(200, ask("/login", """{"pin":"123456"}""").first)
            val list = ask("/api/list?path=Documents").second; assertTrue(list, "film.txt" in list); assertFalse(list, "My vault" in list); assertFalse("Old" in ask("/api/list?path=").second)
            assertEquals("film", ask("/file?path=Documents/film.txt").second)
            for (p in listOf("Documents/My%20vault", "Documents/My%20vault/secret.txt", "documents/my%20vault/secret.txt", "Documents/../Documents/My%20vault/secret.txt", "Old/everkit-vault.json")) { assertTrue(p, ask("/file?path=$p").first in 403..404); assertTrue(p, ask("/api/list?path=$p").first >= 400) }
            assertEquals(403, ask("/upload?path=Documents/My%20vault&name=x.txt", "x", "PUT").first); assertFalse(File(open, "x.txt").exists()); assertEquals(404, ask("/api/todo").first)
        } finally { s.close() }
    }

    @Test fun `the wake-up alarm is set, and set again after a restart`() {
        choose(vault("v")); val at = System.currentTimeMillis() + 3_600_000; val alarms = shadowOf(app.getSystemService(android.app.AlarmManager::class.java))
        Alarms.setWake(app, at); assertEquals(at, alarms.peekNextScheduledAlarm()!!.triggerAtTime)
        while (alarms.nextScheduledAlarm != null) Unit
        AlarmReceiver().onReceive(app, android.content.Intent(android.content.Intent.ACTION_BOOT_COMPLETED)); assertEquals(at, alarms.peekNextScheduledAlarm()!!.triggerAtTime)
        Alarms.setWake(app, 0); assertNull(alarms.peekNextScheduledAlarm())
    }
}
