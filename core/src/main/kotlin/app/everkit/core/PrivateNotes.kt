package app.everkit.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** A note whose title and text are only ever written to the vault sealed. */
data class PrivateNote(
    val id: String, val title: String, val body: String, val created: Instant, val updated: Instant,
    val revision: Int = 1, val trashedAt: Instant? = null, val extra: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
)
data class PrivateFile(val path: String, val note: PrivateNote, val sha: String)

/**
 * Holds the opened key. Drop it to lock. The key itself is random and is kept in the vault sealed with the
 * passphrase, so the passphrase can be changed without rewriting every note.
 */
class PrivateKey internal constructor(internal val secret: SecretKey)

internal object PrivateFormat {
    const val FOLDER = "Private"
    const val KEY = "$FOLDER/key.json"
    const val SUFFIX = ".sealed"
    private const val KEY_FORMAT = "everkit-private-key/1"
    private const val NOTE_FORMAT = "everkit-private-note/1"
    private val known = setOf("format", "id", "title", "body", "created", "updated", "revision", "trashed")

    fun newKey() = PrivateKey(SecretKeySpec(Sealing.randomBytes(32), "AES"))

    fun writeKey(key: PrivateKey, passphrase: CharArray): ByteArray {
        val salt = Sealing.randomBytes(16)
        val b64 = Base64.getEncoder()
        return buildJsonObject {
            put("format", KEY_FORMAT); put("kdf", "PBKDF2-HMAC-SHA256"); put("iterations", Sealing.ITERATIONS)
            put("salt", b64.encodeToString(salt)); put("cipher", "AES-256-GCM")
            put("key", b64.encodeToString(Sealing.seal(Sealing.deriveKey(passphrase, salt, Sealing.ITERATIONS), key.secret.encoded, KEY_FORMAT)))
        }.toString().toByteArray()
    }

    fun readKey(bytes: ByteArray, passphrase: CharArray): PrivateKey {
        val (salt, iterations, sealed) = try {
            val o = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
            require(o.getValue("format").jsonPrimitive.content == KEY_FORMAT)
            fun b(k: String) = Base64.getDecoder().decode(o.getValue(k).jsonPrimitive.content)
            Triple(b("salt"), o.getValue("iterations").jsonPrimitive.int, b("key"))
        } catch (e: Exception) { throw VaultException("$KEY is damaged. Your private notes cannot be opened without it. Restore it from a backup or another copy of the vault.", e) }
        return PrivateKey(SecretKeySpec(Sealing.unseal(Sealing.deriveKey(passphrase, salt, iterations), sealed, KEY_FORMAT), "AES"))
    }

    fun path(id: String) = "$FOLDER/$id$SUFFIX"

    /** The ID is part of what is checked, so a sealed note cannot pass for another one. */
    fun write(n: PrivateNote, key: PrivateKey) = Sealing.seal(key.secret, JsonObject(n.extra + buildJsonObject {
        put("format", NOTE_FORMAT); put("id", n.id); put("title", n.title); put("body", n.body)
        put("created", n.created.toString()); put("updated", n.updated.toString()); put("revision", n.revision)
        n.trashedAt?.let { put("trashed", it.toString()) }
    }).toString().toByteArray(), n.id)

    fun read(path: String, bytes: ByteArray, key: PrivateKey): PrivateNote {
        val id = path.substringAfterLast('/').removeSuffix(SUFFIX)
        val o = try { Json.parseToJsonElement(Sealing.unseal(key.secret, bytes, id).decodeToString()).jsonObject }
        catch (e: WrongPassphrase) { throw VaultException("Damaged, renamed, or sealed with a different key.", e) }
        fun s(k: String) = o.getValue(k).jsonPrimitive.content
        try {
            require(s("format") == NOTE_FORMAT)
            return PrivateNote(id, s("title"), s("body"), Instant.parse(s("created")), Instant.parse(s("updated")), s("revision").toInt(),
                o["trashed"]?.jsonPrimitive?.content?.let(Instant::parse), o.filterKeys { it !in known })
        } catch (e: Exception) { throw VaultException("Made by a newer EverKit, or damaged.", e) }
    }
}
