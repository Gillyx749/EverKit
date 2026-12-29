package app.everkit.data

import androidx.core.content.FileProvider

/** Hands one file at a time to another app or to EverKit's own file tools, when the user picks it in the file manager or the PDF reader. */
class PhoneFilesProvider : FileProvider() { companion object { const val AUTHORITY = "app.everkit.files" } }
