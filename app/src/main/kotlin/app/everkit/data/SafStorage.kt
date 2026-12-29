package app.everkit.data

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import app.everkit.core.Entry
import app.everkit.core.VaultStorage
import app.everkit.core.requireSafePath
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A vault in a folder the user granted through Android's folder picker. */
class SafStorage(private val resolver: ContentResolver, private val tree: Uri) : VaultStorage {
    private class Doc(val id: String, val entry: Entry)

    /** Folder path to document ID. Looking up each parent again for every file would be very slow. */
    private val folders = HashMap<String, String>()

    /** Document IDs seen in the last listings. Without this, reading every note would list the folder once per note. */
    private val files = HashMap<String, String>()

    private fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private inline fun <T> io(what: String, block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        throw IOException("EverKit no longer has permission to use this folder.", e)
    } catch (e: IllegalArgumentException) {
        // Providers report a vanished document this way as well as with FileNotFoundException.
        throw IOException("The folder could not $what.", e)
    } catch (e: IllegalStateException) {
        throw IOException("The folder could not $what.", e)
    }

    private fun children(folderId: String): List<Doc> = io("be listed") {
        val out = mutableListOf<Doc>()
        val cursor = resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId),
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED),
            null as Bundle?, null,
        ) ?: throw IOException("The folder could not be opened.")
        cursor.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                out += Doc(c.getString(0), Entry(name, c.getString(2) == Document.MIME_TYPE_DIR,
                    if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4)))
            }
        }
        out.sortedBy { it.entry.name }
    }

    private fun folder(path: String): String? {
        if (path.isEmpty()) return DocumentsContract.getTreeDocumentId(tree)
        folders[path]?.let { return it }
        val parent = folder(path.substringBeforeLast('/', "")) ?: return null
        return children(parent).firstOrNull { it.entry.isDir && it.entry.name == path.substringAfterLast('/') }
            ?.id?.also { folders[path] = it }
    }

    private fun find(path: String): Doc? {
        val parent = folder(path.substringBeforeLast('/', "")) ?: return null
        return children(parent).firstOrNull { it.entry.name == path.substringAfterLast('/') }
    }

    /** Remembered folders can be deleted from a file manager while the app is open, so retry once afresh. */
    private inline fun <T> fresh(path: String, block: () -> T): T {
        requireSafePath(path)
        return try { block() } catch (e: IOException) {
            if (folders.isEmpty()) throw e
            folders.clear()
            block()
        }
    }

    override fun list(path: String) = fresh(path) {
        val found = folder(path)?.let(::children) ?: emptyList()
        val prefix = if (path.isEmpty()) "" else "$path/"
        found.forEach { if (!it.entry.isDir) files[prefix + it.entry.name] = it.id }
        found.map { it.entry }
    }

    override fun stat(path: String) = fresh(path) { find(path)?.entry }

    override fun read(path: String): ByteArray? = fresh(path) {
        files.remove(path)?.let { id -> runCatching { content(id) }.getOrNull()?.let { return@fresh it } }
        val doc = find(path)?.takeIf { !it.entry.isDir } ?: return@fresh null
        io("be read") { content(doc.id) }
    }

    override fun open(path: String): InputStream? = fresh(path) {
        val doc = find(path)?.takeIf { !it.entry.isDir } ?: return@fresh null
        io("be read") { resolver.openInputStream(uri(doc.id)) }
    }

    private fun content(id: String): ByteArray? =
        try { resolver.openInputStream(uri(id))?.use { it.readBytes() } } catch (e: FileNotFoundException) { null }

    override fun write(path: String, bytes: ByteArray) = fresh(path) { output(path) { it.write(bytes) } }

    // Not retried: part of the stream may already be used up.
    override fun write(path: String, from: InputStream): Long { requireSafePath(path); return output(path) { from.copyTo(it) } }

    private fun <T> output(path: String, block: (OutputStream) -> T): T {
        val existing = find(path)
        if (existing?.entry?.isDir == true) throw IOException("$path is a folder.")
        val id = existing?.id ?: create(path, "application/octet-stream") // a real type could make Android add an extension
        return io("be written to") {
            (resolver.openOutputStream(uri(id), "wt") ?: throw IOException("$path could not be opened for writing.")).use(block)
        }
    }

    /** An address other apps can be given to view one file. */
    fun uriOf(path: String): Uri? = fresh(path) { find(path)?.let { uri(it.id) } }

    override fun delete(path: String) = fresh(path) {
        val doc = find(path) ?: return@fresh
        io("delete a file") {
            if (!DocumentsContract.deleteDocument(resolver, uri(doc.id))) throw IOException("$path could not be deleted.")
        }
        files.remove(path)
        folders.keys.removeAll { it == path || it.startsWith("$path/") }
    }

    override fun mkdirs(path: String) = fresh(path) { ensureFolder(path); Unit }

    private fun ensureFolder(path: String): String =
        folder(path) ?: create(path, Document.MIME_TYPE_DIR).also { folders[path] = it }

    private fun create(path: String, mime: String): String {
        val parent = ensureFolder(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        return io("create $name") {
            val made = DocumentsContract.createDocument(resolver, uri(parent), mime, name) ?: throw IOException("$name could not be created.")
            val id = DocumentsContract.getDocumentId(made)
            // Some providers change the name. A vault cannot work with that, so undo it and say so.
            if (children(parent).firstOrNull { it.id == id }?.entry?.name != name) {
                DocumentsContract.deleteDocument(resolver, made)
                throw IOException("This folder does not allow a file called $name. Choose a folder on the phone itself.")
            }
            id
        }
    }
}
