package app.everkit

import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import app.everkit.core.Vault
import app.everkit.core.VaultException
import app.everkit.data.SafStorage
import app.everkit.data.VaultRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Behaves like Android's own storage provider: IDs are paths, and a taken name gets " (1)". */
class FolderProvider : DocumentsProvider() {
    companion object { lateinit var root: File; var renames = false }
    private fun f(id: String) = if (id == "root:") root else File(root, id.removePrefix("root:"))
    private fun id(f: File) = "root:" + f.relativeTo(root).path
    private val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    private fun MatrixCursor.row(f: File) = addRow(arrayOf(id(f), f.name, if (f.isDirectory) Document.MIME_TYPE_DIR else "text/plain", f.length(), f.lastModified()))
    override fun onCreate() = true
    override fun queryRoots(p: Array<out String>?): Cursor = MatrixCursor(arrayOf("x"))
    override fun queryDocument(id: String, p: Array<out String>?): Cursor = MatrixCursor(cols).apply { row(f(id)) }
    override fun queryChildDocuments(id: String, p: Array<out String>?, sort: String?): Cursor {
        val kids = f(id).listFiles() ?: throw FileNotFoundException(id)
        return MatrixCursor(cols).apply { kids.forEach { row(it) } }
    }
    override fun isChildDocument(parent: String, child: String) = f(child).startsWith(f(parent))
    override fun openDocument(id: String, mode: String, s: CancellationSignal?): ParcelFileDescriptor = ParcelFileDescriptor.open(f(id), ParcelFileDescriptor.parseMode(mode))
    override fun createDocument(parent: String, mime: String, name: String): String {
        var t = File(f(parent), if (renames) "$name.bin" else name); if (t.exists()) t = File(f(parent), "$name (1)")
        if (mime == Document.MIME_TYPE_DIR) t.mkdir() else t.createNewFile()
        return id(t)
    }
    override fun deleteDocument(id: String) { if (!f(id).deleteRecursively()) throw IllegalStateException("no") }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class SafStorageTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var storage: SafStorage

    @Before fun setup() {
        FolderProvider.root = tmp.newFolder("tree"); FolderProvider.renames = false
        val info = ProviderInfo().apply {
            authority = "test.docs"; exported = true; grantUriPermissions = true
            readPermission = "android.permission.MANAGE_DOCUMENTS"; writePermission = readPermission
        }
        Robolectric.buildContentProvider(FolderProvider::class.java).create(info)
        storage = again()
    }
    private fun again() = SafStorage(ApplicationProvider.getApplicationContext<EverKitApp>().contentResolver, DocumentsContract.buildTreeDocumentUri("test.docs", "root:"))

    @Test fun `whole note life through Android folder access`() {
        val v = Vault.create(storage, "t")
        val n = v.createNote("Long", "x".repeat(5000))
        val short = v.saveNote(n, "Long", "short", emptyList()).file // must not leave the old tail behind
        val renamed = v.saveNote(short, "Renamed", "short", listOf("a")).file
        val (v2, rec) = Vault.open(again())
        assertEquals(0, rec.completed)
        val got = v2.scan().notes.single()
        assertEquals("Notes/Renamed.md", got.path); assertEquals(renamed.note, got.note); assertEquals(renamed.modified, got.modified)
        assertTrue(v2.prepareForCopy().ok)
        val t = v2.trash(got); v2.deleteForever(t)
        assertTrue(again().list("Notes").isEmpty() && again().list("Trash").isEmpty())
        assertTrue(File(FolderProvider.root, Vault.JOURNAL).list()!!.isEmpty())
    }

    @Test fun `folder replaced while open is found again`() {
        val v = Vault.create(storage, "t"); v.createNote("A", "1")
        File(FolderProvider.root, "Notes").deleteRecursively()
        v.createNote("B", "2")
        assertEquals("B", v.scan().notes.single().note.title)
    }

    @Test fun `provider that changes names is refused cleanly`() {
        FolderProvider.renames = true
        val e = assertThrows(IOException::class.java) { Vault.create(storage, "t") }
        assertTrue(e.message!!, "Choose a folder" in e.message!!)
        assertTrue(FolderProvider.root.list()!!.isEmpty())
    }

    @Test fun `large files are streamed in and shorter ones leave no tail`() {
        val v = Vault.create(storage, "t")
        val big = ByteArray(3_000_000) { it.toByte() }
        val p = v.attach("big.bin", big.inputStream())
        assertArrayEquals(big, File(FolderProvider.root, p).readBytes())
        assertEquals("content", storage.uriOf(p)!!.scheme)
        storage.list("Attachments"); File(FolderProvider.root, p).writeText("new") // changed after its ID was remembered
        assertEquals("new", storage.read(p)!!.decodeToString())
        File(FolderProvider.root, p).delete(); assertNull(storage.read(p)); assertNull(storage.uriOf(p))
    }

    @Test fun `not a vault`() { assertThrows(VaultException::class.java) { Vault.open(storage) } }

    @Test fun `a backup into the vault folder is refused before anything is written, and one beside it works`() = runBlocking {
        val c = ApplicationProvider.getApplicationContext<EverKitApp>()
        val home = File(FolderProvider.root, "Home").apply { mkdir() }
        val tree = DocumentsContract.buildTreeDocumentUri("test.docs", "root:Home")
        val repo = VaultRepository(c) { SafStorage(c.contentResolver, it) }
        repo.choose(tree); repo.create(tree, ""); repo.save(null, "A", "b", emptyList(), emptyList(), emptyList())
        fun doc(path: String) = DocumentsContract.buildDocumentUri("test.docs", "root:$path").also { File(FolderProvider.root, path).createNewFile() }
        val before = home.walk().filter { it.isFile }.map { it.path }.toSet()
        for (path in listOf("Home/backup.zip", "Home/Exports.zip")) {
            val e = runCatching { repo.backup(doc(path), emptySet(), null, {}, {}) }.exceptionOrNull()
            assertTrue("$e", e is IOException && "inside your vault" in e.message!!); assertFalse(File(FolderProvider.root, path).exists())
        }
        assertEquals(before, home.walk().filter { it.isFile }.map { it.path }.toSet())
        assertTrue(repo.backup(doc("Homely.zip"), emptySet(), null, {}, {}).files.keys.any { it == "Notes/A.md" })
    }
}
