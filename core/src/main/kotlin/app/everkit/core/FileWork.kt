package app.everkit.core

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** How to rename many files at once. Endings such as .jpg are kept. */
data class RenameRule(val find: String = "", val replace: String = "", val before: String = "", val after: String = "", val number: Boolean = false, val start: Int = 1, /** Replaces the whole name when numbering. */ val name: String = "", val case: Case = Case.KEEP) {
    enum class Case(val label: String) { KEEP("As it is"), LOWER("small letters"), UPPER("CAPITALS") }
    /** New names in the same order, or the reason one of them will not do. */
    fun apply(names: List<String>): kotlin.Result<List<String>> = runCatching {
        val width = (start + names.size - 1).toString().length
        val made = names.mapIndexed { i, old ->
            val dot = old.lastIndexOf('.'); val stem = if (dot > 0) old.take(dot) else old; val end = if (dot > 0) old.drop(dot) else ""
            var s = if (name.isNotBlank()) name.trim() else stem
            if (find.isNotEmpty()) s = s.replace(find, replace)
            s = when (case) { Case.KEEP -> s; Case.LOWER -> s.lowercase(); Case.UPPER -> s.uppercase() }
            s = before + s + after + if (number) (if ((before + s + after).isEmpty()) "" else " ") + (start + i).toString().padStart(width, '0') else ""
            FileWork.checkName(s.trim() + end); s.trim() + end
        }
        made.groupBy { it.lowercase() }.values.firstOrNull { it.size > 1 }?.let { throw InputError("More than one file would be called ${it[0]}. Add numbers to tell them apart.") }
        made
    }
}

/**
 * The file manager's work, on the phone's shared storage under [root]. Nothing is written over, deleted files wait in a bin,
 * and nothing in or around a vault is changed, because EverKit keeps its own record of those files.
 */
class FileWork(val root: File, /** Where the open vault is, if that is known. */ private val vault: () -> File? = { null }) {
    val bin = File(root, ".everkit-bin")
    private fun File.inside(d: File) = "$path/".startsWith("${d.path}/", true)
    fun inVault(f: File): Boolean = vault()?.let { f.inside(it) } == true || generateSequence(f) { it.parentFile }.takeWhile { it.inside(root) }.any { File(it, Vault.MANIFEST).exists() }
    private fun guard(files: List<File>) { for (f in files) {
        if (f.path.equals(root.path, true) || !f.inside(root)) throw IOException("EverKit does not change ${f.name}.")
        if (inVault(f)) throw IOException("${f.name} belongs to an EverKit vault, so it is not changed here. Use the pages in EverKit instead.")
        if (f.isDirectory && (vault()?.inside(f) == true || f.walkTopDown().maxDepth(6).any { it.name == Vault.MANIFEST })) throw IOException("${f.name} has an EverKit vault inside it, so it is not changed here.")
        if (f.parentFile == root && f.name == "Android") throw IOException("Android needs that folder.")
    } }

    /** Folders first. Fails if Android does not allow a look inside. */
    fun list(dir: File): List<File> = (dir.listFiles() ?: throw IOException("Android does not let apps look inside ${dir.name}.")).filter { !it.name.startsWith(".") }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    fun newFolder(dir: File, name: String): File { checkName(name.trim()); guard(listOf(File(dir, name.trim()))); val f = File(dir, name.trim()); if (f.exists()) throw IOException("There is already something called ${f.name}."); if (!f.mkdir()) throw IOException("That folder could not be made."); return f }
    fun rename(f: File, name: String) = renameAll(listOf(f), listOf(name.trim()))

    /** All of them or none. Goes by way of temporary names, so files can also swap names. */
    fun renameAll(files: List<File>, names: List<String>) {
        guard(files); names.forEach(::checkName); val dir = files.first().parentFile!!; require(files.size == names.size && files.all { it.parentFile == dir })
        val own = files.map { it.name.lowercase() }.toSet()
        if (names.map { it.lowercase() }.toSet().size != names.size) throw IOException("Two files cannot have the same name.")
        names.firstOrNull { it.lowercase() !in own && File(dir, it).exists() }?.let { throw IOException("There is already something called $it.") }
        val todo = files.zip(names).filter { (f, n) -> f.name != n }; val temp = todo.mapIndexed { i, (f, _) -> File(dir, ".everkit-$i-${System.nanoTime()}-${f.name.takeLast(60)}") }
        val done = ArrayDeque<Pair<File, File>>()
        fun move(a: File, b: File) { if (b.exists() || !a.renameTo(b)) throw IOException("${a.name} could not be renamed, so nothing was."); done.addFirst(a to b) }
        try { todo.forEachIndexed { i, (f, _) -> move(f, temp[i]) }; todo.forEachIndexed { i, (_, n) -> move(temp[i], File(dir, n)) } }
        catch (e: IOException) { for ((a, b) in done) b.renameTo(a); throw IOException(todo.fold(e.message.orEmpty()) { m, (f, _) -> m.replace(Regex("\\.everkit-\\d+-\\d+-"), "").ifEmpty { "${f.name} could not be renamed." } }) }
    }

    private fun free(dir: File, name: String): File {
        val dot = name.lastIndexOf('.'); val stem = if (dot > 0) name.take(dot) else name; val end = if (dot > 0) name.drop(dot) else ""
        return generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) name else "$stem ($it)$end") }.first { !it.exists() }
    }
    private fun intoItself(files: List<File>, to: File) = files.firstOrNull { it.isDirectory && to.inside(it) }?.let { throw IOException("${it.name} cannot go inside itself.") }
    /** [step] is told of each block of bytes, and may stop the work by throwing. A file cut off half-way is removed. */
    fun copy(files: List<File>, to: File, step: (Long) -> Unit = {}) {
        intoItself(files, to); if (inVault(to)) throw IOException("That is inside a vault. Attach files to a note instead.")
        val need = files.sumOf { f -> f.walkTopDown().filter { it.isFile }.sumOf { it.length() } }; if (need > to.usableSpace - 200_000_000L) throw IOException("There is not enough free space for that.")
        for (f in files) { val end = free(to, f.name); val part = File(to, ".everkit-part-${System.nanoTime()}"); try { copyOne(f, part, step); if (!part.renameTo(end)) throw IOException("${f.name} could not be copied.") } finally { part.deleteRecursively() } }
    }
    private fun copyOne(f: File, to: File, step: (Long) -> Unit) {
        if (f.isDirectory) { if (!to.mkdir()) throw IOException("${f.name} could not be copied."); (f.listFiles() ?: throw IOException("Android does not let apps look inside ${f.name}.")).forEach { copyOne(it, File(to, it.name), step) } }
        else { f.inputStream().use { i -> to.outputStream().use { o -> val b = ByteArray(1 shl 18); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); step(n.toLong()) }; o.fd.sync() } }; if (to.length() != f.length()) throw IOException("${f.name} changed while it was copied.") }
        to.setLastModified(f.lastModified())
    }
    fun move(files: List<File>, to: File) { guard(files); intoItself(files, to); if (inVault(to)) throw IOException("That is inside a vault. Attach files to a note instead."); for (f in files) if (f.parentFile != to && !f.renameTo(free(to, f.name))) throw IOException("${f.name} could not be moved.") }

    // ---- the bin ----

    class Binned(val file: File, val from: File, val at: Instant)
    /** Each thing gets a folder named by the time, with a note of where it came from. */
    fun delete(files: List<File>) {
        guard(files)
        for (f in files) {
            val at = System.currentTimeMillis(); val spot = generateSequence(0) { it + 1 }.map { File(bin, "$at-$it") }.first { !it.exists() }
            if (!spot.mkdirs()) throw IOException("The bin could not be made, so nothing more was deleted.")
            File(bin, ".nomedia").createNewFile() // keeps deleted photos out of galleries
            File(spot, FROM).writeText(f.relativeTo(root).path)
            if (!f.renameTo(File(spot, f.name))) { spot.deleteRecursively(); throw IOException("${f.name} could not be deleted.") }
        }
    }
    fun binned(): List<Binned> = bin.listFiles().orEmpty().mapNotNull { d ->
        val at = d.name.substringBefore('-').toLongOrNull() ?: return@mapNotNull null; val f = d.listFiles().orEmpty().firstOrNull { it.name != FROM } ?: return@mapNotNull null
        val from = runCatching { File(root, File(d, FROM).readText()).normalize() }.getOrNull()?.takeIf { it.inside(root) && it != root } ?: File(root, f.name)
        Binned(f, from, Instant.ofEpochMilli(at))
    }.sortedByDescending { it.at }
    fun restore(b: Binned): File {
        val dir = b.from.parentFile!!; if (inVault(dir)) throw IOException("That place is inside a vault now."); dir.mkdirs(); val to = free(dir, b.from.name)
        if (!b.file.renameTo(to)) throw IOException("${b.from.name} could not be put back."); b.file.parentFile!!.deleteRecursively(); return to
    }
    fun forget(b: List<Binned>) { for (x in b) if (x.file.inside(bin) && x.file.parentFile != bin && !x.file.parentFile!!.deleteRecursively()) throw IOException("${x.from.name} could not be removed.") }

    /** The biggest files, largest first. Folders that Android closes to apps are passed over. */
    fun largest(dir: File, many: Int = 100, step: () -> Unit = {}): List<File> {
        val q = java.util.PriorityQueue<Pair<Long, File>>(compareBy { it.first })
        dir.walkTopDown().onEnter { step(); it != bin }.forEach { if (it.isFile) { q += it.length() to it; if (q.size > many) q.poll() } }
        return q.sortedByDescending { it.first }.map { it.second }
    }

    companion object {
        private const val FROM = ".from"
        fun checkName(n: String) { if (n.isBlank() || n.startsWith(".") || n.toByteArray().size > 240 || n.any { it in "/\\:*?\"<>|" || it < ' ' }) throw InputError("“${n.take(60)}” will not work as a file name.") }
        fun day(ms: Long): String = DateTimeFormatter.ofPattern("d MMM yyyy").format(LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), java.time.ZoneId.systemDefault()))
    }
}
