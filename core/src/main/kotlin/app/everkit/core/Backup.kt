package app.everkit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A part of the vault that can be left out of a backup. Leaving it out never deletes anything. */
enum class Part(val label: String, val folder: String) {
    ATTACHMENTS("Photos and files", Vault.ATTACHMENTS),
    EXPORTS("Exported lists", Vault.EXPORTS),
}

data class PartSize(val files: Int, val bytes: Long)
data class BackupFile(val size: Long, val sha: String)
/** What a backup says it holds. [Backup.check] returns one only after every file has matched it. */
data class BackupInfo(val vault: String, val schema: Int, val created: Instant, val files: Map<String, BackupFile>, val leftOut: List<Part>, val sealed: Boolean) {
    val bytes get() = files.values.sumOf { it.size }
    fun count(folder: String) = files.keys.count { it.startsWith("$folder/") }
}

/**
 * A backup is an ordinary ZIP of the vault folder, sealed as a whole if a passphrase is given.
 * Its last entry lists every file with its checksum, so a backup that was cut short is always noticed.
 */
object Backup {
    const val LIST = "everkit-backup.json"
    private const val FORMAT = "everkit-backup/1"
    private const val MAX_LIST = 128 * 1024 * 1024
    private val never = listOf(Vault.JOURNAL, "Backups")

    /** Called with bytes done so far. Throwing from it stops the work. */
    fun interface Progress { fun at(bytes: Long) }

    private fun skipped(path: String) = path == Vault.CHECKPOINT || path == LIST || never.any { path.startsWith("$it/") }
    private fun partOf(path: String) = Part.entries.firstOrNull { path.startsWith("${it.folder}/") }

    /** Null stands for everything that is always included. */
    fun sizes(files: List<Pair<String, Long>>): Map<Part?, PartSize> =
        files.filterNot { skipped(it.first) }.groupBy { partOf(it.first) }.mapValues { (_, l) -> PartSize(l.size, l.sumOf { it.second }) }

    /** Closes [to]. The vault must not change while this runs, which [Vault.backup] sees to. */
    internal fun write(storage: VaultStorage, vault: Manifest, all: List<Pair<String, Long>>, to: OutputStream, leaveOut: Set<Part>, passphrase: CharArray?, now: Instant, progress: Progress): BackupInfo {
        val done = linkedMapOf<String, BackupFile>()
        val absent = all.mapNotNull { partOf(it.first) }.distinct().filter { it in leaveOut }.sorted()
        var bytes = 0L
        to.use { raw ->
            val out = if (passphrase == null) raw else Sealing.Output(raw, passphrase)
            ZipOutputStream(out.buffered()).use { zip ->
                for ((path, listed) in all) {
                    if (skipped(path) || partOf(path) in leaveOut) continue
                    val digest = MessageDigest.getInstance("SHA-256")
                    val source = storage.open(path) ?: throw VaultException("$path disappeared during the backup.")
                    zip.putNextEntry(ZipEntry(path))
                    val size = source.use { s -> pump(DigestInputStream(s, digest), Long.MAX_VALUE, { b, n -> zip.write(b, 0, n) }) {
                        // Nothing in the vault grows while this runs, except a backup being saved in the vault itself, which would go on until the phone is full.
                        if (it > listed) throw VaultException("$path grew while the backup was being made, so it was stopped. Save the backup outside your vault folder.")
                        progress.at(bytes + it)
                    } }
                    zip.closeEntry()
                    bytes += size
                    done[path] = BackupFile(size, digest.digest().hex())
                }
                zip.putNextEntry(ZipEntry(LIST))
                zip.write(buildJsonObject {
                    put("format", FORMAT); put("vault", vault.id); put("schema", vault.schema); put("created", now.toString())
                    put("leftOut", JsonArray(absent.map { JsonPrimitive(it.name) }))
                    put("files", buildJsonObject { done.forEach { (p, f) -> put(p, buildJsonObject { put("size", f.size); put("sha256", f.sha) }) } })
                }.toString().toByteArray())
                zip.closeEntry()
            }
        }
        return BackupInfo(vault.id, vault.schema, now, done, absent, passphrase != null)
    }

    fun isSealed(from: InputStream): Boolean = from.use { s ->
        val start = ByteArray(8); var n = 0
        while (n < 8) { val r = s.read(start, n, 8 - n); if (r < 0) break; n += r }
        Sealing.looksSealed(start)
    }

    /** Reads the whole backup and compares every file with the list. Writes nothing. */
    fun check(from: InputStream, passphrase: CharArray?, progress: Progress = Progress { }): BackupInfo {
        val found = HashMap<String, BackupFile>()
        val info = walk(from, passphrase, progress) { path, content ->
            val digest = MessageDigest.getInstance("SHA-256")
            val size = pump(DigestInputStream(content, digest), Long.MAX_VALUE, { _, _ -> }) { }
            found[path] = BackupFile(size, digest.digest().hex())
        }
        val wrong = (info.files.keys + found.keys).filter { info.files[it] != found[it] }
        if (wrong.isNotEmpty()) throw VaultException("The backup is damaged: ${wrong.size} of ${info.files.size} files do not match, starting with ${wrong.first()}.")
        if (Vault.MANIFEST !in info.files) throw VaultException("This backup does not hold an EverKit vault.")
        if (info.schema > Vault.SCHEMA) throw VaultException("This backup was made by a newer EverKit. Update the app to restore it.")
        return info
    }

    /**
     * Unpacks a backup that [check] has passed into an empty folder. Each file is checked again as it is written, and
     * the file that makes the folder a vault goes in last. If anything fails, what was written is removed.
     */
    fun restore(from: InputStream, passphrase: CharArray?, checked: BackupInfo, into: VaultStorage, clock: Clock = Clock.systemUTC(), progress: Progress = Progress { }): Vault {
        if (into.list("").isNotEmpty()) throw VaultException("The folder is not empty, so nothing was restored.")
        val written = mutableListOf<String>()
        try {
            var manifest: ByteArray? = null
            walk(from, passphrase, progress) { path, content ->
                val expected = checked.files[path] ?: throw VaultException("The backup changed after it was checked.")
                val digest = MessageDigest.getInstance("SHA-256")
                val limited = DigestInputStream(Limited(content, expected.size), digest)
                val size = if (path == Vault.MANIFEST) limited.readBytes().also { manifest = it }.size.toLong()
                else { written += path; into.write(path, limited) }
                if (BackupFile(size, digest.digest().hex()) != expected) throw VaultException("The backup changed after it was checked.")
            }
            if (written.size + 1 != checked.files.size) throw VaultException("The backup changed after it was checked.")
            for (p in written) if (into.stat(p)?.size != checked.files.getValue(p).size) throw VaultException("$p was not written completely. Check the free space.")
            for (d in listOf(Vault.NOTES, Vault.TRASH, Vault.JOURNAL)) into.mkdirs(d)
            written += Vault.MANIFEST
            into.write(Vault.MANIFEST, manifest!!)
            return Vault.open(into, clock).first
        } catch (e: Throwable) {
            runCatching { into.delete(Vault.MANIFEST) } // first, so that a half-removed folder is never taken for a vault
            for (p in written) runCatching { into.delete(p) }
            // Every folder here was made by this restore, because the folder started empty.
            runCatching { removeEmpty(into, "") }
            throw e
        }
    }

    private fun removeEmpty(s: VaultStorage, dir: String) {
        for (e in s.list(dir)) if (e.isDir) {
            val p = if (dir.isEmpty()) e.name else "$dir/${e.name}"
            removeEmpty(s, p)
            if (s.list(p).isEmpty()) s.delete(p)
        }
    }

    private fun walk(from: InputStream, passphrase: CharArray?, progress: Progress, file: (String, InputStream) -> Unit): BackupInfo = from.use { raw ->
        val plain = if (passphrase == null) raw else Sealing.Input(raw.buffered(), passphrase)
        val counted = Counting(plain, progress)
        val seen = HashSet<String>()
        var info: BackupInfo? = null
        try {
            val zip = ZipInputStream(counted.buffered())
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                if (info != null) throw VaultException("The backup is damaged: it has files after its list.")
                if (e.name == LIST) { info = parse(zip, passphrase != null); continue }
                requireSafePath(e.name)
                if (e.name.isEmpty() || skipped(e.name)) throw VaultException("The backup has a file that does not belong in one: ${e.name}")
                // Phone storage usually ignores capitals, so two such names would overwrite each other.
                if (!seen.add(e.name.lowercase())) throw VaultException("The backup is damaged: ${e.name} is in it twice.")
                file(e.name, zip)
            }
            // Read to the end, so that a sealed backup is checked right through.
            pump(counted, Long.MAX_VALUE, { _, _ -> }) { }
        } catch (e: ZipException) { throw VaultException("The backup is damaged and cannot be read.", e) }
        catch (e: java.io.EOFException) { throw VaultException("The backup is incomplete.", e) }
        catch (e: IllegalArgumentException) { throw VaultException("The backup is damaged and cannot be read.", e) }
        info ?: throw VaultException(if (seen.isEmpty()) "This file is not an EverKit backup." else "The backup is incomplete.")
    }

    private fun parse(from: InputStream, sealed: Boolean): BackupInfo {
        val bytes = ByteArrayOutputStream()
        pump(from, MAX_LIST.toLong(), { b, n -> bytes.write(b, 0, n) }) { }
        return try {
            val o = Json.parseToJsonElement(bytes.toString("UTF-8")).jsonObject
            require(o.getValue("format").jsonPrimitive.content == FORMAT)
            BackupInfo(
                o.getValue("vault").jsonPrimitive.content, o.getValue("schema").jsonPrimitive.int, Instant.parse(o.getValue("created").jsonPrimitive.content),
                o.getValue("files").jsonObject.mapValues { (_, f) -> BackupFile(f.jsonObject.getValue("size").jsonPrimitive.long, f.jsonObject.getValue("sha256").jsonPrimitive.content) },
                o["leftOut"]?.jsonArray.orEmpty().mapNotNull { p -> Part.entries.firstOrNull { it.name == p.jsonPrimitive.content } }, sealed)
        } catch (e: Exception) { throw VaultException("The backup's list of files is damaged, or was made by a newer EverKit.", e) }
    }

    private fun pump(from: InputStream, limit: Long, to: (ByteArray, Int) -> Unit, progress: (Long) -> Unit): Long {
        val b = ByteArray(64 * 1024); var total = 0L
        while (true) {
            val n = from.read(b); if (n < 0) return total
            total += n
            if (total > limit) throw VaultException("The backup is damaged: a file in it is larger than it should be.")
            to(b, n); progress(total)
        }
    }

    private class Limited(private val from: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int = from.read(b, off, len).also {
            if (it > 0) left -= it
            if (left < 0) throw IOException("The backup changed after it was checked.")
        }
    }

    private class Counting(private val from: InputStream, private val progress: Progress) : InputStream() {
        private var n = 0L
        override fun read(): Int = from.read().also { if (it >= 0) progress.at(++n) }
        override fun read(b: ByteArray, off: Int, len: Int) = from.read(b, off, len).also { if (it > 0) { n += it; progress.at(n) } }
    }
}

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
