package app.everkit.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import app.everkit.core.CodeGrid
import app.everkit.core.CodeKind
import app.everkit.core.Codes
import app.everkit.core.Reading
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The light beside the camera. Needs no permission. It also notices when something else switches it, such as the phone's own quick settings. */
class Torch(context: Context) {
    private val cameras = context.getSystemService(CameraManager::class.java)
    private val id = runCatching { cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } }.getOrNull()
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    val present get() = id != null
    init {
        if (id != null) cameras.registerTorchCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(c: String, enabled: Boolean) { if (c == id) _on.value = enabled }
            override fun onTorchModeUnavailable(c: String) { if (c == id) _on.value = false }
        }, Handler(Looper.getMainLooper()))
    }
    /** False if the light is in use, which happens while a camera is open. */
    fun set(on: Boolean): Boolean = runCatching { cameras.setTorchMode(id!!, on) }.isSuccess
}

object Pictures {
    /** One byte of grey for each dot, for looking for a code in. */
    fun grey(b: Bitmap): ByteArray {
        val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height)
        return ByteArray(p.size) { i ->
            val c = p[i]; val a = Color.alpha(c)
            // Clear parts count as white paper.
            (((Color.red(c) * 306 + Color.green(c) * 601 + Color.blue(c) * 117 shr 10) * a + 255 * (255 - a)) / 255).toByte()
        }
    }
    /** Black on white with sharp edges, so it prints well. [caption] goes underneath. */
    fun draw(g: CodeGrid, caption: String = ""): Bitmap {
        val scale = maxOf(4, 900 / g.width)
        val w = g.width * scale; val h = g.height * scale
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = w / 14f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        val b = Bitmap.createBitmap(w, h + if (caption.isBlank()) 0 else (paint.textSize * 1.6f).toInt(), Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE)
        val c = Canvas(b); val black = Paint().apply { color = Color.BLACK }
        for (y in 0 until g.height) for (x in 0 until g.width) if (g[x, y]) c.drawRect(x * scale.toFloat(), y * scale.toFloat(), (x + 1f) * scale, (y + 1f) * scale, black)
        if (caption.isNotBlank()) c.drawText(TextUtils.ellipsize(caption, paint, w * 0.9f, TextUtils.TruncateAt.END).toString(), w / 2f, h + paint.textSize * 0.8f, paint)
        return b
    }
}

/** NFC tags, using NDEF, the format phones share. */
object Tags {
    class Found(val readings: List<Reading>, val writable: Boolean, val space: Int, val about: String)
    class Refused(message: String) : Exception(message)

    fun message(text: String): NdefMessage {
        val r = Codes.understand(text)
        return NdefMessage(when (r.kind) {
            CodeKind.WEB, CodeKind.ITEM, CodeKind.PHONE, CodeKind.EMAIL, CodeKind.SMS, CodeKind.PLACE -> NdefRecord.createUri(text.trim())
            CodeKind.CONTACT -> NdefRecord.createMime("text/vcard", text.toByteArray())
            else -> NdefRecord.createTextRecord("en", text)
        })
    }
    fun readings(m: NdefMessage): List<Reading> = m.records.mapNotNull { r ->
        val uri = r.toUri()
        when {
            r.tnf == NdefRecord.TNF_EMPTY -> null
            uri != null -> Codes.understand(uri.toString())
            r.tnf == NdefRecord.TNF_WELL_KNOWN && r.type.contentEquals(NdefRecord.RTD_TEXT) -> words(r.payload)?.let(Codes::understand)
            r.toMimeType() in listOf("text/vcard", "text/x-vcard", "text/plain") -> Codes.understand(r.payload.decodeToString())
            else -> Reading("", CodeKind.TEXT, listOf("Other data" to "${r.toMimeType() ?: r.type.decodeToString()}, ${r.payload.size} bytes"))
        }
    }
    private fun words(p: ByteArray): String? {
        if (p.isEmpty()) return null
        val from = 1 + (p[0].toInt() and 0x3F)
        if (from > p.size) return null
        return String(p, from, p.size - from, if (p[0].toInt() and 0x80 == 0) Charsets.UTF_8 else Charsets.UTF_16)
    }

    private fun about(t: Tag) = "Tag ID ${t.id.joinToString(":") { "%02X".format(it) }}. Kinds: ${t.techList.joinToString(", ") { it.substringAfterLast('.') }}"
    /** Touches the tag, so not to be called on the screen's thread. */
    fun read(t: Tag): Found {
        val n = Ndef.get(t) ?: return Found(emptyList(), NdefFormatable.get(t) != null, 0, about(t))
        return n.use { it.connect(); Found(it.ndefMessage?.let(::readings).orEmpty(), it.isWritable, it.maxSize, about(t)) }
    }
    /** Writes, then reads the tag again to be sure. */
    fun write(t: Tag, text: String) {
        val m = message(text)
        val n = Ndef.get(t)
        if (n == null) {
            val f = NdefFormatable.get(t) ?: throw Refused("This kind of tag cannot be written from a phone. Look for NTAG213 or NTAG215 tags.")
            f.use { it.connect(); it.format(m) }
            return
        }
        n.use {
            it.connect()
            if (!it.isWritable) throw Refused("This tag is locked, so it cannot be changed.")
            if (m.byteArrayLength > it.maxSize) throw Refused("This needs ${m.byteArrayLength} bytes and the tag holds ${it.maxSize}. Use a bigger tag or shorten it.")
            it.writeNdefMessage(m)
            if (it.ndefMessage != m) throw Refused("The tag did not keep what was written. Hold it still and try again.")
        }
    }
}
