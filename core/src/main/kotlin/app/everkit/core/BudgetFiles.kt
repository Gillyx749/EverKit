package app.everkit.core

import kotlinx.serialization.json.*
import java.io.IOException
import java.util.Base64
import javax.crypto.spec.SecretKeySpec

/**
 * The budget's records, a few files in Records/Budget. They are plain JSON, or sealed with a passphrase of their own.
 * Books decides which: the sealed copy counts as soon as Books.sealed is there, so a change that was cut off part-way always leaves one whole set.
 * Call everything from one thread at a time.
 */
class BudgetFiles(private val vault: Vault) {
    private var key: PrivateKey? = null
    /** What each file held when it was last read or written here, so that a change made elsewhere is not written over. */
    private val seen = mutableMapOf<String, String?>()
    val sealed get() = vault.fileThere(sealedPath(BOOKS))
    val locked get() = sealed && key == null

    fun unlock(passphrase: CharArray) {
        key = PrivateKey(readKey(passphrase)); seen.clear()
        // Left behind if sealing was cut off at its last step.
        PARTS.forEach { vault.dropFile(plainPath(it)) }
    }
    fun lock() { key = null; seen.clear() }

    fun read(part: String): ByteArray? {
        val path = path(part); val raw = vault.readFile(path); seen[path] = raw?.let(::sha256)
        return raw?.let { if (sealed) Sealing.unseal(open(), it, "$FORMAT/$part") else it }
    }

    fun write(parts: Map<String, ByteArray>) {
        for (part in parts.keys) { val path = path(part); if (vault.readFile(path)?.let(::sha256) != seen[path]) throw VaultException("The budget was changed outside EverKit. Lock or leave it, then open it again.") }
        // Books last: the rest only adds to it.
        for ((part, bytes) in parts.entries.sortedBy { it.key == BOOKS }) {
            val path = path(part); val out = if (sealed) Sealing.seal(open(), bytes, "$FORMAT/$part") else bytes
            vault.writeFile(path, out); seen[path] = sha256(out)
        }
    }

    /** Sets the first passphrase, or changes it if there is one. */
    fun setPassphrase(old: CharArray?, new: CharArray) {
        if (new.size < 8) throw VaultException("Use at least 8 characters.")
        if (sealed) { val k = readKey(old ?: throw VaultException("Enter the passphrase you use now.")); vault.writeFile(KEY, writeKey(k, new)); return }
        if (vault.readFile(plainPath(BOOKS)) == null) throw VaultException("There is no budget to protect yet.")
        val k = SecretKeySpec(Sealing.randomBytes(32), "AES")
        vault.writeFile(KEY, writeKey(k, new))
        for (part in PARTS.sortedBy { it == BOOKS }) {
            val plain = vault.readFile(plainPath(part)) ?: continue
            if (!Sealing.unseal(k, Sealing.seal(k, plain, "$FORMAT/$part").also { vault.writeFile(sealedPath(part), it) }, "$FORMAT/$part").contentEquals(plain)) throw VaultException("The sealed budget could not be checked, so it was left as it was.")
        }
        key = PrivateKey(k); PARTS.forEach { vault.dropFile(plainPath(it)); read(it) }
    }

    private fun open() = (key ?: throw VaultException("The budget is locked.")).secret
    private fun path(part: String): String { require(part in PARTS); return if (sealed) sealedPath(part) else plainPath(part) }

    private fun writeKey(k: javax.crypto.SecretKey, passphrase: CharArray): ByteArray {
        val salt = Sealing.randomBytes(16); val b64 = Base64.getEncoder()
        return buildJsonObject {
            put("format", KEY_FORMAT); put("kdf", "PBKDF2-HMAC-SHA256"); put("iterations", Sealing.ITERATIONS); put("salt", b64.encodeToString(salt)); put("cipher", "AES-256-GCM")
            put("key", b64.encodeToString(Sealing.seal(Sealing.deriveKey(passphrase, salt, Sealing.ITERATIONS), k.encoded, KEY_FORMAT)))
        }.toString().toByteArray()
    }
    private fun readKey(passphrase: CharArray): SecretKeySpec {
        val raw = vault.readFile(KEY) ?: throw VaultException("$KEY is missing, so the budget cannot be opened. Restore it from a backup or another copy of the vault.")
        val (salt, rounds, wrapped) = try {
            val o = Json.parseToJsonElement(raw.decodeToString()).jsonObject; require(o.getValue("format").jsonPrimitive.content == KEY_FORMAT)
            fun b(k: String) = Base64.getDecoder().decode(o.getValue(k).jsonPrimitive.content)
            Triple(b("salt"), o.getValue("iterations").jsonPrimitive.int, b("key"))
        } catch (e: Exception) { throw VaultException("$KEY is damaged. The budget cannot be opened without it. Restore it from a backup or another copy of the vault.", e) }
        return SecretKeySpec(Sealing.unseal(Sealing.deriveKey(passphrase, salt, rounds), wrapped, KEY_FORMAT), "AES")
    }

    companion object {
        const val FOLDER = "Records/Budget"; const val BOOKS = "Books"; const val KEY = "$FOLDER/key.json"
        private const val FORMAT = "everkit-budget/1"; private const val KEY_FORMAT = "everkit-budget-key/1"
        val PARTS = listOf("Reports", BOOKS)
        fun plainPath(part: String) = "$FOLDER/$part.json"
        fun sealedPath(part: String) = "$FOLDER/$part.sealed"
    }
}
