package app.everkit.core

import java.security.MessageDigest

private val RESERVED = Regex("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?")

/** Turns a title into a file name that works on Android, Windows, macOS and Linux. */
fun safeFileName(title: String): String {
    var s = title.map { if (it < ' ' || it in "\\/:*?\"<>|" || it == '\u007f') ' ' else it }.joinToString("")
        .replace(Regex("\\s+"), " ").trim(' ', '.')
    // File names are limited by bytes, not letters, so long non-English titles need this.
    while (s.toByteArray().size > 120) s = s.dropLast(if (s.length > 1 && s.last().isLowSurrogate()) 2 else 1)
    s = s.trim(' ', '.')
    return when {
        s.isEmpty() -> "Untitled"
        RESERVED.matches(s) -> "_$s"
        else -> s
    }
}

fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
