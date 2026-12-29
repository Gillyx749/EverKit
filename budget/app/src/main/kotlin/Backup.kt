package com.budgethq.app

import android.database.Cursor
import android.util.Base64
import androidx.room.withTransaction
import com.budgethq.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupException(message: String) : Exception(message)

/** A decrypted, checked backup that has not been applied yet. */
class BackupContents(val json: JSONObject) {
    val created: Long = json.getLong("created")
    fun count(table: String) = json.getJSONObject("tables").optJSONArray(table)?.length() ?: 0
}

/**
 * Portable encrypted backup: "BHQB", format, PBKDF2 iterations, salt, IV, then AES-256-GCM over gzipped JSON.
 * The header is authenticated too, so a wrong password or a single altered byte is always detected.
 */
class BackupManager(private val db: BudgetDb, private val prefs: Prefs) {
    private val magic = "BHQB".toByteArray(); private val iterations = 310_000

    private fun key(pw: CharArray, salt: ByteArray, n: Int): SecretKeySpec {
        val spec = PBEKeySpec(pw, salt, n, 256)
        return try { SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES") } finally { spec.clearPassword() }
    }

    suspend fun create(password: CharArray): ByteArray = withContext(Dispatchers.IO) {
        require(password.size >= 8) { "Use at least 8 characters" }
        val root = JSONObject().put("schema", SCHEMA).put("app", "EverKit").put("created", System.currentTimeMillis()).put("settings", JSONObject(prefs.portable()))
        root.put("tables", dump(ALL_TABLES))
        val plain = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(root.toString().toByteArray()) } }.toByteArray()
        val rnd = SecureRandom(); val salt = ByteArray(16).also(rnd::nextBytes); val iv = ByteArray(12).also(rnd::nextBytes)
        val head = ByteBuffer.allocate(37).put(magic).put(1).putInt(iterations).put(salt).put(iv).array()
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv)); updateAAD(head) }
        head + c.doFinal(plain)
    }

    suspend fun dump(tables: List<String>): JSONObject = db.withTransaction { JSONObject().also { t -> tables.forEach { n -> t.put(n, dump(n)) } } }
    suspend fun clear() = withContext(Dispatchers.IO) { db.clearAllTables() }

    private fun dump(table: String): JSONArray = db.openHelper.writableDatabase.query("SELECT * FROM `$table`").use { c ->
        JSONArray().also { a -> while (c.moveToNext()) a.put(JSONObject().also { o ->
            for (i in 0 until c.columnCount) o.put(c.getColumnName(i), when (c.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> JSONObject.NULL; Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                Cursor.FIELD_TYPE_BLOB -> JSONObject().put("b64", Base64.encodeToString(c.getBlob(i), Base64.NO_WRAP)); else -> c.getString(i)
            }) }) }
    }

    suspend fun open(data: ByteArray, password: CharArray): BackupContents = withContext(Dispatchers.IO) {
        if (data.size < 54 || !data.copyOf(4).contentEquals(magic)) throw BackupException("This isn't a BudgetHQ backup file.")
        val h = ByteBuffer.wrap(data, 4, 33); if (h.get().toInt() != 1) throw BackupException("This backup was made by a newer version of BudgetHQ.")
        val n = h.int; if (n !in 100_000..5_000_000) throw BackupException("This backup file is damaged.")
        val salt = ByteArray(16).also { h.get(it) }; val iv = ByteArray(12).also { h.get(it) }
        val plain = try { Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key(password, salt, n), GCMParameterSpec(128, iv)); updateAAD(data, 0, 37); doFinal(data, 37, data.size - 37) } }
            catch (e: AEADBadTagException) { throw BackupException("Wrong password, or the file is damaged. Nothing was changed.") }
        val j = JSONObject(GZIPInputStream(ByteArrayInputStream(plain)).use { it.readBytes() }.toString(Charsets.UTF_8))
        if (j.getInt("schema") > SCHEMA) throw BackupException("This backup was made by a newer version of BudgetHQ. Update the app first.")
        BackupContents(j)
    }

    /** Replaces everything, or changes nothing if any step fails. */
    suspend fun replaceAll(b: BackupContents, note: Boolean = true) = withContext(Dispatchers.IO) {
        db.withTransaction {
            val s = db.openHelper.writableDatabase; val tables = b.json.getJSONObject("tables")
            s.execSQL("PRAGMA defer_foreign_keys = ON")
            ALL_TABLES.reversed().forEach { s.execSQL("DELETE FROM `$it`") }
            for (t in ALL_TABLES) {
                val cols = s.query("PRAGMA table_info(`$t`)").use { c -> buildSet { while (c.moveToNext()) add(c.getString(1)) } }
                val rows = tables.optJSONArray(t) ?: continue
                for (i in 0 until rows.length()) { val o = rows.getJSONObject(i); val k = o.keys().asSequence().filter { it in cols }.toList()
                    s.execSQL("INSERT INTO `$t` (${k.joinToString { "`$it`" }}) VALUES (${k.joinToString { "?" }})",
                        k.map { x -> when (val v = o.get(x)) { JSONObject.NULL -> null; is JSONObject -> Base64.decode(v.getString("b64"), Base64.NO_WRAP); is Int -> v.toLong(); else -> v } }.toTypedArray()) }
                val have = s.query("SELECT COUNT(*) FROM `$t`").use { it.moveToFirst(); it.getInt(0) }
                if (have != rows.length()) throw BackupException("Some records could not be restored. Nothing was changed.")
            }
            s.query("PRAGMA foreign_key_check").use { if (it.moveToFirst()) throw BackupException("This backup is inconsistent. Nothing was changed.") }
            if (note) db.dao().audit(Audit(action = "Restored backup", entity = "Database", entityId = "", before = "created ${b.created}"))
        }
        prefs.restorePortable(b.json.optJSONObject("settings"))
    }
}
