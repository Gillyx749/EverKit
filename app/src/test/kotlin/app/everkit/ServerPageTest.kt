package app.everkit

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.everkit.core.*
import app.everkit.data.HomePart
import app.everkit.data.ProjectPdf
import app.everkit.data.VaultState
import app.everkit.ui.AppViewModel
import app.everkit.ui.Screen
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** The pages of 1.0.0-beta2. The server ones run against the real EverKit Web when EVERKIT_WEB says where it is. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w411dp-h869dp-420dpi")
class ServerPageTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<EverKitApp>()
    private var proc: Process? = null; private val port = 25000 + (System.nanoTime() % 3000).toInt(); private var jar = ""
    private lateinit var m: AppViewModel; private lateinit var dir: File; private lateinit var v: Vault
    private fun ActivityScenario<MainActivity>.shot(name: String) = onActivity { a -> rule.waitForIdle(); val d = a.window.decorView; val b = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888).also { d.draw(android.graphics.Canvas(it)) }; File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    private fun waitText(t: String) = try { rule.waitUntilAtLeastOneExists(hasText(t, substring = true), 20_000) } catch (e: Throwable) { throw AssertionError("\"$t\" never appeared. ${if (::m.isInitialized) "said ${m.desk.said}, message ${m.message}, outcomes ${m.desk.outcomes.map { it.said }}" else ""}", e) }
    private fun waitFor(done: () -> Boolean) = rule.waitUntil(20_000) { rule.waitForIdle(); done() }
    private fun tap(t: String) { waitText(t); rule.onAllNodes(hasText(t) and hasClickAction())[0].also { n -> runCatching { n.performScrollTo() } }.performClick() }
    private fun open() = app.repository.state.value as VaultState.Open
    private fun j(s: String) = Json.parseToJsonElement(s)
    private fun pc(method: String, p: String, b: JsonElement = JsonObject(emptyMap())): JsonObject {
        val c = java.net.URL("http://127.0.0.1:$port/api/$p").openConnection() as java.net.HttpURLConnection; c.requestMethod = method; c.setRequestProperty("X-EverKit", "1"); c.setRequestProperty("Cookie", jar)
        if (method != "GET") { c.doOutput = true; c.outputStream.use { it.write(b.toString().toByteArray()) } }
        c.getHeaderField("Set-Cookie")?.let { jar = it.substringBefore(';') }; assertEquals("$method $p", 200, c.responseCode); return Json.parseToJsonElement(c.inputStream.use { it.readBytes() }.decodeToString()).jsonObject
    }
    private fun jpg(color: Int) = java.io.ByteArrayOutputStream().also { o -> Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.JPEG, 90, o) }.toByteArray().inputStream()
    private val zero = Instant.EPOCH
    private fun project(t: String, vararg files: String, notes: String = "", log: List<LogLine> = emptyList()) = v.createRecord(Record("", Kind.PROJECT, t, notes, fields = mapOf("status" to "active", "budget" to "500", "goal" to "Dry and warm by winter"), attachments = files.toList(), log = log, created = zero, updated = zero)).record.id

    @Before fun vault() { dir = tmp.newFolder("vault"); v = Vault.create(FileStorage(dir), "t"); app.getSharedPreferences("vault", Context.MODE_PRIVATE).edit().putString("uri", Uri.fromFile(dir).toString()).commit() }
    @After fun down() { proc?.destroyForcibly()?.waitFor() }
    private fun launch(work: (ActivityScenario<MainActivity>) -> Unit) = ActivityScenario.launch(MainActivity::class.java).use { a -> waitText("Search everything"); a.onActivity { m = ViewModelProvider(it)[AppViewModel::class.java] }; work(a) }

    @Test fun `connect, send, sync, answer, archive, look and bring back`() {
        val web = System.getenv("EVERKIT_WEB"); Assume.assumeTrue(web != null)
        proc = ProcessBuilder("node", "$web/server/server.mjs").apply { environment() += mapOf("DATA_DIR" to File(tmp.root, "data").path, "PORT" to "$port", "KEEP_ROOT" to "1") }.start().also { it.inputStream.bufferedReader().readLine() }
        pc("POST", "setup", j("""{"password":"a good password"}""")); val code = pc("POST", "phones").getValue("code").jsonPrimitive.content
        val pic = v.attach("roof.jpg", jpg(0xFF336699.toInt())); val p = project("Caravan roof", pic, notes = "Leaks at the front"); val t = v.createTask(Task("", "Seal the edge", links = listOf(p), created = zero, updated = zero, steps = listOf(TaskStep("Clean", true), TaskStep("Seal")))).task.id
        project("Stays here"); v.createNote("Sealant types", "Butyl, not silicone", links = listOf(p))
        launch { a ->
            rule.runOnIdle { m.go(Screen.More) }; tap("Your server"); waitText("Connect to EverKit on your server"); rule.runOnIdle { m.back(); m.push(Screen.Projects) }
            waitText("Connect it to send"); a.shot("79-projects"); rule.onNodeWithText("Your server").performClick(); waitText("Connect to EverKit on your server"); a.shot("80-connect")
            rule.onNodeWithText("Server address").performTextInput("127.0.0.1:$port"); rule.onNodeWithText("Code").performTextInput("wrong"); tap("Connect"); waitFor { m.long == null && m.desk.bad }; a.shot("81-wrong-code")
            rule.onNodeWithText("Code").performTextReplacement(code); tap("Connect"); waitText("Connected."); waitText("None right now")
            assertFalse("the key is not in the vault", dir.walk().filter { it.isFile }.any { app.getSharedPreferences("server", 0).getString("key", "?")!! in it.readText() })
            rule.runOnIdle { m.back(); m.openItem(p) }; tap("Send to server"); waitText("Both are the same now"); waitFor { m.long == null }; a.shot("82-sent")
            assertEquals(setOf("Caravan roof", "Seal the edge", "Sealant types"), pc("GET", "state").getValue("items").jsonArray.map { it.jsonObject.getValue("title").jsonPrimitive.content }.toSet())
            // The same field in both places. The page open underneath shows the result.
            val far = pc("GET", "state").getValue("items").jsonArray.map { it.jsonObject }.first { it.getValue("id").jsonPrimitive.content == p }
            pc("PUT", "items/$p", JsonObject(far + ("title" to JsonPrimitive("Caravan roof, on the computer")) + ("log" to j("""[{"date":"2026-12-30","kind":"cost","text":"Butyl tape","amount":"38.50"}]"""))))
            rule.runOnIdle { m.back() }; waitText("Sync project"); rule.onNodeWithText("Name").performTextReplacement("Caravan roof, on the phone"); tap("Sync project"); waitText("wait for your choice below"); waitFor { m.long == null }; a.shot("83-choice")
            rule.onNodeWithText("Use the computer's", substring = true).performScrollTo().performClick(); tap("Use these"); waitFor { m.long == null && open().byId[p]?.title == "Caravan roof, on the computer" }
            assertEquals(3850L, open().byId[p]!!.spent)
            rule.runOnIdle { m.back() }; waitText("Archive to server"); waitText("Caravan roof, on the computer"); rule.onNodeWithText("Archive to server").performScrollTo(); a.shot("84-project")
            rule.onNodeWithText("Archive to server").performClick(); waitText("checked, and only then"); a.shot("85-ask"); rule.onNodeWithText("Archive").performClick(); waitText("then removed from this phone"); waitFor { m.long == null }; a.shot("86-archived")
            assertNull(open().byId[p]); assertTrue(open().tasks.none { it.task.id == t }); assertFalse(File(dir, pic).exists()); assertEquals(1, open().records.size); assertTrue(m.desk.coverFile(p).length() > 100)
            rule.onNodeWithText("freed", substring = true).performScrollTo().performClick(); waitText("You are looking at the copy"); waitText("Butyl, not silicone"); rule.onNodeWithText("Show photos", substring = true).performScrollTo().performClick(); waitFor { m.long == null && m.desk.pictures.size == 1 }; a.shot("87-far")
            tap("Bring back to phone"); waitText("Back on this phone"); waitFor { m.long == null && open().byId[p] != null }; assertEquals("active", open().byId[p]!!.fields["status"]); assertTrue(File(dir, pic).exists()); assertEquals(listOf(true, false), open().tasks.first { it.task.id == t }.task.steps.map { it.done })
            // Backup, then the way out.
            rule.runOnIdle { m.loadSizes() }; waitFor { m.sizes != null }; rule.runOnIdle { m.desk.sendBackup(emptySet(), "four unrelated words here") }; waitFor { m.long == null && m.desk.said?.startsWith("Backup sent") == true }; assertNotNull(open().lastBackup)
            assertEquals(1, pc("GET", "phones").getValue("backups").jsonArray.size)
            rule.runOnIdle { m.push(Screen.Backup) }; waitText("Send it to your server"); a.shot("88-backup"); rule.runOnIdle { m.back(); m.desk.all() }; waitFor { m.long == null && m.desk.outcomes.singleOrNull()?.said == "Already the same on both." }
            proc!!.destroyForcibly().waitFor(); rule.runOnIdle { m.desk.all() }; waitFor { m.long == null && m.desk.bad }; assertTrue(m.desk.said, "Tailscale" in m.desk.said!!); a.shot("89-no-server")
        }
    }

    @Test fun `home has a new saying each time, the shopping list and the robot`() {
        v.change(ListFile.SHOPPING) { it.add("Butyl tape\nScrews") }
        launch { a ->
            waitText("Shopping list, 2"); a.shot("90-home"); assertTrue(Sayings.all.any { rule.onAllNodesWithText("“$it”").fetchSemanticsNodes().isNotEmpty() })
            val first = Sayings.all.first { rule.onAllNodesWithText("“$it”").fetchSemanticsNodes().isNotEmpty() }
            rule.runOnIdle { m.go(Screen.Tools) }; rule.waitForIdle(); rule.runOnIdle { m.go(Screen.Home) }; waitText("Search everything"); rule.onNodeWithText("“$first”").assertDoesNotExist()
            rule.onNodeWithContentDescription("AI chat").assertHasClickAction()
            tap("Butyl tape"); waitText("Shopping list, 1"); tap("Screws"); waitFor { rule.onAllNodesWithText("Shopping list, ", substring = true).fetchSemanticsNodes().isEmpty() }
        }
        assertEquals(listOf(HomePart.SAYING, HomePart.NOTES, HomePart.TODAY, HomePart.SHOPPING), HomePart.read("notes,today")); assertEquals(listOf(HomePart.NOTES), HomePart.read(HomePart.write(listOf(HomePart.NOTES)))); assertEquals(HomePart.usual, HomePart.read("shortcuts,projects,today,tools,inbox,favourites,habits,days,notes"))
    }

    @Test fun `a to-do has steps and dates, and they are saved`() {
        launch { a ->
            rule.runOnIdle { m.newTask() }; waitText("What needs doing"); rule.onNodeWithText("What needs doing").performTextInput("Fit the door"); tap("Add a step"); rule.onNodeWithText("Step 1").performTextInput("Measure\nCut\nFit"); waitText("0 of 3")
            rule.onNodeWithContentDescription("Step 2 done").performScrollTo().performClick(); waitText("1 of 3"); tap("Add a step"); a.shot("91-steps")
            rule.onAllNodesWithText("None")[1].performScrollTo().performClick(); waitText("Set date"); rule.onNodeWithText("Set date").performClick(); waitText("Today"); rule.runOnIdle { m.back() }
            waitFor { open().tasks.size == 1 }; val t = open().tasks.single().task; assertEquals(listOf(TaskStep("Measure"), TaskStep("Cut", true), TaskStep("Fit")), t.steps); assertEquals(LocalDate.now(), t.allocated); assertNull(t.completed)
            rule.runOnIdle { m.go(Screen.Tasks) }; waitText("1 of 3 steps")
        }
    }

    @Test fun `a project is saved as a PDF`() {
        val pic = v.attach("door.jpg", jpg(0xFF885522.toInt())); val pic2 = v.attach("roof.jpg", jpg(0xFF225588.toInt()))
        val p = project("Van fit-out", pic, pic2, notes = "Long text. ".repeat(900), log = listOf(LogLine(LocalDate.parse("2026-12-20"), LogKind.COST, "Plywood", 8450), LogLine(LocalDate.parse("2026-12-21"), LogKind.NOTE, "Frame done")))
        v.createTask(Task("", "Hang door", "Use the **long** hinges", links = listOf(p), created = zero, updated = zero, steps = listOf(TaskStep("Measure", true), TaskStep("Cut")), allocated = LocalDate.parse("2026-12-01"))); v.createNote("Hinges", "# Sizes\n\n- 75 mm", links = listOf(p))
        launch { a ->
            rule.runOnIdle { m.openItem(p) }; tap("Export as PDF"); waitText("Make the PDF"); a.shot("92-export"); 
            // Android's PDF writer is not here, so the pages are drawn as pictures. The file itself is checked on a phone.
            val pages = mutableListOf<Bitmap>(); ProjectPdf(ProjectPdf.of(open(), open().byId[p]!!), ProjectPdf.Options()) { path, px -> kotlinx.coroutines.runBlocking { app.repository.thumbnail(path, px) } }.draw(object : ProjectPdf.Paper {
                override fun page(n: Int) = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888).also { it.eraseColor(-1); pages += it }.let { android.graphics.Canvas(it) }; override fun done() {} })
            assertTrue("${pages.size}", pages.size in 3..6); val all = Bitmap.createBitmap(595 * pages.size, 842, Bitmap.Config.ARGB_8888); pages.forEachIndexed { i, b -> android.graphics.Canvas(all).drawBitmap(b, 595f * i, 0f, null) }; File("build/screens/95-pdf.png").outputStream().use { all.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
    }

    @Test fun `the work clock shows seconds`() { launch { a -> rule.runOnIdle { m.openItem("tool:work") }; tap("Clock on"); waitText("0:00:0"); a.shot("93-clock") } }
}
