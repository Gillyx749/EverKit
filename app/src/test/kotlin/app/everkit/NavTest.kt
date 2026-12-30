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
import app.everkit.data.VaultState
import app.everkit.ui.*
import com.fileforge.core.*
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
@Config(sdk = [31], qualifiers = "w360dp-h760dp-xhdpi")
class NavTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<EverKitApp>()
    private fun waitText(t: String) = rule.waitUntilAtLeastOneExists(hasText(t, substring = true), 10_000)
    private fun waitFor(done: () -> Boolean) = rule.waitUntil(10_000) { rule.waitForIdle(); done() }
    private fun open() = app.repository.state.value as VaultState.Open
    private fun ActivityScenario<MainActivity>.shot(name: String) = onActivity { a -> rule.waitForIdle(); val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b)); File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    private fun ActivityScenario<MainActivity>.model(): AppViewModel { lateinit var m: AppViewModel; onActivity { m = ViewModelProvider(it)[AppViewModel::class.java] }; return m }
    private fun vault(): Vault { val dir = tmp.newFolder("vault"); app.getSharedPreferences("vault", Context.MODE_PRIVATE).edit().putString("uri", Uri.fromFile(dir).toString()).commit(); return Vault.create(FileStorage(dir), "t") }
    private fun tap(t: String) = rule.onNode(hasText(t) and hasClickAction()).performClick()
    private fun list(t: String) { rule.onNode(hasScrollToNodeAction() and !hasAnyAncestor(hasScrollToNodeAction()) and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText(t)) }

    @Test fun `every tool and article has a place, a description and a picture`() {
        val shelves = TOOL_SHELVES.map { it.name }.toSet()
        app // starts the file tools
        val all = toolEntries()
        assertEquals(emptyList<String>(), all.filter { it.group !in shelves }.map { "${it.title}: ${it.group}" })
        assertEquals(emptyList<String>(), all.filter { it.note.isNullOrBlank() }.map { it.title })
        assertEquals(emptyList<String>(), Tool.entries.map { it.id }.plus(Calculators.all.map { it.id }).filter { iconFor(it) == R.drawable.i_functions && it != Tool.OWN.id && it.removePrefix("tool:") !in CALC_ICONS })
        assertTrue(entries().all { it.about.isNotBlank() })
        for (a in Knowledge.articles) assertEquals(a.formulas.isNotEmpty(), Mark.CALCULATOR in entries().single { it.id == a.id }.marks)
        assertEquals(Knowledge.guides.map { it.id }.toSet(), entries().filter { Mark.STEPS in it.marks }.map { it.id }.toSet())
    }

    @Test fun `tools open by category, stay open, and used ones come first`() {
        vault()
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); tap("Tools"); waitText("Search tools"); a.shot("n1-tools"); rule.onNodeWithText("Timers").assertDoesNotExist()
            list("Time and dates"); tap("Time and dates"); waitText("Several countdowns"); a.shot("n2-tools-open")
            rule.onNode(hasContentDescription("Timers", substring = true) and hasClickAction()).assertExists()
            tap("Timers"); waitText("New timer"); rule.onNodeWithContentDescription("Back").performClick()
            waitText("Several countdowns"); val m = a.model(); assertEquals("tool:timers", m.look.recent.first())
            rule.runOnIdle { m.tap(Screen.Tools) }; waitText("Used lately")
            rule.onNode(hasSetTextAction()).performTextInput("pdf"); waitText("PDF files"); a.shot("n3-tools-search")
        }
    }

    @Test fun `knowledge keeps guides apart and shows what is inside`() {
        vault()
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); tap("Knowledge"); waitText("Browse"); a.shot("n4-knowledge")
            list("Electronics"); tap("Electronics"); a.shot("n5-knowledge-open")
            rule.runOnIdle { a.model().libraryMark = Mark.CALCULATOR }; waitText("Voltage, current"); a.shot("n6-calculators"); rule.runOnIdle { a.model().libraryMark = Mark.STEPS }
            waitText(Knowledge.guides.first().title); rule.onNodeWithText("Voltage, current", substring = true).assertDoesNotExist()
        }
    }

    @Test fun `home is an overview, and something new is asked what it is and where it belongs`() {
        val v = vault(); val now = Instant.now()
        val p = v.createRecord(Record("", Kind.PROJECT, "Van fitout", fields = mapOf("status" to "active"), created = now, updated = now)).record
        v.createTask(Task("", "Buy hinges", due = LocalDate.now(), links = listOf(p.id), created = now, updated = now)); v.createTask(Task("", "Paint", created = now, updated = now))
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Van fitout"); waitText("1 to-do left. Next: Buy hinges"); waitText("To do, 1 due"); waitText("Paint"); a.shot("n7-home")
            list("Video downloader"); a.shot("n8-home-tools")
            rule.onNodeWithContentDescription("Add something new").performClick(); waitText("What do you want to add?"); a.shot("n9-add")
            tap("Measurement"); waitText("What did you measure?"); rule.onNodeWithText("What did you measure?").performTextInput("Width"); rule.onNodeWithText("Value").performTextInput("1200"); a.shot("n10-measure")
            tap("Add this measurement"); waitText("- Width: 1200 mm"); rule.onNodeWithText("What did you measure?").performTextInput("Depth"); rule.onNodeWithText("Value").performTextInput("300")
            rule.onNodeWithText("Where does it belong?").performScrollTo(); a.shot("n11-belongs")
            rule.onNodeWithText("Add to something").performScrollTo().performClick(); waitText("Project: Van fitout"); a.shot("n12-choose"); tap("Project: Van fitout")
            waitText("Search everything"); waitFor { open().notes.size == 1 && !open().notes[0].inInbox }
            val n = open().notes.single(); assertEquals("- Width: 1200 mm\n- Depth: 300 mm", n.note.body.trim()); assertEquals(listOf(p.id), n.note.links); assertTrue(n.path.startsWith("Notes/"))
            rule.onNodeWithContentDescription("Add something new").performClick(); tap("Note"); rule.onNodeWithText("What do you want to keep?").performTextInput("Glue facts"); rule.onNodeWithText("Save to Knowledge").performScrollTo().performClick()
            waitText("Search everything"); waitFor { open().notes.any { it.path.startsWith(Knowledge.FOLDER + "/") && it.note.title == "Glue facts" } }
            rule.onNodeWithContentDescription("Add something new").performClick(); tap("Note"); rule.onNodeWithText("What do you want to keep?").performTextInput("Shed roof"); rule.onNodeWithText("Start a project").performScrollTo().performClick()
            waitFor { open().records.any { it.record.title == "Shed roof" } }; rule.onNodeWithContentDescription("Back").performClick()
            rule.onNodeWithContentDescription("Add something new").performClick(); tap("Note"); rule.onNodeWithText("What do you want to keep?").performTextInput("Later"); a.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitFor { open().notes.any { it.inInbox && it.note.title == "Later" } }; assertEquals(4, open().notes.size)
        }
    }

    @Test fun `an arranged home page is kept until the new one is chosen`() {
        val v = vault(); v.putSetting("home.parts", "notes,today")
        ActivityScenario.launch(MainActivity::class.java).use {
            waitText("There is a new home page"); assertEquals(listOf(HomePart.SAYING, HomePart.NOTES, HomePart.TODAY, HomePart.SHOPPING), open().home)
            tap("Use the new one"); waitFor { open().home == HomePart.usual }; rule.onNodeWithText("There is a new home page", substring = true).assertDoesNotExist()
        }
    }

    @Test fun `feedback remembers the page, survives closing and is shared as one list`() {
        val v = vault(); v.createNote("Secret plan", "x")
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); val m = a.model(); rule.runOnIdle { m.openItem("tool:timers") }; waitText("New timer"); a.shot("p1-button")
            val bubble = { rule.onNodeWithContentDescription("Feedback about this page").performClick(); rule.waitForIdle() }
            bubble(); assertEquals("Timers", m.feedback!!.place)
            rule.onNodeWithText("What should change?").performTextInput("Too quiet"); a.shot("p4-write"); rule.runOnIdle { m.feedbackOpen = false }; bubble(); rule.onNodeWithText("Too quiet").assertExists()
            tap("Save"); waitFor { open().lists[ListFile.FEEDBACK].items.size == 1 }
            rule.runOnIdle { m.openItem(open().notes.single().note.id) }; bubble(); assertEquals("Note editor", m.feedback!!.place); tap("Change this")
            rule.onNodeWithText("What should change?").performTextInput("Bigger text"); tap("Save"); waitFor { open().lists[ListFile.FEEDBACK].items.size == 2 }
            rule.runOnIdle { m.go(Screen.Home) }; waitText("2 noted"); a.shot("p2-home"); tap("App feedback"); waitText("Copy all"); a.shot("p3-list")
            tap("Copy all"); val said = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
            assertTrue(said, "## Timers\n- Doesn't work: Too quiet (" in said && "## Note editor\n- Change this: Bigger text" in said && "Secret" !in said)
            rule.onAllNodesWithContentDescription("Delete this")[0].performClick(); waitText("Undo delete"); waitFor { open().lists[ListFile.FEEDBACK].items.size == 1 }; tap("Undo delete"); waitFor { open().lists[ListFile.FEEDBACK].items.size == 2 }
            rule.onAllNodes(isToggleable())[0].performClick(); waitText("Sorted out")
        }
    }

    @Test fun `a measurement that was not added is kept on Back, and a closed camera returns to the choices`() {
        vault()
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); val m = a.model()
            rule.onNodeWithContentDescription("Add something new").performClick(); tap("Measurement"); waitText("What did you measure?"); rule.onNodeWithText("What did you measure?").performTextInput("Gap"); rule.onNodeWithText("Value").performTextInput("12")
            a.onActivity { it.onBackPressedDispatcher.onBackPressed() }; waitFor { open().notes.any { it.inInbox && it.note.body == "- Gap: 12 mm" } }
            rule.runOnIdle { m.push(Screen.Add) }; rule.runOnIdle { m.addNew(Start.NOTE) }; waitText("What do you want to keep?"); rule.runOnIdle { m.nothingTaken(m.draft!!) }; waitText("What do you want to add?")
        }
    }
}
