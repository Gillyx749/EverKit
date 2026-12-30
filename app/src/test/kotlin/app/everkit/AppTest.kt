package app.everkit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.everkit.core.BigDay
import app.everkit.core.CalendarFile
import app.everkit.core.CodeShape
import app.everkit.core.Codes
import app.everkit.data.Pictures
import app.everkit.data.Tags
import app.everkit.ui.AppViewModel
import app.everkit.ui.Screen
import app.everkit.ui.NoteDraft
import app.everkit.core.Knowledge
import app.everkit.core.FileStorage
import app.everkit.core.Kind
import app.everkit.core.ListFile
import app.everkit.core.Priority
import app.everkit.core.Record
import app.everkit.core.OwnCalculator
import app.everkit.core.Plans
import app.everkit.core.PcPlan
import app.everkit.core.PcPart
import app.everkit.core.Slot
import app.everkit.core.HostPlan
import app.everkit.core.Guest
import app.everkit.core.Sql
import app.everkit.core.RegexTool
import app.everkit.core.Repeat
import app.everkit.core.Task
import app.everkit.core.Vault
import app.everkit.data.ReminderReceiver
import app.everkit.data.Recording
import app.everkit.data.Reminders
import app.everkit.data.VaultRepository
import app.everkit.data.HomePart
import app.everkit.data.VaultState
import app.everkit.data.Widgets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w411dp-h869dp-420dpi") // Android 12 and a Galaxy S10 sized screen
class AppTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<EverKitApp>()

    private fun ActivityScenario<MainActivity>.shot(name: String) = onActivity { a ->
        rule.waitForIdle()
        val v = a.window.decorView
        val picture = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
    private fun waitText(t: String) = try {
        rule.waitUntilAtLeastOneExists(hasText(t, substring = true), 10_000)
    } catch (e: Throwable) { throw AssertionError("\"$t\" never appeared. State ${app.repository.state.value}", e) }
    /** Lets work handed back to the screen's thread run between checks. */
    private fun waitFor(done: () -> Boolean) = rule.waitUntil(10_000) { rule.waitForIdle(); done() }
    /** Opens a page that is not in the bottom menu. */
    private fun page(name: String) { rule.onNodeWithText("More").performClick(); rule.onNodeWithText(name).performClick() }
    /** Scrolls the home page to something and opens it. */
    private fun onHome(name: String) { seeHome(name); rule.onNode(hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performTouchInput { swipeUp(centerY, top) }; rule.waitForIdle(); rule.onNodeWithText(name).performClick() }
    private fun seeHome(name: String) { waitText("Search everything"); waitFor { rule.onNode(hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).runCatching { performScrollToNode(hasText(name, substring = true)) }.isSuccess } }
    /** Opens a tool the way a person would who knows its name. */
    private fun tool(name: String) { rule.onNode(hasSetTextAction()).performTextReplacement(name); val row = hasText(name) and hasClickAction() and !hasSetTextAction(); waitFor { rule.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }; rule.onAllNodes(row)[0].performClick() }
    private fun remember(dir: File) = app.getSharedPreferences("vault", Context.MODE_PRIVATE).edit().putString("uri", Uri.fromFile(dir).toString()).commit()
    private fun open() = app.repository.state.value as VaultState.Open

    @Test fun `first start asks for a folder`() {
        ActivityScenario.launch(MainActivity::class.java).use { a -> waitText("Choose folder"); a.shot("1-setup") }
    }

    @Test fun `lost folder is explained and never replaced`() {
        val gone = File(tmp.root, "gone"); remember(gone)
        ActivityScenario.launch(MainActivity::class.java).use { a -> waitText("could not be opened") }
        assertFalse(gone.exists())
    }

    @Test fun `write, leave, search, trash, restore, prepare and reopen a copy`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); page("Notes")
            rule.onNodeWithText("New note", useUnmergedTree = true).performClick()
            rule.onNodeWithText("Title").performTextInput("Pump wiring")
            rule.onAllNodes(hasSetTextAction())[1].performTextInput("Red wire goes to the fuse")
            rule.onAllNodes(hasSetTextAction())[2].performTextInput("caravan, 12V")
            a.shot("2-editor")
            rule.onNodeWithContentDescription("Back").performClick()
            waitText("Red wire goes"); rule.onNodeWithText("Home").performClick(); waitText("Search everything")
            assertTrue(File(dir, "Notes/Pump wiring.md").readText().endsWith("Red wire goes to the fuse"))
            a.shot("3-home")
            rule.onNode(hasSetTextAction()).performTextInput("fus")
            waitText("Pump wiring")
            rule.onNode(hasSetTextAction()).performTextReplacement("backup")
            waitText("Prepare vault for copy"); a.shot("4-search")
            rule.onNodeWithText("Prepare vault for copy").performClick()
            rule.onNodeWithText("Prepare vault for copy").performScrollTo().performClick()
            waitText("Ready to copy"); a.shot("5-vault")
        }
        val copy = File(tmp.root, "phone2"); dir.copyRecursively(copy)
        // A second repository with its own memory stands in for a restart.
        val fresh = VaultRepository(app) { FileStorage(File(it.path!!)) }
        runBlocking { assertEquals(Vault.Companion.Found.Existing(""), fresh.choose(Uri.fromFile(copy))) }
        val s = fresh.state.value as VaultState.Open
        assertEquals("Red wire goes to the fuse", s.notes.single().note.body)
        assertEquals(listOf("caravan", "12V"), s.notes.single().note.tags)
        assertTrue(s.copyCheck!!.ok)
    }

    @Test fun `leaving the app saves the draft, and edits, trash and history work`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); v.createNote("Shed", "blue"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            onHome("Shed")
            rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("green")
            a.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            waitFor { "green" in File(dir, "Notes/Shed.md").readText() }
            a.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            rule.onNodeWithText("History").performClick()
            waitText("Use this version"); rule.onNodeWithText("Use this version").performClick()
            rule.onNodeWithContentDescription("Back").performClick()
            waitFor { open().notes.single().note.body == "blue" }
            onHome("Shed")
            waitText("Title")
            rule.onAllNodes(hasSetTextAction())[2].performTextInput("late tag")
            rule.onNodeWithContentDescription("Move to Trash").performClick()
            waitFor { open().notes.single().inTrash }
            assertEquals(listOf("late tag"), open().notes.single().note.tags)
            page("Notes")
            waitText("Trash (1)"); rule.onNodeWithText("Trash (1)").performClick()
            waitText("Restore"); rule.onNodeWithText("Restore").performClick()
            waitFor { !open().notes.single().inTrash }
        }
        assertEquals("blue", Vault.open(FileStorage(dir)).first.scan().notes.single().note.body)
    }

    @Test fun `text shared to a new install waits for a vault`() {
        val send = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "shared words")
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t")
        ActivityScenario.launch<MainActivity>(send).use {
            waitText("Choose folder")
            runBlocking { app.repository.choose(Uri.fromFile(dir)) }
            waitText("shared words"); rule.onNodeWithContentDescription("Back").performClick()
            waitFor { open().notes.isNotEmpty() }
        }
        assertEquals("shared words", open().notes.single().note.body)
    }

    @Test fun `files added by hand appear and other languages can be searched`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        runBlocking {
            app.repository.start()
            File(dir, "Notes/from pc.md").writeText("冷蔵庫の修理 100%_done " + "x".repeat(400_000))
            app.repository.refresh(false)
            assertEquals(1, app.repository.search("修理").size)
            assertEquals(1, app.repository.search("from").size)
            assertEquals(0, app.repository.search("\"* OR").size)
            val again = VaultRepository(app) { FileStorage(File(it.path!!)) }
            again.start()
            assertTrue((again.state.value as VaultState.Open).notes.single().note.body.length > 400_000)
        }
    }

    @Test fun `to-do is written, linked to a note, ticked and moved on`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); v.createNote("Bin days", "x"); remember(dir)
        File(dir, "Notes/hand made.md").writeText("no header")
        val today = LocalDate.now()
        v.createTask(Task("", "Water plants", created = Instant.EPOCH, updated = Instant.EPOCH).withSchedule(today.minusDays(1), null, Repeat.WEEKLY))
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Water plants"); a.shot("8-home-tasks")
            rule.onNode(isToggleable()).performClick()
            waitFor { open().tasks.single().task.due == today.plusDays(6) }
            page("To-dos")
            waitText("Next 7 days"); rule.onNodeWithText("New to-do", useUnmergedTree = true).performClick()
            waitText("What needs doing")
            rule.onAllNodes(hasSetTextAction())[0].performTextInput("Put bins out")
            rule.onNodeWithText("High").performScrollTo().performClick()
            rule.onNodeWithText("Link an item").performScrollTo().performClick()
            waitText("hand made"); rule.onNodeWithText("hand made").performClick()
            // Follow the link, then come back to the to-do that was left open underneath.
            rule.onNodeWithText("hand made").performScrollTo().performClick()
            waitText("no header"); rule.onNodeWithText("Put bins out").performScrollTo().assertExists()
            rule.onNodeWithContentDescription("Back").performClick(); waitText("What needs doing")
            rule.onNodeWithContentDescription("Back").performClick(); waitText("No date")
            a.shot("10-tasks")
            assertTrue("id: " in File(dir, "Notes/hand made.md").readText())
            rule.onNodeWithText("Put bins out").performClick(); waitText("What needs doing")
            rule.onNodeWithContentDescription("Move to Trash").performClick()
            waitFor { open().tasks.any { it.task.trashedAt != null } }
        }
        val s = Vault.open(FileStorage(dir)).first.scan()
        val bins = s.tasks.single { it.task.title == "Put bins out" }.task
        assertEquals(s.notes.single { it.note.title == "hand made" }.note.id, bins.links.single()); assertEquals(Priority.HIGH, bins.priority)
    }

    @Test(timeout = 40_000) fun `date and reminder are picked, and a blocked reminder is explained`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).setNotificationsEnabled(false)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); page("To-dos")
            rule.onNodeWithText("New to-do", useUnmergedTree = true).performClick(); waitText("What needs doing")
            rule.onAllNodes(hasSetTextAction())[0].performTextInput("Service")
            rule.onAllNodesWithText("None")[0].performClick(); waitText("Set date"); rule.onNodeWithText("Set date").performClick()
            waitText("Today"); rule.onAllNodesWithText("None")[0].performClick()
            waitText("Set time"); rule.onNodeWithContentDescription("11 o'clock").performClick(); rule.onNodeWithContentDescription("40 minutes").performScrollTo().performClick(); repeat(2) { rule.onNodeWithText("− 1 minute").performScrollTo().performClick() }; waitText("11:38 AM"); a.shot("27-time"); rule.onNodeWithText("Set time").performClick()
            waitText("Notifications are off"); a.shot("9-task-editor")
            rule.onNodeWithText("Weekly").performScrollTo().performClick()
            rule.onNodeWithContentDescription("Back").performClick()
            waitFor { open().tasks.isNotEmpty() }
        }
        val t = open().tasks.single().task
        assertEquals(LocalDate.now(), t.due); assertEquals(java.time.LocalTime.of(11, 38), t.remind); assertEquals(Repeat.WEEKLY, t.repeat)
    }

    @Test fun `shared picture waits for a vault, is attached and can be taken off`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t")
        val png = java.io.ByteArrayOutputStream().also { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()
        val uri = Uri.parse("content://other.app/pictures/shed.png")
        org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { png.inputStream() }
        val send = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
        ActivityScenario.launch<MainActivity>(send).use { a ->
            waitText("Choose folder"); runBlocking { app.repository.choose(Uri.fromFile(dir)) }
            waitText("shed.png"); waitFor { open().notes.singleOrNull()?.note?.attachments?.size == 1 }
            Thread.sleep(300); rule.waitForIdle(); a.shot("11-attachment")
            rule.onNodeWithContentDescription("Take off shed.png").performScrollTo().performClick()
            rule.onNodeWithContentDescription("Back").performClick()
            waitFor { open().notes.single().note.attachments.isEmpty() }
        }
        assertArrayEquals(png, File(dir, "Attachments/shed.png").readBytes())
    }

    @Test fun `another app cannot make EverKit read its own private files`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        val secret = File(app.filesDir, "secret").apply { writeText("x") }
        for (u in listOf(Uri.fromFile(secret), Uri.parse("content://app.everkit.camera/camera/x"))) {
            val send = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("*/*").putExtra(Intent.EXTRA_STREAM, u)
            ActivityScenario.launch<MainActivity>(send).use { waitText("No notes yet") }
        }
        assertFalse(File(dir, "Attachments").exists())
    }

    @Test fun `project gathers costs and to-dos, and comes back from the trash`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNodeWithText("Vault").performClick()
            waitText("Projects"); a.shot("12-vault"); rule.onNodeWithText("Projects").performClick()
            waitText("No projects yet"); rule.onNodeWithText("New project", useUnmergedTree = true).performClick()
            waitText("Name")
            rule.onNodeWithText("Name").performTextInput("Van fitout")
            rule.onNodeWithText("Budget").performScrollTo().performTextInput("100")
            rule.onNodeWithText("What happened").performScrollTo().performTextInput("Plywood")
            rule.onNodeWithText("Cost, if any").performScrollTo().performTextInput("120.50")
            rule.onNodeWithText("Add to log").performScrollTo().performClick()
            waitText("over budget")
            rule.onNodeWithText("New to-do").performScrollTo().performClick(); waitText("What needs doing")
            rule.onAllNodes(hasSetTextAction())[0].performTextInput("Cut shelves")
            rule.onNodeWithContentDescription("Back").performClick()
            waitText("0 of 1 to-do done")
            rule.onNode(isToggleable()).performScrollTo().performClick(); waitText("1 of 1 to-do done")
            a.shot("13-project")
            rule.onNodeWithContentDescription("Back").performClick(); waitText("Van fitout"); a.shot("14-projects")
            assertTrue(open().tasks.single().task.done)
            rule.onNodeWithText("Van fitout").performClick(); waitText("Name")
            rule.onNodeWithContentDescription("Move to Trash").performClick()
            waitFor { open().records.single().record.trashedAt != null }
            rule.onNodeWithContentDescription("Back").performClick()
            waitText("Trash (1)"); rule.onNodeWithText("Trash (1)").performClick()
            waitText("Restore"); a.shot("15-trash"); rule.onNodeWithText("Restore").performClick()
            waitFor { open().records.single().record.trashedAt == null }
        }
        val s = Vault.open(FileStorage(dir)).first.scan()
        val p = s.records.single().record
        assertEquals("Van fitout", p.title); assertEquals(12050L, p.spent); assertEquals(10000L, p.money("budget"))
        assertEquals(listOf(p.id), s.tasks.single().task.links)
    }

    @Test fun `equipment is found by the words on its quick card`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNodeWithText("Vault").performClick()
            rule.onNodeWithText("Equipment").performClick(); waitText("No equipment yet")
            rule.onNodeWithText("New equipment", useUnmergedTree = true).performClick(); waitText("Name")
            rule.onNodeWithText("Name").performTextInput("Label printer")
            rule.onNodeWithText("Add a card").performClick()
            rule.onNodeWithText("Card title").performTextInput("Factory reset")
            rule.onNodeWithText("What to remember").performTextInput("Hold feed for ten seconds")
            a.shot("16-equipment")
            rule.onNodeWithContentDescription("Back").performClick()
            waitFor { open().records.isNotEmpty() }
            rule.onNodeWithContentDescription("Back").performClick()
            rule.onNodeWithText("Home").performClick(); waitText("Search everything")
            rule.onNode(hasSetTextAction()).performTextInput("ten seconds")
            waitText("Label printer")
        }
    }

    @Test fun `inventory counts a room, prices an item and exports a spreadsheet`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNodeWithText("Vault").performClick()
            rule.onNodeWithText("Inventory").performClick(); waitText("Nothing listed yet")
            rule.onNodeWithText("Count sheets").performClick(); waitText("Location, such as")
            rule.onNode(hasSetTextAction()).performTextInput("Main bedroom")
            rule.onAllNodesWithText("+")[0].performClick(); rule.onAllNodesWithText("+10")[0].performClick()
            a.shot("17-count")
            rule.onNodeWithText("Add 1 to inventory").performClick()
            waitFor { open().records.size == 2 }; waitText("Main bedroom")
            rule.onNodeWithText("New item", useUnmergedTree = true).performClick(); waitText("Name")
            rule.onNodeWithText("Name").performTextInput("Bosch cordless drill")
            rule.onAllNodesWithText("None")[0].performClick(); waitText("Find or name")
            rule.onNode(hasSetTextAction()).performTextInput("Shed")
            waitText("Create"); rule.onNodeWithText("Create “Shed”").performClick()
            waitText("Cost to replace one"); rule.onNodeWithText("Cost to replace one").performScrollTo().performTextInput("249")
            a.shot("18-item")
            rule.onNodeWithContentDescription("Back").performClick()
            waitText("$249"); a.shot("19-inventory")
            rule.onNodeWithText("Export spreadsheet").performClick()
            waitFor { File(dir, "Exports").list()?.any { it.endsWith(".csv") } == true }
        }
        val csv = File(dir, "Exports").listFiles()!!.single { it.name.endsWith(".csv") }.readText()
        assertTrue(csv, "Bosch cordless drill" in csv && "Shed" in csv && "249" in csv)
        val s = Vault.open(FileStorage(dir)).first
        assertEquals(11, s.scan().records.single { it.record.kind == Kind.ITEM && it.record.title != "Bosch cordless drill" }.record.qty)
    }

    @Test fun `captured notes wait in the inbox and become other things without losing the note`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); remember(dir)
        v.createRecord(Record("", Kind.PROJECT, "Van fitout", fields = mapOf("status" to "active"), created = Instant.EPOCH, updated = Instant.EPOCH))
        val tap = Intent(app, MainActivity::class.java).setAction(Widgets.CAPTURE)
        ActivityScenario.launch<MainActivity>(tap).use { a ->
            waitText("What do you want to keep?")
            rule.onAllNodes(hasSetTextAction())[0].performTextInput("Fix gutter"); a.shot("30-capture")
            rule.onNodeWithText("Save and add another").performClick()
            for (t in listOf("Bosch drill", "Shelf idea", "Rubbish")) {
                waitFor { rule.onAllNodesWithText("Fix gutter").fetchSemanticsNodes().isEmpty() }
                rule.onAllNodes(hasSetTextAction())[0].performTextInput(t)
                rule.onNodeWithText(if (t == "Rubbish") "Decide later" else "Save and add another").performClick(); rule.waitForIdle()
            }
            seeHome("Sort 4 items"); a.shot("31-home-inbox"); rule.onNodeWithText("Sort 4 items").performClick()
            waitText("Select all"); a.shot("32-inbox")
            rule.onNodeWithText("Fix gutter", substring = true).performClick(); waitText("Where does it belong?"); a.shot("33-triage")
            rule.onNodeWithText("To-do").performClick(); waitText("What needs doing")
            rule.onNodeWithContentDescription("Back").performClick(); waitText("Select all")
            assertEquals("Fix gutter", open().tasks.single().task.title)
            rule.onNodeWithText("Shelf idea").performClick(); waitText("Where does it belong?")
            rule.onNodeWithText("Add to something").performClick(); waitText("Project: Van fitout"); rule.onNodeWithText("Project: Van fitout").performClick()
            waitText("Linked items"); rule.onNodeWithContentDescription("Back").performClick()
            waitFor { open().notes.count { it.inInbox } == 2 }
            rule.onNodeWithText("Bosch drill").performClick(); waitText("Where does it belong?"); rule.onNodeWithText("Item").performScrollTo().performClick(); waitText("Cost to replace one")
            rule.onNodeWithContentDescription("Back").performClick(); waitText("Select all")
            rule.onNodeWithText("Select all").performClick(); rule.onNodeWithText("Trash 1").performClick(); waitText("Nothing to sort")
        }
        val s = Vault.open(FileStorage(dir)).first.scan()
        assertEquals(3, s.notes.count { !it.inTrash && !it.inInbox }); assertEquals(1, s.notes.count { it.inTrash })
        fun id(t: String) = s.notes.single { it.note.title == t }.note
        assertEquals(listOf(id("Fix gutter").id), s.tasks.single().task.links)
        assertEquals(listOf(id("Bosch drill").id), s.records.single { it.record.kind == Kind.ITEM }.record.links)
        assertEquals(listOf(s.records.single { it.record.kind == Kind.PROJECT }.record.id), id("Shelf idea").links)
    }

    @Test fun `home page can be rearranged, and stars appear on it`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); v.createNote("Shed", "blue"); File(dir, "Notes/by hand.md").writeText("x"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            onHome("by hand"); waitText("Title")
            rule.onNodeWithContentDescription("Add to favourites").performClick(); waitFor { open().stars.size == 1 }
            waitFor { rule.onAllNodesWithContentDescription("Remove from favourites").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithContentDescription("Back").performClick(); waitText("Favourites")
            rule.onNodeWithText("More").performClick(); rule.onNodeWithText("Change the home page").performScrollTo().performClick()
            waitText("The saying and search")
            rule.onNodeWithContentDescription("Move Favourites up").performClick()
            rule.onAllNodes(isToggleable()).let { t -> t[11].performScrollTo().performClick(); rule.waitForIdle(); t[12].performScrollTo().performClick() }
            waitFor { open().home.size == HomePart.entries.size }; a.shot("34-home-editor")
            rule.onNodeWithContentDescription("Back").performClick(); rule.onNodeWithText("Home").performClick()
            seeHome("No backup made"); a.shot("35-home")
        }
        val s = Vault.open(FileStorage(dir)).first
        assertTrue(s.setting("home.parts")!!.startsWith("saying,shortcuts,projects,today,shopping,tools,favourites,inbox,")); assertEquals(open().notes.single { it.note.title == "by hand" }.note.id, s.setting("favourites"))
        assertEquals(emptyList<Any>(), HomePart.read(HomePart.write(emptyList())))
    }

    @Test fun `to-do widget shows what is due, and ticking there changes the vault`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); remember(dir)
        fun add(t: String, due: LocalDate?) = v.createTask(Task("", t, created = Instant.EPOCH, updated = Instant.EPOCH).withSchedule(due, null, Repeat.NONE))
        add("Bins", LocalDate.now()); add("Rego", LocalDate.now().plusDays(30)); add("Someday", null)
        runBlocking { app.repository.start() }
        fun view() = Widgets.tasks(app).apply(app, android.widget.FrameLayout(app))
        val rows = view().findViewById<android.view.ViewGroup>(R.id.rows)
        assertEquals(listOf("Bins", "Rego"), (0 until rows.childCount).map { rows.getChildAt(it).findViewById<android.widget.TextView>(R.id.name).text.toString() })
        assertEquals("Today", rows.getChildAt(0).findViewById<android.widget.TextView>(R.id.`when`).text.toString())
        view().let { w -> // drawn once to see that it is laid out properly
            w.measure(android.view.View.MeasureSpec.makeMeasureSpec(800, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(600, android.view.View.MeasureSpec.EXACTLY)); w.layout(0, 0, 800, 600)
            val b = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888); w.draw(android.graphics.Canvas(b)); File("build/screens").mkdirs(); File("build/screens/36-widget.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        assertTrue(rows.getChildAt(0).findViewById<android.view.View>(R.id.done).hasOnClickListeners())
        // The simulator does not carry a widget tap through, so send what the tap would send.
        val tap = Reminders.doneIntent(app, open().tasks.single { it.task.title == "Bins" }.task.id)
        ReminderReceiver().onReceive(app, org.robolectric.Shadows.shadowOf(tap).savedIntent)
        val until = System.currentTimeMillis() + 5000
        while (open().tasks.none { it.task.done } && System.currentTimeMillis() < until) Thread.sleep(30)
        assertEquals("Bins", Vault.open(FileStorage(dir)).first.scan().tasks.single { it.task.done }.task.title)
        val now = System.currentTimeMillis() + 2000
        fun left() = view().findViewById<android.view.ViewGroup>(R.id.rows).childCount
        while (left() != 1 && System.currentTimeMillis() < now) Thread.sleep(30)
        assertEquals(1, left())
    }

    @Test fun `unused file is deleted after asking, and a note is made private`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); remember(dir)
        v.attach("spare.txt", "x".byteInputStream()); v.createNote("Gate", "zebra"); v.createPrivate("four unrelated words".toCharArray())
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            onHome("Gate"); waitText("Make private")
            runBlocking { app.repository.unlockPrivate("four unrelated words".toCharArray()) }; rule.waitForIdle()
            rule.onNodeWithText("Make private").performScrollTo().performClick(); waitText("Make this note private?")
            rule.onAllNodesWithText("Make private").let { it[it.fetchSemanticsNodes().lastIndex] }.performClick()
            waitFor { open().notes.isEmpty() && open().privateNotes?.size == 1 }; waitText("Search everything")
            waitText("now private"); waitFor { rule.onAllNodesWithText("This note is now private.").fetchSemanticsNodes().isEmpty() }
            rule.onNodeWithText("Vault").performClick(); rule.onNodeWithText("Check attached files").performScrollTo().performClick()
            waitText("spare.txt"); rule.onNode(isToggleable()).performClick(); a.shot("37-files")
            rule.onNodeWithText("Delete 1").performClick(); waitText("cannot be undone"); assertTrue(File(dir, "Attachments/spare.txt").exists())
            rule.onNodeWithText("Delete for good").performClick(); waitText("Every attached file is in use")
        }
        assertFalse(File(dir, "Attachments/spare.txt").exists())
    }

    /** Answers the file or folder picker that the screen has just opened. */
    private fun ActivityScenario<MainActivity>.answer(uri: Uri) = onActivity { a ->
        val asked = org.robolectric.Shadows.shadowOf(a).nextStartedActivityForResult
        org.robolectric.Shadows.shadowOf(a).receiveResult(asked.intent, android.app.Activity.RESULT_OK, Intent().setData(uri))
    }

    @Test fun `sealed backup is made, opened with its passphrase and restored to a new folder`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); v.createNote("Shed", "blue"); remember(dir)
        val file = File(tmp.root, "b.everkit"); val new = tmp.newFolder("restored")
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Shed"); rule.onNodeWithText("Vault").performClick()
            rule.onNodeWithText("Back up or restore").performScrollTo().performClick(); waitText("before packing")
            rule.onNodeWithText("New passphrase").performTextInput("too short"); waitText("Use at least")
            rule.onNodeWithText("Choose where to save it").assertIsNotEnabled()
            rule.onNodeWithText("New passphrase").performTextReplacement("four unrelated words")
            rule.onNodeWithText("New passphrase again").performTextInput("four unrelated words")
            a.shot("20-backup")
            rule.onNodeWithText("Choose where to save it").performScrollTo().performClick(); rule.waitForIdle()
            a.answer(Uri.fromFile(file)); waitText("Backup saved and checked")
            assertFalse("Shed" in String(file.readBytes(), Charsets.ISO_8859_1))
            a.shot("21-backup-done")
            rule.onNodeWithText("Choose a backup file").performScrollTo().performClick(); rule.waitForIdle()
            a.answer(Uri.fromFile(file)); waitText("Passphrase of this backup")
            rule.onNodeWithText("Passphrase of this backup").performScrollTo().performTextInput("wrong words entirely")
            rule.onNodeWithText("Open backup").performScrollTo().performClick(); waitText("does not open it")
            rule.onNodeWithText("Passphrase of this backup").performScrollTo().performTextReplacement("four unrelated words")
            rule.onNodeWithText("Open backup").performScrollTo().performClick(); waitText("Every file in it was checked")
            rule.onNodeWithText("Choose folder and restore").performScrollTo(); a.shot("22-restore")
            // A folder that already holds a vault is refused and left alone.
            rule.onNodeWithText("Choose folder and restore").performClick(); rule.waitForIdle()
            a.answer(Uri.fromFile(dir)); waitText("already a vault")
            rule.onNodeWithText("Choose folder and restore").performScrollTo().performClick(); rule.waitForIdle()
            a.answer(Uri.fromFile(new)); waitFor { (app.repository.state.value as? VaultState.Open)?.location?.endsWith("restored") == true }
            waitText("Shed")
        }
        assertEquals("blue", Vault.open(FileStorage(new)).first.scan().notes.single().note.body)
        assertTrue(File(dir, "Notes/Shed.md").exists())
    }

    @Test fun `new phone with no vault can restore a plain backup`() {
        val old = tmp.newFolder("old"); val v = Vault.create(FileStorage(old), "t"); v.createNote("Shed", "blue")
        val zip = File(tmp.root, "b.zip"); v.backup(zip.outputStream())
        val new = tmp.newFolder("new")
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Choose a backup file"); a.shot("23-setup"); rule.onNodeWithText("Choose a backup file").performScrollTo().performClick(); rule.waitForIdle()
            a.answer(Uri.fromFile(zip)); waitText("Every file in it was checked")
            rule.onNodeWithText("Choose folder and restore").performScrollTo().performClick(); rule.waitForIdle()
            a.answer(Uri.fromFile(new)); waitText("Recent notes"); waitText("Shed")
        }
    }

    @Test fun `private notes stay out of search and lock when asked`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNodeWithText("Vault").performClick()
            rule.onNodeWithText("Private notes").performClick(); waitText("Write it down")
            a.onActivity { assertNotEquals(0, it.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) }
            rule.onNodeWithText("New passphrase").performTextInput("four unrelated words")
            rule.onNodeWithText("New passphrase again").performTextInput("four unrelated words"); a.shot("24-private-setup")
            rule.onNodeWithText("Set passphrase").performScrollTo().performClick(); waitText("No private notes yet")
            rule.onNodeWithText("New private note", useUnmergedTree = true).performClick(); waitText("Encrypted and saved")
            rule.onNodeWithText("Title").performTextInput("Gate code"); rule.onAllNodes(hasSetTextAction())[1].performTextInput("zebra 4711")
            rule.onNodeWithContentDescription("Back").performClick(); waitText("Gate code"); a.shot("25-private")
            assertTrue(dir.walk().filter { it.isFile }.none { "zebra" in it.readText(Charsets.ISO_8859_1) })
            // Locking with a note open saves it first.
            rule.onNodeWithText("Gate code").performClick(); waitText("Encrypted and saved")
            rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("zebra 4712")
            rule.onNodeWithContentDescription("Back").performClick(); waitText("Lock")
            rule.onNodeWithText("Lock").performClick(); waitText("Unlock")
            assertNull(open().privateNotes); rule.onNodeWithText("Gate code").assertDoesNotExist()
            rule.onNodeWithText("Passphrase").performTextInput("not the right one"); rule.onNodeWithText("Unlock").performClick(); waitText("does not open it")
            rule.onNodeWithText("Passphrase").performTextReplacement("four unrelated words"); rule.onNodeWithText("Unlock").performClick(); waitText("Gate code")
            assertEquals("zebra 4712", open().privateNotes!!.single().note.body)
            rule.onNodeWithContentDescription("Back").performClick(); rule.onNodeWithText("Home").performClick(); waitText("Search everything")
            a.onActivity { assertEquals(0, it.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE) }
            rule.onNode(hasSetTextAction()).performTextInput("zebra"); waitText("Nothing found")
        }
    }

    @Test fun `sections can be switched off and come back with everything in them`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); remember(dir)
        v.createTask(Task("", "Water plants", created = Instant.EPOCH, updated = Instant.EPOCH).withSchedule(LocalDate.now(), null, Repeat.NONE))
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Water plants"); rule.onNodeWithText("More").performClick()
            rule.onNodeWithText("Choose sections").performScrollTo().performClick(); waitText("leave the menus")
            rule.onNodeWithText("To-dos").performClick(); rule.onNodeWithText("Projects").performClick(); waitFor { open().off == setOf("tasks", "projects") }
            a.shot("26-sections")
            rule.onNodeWithContentDescription("Back").performClick()
            rule.onNodeWithText("To-dos").assertDoesNotExist(); rule.onNodeWithText("Projects").assertDoesNotExist(); rule.onNodeWithText("Equipment").assertExists()
            rule.onNodeWithText("Home").performClick(); waitText("No notes yet"); rule.onNodeWithText("Water plants").assertDoesNotExist()
            rule.onNode(hasSetTextAction()).performTextInput("water plants"); waitText("Nothing found")
        }
        runBlocking { app.repository.setSection("tasks", true) }
        assertEquals(1, open().tasks.size); assertEquals(setOf("projects"), open().off)
    }

    @Test @Config(sdk = [31], qualifiers = "w869dp-h411dp-land-night-420dpi", fontScale = 1.3f)
    fun `landscape, dark and large text`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); v.createNote("Shed", "blue", listOf("home")); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a -> seeHome("Shed"); a.shot("6-landscape"); rule.onNodeWithText("Vault").performClick(); waitText("Copy to another"); a.shot("7-landscape-vault") }
    }

    @Test fun `built-in articles can be read, worked with, noted and copied`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNodeWithText("Knowledge").performClick()
            waitText("Storage and backup"); a.shot("30-library")
            rule.onNode(hasSetTextAction()).performTextInput("ohm")
            waitText("Voltage, current"); rule.onNodeWithText("Voltage, current, resistance and power").performClick()
            waitText("Current: 2 A"); a.shot("31-article")
            rule.onAllNodesWithText("Resistance (R)")[0].performScrollTo().performTextReplacement("4.7k")
            waitText("Current: 0.00255319 A")
            rule.onAllNodesWithText("Resistance (R)")[0].performTextReplacement("0")
            waitText("There is no answer"); a.shot("32-formula")
            rule.onNodeWithText("Add a note").performScrollTo().performClick()
            waitText("Title"); rule.onNodeWithText("Title").performTextInput("Shed wiring"); rule.onNodeWithContentDescription("Back").performClick()
            waitText("Shed wiring")
            rule.onNodeWithText("Make my own copy").performScrollTo().performClick()
            waitText("See the original"); rule.onNodeWithText("Read").performClick()
            waitText("Before you trust the answer"); a.shot("33-reader")
            rule.onNodeWithContentDescription("Back").performClick()
            rule.onNodeWithContentDescription("Add to favourites").performClick()
            waitFor { open().stars.size == 1 }
        }
        val notes = open().notes
        assertEquals(listOf("kit:ohms-law"), notes.single { it.note.title == "Shed wiring" }.note.links)
        assertTrue(File(dir, "Notes/Knowledge/Voltage, current, resistance and power.md").readText().contains("basedOn: kit:ohms-law@1"))
    }

    @Test fun `a troubleshooting guide can be walked, undone and saved`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNode(hasSetTextAction()).performTextInput("black screen")
            waitText("Windows PC shows"); rule.onNodeWithText("Windows PC shows a black or blank screen").performClick()
            waitText("Is the PC running"); rule.onNodeWithText("The PC does not start").performClick()
            waitText("power fault"); rule.onNodeWithText("Previous step").performClick()
            waitText("Is the PC running"); rule.onNodeWithText("Yes, both").performClick()
            waitText("Reseat"); a.shot("34-guide"); rule.onNodeWithText("Yes").performClick()
            waitText("working again"); rule.onNodeWithText("Save as a note").performScrollTo().performClick()
            waitText("Linked items")
        }
        val n = open().notes.single()
        assertEquals(listOf("kit:blank-screen-windows"), n.note.links)
        assertTrue(n.path.startsWith("Notes/Knowledge/")); assertTrue(n.note.body, "**Yes, both**" in n.note.body && "## Result" in n.note.body && "power fault" !in n.note.body)
    }

    @Test fun `knowledge can be switched off, and long articles are set out properly`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); v.putSetting("theme", "dark"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNodeWithText("Knowledge").performClick()
            for ((name, find) in listOf("35-table" to "Subnet masks and how many", "36-commands" to "Robocopy", "37-raid" to "RAID levels")) {
                waitFor { rule.onAllNodesWithText("New article", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
                rule.onNode(hasSetTextAction()).performTextReplacement(find); waitText(find)
                rule.onAllNodes(hasText(find, substring = true) and hasClickAction() and !hasSetTextAction())[0].performClick(); waitText("Sources"); a.shot(name)
                rule.onNodeWithContentDescription("Back").performClick()
            }
        }
        runBlocking { app.repository.setSection("knowledge", false) }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitText("Search everything"); rule.onNodeWithText("Knowledge").assertDoesNotExist()
            rule.onNode(hasSetTextAction()).performTextInput("robocopy"); waitText("Nothing found")
        }
    }

    @Test fun `tools work things out and save the result`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); a.shot("40-home"); rule.onNodeWithText("Tools").performClick(); waitText("Search tools"); a.shot("41-tools")
            tool("Calculator"); waitText("Degrees")
            rule.onNodeWithText("sin").performClick(); rule.onNodeWithText("9").performClick(); rule.onNodeWithText("0").performClick(); waitText("= 1"); rule.onNodeWithText("Clear").performScrollTo().performClick()
            for (k in listOf("sin", "3", "0", ")", "+", "2")) rule.onNodeWithText(k).performScrollTo().performClick()
            waitText("= 2.5"); a.shot("42-calculator"); rule.onNodeWithText("=").performScrollTo().performClick(); waitText("sin(30)+2 = 2.5 (degrees)")
            rule.onNodeWithText("×").performClick(); rule.onNodeWithText("Ans").performScrollTo().performClick(); waitText("= 6.25")
            rule.onNodeWithContentDescription("Delete").performScrollTo().performClick(); rule.onNodeWithText("=").performScrollTo().performClick(); waitText("no value")
        }
    }
    @Test fun `converter, bases, dates and an everyday calculator`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNode(hasSetTextAction()).performTextInput("psi"); waitText("Tools and calculators"); rule.onNode(hasSetTextAction()).performTextReplacement("")
            rule.onNodeWithText("Tools").performClick(); waitText("Search tools")
            fun open(name: String) = tool(name)
            open("Unit converter"); waitText("Tap a unit"); rule.onNodeWithText("Temperature").performClick()
            rule.onNode(hasSetTextAction()).performTextReplacement("100"); waitText("212 °F"); a.shot("43-converter")
            rule.onNode(hasSetTextAction()).performTextReplacement("-300"); waitText("absolute zero"); rule.onNodeWithContentDescription("Back").performClick()
            open("Number bases"); waitText("Hexadecimal"); rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("1F"); waitText("11111"); rule.onNodeWithContentDescription("Back").performClick()
            open("Dates and ages"); waitText("30 days"); waitText("working days"); a.shot("44-dates"); rule.onNodeWithContentDescription("Back").performClick()
            open("World clocks"); waitText("Perth"); a.shot("45-clocks"); rule.onNodeWithText("Add a city").performScrollTo().performTextInput("new york"); waitText("New York (America)")
            rule.onNodeWithText("New York (America)").performScrollTo().performClick(); waitFor { "America/New_York" in open().clocks }; rule.onNodeWithContentDescription("Back").performClick()
            open("Loan repayments"); waitText("Each payment: $524.74"); a.shot("46-loan"); rule.onNodeWithContentDescription("Add to favourites").performClick(); waitFor { open().stars == listOf("tool:loan") }
            rule.onNodeWithText("Save to a note").performScrollTo().performClick(); waitText("Tags, separated"); rule.onNodeWithContentDescription("Back").performClick()
            waitFor { open().notes.size == 1 }; rule.onNodeWithContentDescription("Back").performClick(); rule.onNodeWithText("Home").performClick(); waitText("Favourites"); waitText("Loan repayments")
        }
        assertTrue(open().notes.single().note.body.contains("- Each payment: $524.74"))
    }
    @Test fun `timers and stopwatch run, and the menu can be changed`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); page("Notes"); rule.onNodeWithText("Tools").performClick(); waitText("Search tools")
            rule.onNode(hasSetTextAction()).performTextInput("timer"); waitText("Timers"); rule.onNodeWithText("Timers").performClick(); waitText("New timer")
            rule.onNodeWithText("Name, if you want one").performTextInput("Tea"); rule.onNodeWithText("3 min").performClick(); waitText("Tea · 3:00")
            rule.onNodeWithText("Pause").performClick(); waitFor { app.timers.list.value.single().endsAt == 0L }; a.shot("47-timers")
            rule.onNodeWithContentDescription("Back").performClick(); rule.onNode(hasSetTextAction()).performTextReplacement("laps"); waitText("Stopwatch"); rule.onNodeWithText("Stopwatch").performClick()
            waitText("0:00.0"); rule.onNodeWithText("Start").performClick(); waitText("Lap"); rule.onNodeWithText("Lap").performClick(); waitText("Lap 1"); rule.onNodeWithText("Stop").performClick(); waitText("Carry on")
            rule.onNodeWithContentDescription("Back").performClick(); rule.onNodeWithText("More").performClick(); a.shot("48-more"); rule.onNodeWithText("Change the bottom menu").performScrollTo().performClick(); waitText("up to three")
            rule.onAllNodes(isToggleable())[0].performClick(); waitFor { open().menu == listOf("knowledge", "vault") }; rule.waitForIdle(); rule.onAllNodes(isToggleable())[3].performClick(); waitFor { open().menu == listOf("knowledge", "vault", "notes") }
            rule.onNodeWithContentDescription("Back").performClick(); waitText("Tools"); rule.onNodeWithText("Notes").performClick(); waitText("No notes yet")
        }
    }

    @Test fun `a label is made, read back from its picture and opens the item`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); remember(dir)
        val id = v.createRecord(Record("", Kind.EQUIPMENT, "Test drill", created = Instant.EPOCH, updated = Instant.EPOCH)).record.id
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); page("Equipment"); waitText("Test drill"); rule.onNodeWithText("Test drill").performClick()
            waitText("Make a label"); rule.onNodeWithText("Make a label").performScrollTo().performClick()
            waitText("This label opens “Test drill”"); waitText("Checked: EverKit read this code back"); a.shot("50-label")
            rule.onNodeWithText("Save in vault").performScrollTo().performClick()
            val png = File(dir, "Exports/Code Test drill.png"); waitFor { png.exists() && png.length() > 0 }
            val r = runBlocking { app.repository.readCode(Uri.fromFile(png)) }!!
            assertEquals("everkit://item/$id", r.text)
            rule.onNodeWithContentDescription("Back").performClick(); rule.onNodeWithContentDescription("Back").performClick()
            fun scan(text: String) = a.onActivity { it.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(text), it, MainActivity::class.java)); org.robolectric.Shadows.shadowOf(it).nextStartedActivity.let { i -> androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, i) } }
            scan("everkit://item/00000000-0000-4000-8000-000000000000"); waitText("not in this vault")
            scan(r.text); waitText("Serial number"); waitText("Test drill")
        }
    }

    @Test fun `a shop barcode in a picture starts an inventory item, and finds it the next time`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        val png = File(tmp.root, "code.png").also { f -> f.outputStream().use { Pictures.draw(Codes.make("4006381333931", CodeShape.EAN_13)).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        lateinit var m: AppViewModel
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            rule.onNodeWithText("Tools").performClick(); a.shot("51-tools"); tool("Read a code")
            waitText("Allow the camera"); a.shot("52-reader")
            rule.runOnIdle { m.readPicture(Uri.fromFile(png)) }
            waitText("New inventory item with this code"); a.shot("53-barcode")
            rule.onNodeWithText("New inventory item with this code").performScrollTo().performClick()
            waitText("Item"); rule.onAllNodes(hasSetTextAction())[0].performTextInput("Pens"); rule.onNodeWithContentDescription("Back").performClick()
            waitFor { open().records.singleOrNull()?.record?.fields?.get("barcode") == "4006381333931" }
            waitText("Item: Pens")
        }
    }

    @Test fun `snippets are copied, days are counted and intervals run`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        val clips = app.getSystemService(android.content.ClipboardManager::class.java)
        clips.setPrimaryClip(android.content.ClipData.newPlainText("x", "adb devices -l"))
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNodeWithText("Tools").performClick()
            tool("Snippets"); rule.onNodeWithText("Paste as a snippet").performClick()
            rule.onNodeWithText("Title").performTextInput("List phones"); rule.onNodeWithContentDescription("Back").performClick()
            waitText("List phones"); a.shot("54-snippets")
            assertTrue(File(dir, "Notes/Snippets/List phones.md").readText().endsWith("adb devices -l"))
            clips.setPrimaryClip(android.content.ClipData.newPlainText("x", "other"))
            rule.onNodeWithText("Copy").performClick(); rule.waitForIdle()
            assertEquals("adb devices -l", clips.primaryClip!!.getItemAt(0).text)
            rule.onNodeWithContentDescription("Back").performClick()
            lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java]; m.setDays(listOf(BigDay("Big trip", LocalDate.now().plusDays(12)), BigDay("Past", LocalDate.now().minusDays(1)))) }
            waitFor { open().days.size == 2 }
            rule.onNodeWithText("Home").performClick(); seeHome("Big trip"); waitText("12 days"); rule.onNodeWithText("Past").assertDoesNotExist()
            onHome("Big trip"); waitText("1 day ago"); a.shot("55-days")
            rule.onNodeWithContentDescription("Remove Past").performClick(); waitFor { open().days.size == 1 }
            rule.runOnIdle { m.openItem("tool:intervals") }
            waitText("Ready made"); a.shot("56-intervals"); rule.onNodeWithText("Exercise: 20 seconds on, 10 off").performClick()
            waitText("Round 1 of 8"); rule.onNodeWithText("Pause").performClick(); a.shot("57-running")
            rule.onNodeWithText("Skip").performClick(); waitText("Rest"); rule.onNodeWithText("Stop").performClick(); waitText("Ready made")
            rule.runOnIdle { m.openItem("tool:code-maker") }
            rule.onNodeWithText("Wi-Fi").performClick(); rule.onNodeWithText("Network name").performTextInput("Test net"); rule.onNodeWithText("Password, or empty if there is none").performTextInput("not-a-real-one")
            waitText("Checked: EverKit read this code back"); a.shot("58-wifi")
        }
        val s = Vault.open(FileStorage(dir)).first
        assertEquals("Big trip", BigDay.read(s.setting("days")).single().name)
    }

    @Test fun `what goes on a tag comes back the same`() {
        val T = Tags
        for (t in listOf("https://example.com/x", "everkit://item/00000000-0000-4000-8000-000000000000", "just words, täglich", Codes.contact("Ann Lee", "123", "", ""))) {
            val m = android.nfc.NdefMessage(T.message(t).toByteArray())
            assertEquals(Codes.understand(t).let { it.kind to it.text }, T.readings(m).single().let { it.kind to it.text })
        }
        assertTrue(T.readings(android.nfc.NdefMessage(android.nfc.NdefRecord(android.nfc.NdefRecord.TNF_EMPTY, null, null, null))).isEmpty())
        assertNull(T.readings(android.nfc.NdefMessage(android.nfc.NdefRecord.createUri("intent://x"))).single().open)
        assertTrue(T.readings(android.nfc.NdefMessage(android.nfc.NdefRecord(android.nfc.NdefRecord.TNF_WELL_KNOWN, android.nfc.NdefRecord.RTD_TEXT, null, byteArrayOf(60)))).isEmpty())
    }

    @Test fun `typing is saved along the way, adds one version, and Back in a guide goes one step`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); v.createNote("Shed", "one"); remember(dir)
        val file = File(dir, "Notes/Shed.md"); fun text() = if (file.exists()) file.readText() else ""
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            onHome("Shed")
            val body = { rule.onAllNodes(hasSetTextAction())[1] }
            body().performTextReplacement("two"); waitFor { text().endsWith("two") }
            body().performTextReplacement("three"); waitFor { text().endsWith("three") }
            rule.onNodeWithText("Read").performClick(); waitText("three"); rule.onNodeWithContentDescription("Back").performClick()
            assertEquals(listOf("one"), Vault.open(FileStorage(dir)).first.revisions(open().notes.single().note.id).map { it.note.body })
            rule.onNodeWithText("History").performClick(); waitText("Use this version"); rule.onNodeWithText("Use this version").performClick()
            rule.onNodeWithContentDescription("Back").performClick(); waitFor { text().endsWith("one") }
            assertEquals(listOf("three", "one"), Vault.open(FileStorage(dir)).first.revisions(open().notes.single().note.id).map { it.note.body })
            // A new note without a title is saved too, and its title is left for the user to type.
            rule.onNodeWithText("Tools").performClick()
            lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java]; m.newNote() }
            waitText("Title"); rule.onAllNodes(hasSetTextAction())[1].performTextInput("loose thought")
            waitFor { File(dir, "Notes/loose thought.md").exists() }; assertEquals("", (m.draft as NoteDraft).title)
            // From a widget, Back goes home and not to what was open before.
            a.onActivity { i -> androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(i, Intent(Widgets.CAPTURE)) }
            waitText("What do you want to keep?"); a.onActivity { it.onBackPressedDispatcher.onBackPressed() }; waitText("Search everything")
            rule.runOnIdle { m.openItem(Knowledge.guides.first().id) }
            waitText("Sources"); val g = Knowledge.guides.first(); val first = g.steps.getValue(g.start)
            rule.onNodeWithText(first.answers[0].text).performScrollTo().performClick(); waitText("Previous step")
            a.onActivity { it.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle(); rule.onNodeWithText("Previous step").assertDoesNotExist(); rule.onNodeWithText(first.text).assertExists()
        }
    }

    @Test fun `work hours, habits and shopping are kept in the vault`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        fun <T> list(f: ListFile<T>) = open().lists[f]
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            rule.runOnIdle { m.openItem("tool:work") }; waitText("Clock on"); rule.onNodeWithText("Clock on").performClick(); waitText("Clocked on since")
            rule.onNodeWithText("Start a break").performClick(); waitText("On a break since"); rule.onNodeWithText("Back to work").performClick(); waitText("Clocked on since")
            // Put the start back, as if it were a morning's work.
            val from = java.time.LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES).minusHours(3)
            m.change(ListFile.WORK) { it.copy(rate = 4000, now = it.now!!.copy(from = from), paid = LocalDate.now().minusDays(4), pattern = "wwwwwww", patternFrom = LocalDate.now()) }
            waitText("$120.00"); waitText("in 10 days"); rule.onNodeWithText("Clock off").performClick(); waitFor { list(ListFile.WORK).shifts.size == 1 }
            waitText("This week"); rule.onNodeWithText("Add one by hand").performScrollTo().performClick(); rule.onNodeWithText("Save shift").performScrollTo().performClick()
            waitFor { list(ListFile.WORK).shifts.size == 2 }; waitText("$300.00"); a.shot("60-work")
            rule.onNodeWithText("Pay rate and roster").performScrollTo().performClick(); waitText("Days you work"); rule.onNodeWithText("Paid weekly").performScrollTo(); a.shot("61-roster")
            rule.onNodeWithText("Rotating").performScrollTo().performClick(); rule.onNodeWithText("One letter a day: w for work, o for off").performTextReplacement("wwoo"); waitFor { list(ListFile.WORK).pattern == "ww--" }
            rule.onNodeWithText("Save as a spreadsheet").performScrollTo().performClick(); waitFor { dir.walk().any { it.name.startsWith("Work hours") && it.readText().contains("7.50") } }

            rule.runOnIdle { m.openItem("tool:habits") }; waitText("New habit"); rule.onNodeWithText("What do you want to do?").performTextInput("Stretch"); rule.onNodeWithText("Add").performScrollTo().performClick()
            waitText("0 in a row");
            rule.onAllNodes(hasContentDescription("Stretch, ", substring = true))[5].performClick(); rule.onAllNodes(hasContentDescription("Stretch, ", substring = true))[6].performClick()
            waitText("2 in a row"); a.shot("62-habits")
            rule.runOnIdle { m.openItem("tool:shopping") }; waitText("Add something"); rule.onNodeWithText("Add something").performTextInput("Milk\nBread\nEggs"); rule.onNodeWithText("Add").performClick()
            waitText("Eggs"); rule.onNodeWithText("Bread").performClick(); waitText("Clear ticked"); a.shot("63-shopping"); rule.onNodeWithText("Clear ticked").performClick(); waitFor { list(ListFile.SHOPPING).items.map { it.name } == listOf("Milk", "Eggs") }
            repeat(3) { rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle() }; seeHome("Stretch"); a.shot("64-home-habits")
        }
        val v = Vault.open(FileStorage(dir)).first
        assertEquals(2, v.list(ListFile.WORK).shifts.size); assertEquals(2, v.list(ListFile.HABITS).habits.single().done.size); assertEquals(2, v.list(ListFile.SHOPPING).items.size)
    }

    @Test fun `journal page, recordings, pay and holidays`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            rule.runOnIdle { m.openItem("tool:journal") }; waitText("Today's page"); rule.onNodeWithText("Today's page").performClick(); waitText("Tags, separated")
            rule.onAllNodes(hasSetTextAction())[1].performTextInput("Quiet day"); rule.onNodeWithContentDescription("Back").performClick()
            waitFor { File(dir, "Notes/Journal/${LocalDate.now()}.md").exists() }; waitText("Quiet day"); rule.onNodeWithText("Today's page").performClick(); waitText("Tags, separated"); rule.onNodeWithContentDescription("Back").performClick()
            assertEquals(1, open().notes.size)

            // The host has no microphone, so a file stands in for one left when the phone stopped.
            val left = File(app.filesDir, "recordings").apply { mkdirs() }.resolve("Recording 2026-12-28 09.00.00.m4a").apply { writeBytes(ByteArray(2000) { it.toByte() }) }
            rule.runOnIdle { m.openItem("tool:recorder") }; waitText("Not in your vault yet"); a.shot("65-recorder")
            rule.onNodeWithText("Save").performScrollTo().performClick(); waitFor { open().notes.size == 2 && !left.exists() }; waitText("Recordings")
            val n = open().notes.single { it.path.startsWith("Notes/Inbox") }; assertArrayEquals(ByteArray(2000) { it.toByte() }, File(dir, n.note.attachments.single()).readBytes())
            app.recorder.live.value = app.everkitRecording(File("x.m4a")); waitText("Stop and save"); rule.onNodeWithText("Mark").performClick(); waitText("Mark 1 at"); a.shot("66-recording"); app.recorder.live.value = null

            rule.runOnIdle { m.openItem("tool:pay") }; waitText("a year in your hand"); a.shot("67-pay")
            rule.onNodeWithText("I have a study loan, such as HELP").performClick(); waitText("Study loan")
            rule.onNodeWithText("See or change the rates").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitText("Save as my own rates"); rule.onNodeWithText("Save as my own rates").performScrollTo(); a.shot("69-rates"); rule.onNodeWithText("Save as my own rates").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitFor { open().lists[ListFile.TAX].own?.name == "My rates" }

            rule.runOnIdle { m.openItem("tool:dates") }; waitText("Public holidays"); rule.onNodeWithText("NSW").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitText("New South Wales"); rule.onNodeWithText("Another day off").performScrollTo(); a.shot("68-holidays")
            waitFor { open().lists[ListFile.HOLIDAYS].state == "NSW" }
        }
    }

    @Test fun `calendar file comes in once, shows in the month and goes out again`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        val today = LocalDate.now(); val day = today.withDayOfMonth(15); fun d(x: LocalDate) = x.toString().replace("-", "")
        val ics = tmp.newFile("a.ics").apply { writeText("BEGIN:VCALENDAR\nBEGIN:VEVENT\nUID:1\nSUMMARY:Rates due\nDTSTART;VALUE=DATE:${d(day)}\nRRULE:FREQ=MONTHLY\nEND:VEVENT\nBEGIN:VEVENT\nUID:2\nSUMMARY:Long gone\nDTSTART:20200101T090000\nEND:VEVENT\nBEGIN:VEVENT\nUID:3\nSUMMARY:Club night\nDTSTART:${d(today.plusDays(1))}T190000\nRRULE:FREQ=MONTHLY;BYDAY=1MO\nEND:VEVENT\nEND:VCALENDAR") }
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            rule.runOnIdle { m.openItem("tool:calendar") }; waitText("Other calendars"); m.pickCalendar(Uri.fromFile(ics))
            waitText("3 events in this file"); waitText("cannot follow"); rule.onNodeWithText("Long gone").assertDoesNotExist(); a.shot("70-import")
            rule.onNodeWithText("Add 2 to-dos").performClick(); waitFor { open().tasks.size == 2 && m.events == null }
            waitText("Other calendars"); val says = day.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM"))
            rule.onNodeWithContentDescription(says, substring = true).performClick()
            rule.onNodeWithContentDescription("Month after").performClick(); waitText("Rates due"); a.shot("71-calendar")
            m.pickCalendar(Uri.fromFile(ics)); waitText("2 already here"); rule.onNodeWithText("Cancel").performClick()
            waitText("Other calendars"); m.exportCalendar(); waitFor { dir.walk().any { it.extension == "ics" } }
        }
        val back = app.everkitRead(dir.walk().single { it.extension == "ics" }); assertEquals(setOf("Rates due", "Club night"), back.map { it.title }.toSet()); assertEquals(Repeat.MONTHLY, back.single { it.title == "Rates due" }.repeat)
    }
    private fun EverKitApp.everkitRead(f: File) = CalendarFile.read(f.readText(), java.time.ZoneId.systemDefault()).first

    @Test fun `curves are drawn and read, and a calculator is made, used, changed and shared`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            rule.runOnIdle { m.openItem("tool:graph") }; waitText("y is 0 at x = -2, 2")
            rule.onNodeWithContentDescription("Graph from", substring = true).performTouchInput { click(center) }; waitText("At x = "); a.shot("72-graph")
            rule.onNodeWithText("Second, y =").performTextInput("1/x"); waitText("First meets Second"); a.shot("73-graphs")
            rule.onNodeWithText("Second, y =").performTextReplacement("a*x"); waitText("Use x")
            rule.runOnIdle { m.openItem("tool:make") }; waitText("Start a new one"); rule.onNodeWithText("Start from an example").performClick()
            waitText("Things to fill in"); a.shot("74-make"); rule.onNodeWithText("Name of the calculator").performTextReplacement("Fence quote")
            rule.onNodeWithText("Save calculator").performScrollTo().performClick(); waitText("Quote: $452.10"); a.shot("75-own")
            rule.onNodeWithText("No").performClick(); waitText("Quote: $411"); rule.onNodeWithText("Hours").performTextReplacement("0"); rule.onNodeWithText("Materials").performTextReplacement("0"); waitText("Quote: $150.00")
            rule.onNodeWithText("Copy to share").performScrollTo().performClick(); rule.waitForIdle()
            val clip = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
            m.pasteCalculator(clip); waitFor { open().lists[ListFile.CALCULATORS].items.size == 2 };
            rule.runOnIdle { m.openItem(open().lists[ListFile.CALCULATORS].items[1].item) }; waitText("Quote:")
            rule.onNodeWithText("Delete").performScrollTo().performClick(); rule.onNodeWithText("Delete for good").performClick(); waitFor { open().lists[ListFile.CALCULATORS].items.size == 1 }
        }
        assertEquals("Fence quote", Vault.open(FileStorage(dir)).first.list(ListFile.CALCULATORS).items.single().name)
    }
    @Test fun `overtime is set and shown, and a skill is practised`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            rule.runOnIdle { m.openItem("tool:work") }; waitText("Clock on"); rule.onNodeWithText("Pay rate and roster").performScrollTo().performClick()
            rule.onNodeWithText("Pay an hour, before tax").performScrollTo().performTextInput("30"); rule.onNodeWithText("Overtime after").performScrollTo().performTextInput("7.6"); rule.onNodeWithText("Allowances for a shift").performScrollTo().performTextInput("12.50")
            rule.onNodeWithText("Use for new shifts").performScrollTo().performClick(); waitFor { open().lists[ListFile.WORK].run { overAfter == 456 && extra == 1250L && rate == 3000L } }; a.shot("80-overtime")
            rule.onNodeWithText("Add one by hand").performScrollTo().performClick(); rule.onNodeWithText("Unpaid break, in minutes").performScrollTo().performTextReplacement("0"); rule.onNodeWithText("Save shift").performScrollTo().performClick()
            // Eight hours: 7.6 at $30, 0.4 at $45, and $12.50.
            waitText("$258.50"); waitText("0 h 24 min overtime"); a.shot("81-shift")
            rule.runOnIdle { m.openItem("tool:skills") }; waitText("A skill to learn"); rule.onNodeWithText("A skill to learn or keep up").performTextInput("Soldering"); rule.onNodeWithText("Add").performClick()
            waitText("Aiming for"); rule.onAllNodesWithText("Can do with help")[0].performScrollTo().performClick(); waitFor { open().lists[ListFile.SKILLS].items.single().level == 2 }
            rule.onNodeWithText("What to work on next").performScrollTo().performTextInput("Surface mount"); rule.onNodeWithText("Done").performScrollTo().performClick(); waitText("Next: Surface mount")
            rule.onNodeWithText("Practised today").performScrollTo().performClick(); waitText("Practised 1 of the last 30 days"); a.shot("82-skills")
            rule.runOnIdle { m.openItem("tool:super") }; waitText("In today's dollars: $453,145.84"); a.shot("83-super")
        }
        assertEquals("Surface mount", Vault.open(FileStorage(dir)).first.list(ListFile.SKILLS).items.single().next)
    }
    @Test fun `text and data tools work, and a file is checked`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        val file = tmp.newFile("photo.jpg").apply { writeText("abc") }; val old = tmp.newFile("old.txt").apply { writeBytes(byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte())) }
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            app.patterns = { RegexTool.run(it.pattern, it.ignoreCase, it.lines, it.dots, it.text, it.replacement) }
            fun go(id: String, wait: String) { rule.runOnIdle { m.message = null; m.openItem("tool:$id") }; waitText(wait) }
            go("coding", "Text to encode"); rule.onNodeWithText("Text to encode").performTextInput("foob"); waitText("Zm9vYg=="); a.shot("90-coding"); rule.onNodeWithText("Swap over").performScrollTo().performClick(); waitText("To decode")
            go("text", "Change it"); rule.onNodeWithText("Text").performTextInput("b\na\nb"); waitText("3 words, 3 lines"); rule.onNodeWithText("Remove repeats").performClick(); waitFor { m.bench["text"] == "b\na" }; rule.onNodeWithText("Undo").performScrollTo().performClick(); waitFor { m.bench["text"] == "b\na\nb" }; a.shot("91-text")
            m.readText(Uri.fromFile(old)) { m.bench["text"] = it }; waitFor { m.bench["text"] == "café" }
            go("compare", "Before"); m.bench["left"] = "one\ntwo\nthree"; m.bench["right"] = "one\n2\nthree"; waitText("1 line taken out, 1 line put in"); a.shot("92-compare")
            go("regex", "2 matches"); a.shot("93-regex"); rule.onNodeWithText("Pattern").performTextReplacement("(a"); waitText("near letter")
            go("json", "JSON"); m.bench["json"] = "[{\"part\":\"Bolt\",\"qty\":12.50},{\"part\":\"Nut\"}]"; waitText("No faults found"); rule.onNodeWithText("To a table").performClick(); waitText("part,qty"); a.shot("94-json"); m.bench["json"] = "[1,]"; waitText("Line 1, letter 4")
            go("checksums", "Choose a file"); m.checkFile(Uri.fromFile(file)); waitText("Probably plain text"); rule.onNodeWithText("Checksum it should have").performTextInput("900150983cd24fb0d6963f7d28e17f72"); waitText("It matches the MD5"); a.shot("95-hash")
            go("ids", "version 4"); go("unix-time", "Thousandths"); go("cron", "Next times"); a.shot("96-cron")
            go("subnet", "192.168.1.255"); rule.onNodeWithText("One on each line, with how many devices").performScrollTo().performTextInput("Office 100\nPhones 20"); waitText("192.168.1.128/27"); a.shot("97-subnet")
            go("raid", "Space you can use: 12 TB"); rule.onNodeWithText("Drives").performTextReplacement("2"); waitText("There is no answer")
            rule.runOnIdle { m.saveText("Table", "csv", "a,b") }; waitFor { File(dir, "Exports/Table.csv").exists() }
        }
    }
    @Test fun `electronics, workshop and configuration tools work`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            fun go(id: String, wait: String) { rule.runOnIdle { m.message = null; m.openItem(id) }; waitText(wait) }
            go("tool:resistor", "1 kΩ ±5%"); rule.onNodeWithContentDescription("Band 2, Black").performClick(); rule.onNodeWithText("Green").performClick(); waitText("1.5 kΩ ±5%"); a.shot("98-resistor"); rule.onNodeWithText("Find the bands").performClick(); waitText("4.7 kΩ is a common value"); a.shot("99-bands"); rule.onNodeWithText("Printed code").performClick(); rule.onNodeWithText("Capacitor").performClick(); waitText("100 nF ±10%")
            go("tool:logic", "Short form: A AND NOT B AND NOT C"); a.shot("9a-logic")
            go("tool:bolt-circle", "50 straight from one hole"); a.shot("9b-holes"); rule.onNodeWithText("Holes").performTextReplacement("x"); waitText("Fill in all three")
            go("tool:config", "names the line"); m.bench["config"] = "web:\n  image: nginx\n  restart: no\n"; waitText("No faults found"); a.shot("9c-config"); m.bench["config"] = "a:\n\tb: 1"; waitText("there is a tab"); rule.onNodeWithText("JSON to YAML").performClick(); m.bench["config"] = "{\"a\":[1]}"; waitText("Turned into YAML")
            go("tool:voltage-drop", "Lost: 0.672 V"); a.shot("9d-drop"); go("tool:expansion", "Longer by: 3 mm")
            go("kit:usb-c-pins", "Making something"); a.shot("9e-usbc"); go("kit:raspberry-pi-gpio", "Leave pins"); a.shot("9f-pi")
            val c = OwnCalculator.example.share(); rule.runOnIdle { m.pasteCalculator(c) }; waitFor { m.item?.startsWith("tool:own:") == true }; rule.runOnIdle { m.pasteCalculator(c) }; waitText("${OwnCalculator.example.name} (2)")
        }
    }
    @Test fun `network notebook, planners and sql practice work`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); remember(dir)
        fun dev(t: String, parent: String?, vararg f: Pair<String, String>) = v.createRecord(Record("", Kind.DEVICE, t, fields = mapOf(*f), parent = parent, created = Instant.EPOCH, updated = Instant.EPOCH)).record.id
        val tower = dev("Tower", null, "type" to "server", "ip" to "192.168.1.10"); dev("Media box", tower, "type" to "vm", "ip" to "192.168.1.10")
        v.change(ListFile.PLANS) { Plans(listOf(PcPlan("p", "Desk", listOf(PcPart("a", Slot.CPU, "Chip", "300", mapOf("socket" to "AM5")), PcPart("b", Slot.BOARD, "Board", "", mapOf("socket" to "LGA1700"))))), listOf(HostPlan("h", "Box", 8.0, 16.0, 500.0, guests = listOf(Guest("g", "web", 4.0, 24.0))))) }
        val sheet = tmp.newFile("stock.csv").apply { writeText("item,qty\nBolt,5\nNut,7\n") }; val query = "SELECT item, qty * 2 AS twice FROM stock ORDER BY qty DESC"
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            rule.runOnIdle { m.push(Screen.Network) }; waitText("Media box and Tower have the same IP address"); a.shot("a0-network"); rule.onNodeWithText("Media box").performClick(); waitText("Runs on"); a.shot("a1-device"); rule.runOnIdle { m.back() }
            waitText("Make a recovery book"); rule.onNodeWithText("Make a recovery book").performClick(); waitFor { m.screen == Screen.Editor }; rule.runOnIdle { m.back() }; waitFor { dir.walk().any { it.name.startsWith("Recovery book") && "Runs on:** Tower" in it.readText() } }
            fun go(id: String, wait: String) { rule.runOnIdle { m.message = null; m.openItem("tool:$id") }; waitText(wait) }
            go("pc-planner", "Desk"); rule.onNodeWithText("Desk").performClick(); waitText("AM5 does not go in LGA1700"); a.shot("a2-pc")
            rule.onAllNodesWithText("Price")[1].performScrollTo().performTextInput("199.50"); waitFor { File(dir, "Records/Lists/Plans.json").readText().contains("199.50") }
            go("vm-planner", "Box"); rule.onNodeWithText("Box").performClick(); waitText("Memory: 12 GB too much"); a.shot("a3-host")
            go("sql", "Add sample tables"); rule.onNodeWithText("Add sample tables").performClick(); waitText("Examples")
            for ((n, q) in Sql.examples) { rule.runOnIdle { m.sqlRun(q, true) }; waitFor { !m.sqlBusy }; assertTrue(n, m.sqlOut!!.getOrThrow().last().rows.isNotEmpty()) }
            rule.runOnIdle { m.bench["sql"] = Sql.examples[2].second; m.sqlRun(Sql.examples[2].second, false) }; waitText("Brightfield"); a.shot("a4-sql")
            fun run(q: String, undo: Boolean = false): Result<List<app.everkit.data.SqlAnswer>> { rule.runOnIdle { m.sqlRun(q, undo) }; waitFor { !m.sqlBusy }; return m.sqlOut!! }
            assertEquals("1 row changed.", run("DELETE FROM parts WHERE id = 5", true).getOrThrow()[0].note); assertEquals("5", run("SELECT COUNT(*) FROM parts").getOrThrow()[0].rows[0][0])
            // The first half is undone when the second half fails, and the line is named.
            run("DELETE FROM parts;\nSELEC 1").exceptionOrNull()!!.message!!.let { assertTrue(it, it.startsWith("Line 2")) }; run("DELETE FROM parts;\nSELECT nope FROM parts").exceptionOrNull()!!.message!!.let { assertTrue(it, it == "Line 2: no such column: nope.") }; assertEquals("5", run("SELECT COUNT(*) FROM parts").getOrThrow()[0].rows[0][0])
            assertTrue(run("INSERT INTO parts (name, maker) VALUES ('x', 99)").exceptionOrNull()!!.message!!.contains("FOREIGN KEY"))
            run("WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n) SELECT COUNT(*) FROM n").exceptionOrNull()!!.message!!.let { assertTrue(it, it.startsWith("Stopped after 5 seconds")) }
            run("CREATE TABLE big AS WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 5000) SELECT x, printf('%.500c', 'a') AS t FROM n; SELECT * FROM big").getOrThrow()[1].let { assertEquals(5000, it.total); assertEquals(1000, it.rows.size); assertEquals("1000", it.rows[999][0]) }
            rule.runOnIdle { m.sqlLoad(Uri.fromFile(sheet)) }; waitFor { !m.sqlBusy }; assertEquals(listOf(listOf("Nut", "14"), listOf("Bolt", "10")), run(query).getOrThrow()[0].rows)
            rule.runOnIdle { m.sqlClear() }; waitFor { m.sqlTables?.isEmpty() == true }
        }
    }
    @Test fun `file tools from FileForge are found, offered for a file, and opened`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir); val pdf = Uri.fromFile(tmp.newFile("bill.pdf").apply { writeText("%PDF-1.4") })
        assertEquals(73, com.fileforge.core.Forge.tools.size)
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            rule.runOnIdle { m.push(Screen.Tools) }; waitText("Do something with a file"); a.shot("b0-tools")
            rule.runOnIdle { m.toolQuery = "pdf merge" }; waitText("Merge"); a.shot("b1-find"); rule.runOnIdle { m.toolQuery = ""; m.useFiles(listOf(pdf)) }; waitText("tools can use this file"); a.shot("b2-match")
            rule.runOnIdle { m.openFileTool("pdf.compress", listOf(pdf)) }; waitText("bill.pdf"); waitText("Downloads/EverKit"); a.shot("b3-tool")
            rule.runOnIdle { m.openItem("tool:file.dl.media") }; waitText("Download"); rule.runOnIdle { assertTrue(m.inHand.isEmpty()); m.push(Screen.FileJobs) }; waitText("Nothing yet"); rule.runOnIdle { m.push(Screen.Engines) }; waitText("The parts that do the work"); a.shot("b4-engines")
        }
    }
    @Test fun `budget is set up, kept in the vault, sealed, locked and opened again`() {
        val dir = tmp.newFolder("vault"); Vault.create(FileStorage(dir), "t"); remember(dir); val books = File(dir, "Records/Budget/Books.json")
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            fun vm() = m.budget!!.vm
            fun state(ok: (com.budgethq.app.UiState) -> Boolean) = waitFor { m.budget?.vm?.state?.value?.let(ok) == true }
            rule.runOnIdle { m.push(Screen.Budget) }; waitText("Set up your budget"); a.shot("b5-budget-start"); assertFalse(books.exists())
            rule.onNodeWithText("Your name").performTextInput("Sam"); rule.onNodeWithText("Balance today").performScrollTo().performTextInput("4120")
            rule.onNodeWithText("Start").performClick(); state { it.books.self?.name == "Sam" }; waitText("Safe to spend"); a.shot("b6-budget-home"); waitFor { books.exists() && "412000" in books.readText() }
            val space = vm().state.value!!.books.spaces.single(); val acc = vm().state.value!!.books.accounts.single()
            rule.runOnIdle { vm().run("") { vm().repo.saveTxn(com.budgethq.core.Txn(type = com.budgethq.core.TxnType.EXPENSE, date = java.time.LocalDate.now(), amountMinor = 2050, spaceId = space.id, accountId = acc.id, merchant = "Greengrocer", paidById = vm().state.value!!.me.id)) } }
            state { it.balances[acc.id] == 409950L }; waitFor { "Greengrocer" in books.readText() }
            // A change that cannot be kept is taken back.
            val good = books.readText(); books.writeText(good.replace("Greengrocer", "Baker")); rule.runOnIdle { vm().run("") { vm().repo.saveCategory(com.budgethq.core.Category(name = "Lost")) } }
            state { st -> st.books.txns.single().merchant == "Baker" && st.books.categories.none { it.name == "Lost" } }; assertTrue("Baker" in books.readText())
            // An old BudgetHQ backup, made and opened by the same code as in that app.
            val old = tmp.newFile("old.bhq"); rule.runOnIdle { vm().saveBackup(Uri.fromFile(old), "old password") }; waitFor { old.length() > 100 }
            rule.runOnIdle { vm().run("") { vm().repo.deleteTxn(vm().state.value!!.books.txns.single()) } }; state { it.books.txns.isEmpty() }
            rule.runOnIdle { vm().openBackup(Uri.fromFile(old), "old password", { error(it) }) { c -> vm().restore(c) {} } }; state { it.books.txns.size == 1 }; waitFor { "Restored backup" in books.readText() }
            // Sealed, locked and opened again.
            rule.runOnIdle { vm().run("") { vm().host.setPassphrase(null, "a long phrase") } }; waitFor { !books.exists() && m.budgetSealed }
            rule.runOnIdle { vm().run("") { vm().repo.saveCategory(com.budgethq.core.Category(name = "After sealing")) } }; state { st -> st.books.categories.any { it.name == "After sealing" } }
            assertTrue(File(dir, "Records").walk().filter { it.isFile }.none { "Baker" in it.readText(Charsets.ISO_8859_1) })
            waitFor { !vm().busy.value }; rule.runOnIdle { vm().host.lock() }; waitText("Your budget is locked."); rule.runOnIdle { m.openBudget("wrong phrase") }; waitFor { m.budgetError != null && m.busy == null }; a.shot("b7-budget-locked")
            rule.runOnIdle { m.openBudget("a long phrase") }; state { st -> st.books.txns.single().merchant == "Baker" && st.books.categories.any { it.name == "After sealing" } }
            // Locking straight after a change does not lose it, and does not leave the budget open.
            rule.runOnIdle { vm().run("") { vm().repo.saveCategory(com.budgethq.core.Category(name = "Last second")) }; vm().host.lock() }; waitText("Your budget is locked."); assertNull(m.budget)
            rule.runOnIdle { m.openBudget("a long phrase") }; state { st -> st.books.categories.any { it.name == "Last second" } }
            // The sample budget never reaches the vault.
            val before = File(dir, "Records/Budget").walk().filter { it.isFile }.associate { it.name to it.lastModified() }
            rule.runOnIdle { vm().host.demo(true) }; state { it.books.txns.size > 5 }; rule.waitForIdle(); a.shot("b8-budget-demo"); assertEquals(before, File(dir, "Records/Budget").walk().filter { it.isFile }.associate { it.name to it.lastModified() })
            rule.runOnIdle { vm().host.leave() }; waitText("Search everything")
        }
    }
    /** Talks to this computer only. */
    @Test fun `network pages connect when asked, stop, and keep no passwords`() {
        val dir = tmp.newFolder("vault"); val v = Vault.create(FileStorage(dir), "t"); remember(dir)
        v.createRecord(Record("", Kind.DEVICE, "Store", fields = mapOf("ip" to "127.0.0.1", "mac" to "00:11:22:33:44:55"), created = Instant.EPOCH, updated = Instant.EPOCH))
        val here = java.net.InetAddress.getByName("127.0.0.1"); val quiet = java.net.ServerSocket(0, 5, here); val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val web = java.net.ServerSocket(0, 5, here); kotlin.concurrent.thread(isDaemon = true) { runCatching { while (true) web.accept().use { c -> val r = c.getInputStream().bufferedReader(); val l = generateSequence { r.readLine()?.ifEmpty { null } }.toList(); if (l.isNotEmpty()) { seen += l.joinToString("|"); val b = "{\"ok\":true}"; c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${b.length}\r\nConnection: close\r\n\r\n${if (l[0].startsWith("HEAD")) "" else b}".toByteArray()) } } } }
        val toml = tmp.newFile("bad.toml").apply { writeText("a: 1\n") }
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java] }
            fun go(id: String, wait: String) { rule.runOnIdle { m.message = null; m.openItem("tool:$id") }; waitText(wait) }
            go("connection", "What EverKit has used"); a.shot("a5-connection")
            go("reach", "See if it answers"); rule.onNodeWithText("Store").performClick(); rule.runOnIdle { m.bench["ports"] = "${web.localPort}" }
            assertEquals("nothing connects before a button is tapped", emptyList<String>(), seen.toList())
            rule.onNodeWithText("See if it answers").performClick(); waitText("It answers"); rule.onNodeWithText("Check the ports").performScrollTo().performClick(); waitFor { rule.onAllNodesWithText("${web.localPort}: Open", substring = true).fetchSemanticsNodes().isNotEmpty() }; a.shot("a6-reach")
            go("site", "Check it"); rule.runOnIdle { m.bench["site"] = "http://127.0.0.1:${web.localPort}/" }; rule.onNodeWithText("Check it").performClick(); waitText("200 OK"); a.shot("a7-site")
            go("dns", "Look up"); a.shot("a9-dns"); go("wake", "Wake it"); rule.onNodeWithText("Store").performClick(); rule.runOnIdle { assertEquals("00:11:22:33:44:55", m.bench["mac"]) }
            go("request", "Kept requests"); rule.runOnIdle { m.bench["url"] = "http://127.0.0.1:${web.localPort}/state"; m.bench["heads"] = "Authorization: Bearer zz9\nX-Room: shed" }
            rule.onNodeWithText("Send").performScrollTo().performClick(); waitText("200 OK"); assertTrue("$seen", seen.last().let { it.startsWith("GET /state") && "Authorization: Bearer zz9" in it && "X-Room: shed" in it && "User-Agent: EverKit" in it }); a.shot("a8-request")
            rule.onNodeWithText("Name to keep it under").performScrollTo().performTextInput("Shed"); rule.onNodeWithText("Keep").performScrollTo().performClick(); val f = File(dir, "Records/Lists/Requests.json"); waitFor { f.exists() && "X-Room: shed" in f.readText() }; assertFalse(dir.walk().any { it.isFile && "zz9" in it.readText() })
            // One that never answers can be stopped, and what it says later is ignored.
            rule.runOnIdle { m.netOut.clear(); m.bench["url"] = "http://127.0.0.1:${quiet.localPort}/" }; rule.onNodeWithText("Send").performScrollTo().performClick(); waitText("Stop"); rule.onNodeWithText("Stop").performClick(); waitFor { m.netBusy == null }; rule.waitForIdle(); assertTrue(m.netOut.isEmpty())
            // The ending of the name decides what a settings file is checked as.
            go("config", "YAML"); var kind = ""; rule.runOnIdle { m.readText(Uri.fromFile(toml), { kind = it }) { } }; waitFor { kind == "bad.toml" }
        }
        web.close(); quiet.close()
    }
    private fun EverKitApp.everkitRecording(f: File) = Recording(f, System.currentTimeMillis() - 65_000)
}
