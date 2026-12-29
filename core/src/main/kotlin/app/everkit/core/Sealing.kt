package app.everkit.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The passphrase is wrong, or the sealed data was damaged or altered. The two cannot be told apart. */
class WrongPassphrase : IOException("That passphrase does not open it. Check for capitals and spaces, and try again.")

/**
 * Encryption for backups and private notes: AES-256 in GCM mode from the platform, which
 * also detects any change, and PBKDF2 with HMAC-SHA-256 to turn a passphrase into a key.
 * Nothing depends on the phone's own key store, so sealed data opens on any device with the passphrase.
 */
object Sealing {
    const val ITERATIONS = 600_000
    const val MIN_PASSPHRASE = 10
    private const val MAX_ITERATIONS = 10_000_000
    private const val TAG = 16
    private const val NONCE = 12
    private const val CHUNK = 64 * 1024
    private const val HEADER = 8 + 4 + 16 + 7
    private val MAGIC = "EVKSEAL1".toByteArray()
    private val random = SecureRandom()

    fun randomBytes(n: Int) = ByteArray(n).also(random::nextBytes)

    fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        if (iterations !in 1..MAX_ITERATIONS) throw IOException("The sealed file's header is damaged.")
        val encoded = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(passphrase))
        val bytes = ByteArray(encoded.remaining()).also(encoded::get)
        try { return SecretKeySpec(Pbkdf2.derive(bytes, salt, iterations), "AES") } finally { bytes.fill(0); if (encoded.hasArray()) encoded.array().fill(0) }
    }

    private fun cipher(mode: Int, key: SecretKey, nonce: ByteArray, context: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(TAG * 8, nonce)); updateAAD(context) }

    /** Seals a small piece of data. [context] is not secret, but opening fails unless the same one is given. */
    fun seal(key: SecretKey, data: ByteArray, context: String): ByteArray {
        val nonce = randomBytes(NONCE)
        return nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce, context.toByteArray()).doFinal(data)
    }

    fun unseal(key: SecretKey, sealed: ByteArray, context: String): ByteArray {
        if (sealed.size < NONCE + TAG) throw WrongPassphrase()
        try {
            return cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(NONCE), context.toByteArray()).doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (e: GeneralSecurityException) { throw WrongPassphrase() }
    }

    fun looksSealed(start: ByteArray) = start.size >= MAGIC.size && start.copyOf(MAGIC.size).contentEquals(MAGIC)

    /** 7 random bytes, the chunk number, and a mark on the last chunk so that a shortened file is noticed. */
    private fun chunkNonce(prefix: ByteArray, number: Int, last: Boolean) =
        ByteBuffer.allocate(NONCE).put(prefix).putInt(number).put(if (last) 1 else 0).array()

    /** Seals everything written to it. [close] must be called, because it writes the last chunk. */
    class Output(private val out: OutputStream, passphrase: CharArray) : OutputStream() {
        private val header: ByteArray
        private val prefix = randomBytes(7)
        private val key: SecretKey
        private val buffer = ByteArray(CHUNK)
        private var used = 0
        private var number = 0
        private var closed = false

        init {
            val salt = randomBytes(16)
            key = deriveKey(passphrase, salt, ITERATIONS)
            header = ByteBuffer.allocate(HEADER).put(MAGIC).putInt(ITERATIONS).put(salt).put(prefix).array()
            out.write(header)
        }

        private fun flushChunk(last: Boolean) {
            if (number == Int.MAX_VALUE) throw IOException("The backup is too large.")
            out.write(cipher(Cipher.ENCRYPT_MODE, key, chunkNonce(prefix, number++, last), header).doFinal(buffer, 0, used))
            used = 0
        }
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            var at = off; var left = len
            while (left > 0) {
                if (used == CHUNK) flushChunk(false)
                val n = minOf(left, CHUNK - used)
                System.arraycopy(b, at, buffer, used, n)
                used += n; at += n; left -= n
            }
        }
        override fun close() {
            if (closed) return
            closed = true
            out.use { flushChunk(true); Arrays.fill(buffer, 0) }
        }
    }

    /** Opens what [Output] made. Never hands out bytes that have not been checked. */
    class Input(private val source: InputStream, passphrase: CharArray) : InputStream() {
        private val header = ByteArray(HEADER)
        private val prefix: ByteArray
        private val key: SecretKey
        private val sealed = ByteArray(CHUNK + TAG + 1) // one byte more than a chunk shows whether another follows
        private var held = 0
        private var plain = ByteArray(0)
        private var at = 0
        private var number = 0
        private var finished = false

        init {
            if (fill(header, 0) != HEADER || !looksSealed(header)) throw IOException("This is not a sealed EverKit file.")
            val b = ByteBuffer.wrap(header, 8, HEADER - 8)
            val iterations = b.int
            val salt = ByteArray(16).also(b::get); prefix = ByteArray(7).also(b::get)
            key = deriveKey(passphrase, salt, iterations)
        }

        private fun fill(into: ByteArray, from: Int): Int {
            var n = from
            while (n < into.size) { val r = source.read(into, n, into.size - n); if (r < 0) break; n += r }
            return n
        }
        private fun next(): Boolean {
            if (finished) return false
            held = fill(sealed, held)
            val last = held < sealed.size
            val size = if (last) held else held - 1
            if (size < TAG) throw WrongPassphrase()
            plain = try { cipher(Cipher.DECRYPT_MODE, key, chunkNonce(prefix, number++, last), header).doFinal(sealed, 0, size) }
            catch (e: GeneralSecurityException) { throw WrongPassphrase() }
            at = 0
            if (last) finished = true else { sealed[0] = sealed[size]; held = 1 }
            return true
        }
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (at == plain.size) if (!next()) return -1
            val n = minOf(len, plain.size - at)
            System.arraycopy(plain, at, b, off, n)
            at += n
            return n
        }
        override fun close() = source.close()
    }
}
