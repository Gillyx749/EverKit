package app.everkit.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.everkit.core.Note
import app.everkit.core.NoteFile
import app.everkit.core.RecordFile
import app.everkit.core.RecordFormat
import app.everkit.core.TaskFile
import app.everkit.core.TaskFormat
import org.json.JSONArray
import java.time.Instant

/** A disposable copy of the notes for quick start-up and search. The vault folder is the authority. */
class NoteIndex(context: Context) : SQLiteOpenHelper(context, "index.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE meta(vault TEXT)")
        db.execSQL("""CREATE TABLE notes(n INTEGER PRIMARY KEY, path TEXT, sha TEXT, size INTEGER, modified INTEGER, whole INTEGER,
            id TEXT, title TEXT, body TEXT, tags TEXT, created TEXT, updated TEXT, revision INTEGER, trashedAt TEXT, trashedFrom TEXT, extra TEXT,
            attachments TEXT, links TEXT, stored INTEGER)""")
        db.execSQL("CREATE TABLE records(path TEXT, sha TEXT, size INTEGER, modified INTEGER, json TEXT)")
        db.execSQL("CREATE TABLE tasks(path TEXT, sha TEXT, size INTEGER, modified INTEGER, json TEXT)")
        db.execSQL("CREATE VIRTUAL TABLE words USING fts4(title, tags, body, tokenize=unicode61)")
    }
    /** Overwrites deleted text, so that a note made private does not linger in the index. */
    override fun onConfigure(db: SQLiteDatabase) { db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() } }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        for (t in listOf("meta", "notes", "words", "tasks", "records")) db.execSQL("DROP TABLE IF EXISTS $t")
        onCreate(db)
    }

    @Synchronized
    fun load(vaultId: String): List<NoteFile> {
        val db = readableDatabase
        val owner = db.rawQuery("SELECT vault FROM meta", null).use { if (it.moveToFirst()) it.getString(0) else null }
        if (owner != vaultId) return emptyList()
        return db.rawQuery("SELECT path,sha,size,modified,id,title,body,tags,created,updated,revision,trashedAt,trashedFrom,extra,attachments,links,stored FROM notes WHERE whole=1", null).use { c ->
            buildList {
                while (c.moveToNext()) add(NoteFile(
                    c.getString(0), Note(c.getString(4), c.getString(5), c.getString(6), strings(c.getString(7)),
                        Instant.parse(c.getString(8)), Instant.parse(c.getString(9)), c.getInt(10),
                        c.getString(11)?.let(Instant::parse), c.getString(12), strings(c.getString(14)), strings(c.getString(15)), c.getInt(16) == 1, strings(c.getString(13))),
                    c.getString(1), c.getLong(2), c.getLong(3)))
            }
        }
    }

    @Synchronized
    fun replaceAll(vaultId: String, notes: List<NoteFile>) = writableDatabase.run {
        beginTransaction()
        try {
            for (t in listOf("meta", "notes", "words")) delete(t, null, null)
            insertOrThrow("meta", null, ContentValues().apply { put("vault", vaultId) })
            notes.forEachIndexed { i, f ->
                val n = f.note
                // Android cannot read back a row over about 2 MB, so very long notes are read from the vault instead.
                val whole = n.body.length <= MAX_BODY
                val body = n.body.take(MAX_BODY)
                insertOrThrow("notes", null, ContentValues().apply {
                    put("n", i); put("path", f.path); put("sha", f.sha); put("size", f.size); put("modified", f.modified); put("whole", if (whole) 1 else 0)
                    put("id", n.id); put("title", n.title); put("body", body); put("tags", JSONArray(n.tags).toString())
                    put("created", n.created.toString()); put("updated", n.updated.toString()); put("revision", n.revision)
                    put("trashedAt", n.trashedAt?.toString()); put("trashedFrom", n.trashedFrom); put("extra", JSONArray(n.extra).toString())
                    put("attachments", JSONArray(n.attachments).toString()); put("links", JSONArray(n.links).toString()); put("stored", if (n.stored) 1 else 0)
                })
                insertOrThrow("words", null, ContentValues().apply {
                    put("docid", i); put("title", n.title); put("tags", n.tags.joinToString(" ")); put("body", n.body)
                })
            }
            setTransactionSuccessful()
        } finally { endTransaction() }
    }

    fun loadTasks(vaultId: String) = loadJson(vaultId, "tasks") { path, sha, size, mod, json -> TaskFile(path, TaskFormat.parse(json), sha, size, mod) }
    fun loadRecords(vaultId: String) = loadJson(vaultId, "records") { path, sha, size, mod, json -> RecordFile(path, RecordFormat.parse(json), sha, size, mod) }
    fun replaceTasks(tasks: List<TaskFile>) = replaceJson("tasks", tasks.map { Row(it.path, it.sha, it.size, it.modified) { TaskFormat.write(it.task) } })
    fun replaceRecords(records: List<RecordFile>) = replaceJson("records", records.map { Row(it.path, it.sha, it.size, it.modified) { RecordFormat.write(it.record) } })

    private class Row(val path: String, val sha: String, val size: Long, val modified: Long, val json: () -> ByteArray)

    @Synchronized
    private fun <T> loadJson(vaultId: String, table: String, make: (String, String, Long, Long, ByteArray) -> T): List<T> {
        val db = readableDatabase
        if (db.rawQuery("SELECT vault FROM meta", null).use { if (it.moveToFirst()) it.getString(0) else null } != vaultId) return emptyList()
        return db.rawQuery("SELECT path,sha,size,modified,json FROM $table", null).use { c ->
            buildList { while (c.moveToNext()) add(make(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3), c.getString(4).toByteArray())) }
        }
    }

    @Synchronized
    private fun replaceJson(table: String, rows: List<Row>) = writableDatabase.run {
        beginTransaction()
        try {
            delete(table, null, null)
            for (t in rows) if (t.size < 1_000_000) insertOrThrow(table, null, ContentValues().apply {
                put("path", t.path); put("sha", t.sha); put("size", t.size); put("modified", t.modified); put("json", t.json().decodeToString())
            })
            setTransactionSuccessful()
        } finally { endTransaction() }
    }

    /** Paths of notes containing every word. The last letters may be missing, so "pum" finds "pump". */
    @Synchronized
    fun search(query: String): List<String> {
        val words = Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(query).map { it.value }.toList()
        if (words.isEmpty()) return emptyList()
        val found = paths("SELECT path FROM notes JOIN words ON docid=n WHERE words MATCH ? ORDER BY updated DESC", arrayOf(words.joinToString(" ") { "$it*" }))
        if (found.isNotEmpty()) return found
        // Languages written without spaces are not split into words, so look for the text itself.
        val like = "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        return paths("SELECT path FROM notes WHERE title LIKE ?1 ESCAPE '\\' OR body LIKE ?1 ESCAPE '\\' ORDER BY updated DESC", arrayOf(like))
    }

    private fun paths(sql: String, args: Array<String>) =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    private fun strings(json: String) = JSONArray(json).let { a -> List(a.length()) { a.getString(it) } }
    private companion object { const val MAX_BODY = 300_000 }
}
