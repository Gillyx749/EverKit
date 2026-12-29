package app.everkit.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.client.result.AddressBookParsedResult
import com.google.zxing.client.result.EmailAddressParsedResult
import com.google.zxing.client.result.GeoParsedResult
import com.google.zxing.client.result.ResultParser
import com.google.zxing.client.result.SMSParsedResult
import com.google.zxing.client.result.TelParsedResult
import com.google.zxing.client.result.URIParsedResult
import com.google.zxing.client.result.WifiParsedResult
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** The kinds of code EverKit can draw. */
enum class CodeShape(val title: String, val hint: String, internal val format: BarcodeFormat) {
    QR("QR code", "Best for phones. Holds text, links, Wi-Fi and contacts.", BarcodeFormat.QR_CODE),
    DATA_MATRIX("Data Matrix", "Smaller than a QR code, for tiny labels.", BarcodeFormat.DATA_MATRIX),
    CODE_128("Code 128", "A striped barcode for plain letters and numbers, up to 80.", BarcodeFormat.CODE_128),
    CODE_39("Code 39", "An older striped barcode: capitals, numbers and - . $ / + % and spaces.", BarcodeFormat.CODE_39),
    EAN_13("EAN-13", "The barcode on shop products: 12 or 13 numbers.", BarcodeFormat.EAN_13);
    val striped get() = this == CODE_128 || this == CODE_39 || this == EAN_13
}

enum class CodeKind(val title: String) { ITEM("EverKit item"), WEB("Web address"), WIFI("Wi-Fi network"), CONTACT("Contact"), EMAIL("Email"), PHONE("Phone number"), SMS("Text message"), PLACE("Place on a map"), PRODUCT("Barcode"), TEXT("Text") }

/** What was found in a code or on a tag. [open] is only ever a kind of address that is safe to hand to another app, and only when the user asks. */
data class Reading(val text: String, val kind: CodeKind, val lines: List<Pair<String, String>>, val open: String? = null, /** The password, for a Wi-Fi network that has one. */ val secret: String? = null, val shape: String? = null)

/** Black squares, row by row. */
class CodeGrid(val width: Int, val height: Int, private val dark: BooleanArray) { operator fun get(x: Int, y: Int) = dark[y * width + x] }

object Codes {
    private const val LINK = "everkit://item/"
    /** What a label holds: only the item's lasting ID, so it still works after the item is renamed or moved, and gives nothing away. */
    fun link(id: String) = LINK + id
    fun itemIn(text: String): String? = text.trim().takeIf { it.startsWith(LINK, true) }?.drop(LINK.length)?.trimEnd('/')?.takeIf(NoteFormat::isId)?.lowercase()

    // ---- reading ----

    /** Looks for one code in a grey picture, one byte for each dot. */
    fun read(grey: ByteArray, width: Int, height: Int, stride: Int = width, hard: Boolean = true): Reading? {
        val upright = PlanarYUVLuminanceSource(grey, stride, height, 0, 0, width, height, false)
        find(upright, hard)?.let { return describe(it) }
        if (!hard) return null
        // Stripes can only be read across, so look at it turned on its side too.
        val turned = ByteArray(width * height)
        for (y in 0 until height) for (x in 0 until width) turned[x * height + height - 1 - y] = grey[y * stride + x]
        return find(PlanarYUVLuminanceSource(turned, height, width, 0, 0, height, width, false), true)?.let(::describe)
    }
    private fun find(s: LuminanceSource, hard: Boolean): Result? {
        val hints = buildMap<DecodeHintType, Any> { if (hard) { put(DecodeHintType.TRY_HARDER, true); put(DecodeHintType.ALSO_INVERTED, true) } }
        return try { MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(s)), hints) } catch (e: ReaderException) { null }
            catch (e: RuntimeException) { null } // a damaged code can trip the reader up
    }

    private fun describe(r: Result): Reading {
        val shape = r.barcodeFormat.name.replace('_', ' ').let { n -> CodeShape.entries.firstOrNull { it.format == r.barcodeFormat }?.title ?: n }
        return understand(r.text, r).copy(shape = shape)
    }
    /** Works out what [text] is, wherever it came from. */
    fun understand(text: String): Reading = understand(text, Result(text, null, null, BarcodeFormat.QR_CODE))

    private fun understand(text: String, r: Result): Reading {
        if (itemIn(text) != null) return Reading(text, CodeKind.ITEM, emptyList())
        if (r.barcodeFormat in PRODUCTS) return Reading(text, CodeKind.PRODUCT, listOf("Number" to text))
        fun many(name: String, all: Array<String>?) = all.orEmpty().filter { !it.isNullOrBlank() }.map { name to it }
        val plain = Reading(text, CodeKind.TEXT, listOf("Text" to text))
        return when (val p = runCatching { ResultParser.parseResult(r) }.getOrNull()) {
            is WifiParsedResult -> Reading(text, CodeKind.WIFI, listOfNotNull("Network" to p.ssid, "Security" to (p.networkEncryption?.takeIf { it.isNotBlank() && it != "nopass" } ?: "None"),
                ("Hidden network" to "Yes").takeIf { p.isHidden }), secret = p.password?.takeIf { it.isNotEmpty() })
            is AddressBookParsedResult -> Reading(text, CodeKind.CONTACT, many("Name", p.names) + many("Phone", p.phoneNumbers) + many("Email", p.emails) + listOfNotNull(p.org?.let { "Company" to it }) +
                many("Address", p.addresses) + many("Website", p.urLs) + listOfNotNull(p.note?.let { "Note" to it }))
            is EmailAddressParsedResult -> Reading(text, CodeKind.EMAIL, many("To", p.tos) + listOfNotNull(p.subject?.let { "Subject" to it }, p.body?.let { "Message" to it }), p.tos?.firstOrNull()?.let { "mailto:$it" })
            is TelParsedResult -> Reading(text, CodeKind.PHONE, listOf("Number" to p.number), "tel:" + p.number.filter { it.isDigit() || it == '+' })
            is SMSParsedResult -> Reading(text, CodeKind.SMS, many("To", p.numbers) + listOfNotNull(p.body?.let { "Message" to it }), p.numbers?.firstOrNull()?.let { n -> "smsto:" + n.filter { it.isDigit() || it == '+' } })
            is GeoParsedResult -> Reading(text, CodeKind.PLACE, listOf("Latitude" to "${p.latitude}", "Longitude" to "${p.longitude}"), "geo:${p.latitude},${p.longitude}")
            is URIParsedResult -> web(p.uri)?.let { u -> Reading(text, CodeKind.WEB, listOf("Site" to u.host, "Whole address" to u.toString()), u.toString()) } ?: plain
            else -> plain
        }
    }
    /** Only ordinary web pages. Other addresses could make an app do something. */
    private fun web(s: String): java.net.URI? = runCatching { java.net.URI(s.trim()) }.getOrNull()?.takeIf { it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrEmpty() }
    private val PRODUCTS = setOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E)

    // ---- making ----

    fun wifi(name: String, password: String, hidden: Boolean): String {
        fun safe(s: String) = s.replace(Regex("""([\\;,":])"""), """\\$1""")
        return "WIFI:T:${if (password.isEmpty()) "nopass" else "WPA"};S:${safe(name)};" + (if (password.isEmpty()) "" else "P:${safe(password)};") + (if (hidden) "H:true;" else "") + ";"
    }
    fun contact(name: String, phone: String, email: String, company: String): String {
        fun safe(s: String) = s.trim().replace(Regex("""([\\;,])"""), """\\$1""").replace("\n", "\\n")
        val parts = safe(name).split(' ')
        return listOfNotNull("BEGIN:VCARD", "VERSION:3.0", "N:${parts.drop(1).joinToString(" ")};${parts.first()};;;", "FN:${safe(name)}", phone.takeIf { it.isNotBlank() }?.let { "TEL:${safe(it)}" },
            email.takeIf { it.isNotBlank() }?.let { "EMAIL:${safe(it)}" }, company.takeIf { it.isNotBlank() }?.let { "ORG:${safe(it)}" }, "END:VCARD").joinToString("\r\n")
    }

    /** Draws a code, then reads it back to be sure it holds exactly [text]. Fails with a reason the user can act on. */
    fun make(text: String, shape: CodeShape): CodeGrid {
        require(text.isNotEmpty()) { "Type something first." }
        val hints = buildMap<EncodeHintType, Any> {
            put(EncodeHintType.MARGIN, if (shape.striped) 10 else if (shape == CodeShape.QR) 4 else 2)
            if (shape == CodeShape.QR) { put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M); if (text.any { it.code > 127 }) put(EncodeHintType.CHARACTER_SET, "UTF-8") }
        }
        val m = try { MultiFormatWriter().encode(text, shape.format, 0, 0, hints) } catch (e: Exception) { throw IllegalArgumentException(why(text, shape), e) }
        val pad = if (shape == CodeShape.DATA_MATRIX) 2 else 0
        val h = if (shape.striped) maxOf(30, m.width / 3) else m.height + 2 * pad
        val w = m.width + 2 * pad
        val grid = CodeGrid(w, h, BooleanArray(w * h) { i -> val x = i % w - pad; val y = if (shape.striped) 0 else i / w - pad; x in 0 until m.width && y in 0 until m.height && m[x, y] })
        val scale = 4
        val grey = ByteArray(w * h * scale * scale) { i -> if (grid[i % (w * scale) / scale, i / (w * scale) / scale]) 0 else -1 }
        val back = read(grey, w * scale, h * scale)?.text
        require(back == text || shape == CodeShape.EAN_13 && back?.dropLast(1) == text) { why(text, shape) }
        return grid
    }
    private fun why(text: String, shape: CodeShape) = when (shape) {
        CodeShape.QR -> "This is too long for one QR code. Make it shorter."
        CodeShape.DATA_MATRIX -> if (text.any { it.code > 255 }) "Data Matrix cannot hold some of these characters. Use a QR code." else "This is too long for a Data Matrix code. Use a QR code."
        CodeShape.CODE_128 -> "Code 128 holds up to 80 plain letters, numbers and signs."
        CodeShape.CODE_39 -> "Code 39 holds up to 80 capitals, numbers, spaces and - . $ / + %"
        CodeShape.EAN_13 -> if (text.length == 13 && text.all(Char::isDigit)) "The last number is a check digit and does not match the others. Leave it off and EverKit adds the right one." else "EAN-13 needs 12 numbers, or 13 with the check digit."
    }
}
