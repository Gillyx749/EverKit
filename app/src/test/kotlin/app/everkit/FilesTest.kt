package app.everkit

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.everkit.core.*
import app.everkit.data.VaultState
import app.everkit.core.Money as Cash
import app.everkit.ui.AppViewModel
import app.everkit.ui.Screen
import com.contentshq.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.*

/** The file manager, and what came from ContentsHQ. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w411dp-h869dp-420dpi", shadows = [FilesTest.Allowed::class])
class FilesTest {
    @org.robolectric.annotation.Implements(Environment::class) class Allowed : org.robolectric.shadows.ShadowEnvironment() {
        companion object { @JvmStatic @org.robolectric.annotation.Implementation fun isExternalStorageManager() = true }
    }
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<EverKitApp>()
    private fun open() = app.repository.state.value as VaultState.Open
    private fun waitText(t: String) = rule.waitUntilAtLeastOneExists(hasText(t, substring = true), 10_000)
    private fun vault(dir: File) { Vault.create(FileStorage(dir), "t"); app.getSharedPreferences("vault", Context.MODE_PRIVATE).edit().putString("uri", Uri.fromFile(dir).toString()).commit() }
    private fun ActivityScenario<MainActivity>.shot(name: String) = onActivity { a -> rule.waitForIdle(); val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b)); File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }

    @Test fun `files are renamed together, moved, deleted and put back, and the vault is left alone`() {
        val r = Environment.getExternalStorageDirectory(); r.listFiles().orEmpty().forEach { it.deleteRecursively() }
        fun put(p: String, n: Int = 10) = File(r, p).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(n)) }
        put("Pictures/IMG_1.jpg"); put("Pictures/IMG_2.jpg"); put("Movies/big.mp4", 90_000); val v = File(r, "Vault").apply { mkdirs() }; vault(v); val count = v.walk().count()
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); rule.onNodeWithText("Tools").performClick(); rule.onNode(hasSetTextAction()).performTextInput("files on this"); waitText("Browse, c"); rule.onNode(hasText("Browse, c", substring = true)).performClick()
            waitText("Pictures"); a.shot("d1-files"); rule.onNodeWithText("Pictures").performClick(); waitText("IMG_1.jpg")
            rule.onNodeWithText("Choose all").performClick(); a.shot("d2-chosen"); rule.onNodeWithText("Rename").performClick()
            rule.onNodeWithText("One name for all of them, if you like").performTextInput("Shed"); waitText("More than one file would be called Shed.jpg"); rule.onNodeWithText("Number them").performClick(); waitText("Shed 2.jpg"); a.shot("d3-rename")
            rule.onNodeWithText("Rename 2").performClick(); rule.waitUntil(10_000) { File(r, "Pictures/Shed 2.jpg").exists() }
            waitText("Shed 1.jpg"); rule.onNodeWithContentDescription("Choose Shed 1.jpg").performClick(); rule.onNodeWithText("Delete").performClick(); rule.onNodeWithText("Move to the bin").performClick()
            rule.waitUntil(10_000) { !File(r, "Pictures/Shed 1.jpg").exists() }; rule.waitForIdle(); rule.onNodeWithText("Bin").performClick(); waitText("Deleted "); a.shot("d4-bin"); rule.onNodeWithText("Put back").performClick(); rule.waitUntil(10_000) { File(r, "Pictures/Shed 1.jpg").exists() }
            a.onActivity { it.onBackPressedDispatcher.onBackPressed() }; waitText("Shed 1.jpg"); a.onActivity { it.onBackPressedDispatcher.onBackPressed() }; waitText("Movies")
            rule.onNodeWithText("Find the largest files").performClick(); waitText("big.mp4"); a.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitText("Movies"); rule.onNodeWithContentDescription("Choose Vault").performClick(); rule.onNodeWithText("Delete").performClick(); rule.onNodeWithText("Move to the bin").performClick(); waitText("not changed here"); assertEquals(count, v.walk().count())
            rule.waitForIdle(); rule.onNodeWithContentDescription("Choose Vault").performClick(); rule.onNodeWithContentDescription("Choose Movies").performClick(); rule.onNodeWithText("Copy").performClick(); rule.onNodeWithText("Pictures").performClick(); rule.onNodeWithText("Copy here").performClick()
            rule.waitUntil(10_000) { File(r, "Pictures/Movies/big.mp4").length() == 90_000L }; assertTrue(File(r, "Movies/big.mp4").exists())
        }
    }

    // ---- ContentsHQ ----

    private fun id(n: Int) = UUID(0, n.toLong()).toString()
    private val jpg by lazy { ByteArrayOutputStream().also { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray() }
    private fun row(vararg p: Pair<String, Any?>) = JSONObject().also { o -> p.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }
    /** Written out by hand from ContentsHQ's own code, to be sure this is the same format and not a copy of the reader's mistakes. */
    private fun backup(password: String): ByteArray {
        val d = LocalDate.of(2026, 11, 3).toEpochDay()
        val item = arrayOf<Pair<String, Any?>>("link" to "", "shop" to "", "source" to null, "unit" to null, "pricedOn" to null, "paid" to null, "bought" to "", "brand" to "", "model" to "", "serial" to "", "condition" to "", "notes" to "", "createdAt" to 5L)
        val t = JSONObject().put("Place", JSONArray(listOf(row("id" to id(1), "name" to "Kitchen", "sort" to 0))))
            .put("Item", JSONArray(listOf(row(*item, "id" to id(2), "placeId" to id(1), "name" to "Fridge", "qty" to 1, "unit" to 129900L, "source" to "SHOP", "shop" to "Shop", "link" to "https://shop.example/f?a=1", "pricedOn" to d, "serial" to "S1", "paid" to 90000L, "bought" to "about 2019"), row(*item, "id" to id(3), "placeId" to id(1), "name" to "Mugs", "qty" to 6, "unit" to 1250L, "source" to "ESTIMATE"))))
            .put("Photo", JSONArray(listOf(row("id" to id(7), "takenAt" to 1L), row("id" to id(8), "takenAt" to 1L)))).put("PhotoLink", JSONArray(listOf(row("photoId" to id(7), "itemId" to id(2), "kind" to "ITEM"), row("photoId" to id(7), "itemId" to id(3), "kind" to "ITEM"), row("photoId" to id(8), "itemId" to id(2), "kind" to "PRICE"))))
            .put("Event", JSONArray(listOf(row("id" to id(5), "kind" to "CLAIM", "name" to "Storm", "reference" to "C-77", "date" to d, "details" to "Roof leak", "createdAt" to 1L)))).put("EventItem", JSONArray(listOf(row("eventId" to id(5), "itemId" to id(2), "damage" to "Water in the motor", "outcome" to "REPLACE", "techNeeded" to 1, "tech" to "", "techOn" to null, "finding" to "", "box" to ""))))
        val sha = MessageDigest.getInstance("SHA-256").digest(jpg).joinToString("") { "%02x".format(it) }
        val root = JSONObject().put("schema", 1).put("created", 1L).put("owner", row("name" to "A Tester", "address" to "1 Example St", "contact" to "")).put("tables", t).put("photos", JSONArray(listOf(row("id" to id(7), "sha" to sha), row("id" to id(8), "sha" to sha))))
        val salt = ByteArray(16) { it.toByte() }; val head = ByteBuffer.allocate(25).put("CHQB".toByteArray()).put(1).putInt(310_000).put(salt).array()
        val key = SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, 310_000, 256)).encoded, "AES")
        val out = ByteArrayOutputStream(); val o = DataOutputStream(out); o.write(head)
        listOf(root.toString().toByteArray(), jpg, jpg).forEachIndexed { n, b -> val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key); updateAAD(head + ByteBuffer.allocate(4).putInt(n).array()) }; val e = c.doFinal(b); o.writeInt(e.size); o.write(c.iv); o.write(e) }
        return out.toByteArray()
    }

    @Test fun `a ContentsHQ backup comes in whole, once, and a damaged one not at all`() {
        val b = backup("long password"); val dir = tmp.newFolder("stage")
        fun fails(x: ByteArray, pw: String = "long password") = assertThrows(IOException::class.java) { ChqBackup.read(x.inputStream(), pw.toCharArray(), dir) }.message!!
        assertTrue("wrong password" in fails(b, "wrong password")); assertTrue("cut short" in fails(b.copyOf(b.size - 5))); assertTrue(fails(b.clone().also { it[b.size - 9]++ }).isNotEmpty()); assertTrue("not a ContentsHQ" in fails(ByteArray(99)))
        val v = tmp.newFolder("vault"); vault(v); val f = tmp.newFile("a.chqb").apply { writeBytes(b) }
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            waitText("Search everything"); lateinit var m: AppViewModel
            a.onActivity { m = androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java]; m.bringIn(Uri.fromFile(f), "long password") }; waitText("Brought in 4 things and 2 photos.")
            val s = open(); val fridge = s.byId.getValue(id(2)); assertEquals(129900L, fridge.total); assertEquals("Kitchen", pathOf(fridge.parent, s.byId)); assertEquals("Water in the motor", fridge.fields["damage"]); assertEquals("about 2019", fridge.fields["bought"]); assertEquals(7500L, s.byId.getValue(id(3)).total)
            assertEquals(2, fridge.attachments.size); assertEquals(fridge.attachments[0], s.byId.getValue(id(3)).attachments.single()); assertEquals(2, File(v, "Attachments").walk().count { it.isFile })
            val storm = s.byId.getValue(id(5)); assertEquals(Kind.PROJECT, storm.kind); assertEquals(listOf(id(2)), storm.links); assertTrue("Reference: C-77" in storm.notes && "Water in the motor; replace; still needs a technician" in storm.notes)
            a.onActivity { m.bringIn(Uri.fromFile(f), "long password") }; waitText("already here"); assertEquals(4, open().records.size); assertEquals(2, File(v, "Attachments").walk().count { it.isFile }); assertFalse(File(app.cacheDir, "contents").exists())
            a.onActivity { m.push(Screen.Report) }; waitText("2 entries, ${Cash.show(137400)}"); a.shot("d5-report"); rule.onNodeWithText("Insurance claim").performClick(); waitText("1 entry, ${Cash.show(129900)}"); rule.onNodeWithText("A Tester").assertExists()
            // The figures printed in the PDF, which ContentsHQ's own rules work out.
            val items = open().records.map { it.record }.filter { it.kind == Kind.ITEM }; val r = reportOf(Event(kind = EventKind.CLAIM, name = "Storm", date = LocalDate.of(2026, 11, 3)), items, { pathOf(it.parent, open().byId) }, Owner(), ReportOptions(), LocalDate.of(2026, 12, 1))
            assertEquals(137400L, r.total); assertEquals(129900L, r.backed); assertEquals(2, r.evidence.size); assertEquals(setOf(PhotoKind.ITEM, PhotoKind.PRICE), r.evidence.map { it.kind }.toSet()); assertEquals("https://shop.example/f?a=1", r.rows.first { it.item.name == "Fridge" }.item.link); assertEquals("shop.example", r.rows.first { it.item.name == "Fridge" }.item.shop)
            assertEquals(listOf(Gap.DAMAGE), r.rows.first { it.item.name == "Mugs" }.gaps)
        }
    }
}
