package com.fileforge.kit

import android.graphics.*
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.fileforge.core.*
import java.io.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.*
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.*

private class Simple(override val id: String, override val name: String, override val about: String, val test: () -> Boolean) : Engine {
    override val licence = "Part of Android"; override val source = "https://source.android.com"
    override suspend fun version() = "Android ${Build.VERSION.RELEASE}"
    override suspend fun health() = Health(test(), "Self-test completed")
}
private val PICS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif", "avif")

/**
 * EverKit encrypted file (.everkit, or .ffenc from FileForge): "FFE1", 4-byte PBKDF2 iterations, 16-byte salt, 7-byte nonce prefix, then
 * AES-256-GCM chunks of 1 MiB. Each nonce holds a counter and a last-chunk flag (the STREAM construction), so
 * reordering, dropping or truncating chunks is detected. The header is authenticated with every chunk.
 */
object Vault {
    private val MAGIC = "FFE1".toByteArray(); private const val CHUNK = 1 shl 20; const val ROUNDS = 600_000
    private fun key(p: CharArray, salt: ByteArray, n: Int) = PBEKeySpec(p, salt, n, 256).let { s -> try { SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(s).encoded, "AES") } finally { s.clearPassword() } }
    private fun cipher(mode: Int, k: SecretKeySpec, prefix: ByteArray, i: Int, last: Boolean, head: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, k, GCMParameterSpec(128, prefix + byteArrayOf((i ushr 24).toByte(), (i ushr 16).toByte(), (i ushr 8).toByte(), i.toByte(), if (last) 1 else 0))); updateAAD(head) }
    private fun fill(s: InputStream, b: ByteArray): Int { var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }; return n }

    fun encrypt(src: File, out: File, password: CharArray, rounds: Int = ROUNDS, tick: (Float) -> Unit = {}) {
        val rnd = SecureRandom(); val salt = ByteArray(16).also(rnd::nextBytes); val prefix = ByteArray(7).also(rnd::nextBytes)
        val head = MAGIC + java.nio.ByteBuffer.allocate(4).putInt(rounds).array() + salt + prefix; val k = key(password, salt, rounds)
        PushbackInputStream(src.inputStream().buffered(), 1).use { i -> out.outputStream().buffered().use { o -> o.write(head); val b = ByteArray(CHUNK); var c = 0; var done = 0L
            while (true) { val n = fill(i, b); val p = i.read(); val last = p < 0; if (!last) i.unread(p); o.write(cipher(Cipher.ENCRYPT_MODE, k, prefix, c++, last, head).doFinal(b, 0, n)); done += n; tick(done.toFloat() / src.length().coerceAtLeast(1)); if (last) break } } }
    }
    /** Writes to [out] only as private scratch; the job publishes it after every chunk has authenticated. */
    fun decrypt(src: File, out: File, password: CharArray, tick: (Float) -> Unit = {}) {
        PushbackInputStream(src.inputStream().buffered(), 1).use { i -> val head = ByteArray(31); if (fill(i, head) != 31 || !head.copyOf(4).contentEquals(MAGIC)) fail("This is not a EverKit encrypted file.")
            val rounds = java.nio.ByteBuffer.wrap(head, 4, 4).int; if (rounds !in 1000..10_000_000) fail("This file is damaged."); val k = key(password, head.copyOfRange(8, 24), rounds); val prefix = head.copyOfRange(24, 31)
            try { out.outputStream().buffered().use { o -> val b = ByteArray(CHUNK + 16); var c = 0; var done = 0L
                while (true) { val n = fill(i, b); val p = i.read(); val last = p < 0; if (!last) i.unread(p); o.write(cipher(Cipher.DECRYPT_MODE, k, prefix, c++, last, head).doFinal(b, 0, n)); done += n; tick(done.toFloat() / src.length()); if (last) break } } }
            catch (e: java.security.GeneralSecurityException) { out.delete(); throw ToolException("Wrong password, or the file is damaged. Nothing was saved.", e) } }
    }
}

object SafeZip {
    /** Resolves an entry inside [root] or throws; blocks ../ traversal, absolute paths and drive letters. */
    fun target(root: File, name: String): File { val n = name.replace('\\', '/'); val parts = n.split('/').filter { it.isNotEmpty() && it != "." }
        if (n.startsWith("/") || parts.isEmpty() || parts.any { it == ".." || ':' in it || '\u0000' in it }) fail("The archive contains an unsafe path (\"${name.take(80)}\"), so nothing was extracted.")
        val f = File(root, parts.joinToString("/") { Names.safe(it) }); if (!f.canonicalPath.startsWith(root.canonicalPath + File.separator)) fail("The archive contains an unsafe path."); return f }
    fun extract(zip: File, root: File, maxBytes: Long, maxFiles: Int = 20_000, each: (Int) -> Unit = {}): Int { var total = 0L; var n = 0
        ZipFile(zip).use { z -> for (e in z.entries()) { val t = target(root, e.name); if (e.isDirectory) { t.mkdirs(); continue }; if (++n > maxFiles) fail("The archive contains more than $maxFiles files, so it was not extracted."); each(n)
            t.parentFile!!.mkdirs(); if (t.exists()) fail("The archive contains the same file twice (${e.name.take(80)})."); var size = 0L
            z.getInputStream(e).use { i -> t.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { val r = i.read(b); if (r < 0) break; size += r; total += r
                if (total > maxBytes) fail("The archive expands to more than the free storage allows, so it was not extracted."); if (size > 50L shl 20 && size > e.compressedSize.coerceAtLeast(1) * 1000) fail("The archive looks like a decompression bomb, so it was not extracted."); o.write(b, 0, r) } } } } }
        return n }
}

object KitModule {
    private fun add(id: String, name: String, c: Category, about: String, accepts: Set<String>, eng: String, params: List<Param> = emptyList(), min: Int = 1, max: Int = 1, batch: Boolean = false, run: suspend ToolContext.() -> Unit) = Forge.add(ToolSpec(id, name, c, about, accepts, eng, params, min, max, batch = batch, run = run))
    private fun load(f: File, max: Int = 8000): Bitmap = try { ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.isMutableRequired = true
        val m = maxOf(i.size.width, i.size.height); val s = minOf(1.0, max / m.toDouble(), Math.sqrt(40e6 / (i.size.width.toDouble() * i.size.height))); if (s < 1) d.setTargetSize((i.size.width * s).toInt().coerceAtLeast(1), (i.size.height * s).toInt().coerceAtLeast(1)) } } catch (e: IOException) { throw ToolException("\"${f.name}\" is not a picture this device can read.", e) }
    @Suppress("DEPRECATION") private fun write(b: Bitmap, f: File, e: String, q: Int) { val s = if (e == "jpg" && b.hasAlpha()) Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); Canvas(it).drawBitmap(b, 0f, 0f, null) } else b
        f.outputStream().use { s.compress(when (e) { "png" -> Bitmap.CompressFormat.PNG; "webp" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP; else -> Bitmap.CompressFormat.JPEG }, q, it) } }
    private val FMT = ChoiceP("fmt", "Format", listOf("jpg" to "JPG", "png" to "PNG", "webp" to "WebP")); private val Q = NumP("q", "Quality", "88", 1.0, 100.0, "JPG and WebP")

    fun register() {
        Forge.add(Simple("image", "Android image codecs", "Reads JPG, PNG, WebP, HEIC, GIF, BMP and, on Android 12+, AVIF.") { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, ByteArrayOutputStream()) })
        Forge.add(Simple("zip", "Android ZIP library", "Creates and extracts ZIP archives.") { CRC32().apply { update("123456789".toByteArray()) }.value == 0xCBF43926L })
        Forge.add(Simple("crypto", "Android cryptography", "AES-256-GCM, PBKDF2 and SHA-2.") { hex(MessageDigest.getInstance("SHA-256").digest("abc".toByteArray())).startsWith("ba7816bf") })
        listOf("jpg", "png", "webp").forEach { e -> Forge.validators[e] = { f -> val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); if (o.outWidth <= 0) fail("The result \"${f.name}\" is not a readable picture.") } }
        val I = Category.IMAGE; val S = Category.SECURITY
        add("image.convert", "Convert, resize and compress", I, "Change format and size. Location and camera details are not copied to the result.", PICS, "image", listOf(FMT, Q, ChoiceP("by", "Resize", listOf("none" to "Keep size", "side" to "Longest side", "pct" to "Percentage", "exact" to "Exact size (may stretch)")),
            NumP("side", "Longest side (pixels)", "1920", 1.0, 8000.0), NumP("pct", "Percentage", "50", 1.0, 400.0), NumP("w", "Width", "1080", 1.0, 8000.0, advanced = true), NumP("h", "Height", "1080", 1.0, 8000.0, advanced = true), NumP("kb", "Target size in KB (0 = off)", "0", 0.0, 1e6, "Lowers quality until it fits; JPG and WebP only", true)), batch = true) {
            var b = load(input); val (w, h) = when (args.str("by")) { "side" -> { val s = minOf(1.0, args.num("side") / maxOf(b.width, b.height)); b.width * s to b.height * s }; "pct" -> { val s = args.num("pct") / 100; b.width * s to b.height * s }; "exact" -> args.num("w") to args.num("h"); else -> b.width.toDouble() to b.height.toDouble() }
            if (w * h > 60e6) fail("The result would be larger than 60 megapixels."); if (w.toInt() != b.width || h.toInt() != b.height) b = Bitmap.createScaledBitmap(b, w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1), true)
            val e = args.str("fmt"); val o = output(Names.stem(input.name), e); var q = args.int("q"); write(b, o, e, q); val goal = args.num("kb") * 1024
            if (goal > 0) { if (e == "png") fail("A target size needs JPG or WebP."); while (o.length() > goal && q > 8) { q -= 8; progress(.5f, "Trying quality $q"); write(b, o, e, q) }; if (o.length() > goal) warn("The target could not be reached. Reduce the dimensions as well.") } }
        add("image.edit", "Rotate, flip, crop and adjust", I, "Basic edits.", PICS, "image", listOf(ChoiceP("turn", "Rotate", listOf("0" to "None", "90" to "90° right", "180" to "180°", "270" to "90° left")), ChoiceP("flip", "Flip", listOf("no" to "None", "h" to "Mirror", "v" to "Upside down")), TextP("crop", "Crop (left,top,right,bottom in %)", help = "Amount to remove from each side, e.g. 10,0,10,0", rule = { v -> if (v.split(',').mapNotNull { it.trim().toDoubleOrNull()?.takeIf { x -> x in 0.0..99.0 } }.size == 4) null else "Use four percentages" }),
            NumP("bright", "Brightness", "0", -100.0, 100.0), NumP("contrast", "Contrast (%)", "100", 0.0, 300.0), NumP("sat", "Saturation (%)", "100", 0.0, 300.0), BoolP("inv", "Invert colours"), FMT, Q), batch = true) {
            var b = load(input); args.str("crop").ifBlank { null }?.split(',')?.map { it.trim().toDouble() / 100 }?.let { (l, t, r, d) -> val w = (b.width * (1 - l - r)).toInt(); val h = (b.height * (1 - t - d)).toInt(); if (w < 1 || h < 1) fail("That crop leaves nothing."); b = Bitmap.createBitmap(b, (b.width * l).toInt(), (b.height * t).toInt(), w, h) }
            val m = Matrix().apply { postRotate(args.int("turn").toFloat()); if (args.str("flip") == "h") postScale(-1f, 1f); if (args.str("flip") == "v") postScale(1f, -1f) }; b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
            val c = args.num("contrast").toFloat() / 100; val k = 128 * (1 - c) + args.num("bright").toFloat() * 2.55f; val cm = ColorMatrix().apply { setSaturation(args.num("sat").toFloat() / 100); postConcat(ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, k, 0f, c, 0f, 0f, k, 0f, 0f, c, 0f, k, 0f, 0f, 0f, 1f, 0f))); if (args.bool("inv")) postConcat(ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))) }
            val o = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888); Canvas(o).drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }); write(o, output("${Names.stem(input.name)} edited", args.str("fmt")), args.str("fmt"), args.int("q")) }
        add("image.stitch", "Stitch pictures", I, "Join pictures side by side, stacked or in a grid.", PICS, "image", listOf(ChoiceP("mode", "Layout", listOf("v" to "Stacked", "h" to "Side by side", "g" to "Grid")), NumP("size", "Picture size (pixels)", "1080", 64.0, 4000.0), NumP("gap", "Gap (pixels)", "0", 0.0, 500.0), FMT, Q), min = 2, max = 60) {
            val z = args.int("size"); val g = args.int("gap"); val mode = args.str("mode"); val bs = inputs.map { f -> val b = load(f, 4000); if (mode == "g") { val s = minOf(b.width, b.height); Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s), z, z, true) } else if (mode == "v") Bitmap.createScaledBitmap(b, z, (b.height.toLong() * z / b.width).toInt().coerceAtLeast(1), true) else Bitmap.createScaledBitmap(b, (b.width.toLong() * z / b.height).toInt().coerceAtLeast(1), z, true) }
            val cols = Math.ceil(Math.sqrt(bs.size.toDouble())).toInt(); val rows = (bs.size + cols - 1) / cols; val w = when (mode) { "v" -> z; "h" -> bs.sumOf { it.width } + g * (bs.size - 1); else -> cols * z + g * (cols - 1) }; val h = when (mode) { "v" -> bs.sumOf { it.height } + g * (bs.size - 1); "h" -> z; else -> rows * z + g * (rows - 1) }
            if (w.toLong() * h > 60_000_000) fail("The result would be too large. Choose a smaller picture size."); val o = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(o); c.drawColor(Color.WHITE); var p = 0; bs.forEachIndexed { i, b -> when (mode) { "v" -> { c.drawBitmap(b, 0f, p.toFloat(), null); p += b.height + g }; "h" -> { c.drawBitmap(b, p.toFloat(), 0f, null); p += b.width + g }; else -> c.drawBitmap(b, (i % cols * (z + g)).toFloat(), (i / cols * (z + g)).toFloat(), null) } }
            write(o, output("Stitched", args.str("fmt")), args.str("fmt"), args.int("q")) }
        add("image.privacy", "Remove photo details", I, "Strip location, camera and date details from JPG, PNG and WebP without re-compressing the picture.", setOf("jpg", "jpeg", "png", "webp"), "image", listOf(ChoiceP("what", "Remove", listOf("all" to "All details", "gps" to "Location only"))), batch = true) {
            val o = output("${Names.stem(input.name)} clean", Names.ext(input.name)); input.copyTo(o, true); val x = ExifInterface(o); val keep = setOf(ExifInterface.TAG_ORIENTATION)
            val tags = ExifInterface::class.java.fields.filter { it.name.startsWith("TAG_") && it.type == String::class.java }.map { it.get(null) as String }.filter { it !in keep && (args.str("what") == "all" || it.startsWith("GPS") || it == ExifInterface.TAG_XMP) }
            tags.forEach { x.setAttribute(it, null) }; x.saveAttributes(); if (ExifInterface(o).latLong != null) fail("The location could not be removed, so nothing was saved.")
            if (args.str("what") == "all" && Names.ext(o.name) in setOf("jpg", "jpeg")) JpegClean.strip(o) }
        add("zip.create", "Create ZIP", Category.ARCHIVE, "Pack files into one ZIP.", setOf("*"), "zip", listOf(NumP("level", "Compression (0 = none, 9 = most)", "6", 0.0, 9.0)), min = 1, max = 2000) {
            val o = output(if (inputs.size == 1) Names.stem(input.name) else "Archive", "zip"); val used = HashSet<String>()
            ZipOutputStream(o.outputStream().buffered()).use { z -> z.setLevel(args.int("level")); inputs.forEachIndexed { i, f -> progress(i / inputs.size.toFloat(), f.name); val n = generateSequence(0) { it + 1 }.map { if (it == 0) f.name else "${Names.stem(f.name)} ($it).${Names.ext(f.name)}" }.first(used::add); z.putNextEntry(ZipEntry(n).apply { time = System.currentTimeMillis() }); f.inputStream().use { it.copyTo(z) }; z.closeEntry() } }
            if (ZipFile(o).use { it.size() } != inputs.size) fail("The archive is incomplete, so it was not saved.") }
        add("zip.extract", "Extract ZIP", Category.ARCHIVE, "Unpack a ZIP safely. Folders are flattened into one output folder.", setOf("zip", "cbz", "jar", "apk", "docx", "xlsx", "pptx", "epub"), "zip") {
            val root = File(work, "x").apply { mkdirs() }; try { SafeZip.extract(input, root, app.cacheDir.usableSpace / 3) { if (it % 20 == 0) tick(0f, "$it files") } } catch (e: ZipException) { throw ToolException(if ("encrypt" in e.message.orEmpty()) "Password-protected archives are not supported yet." else "This archive is damaged or is not a ZIP file.", e) }
            root.walk().filter { it.isFile }.forEach { f -> val n = f.relativeTo(root).path.replace('/', '_'); f.renameTo(output(Names.stem(n), Names.ext(n), false)) }; outputs.removeAll { f -> (f.length() == 0L).also { if (it) warn("Empty files were skipped.") } } }
        add("sec.encrypt", "Encrypt file", S, "Lock any file with a password using AES-256. If you forget the password, the file cannot be recovered.", setOf("*"), "crypto", listOf(TextP("password", "Password", secret = true, required = true, rule = { if (it.length < 8) "Use at least 8 characters" else null }), TextP("again", "Repeat password", secret = true, required = true)), batch = true) {
            if (args.str("password") != args.str("again")) fail("The two passwords are different."); val o = output(input.name, "everkit"); Vault.encrypt(input, o, args.str("password").toCharArray()) { tick(it * .7f, "Encrypting") }
            val t = File(work, "check"); Vault.decrypt(o, t, args.str("password").toCharArray()) { tick(.7f + it * .3f, "Verifying") }; if (t.length() != input.length()) fail("Verification failed, so nothing was saved."); t.delete() }
        add("sec.decrypt", "Decrypt file", S, "Open a file made with Encrypt file.", setOf("everkit", "ffenc"), "crypto", listOf(TextP("password", "Password", secret = true, required = true)), batch = true) { val n = Names.stem(input.name); Vault.decrypt(input, output(Names.stem(n), Names.ext(n)), args.str("password").toCharArray()) { tick(it, "Decrypting") } }
        add("sec.hash", "Checksums", S, "Fingerprint files to check they are identical. MD5 and SHA-1 are only for comparing with older lists; they are not secure.", setOf("*"), "crypto", listOf(ChoiceP("alg", "Method", listOf("SHA-256", "SHA-512", "SHA-1", "MD5").map { it to it }), TextP("expect", "Expected checksum", help = "Optional: the job fails if a single file does not match")), max = 2000) {
            val l = inputs.mapIndexed { i, f -> progress(i / inputs.size.toFloat(), f.name); val d = MessageDigest.getInstance(args.str("alg")); f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } }; hex(d.digest()) to f.name }
            args.str("expect").trim().lowercase().ifEmpty { null }?.let { e -> if (inputs.size != 1) fail("An expected checksum works with one file."); if (l[0].first != e) fail("The checksum does not match.\nExpected: $e\nActual: ${l[0].first}") }; output("Checksums ${args.str("alg")}", "txt").writeText(l.joinToString("\n", postfix = "\n") { "${it.first}  ${it.second}" }) }
    }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}

/** Drops metadata segments (XMP, IPTC, comments, maker data) that EXIF editing leaves behind, copying image data unchanged. */
object JpegClean {
    fun strip(f: File) { val s = f.readBytes(); val o = ByteArrayOutputStream(s.size); if (s.size < 4 || s[0] != 0xFF.toByte() || s[1] != 0xD8.toByte()) return; o.write(s, 0, 2); var i = 2
        while (i + 4 <= s.size && s[i] == 0xFF.toByte()) { val m = s[i + 1].toInt() and 255; if (m == 0xDA) break; val n = ((s[i + 2].toInt() and 255) shl 8 or (s[i + 3].toInt() and 255)) + 2; if (i + n > s.size) return
            // Keep JFIF, EXIF (already cleaned; holds orientation), colour profile and Adobe colour transform.
            val exif = m == 0xE1 && String(s, i + 4, 4, Charsets.ISO_8859_1) == "Exif"; if (m == 0xE0 || exif || m == 0xE2 || m == 0xEE || (m !in 0xE0..0xEF && m != 0xFE)) o.write(s, i, n); i += n }
        o.write(s, i, s.size - i); f.writeBytes(o.toByteArray()) }
}
