package com.fileforge.app

import android.content.Context
import android.net.Uri
import com.fileforge.core.Forge
import com.fileforge.core.Jobs
import com.fileforge.core.ToolSpec
import com.fileforge.dl.DownloadModule
import com.fileforge.dl.YtDlp
import com.fileforge.kit.KitModule
import com.fileforge.media.MediaModule
import com.fileforge.ocr.OcrModule
import com.fileforge.ocr.Packs
import com.fileforge.pdf.PdfModule

/** One tool, opened with files or settings already filled in. */
data class Open(val spec: ToolSpec, val uris: List<Uri> = emptyList(), val preset: Map<String, String> = emptyMap(), val camera: Boolean = false)

/** Starts the engines. Nothing in here connects to anything: downloads, updates and languages wait for a button. */
fun startForge(c: Context) {
    Forge.init(c)
    // Automated tests start the app many times in one process, and a tool may only be added once.
    if (Forge.tools.isEmpty()) { PdfModule.register(); MediaModule.register(); KitModule.register(); OcrModule.register(); DownloadModule.register() }
    Packs.fetch = YtDlp::languagePack
    Jobs.recover()
}
