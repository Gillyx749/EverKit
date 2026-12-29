package com.fileforge.core

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException

/** All access goes through the system picker and MediaStore, so no storage permission is needed. */
object Storage {
    private val prefs get() = Forge.app.getSharedPreferences("storage", Context.MODE_PRIVATE)
    var outputTree: Uri?
        get() = prefs.getString("tree", null)?.let(Uri::parse)
        set(v) {
            if (v != null) Forge.app.contentResolver.takePersistableUriPermission(
                v, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            prefs.edit().putString("tree", v?.toString()).apply()
        }

    /** Camera pictures waiting to become a document. Removed once saved, and whenever the app starts. */
    val scansDir get() = File(Forge.app.cacheDir, "scan")
    val jobsDir get() = File(Forge.app.cacheDir, "jobs")

    fun info(uri: Uri): Pair<String, Long> {
        if (uri.scheme == "file") return File(uri.path!!).let { it.name to it.length() }
        return runCatching {
            Forge.app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) (c.getString(0) ?: "file") to (if (c.isNull(1)) -1L else c.getLong(1)) else null
            }
        }.getOrNull()?.let { (n, s) ->
            // Providers may omit the extension; tools rely on it.
            val e = if (Names.ext(n).isEmpty()) MimeTypeMap.getSingleton().getExtensionFromMimeType(Forge.app.contentResolver.getType(uri)) else null
            Names.safe(if (e != null) "$n.$e" else n) to s
        } ?: ("file" to -1L)
    }

    suspend fun copyIn(uri: Uri, name: String, dir: File): File {
        dir.mkdirs()
        val target = Names.unique(dir, Names.safe(Names.stem(name)), Names.ext(name))
        val input = try { Forge.app.contentResolver.openInputStream(uri) } catch (e: Exception) {
            throw ToolException("Cannot read \"$name\". It may have been moved, or access was revoked. Pick it again.", e)
        } ?: fail("Cannot read \"$name\".")
        input.use { i -> target.outputStream().use { o ->
            val buf = ByteArray(1 shl 18)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = i.read(buf); if (n < 0) break
                o.write(buf, 0, n)
            }
        } }
        return target
    }

    fun readText(uri: Uri, limit: Int): String = Forge.app.contentResolver.openInputStream(uri)!!.use { s ->
        val o = java.io.ByteArrayOutputStream(); val b = ByteArray(1 shl 14)
        while (true) { val n = s.read(b); if (n < 0) break; o.write(b, 0, n); if (o.size() > limit) fail("This text is too long to edit here. Open it in another app.") }
        o.toByteArray().decodeToString()
    }

    fun requireSpace(need: Long) {
        val free = Forge.app.cacheDir.usableSpace
        if (free < need + (64L shl 20)) fail("Not enough free storage: about ${bytes(need)} is needed and ${bytes(free)} is available.")
    }

    fun mime(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(Names.ext(name)) ?: "application/octet-stream"

    private val saving = Any()

    /**
     * Publishes to the chosen folder, or Downloads/EverKit. Never overwrites: both providers rename on collision.
     * One at a time: MediaStore gives two pending files with the same name the same temporary path, losing one.
     */
    fun publish(file: File, subfolder: String?): Pair<Uri, String> = synchronized(saving) { write(file, subfolder) }

    private fun write(file: File, subfolder: String?): Pair<Uri, String> {
        val r = Forge.app.contentResolver
        val tree = outputTree
        val uri = if (tree != null) {
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            try { DocumentsContract.createDocument(r, root, mime(file.name), file.name) } catch (e: Exception) {
                throw ToolException("The output folder is no longer available. Choose it again in Settings.", e)
            } ?: throw IOException("Could not create ${file.name}")
        } else {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mime(file.name))
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/EverKit" + (subfolder?.let { "/$it" } ?: ""))
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw IOException("Could not create ${file.name}")
        }
        try {
            r.openOutputStream(uri, "w")!!.use { o -> file.inputStream().use { it.copyTo(o, 1 shl 18) } }
            if (tree == null) r.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { if (tree != null) DocumentsContract.deleteDocument(r, uri) else r.delete(uri, null, null) }
            throw e
        }
        return uri to info(uri).first
    }
}
