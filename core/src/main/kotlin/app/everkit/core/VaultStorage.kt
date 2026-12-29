package app.everkit.core

import java.io.File
import java.io.IOException
import java.io.InputStream

/** One child of a vault folder. [modified] is epoch milliseconds, or 0 if the provider does not say. */
data class Entry(val name: String, val isDir: Boolean, val size: Long, val modified: Long)

/**
 * Raw access to a vault folder. Paths are relative and use "/"; "" is the vault root.
 * Writes are NOT assumed to be atomic, because Android's folder access does not promise it.
 * [Vault] adds the safety on top.
 */
interface VaultStorage {
    /** Children of a folder, or an empty list if it does not exist. */
    fun list(path: String): List<Entry>
    fun stat(path: String): Entry?
    /** File content, or null if there is no such file. */
    fun read(path: String): ByteArray?
    /** For files too big to hold in memory. The caller closes it. Null if there is no such file. */
    fun open(path: String): InputStream?
    /** Creates or replaces a file, creating parent folders. */
    fun write(path: String, bytes: ByteArray)
    /** For files too big to hold in memory. Returns the number of bytes copied. */
    fun write(path: String, from: InputStream): Long
    fun delete(path: String)
    fun mkdirs(path: String)
}

fun requireSafePath(path: String) {
    if (path.isEmpty()) return
    val bad = path.startsWith("/") || path.contains('\\') || path.contains('\u0000') ||
        path.split('/').any { it.isEmpty() || it == "." || it == ".." }
    if (bad) throw IOException("Unsafe path inside vault: $path")
}

/** A vault in an ordinary directory. Used by tests and by any tool that runs on a computer. */
class FileStorage(private val root: File) : VaultStorage {
    private fun file(path: String): File { requireSafePath(path); return if (path.isEmpty()) root else File(root, path) }
    private fun File.entry() = Entry(name, isDirectory, if (isDirectory) 0 else length(), lastModified())

    override fun list(path: String) = file(path).listFiles()?.map { it.entry() }?.sortedBy { it.name } ?: emptyList()
    override fun stat(path: String) = file(path).takeIf { it.exists() }?.entry()
    override fun read(path: String) = file(path).takeIf { it.isFile }?.readBytes()
    override fun open(path: String) = file(path).takeIf { it.isFile }?.inputStream()
    override fun write(path: String, bytes: ByteArray) {
        val f = file(path)
        f.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Cannot create ${it.name}") }
        f.writeBytes(bytes)
    }
    override fun write(path: String, from: InputStream): Long {
        val f = file(path)
        f.parentFile?.mkdirs()
        return f.outputStream().use { from.copyTo(it) }
    }
    override fun delete(path: String) {
        val f = file(path)
        if (f.exists() && !f.delete()) throw IOException("Cannot delete $path")
    }
    override fun mkdirs(path: String) {
        val f = file(path)
        if (!f.isDirectory && !f.mkdirs()) throw IOException("Cannot create folder $path")
    }
}
/** A folder inside another storage, for a vault kept in a subfolder of the folder the user chose. */
class SubStorage(val base: VaultStorage, val prefix: String) : VaultStorage {
    private fun p(path: String): String { requireSafePath(path); return if (path.isEmpty()) prefix else "$prefix/$path" }
    override fun list(path: String) = base.list(p(path))
    override fun stat(path: String) = base.stat(p(path))
    override fun read(path: String) = base.read(p(path))
    override fun open(path: String) = base.open(p(path))
    override fun write(path: String, bytes: ByteArray) = base.write(p(path), bytes)
    override fun write(path: String, from: InputStream) = base.write(p(path), from)
    override fun delete(path: String) = base.delete(p(path))
    override fun mkdirs(path: String) = base.mkdirs(p(path))
}
