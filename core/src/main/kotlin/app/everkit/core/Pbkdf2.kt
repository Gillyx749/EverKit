package app.everkit.core

/**
 * PBKDF2 with HMAC-SHA-256 (RFC 8018), for keys of 32 bytes.
 * The version built into Android took 5 to 7 seconds on a Galaxy S10. This does the same sum without creating objects in the loop.
 * The tests compare it with Java's own, so a mistake here could not go unnoticed.
 */
internal object Pbkdf2 {
    private val K = intArrayOf(
        0x428a2f98, 0x71374491, -0x4a3f0431, -0x164a245b, 0x3956c25b, 0x59f111f1, -0x6dc07d5c, -0x54e3a12b, -0x27f85568, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, -0x7f214e02, -0x6423f959, -0x3e640e8c,
        -0x1b64963f, -0x1041b87a, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, -0x67c1aeae, -0x57ce3993, -0x4ffcd838, -0x40a68039, -0x391ff40d, -0x2a586eb9, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, -0x7e3d36d2, -0x6d8dd37b, -0x5d40175f, -0x57e599b5, -0x3db47490, -0x3893ae5d, -0x2e6d17e7, -0x2966f9dc, -0xbf1ca7b, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, -0x7b3787ec, -0x7338fdf8, -0x6f410006, -0x5baf9315, -0x41065c09, -0x398e870e)
    private val START = intArrayOf(0x6a09e667, -0x4498517b, 0x3c6ef372, -0x5ab00ac6, 0x510e527f, -0x64fa9774, 0x1f83d9ab, 0x5be0cd19)

    /** One SHA-256 step: takes [from] and the 16 words at the start of [w], and writes the result to [to]. */
    private fun step(from: IntArray, w: IntArray, to: IntArray) {
        for (i in 16..63) {
            val x = w[i - 15]; val y = w[i - 2]
            w[i] = w[i - 16] + (x.rotateRight(7) xor x.rotateRight(18) xor (x ushr 3)) + w[i - 7] + (y.rotateRight(17) xor y.rotateRight(19) xor (y ushr 10))
        }
        var a = from[0]; var b = from[1]; var c = from[2]; var d = from[3]; var e = from[4]; var f = from[5]; var g = from[6]; var h = from[7]
        val k = K
        for (i in 0..63) {
            val t = h + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + (g xor (e and (f xor g))) + k[i] + w[i]
            val u = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) or (c and (a or b)))
            h = g; g = f; f = e; e = d + t; d = c; c = b; b = a; a = t + u
        }
        to[0] = from[0] + a; to[1] = from[1] + b; to[2] = from[2] + c; to[3] = from[3] + d; to[4] = from[4] + e; to[5] = from[5] + f; to[6] = from[6] + g; to[7] = from[7] + h
    }

    private fun words(b: ByteArray, at: Int, w: IntArray) { for (i in 0..15) w[i] = (b[at + 4 * i].toInt() and 255 shl 24) or (b[at + 4 * i + 1].toInt() and 255 shl 16) or (b[at + 4 * i + 2].toInt() and 255 shl 8) or (b[at + 4 * i + 3].toInt() and 255) }
    /** Hashes [data] after [before] bytes that are already in [state]. */
    private fun finish(state: IntArray, data: ByteArray, before: Int, w: IntArray) {
        val padded = ByteArray((data.size + 9 + 63) / 64 * 64)
        data.copyInto(padded); padded[data.size] = 0x80.toByte()
        val bits = (data.size + before) * 8L
        for (i in 0..7) padded[padded.size - 1 - i] = (bits ushr (8 * i)).toByte()
        for (at in padded.indices step 64) { words(padded, at, w); step(state, w, state) }
        padded.fill(0)
    }

    fun derive(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        val w = IntArray(64)
        val block = ByteArray(64)
        if (password.size <= 64) password.copyInto(block) else {
            val s = START.copyOf(); finish(s, password, 0, w)
            for (i in 0..31) block[i] = (s[i / 4] ushr (24 - 8 * (i % 4))).toByte()
        }
        fun keyed(pad: Int) = IntArray(8).also { out -> words(ByteArray(64) { (block[it].toInt() xor pad).toByte() }, 0, w); step(START, w, out) }
        val inner = keyed(0x36); val outer = keyed(0x5c)
        val u = inner.copyOf(); finish(u, salt + byteArrayOf(0, 0, 0, 1), 64, w)
        fun tail() { w[8] = Int.MIN_VALUE; for (i in 9..14) w[i] = 0; w[15] = (64 + 32) * 8 }
        for (i in 0..7) w[i] = u[i]
        tail(); step(outer, w, u)
        val sum = u.copyOf()
        for (n in 2..iterations) {
            for (i in 0..7) w[i] = u[i]
            tail(); step(inner, w, u)
            for (i in 0..7) w[i] = u[i]
            tail(); step(outer, w, u)
            for (i in 0..7) sum[i] = sum[i] xor u[i]
        }
        w.fill(0); block.fill(0); inner.fill(0); outer.fill(0); u.fill(0)
        return ByteArray(32) { (sum[it / 4] ushr (24 - 8 * (it % 4))).toByte() }.also { sum.fill(0) }
    }
}
