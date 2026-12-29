package app.everkit.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.os.CancellationSignal
import android.os.OperationCanceledException
import app.everkit.core.InputError
import app.everkit.core.Sql
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** [rows] stops at [Practice.MOST], and [total] says how many there were. [note] stands in for rows when there are none. */
data class SqlAnswer(val head: List<String>, val rows: List<List<String>>, val total: Int, val note: String?)
data class SqlTable(val name: String, val columns: List<String>, val rows: Long)

/** The database of the SQL practice page. It is a file of its own that can be thrown away, and it never touches the vault or EverKit's index. */
class Practice(context: Context) {
    private val file = File(context.noBackupFilesDir, "practice.db")
    private val one = Mutex()

    private suspend fun <T> use(work: (SQLiteDatabase, CancellationSignal) -> T): T = one.withLock {
        val stop = CancellationSignal()
        coroutineScope {
            val timer = launch(Dispatchers.Default) { delay(LIMIT); stop.cancel() }
            try {
                withContext(Dispatchers.IO) {
                    SQLiteDatabase.openOrCreateDatabase(file, null).use { db -> db.maximumSize = 50L shl 20; db.setForeignKeyConstraintsEnabled(true); work(db, stop) }
                }
            } catch (e: OperationCanceledException) { throw InputError("Stopped after ${LIMIT / 1000} seconds, and undone. It may have been going round without end.") } finally { timer.cancel() }
        }
    }
    /** All of it happens or none of it does. With [undo] none of it is kept either way. */
    suspend fun run(script: String, undo: Boolean): List<SqlAnswer> {
        val all = Sql.read(script); if (all.isEmpty()) throw InputError("There is nothing to run.")
        return use { db, stop ->
            db.beginTransaction()
            try { all.map { s -> try { answer(db, s, stop) } catch (e: OperationCanceledException) { throw e } catch (e: android.database.SQLException) { throw InputError("Line ${s.line}: ${plain(e)}") } }.also { if (!undo) db.setTransactionSuccessful() } } finally { db.endTransaction() }
        }
    }
    private fun answer(db: SQLiteDatabase, s: Sql.Statement, stop: CancellationSignal): SqlAnswer = db.rawQuery(s.text, null, stop).use { c ->
        val total = c.count; val rows = mutableListOf<List<String>>()
        // Moving past what is already loaded runs the statement again, which must not happen to one that changes things.
        val most = if (s.reads) MOST else (c as? SQLiteCursor)?.window?.numRows ?: 0
        while (rows.size < minOf(MOST, most) && c.moveToNext()) { stop.throwIfCanceled(); rows += List(c.columnCount) { cell(c, it) } }
        if (c.columnCount > 0) SqlAnswer(c.columnNames.toList(), rows, total, if (total == 0) "No rows." else null)
        else SqlAnswer(emptyList(), emptyList(), 0, if (Regex("(?i)(INSERT|UPDATE|DELETE|REPLACE|WITH)\\b").matchesAt(s.text, 0)) db.rawQuery("SELECT changes()", null).use { it.moveToFirst(); it.getInt(0) }.let { if (it == 1) "1 row changed." else "$it rows changed." } else "Done.")
    }
    private fun cell(c: Cursor, i: Int): String = when (c.getType(i)) { Cursor.FIELD_TYPE_NULL -> "NULL"; Cursor.FIELD_TYPE_BLOB -> "${c.getBlob(i).size} bytes"; else -> c.getString(i).let { if (it.length > 1000) it.take(1000) + "…" else it } }
    private fun plain(e: Exception) = e.message.orEmpty().substringBefore(", while compiling").replace(Regex("\\s*\\((code|Sqlite code) .*"), "").trim().ifEmpty { "This did not work." } + "."

    suspend fun tables(): List<SqlTable> = use { db, stop ->
        db.rawQuery("SELECT name FROM sqlite_master WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite_%' AND name <> 'android_metadata' ORDER BY name", null, stop).use { c -> generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList() }.map { t ->
            // A view can point at a table that is gone, so its faults are left for when it is used.
            val columns = runCatching { db.rawQuery("PRAGMA table_info(${Sql.name(t)})", null).use { c -> generateSequence { if (c.moveToNext()) (c.getString(1) + " " + c.getString(2).orEmpty()).trim() + (if (c.getInt(5) > 0) ", key" else "") else null }.toList() } }.getOrDefault(emptyList())
            SqlTable(t, columns, try { db.rawQuery("SELECT COUNT(*) FROM ${Sql.name(t)}", null, stop).use { it.moveToFirst(); it.getLong(0) } } catch (e: android.database.SQLException) { -1 })
        }
    }
    suspend fun load(table: String, rows: List<List<String>>): Int {
        val (make, body) = Sql.fromCsv(table, rows)
        return use { db, stop ->
            db.beginTransaction()
            try {
                try { db.execSQL(make) } catch (e: android.database.SQLException) { throw InputError(plain(e)) }
                if (body.isNotEmpty()) db.compileStatement("INSERT INTO ${Sql.name(table)} VALUES (${body[0].joinToString(",") { "?" }})").use { st -> body.forEach { r -> stop.throwIfCanceled(); r.forEachIndexed { i, v -> if (v == null) st.bindNull(i + 1) else st.bindString(i + 1, v) }; st.executeInsert() } }
                db.setTransactionSuccessful(); body.size
            } finally { db.endTransaction() }
        }
    }
    suspend fun clear() = one.withLock { withContext(Dispatchers.IO) { SQLiteDatabase.deleteDatabase(file); Unit } }
    companion object { const val MOST = 1000; private const val LIMIT = 5000L }
}
