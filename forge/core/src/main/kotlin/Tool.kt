package com.fileforge.core

import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

enum class Category(val title: String, val badge: String) {
    PDF("PDF Studio", "PDF"),
    AUDIO("Audio Studio", "AUD"),
    VIDEO("Video Studio", "VID"),
    DOWNLOAD("Media Downloader", "DL"),
    IMAGE("Image Studio", "IMG"),
    ARCHIVE("Archive Studio", "ZIP"),
    SCAN("Scan and OCR", "OCR"),
    SECURITY("Security Studio", "SEC"),
}

/** A failure with wording that is safe to show to the user. */
class ToolException(message: String, cause: Throwable? = null) : Exception(message, cause)

fun fail(message: String): Nothing = throw ToolException(message)

sealed interface Param {
    val id: String
    val label: String
    val help: String
    val default: String
    val advanced: Boolean
    /** Returns a user-facing problem, or null when [value] is acceptable. */
    fun check(value: String): String? = null
}

data class TextP(
    override val id: String, override val label: String, override val default: String = "",
    override val help: String = "", override val advanced: Boolean = false,
    val secret: Boolean = false, val lines: Int = 1, val required: Boolean = false,
    val rule: (String) -> String? = { null },
) : Param {
    override fun check(value: String) =
        if (value.isBlank()) (if (required) "$label is required" else null) else rule(value)
}

data class NumP(
    override val id: String, override val label: String, override val default: String,
    val min: Double, val max: Double, override val help: String = "", override val advanced: Boolean = false,
) : Param {
    override fun check(value: String): String? {
        val v = value.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return "$label must be a number"
        return if (v < min || v > max) "$label must be between ${min.neat()} and ${max.neat()}" else null
    }
}

data class ChoiceP(
    override val id: String, override val label: String, val options: List<Pair<String, String>>,
    override val default: String = options.first().first, override val help: String = "",
    override val advanced: Boolean = false,
) : Param {
    override fun check(value: String) = if (options.none { it.first == value }) "Choose a valid $label" else null
}

data class BoolP(
    override val id: String, override val label: String, val on: Boolean = false,
    override val help: String = "", override val advanced: Boolean = false,
) : Param { override val default get() = on.toString() }

/** Page list such as "1-3,7,10-". Blank means all pages. The UI offers a thumbnail picker. */
data class PagesP(
    override val id: String, override val label: String, override val default: String = "",
    override val help: String = "e.g. 1-3, 7, 10-. Leave blank for all pages.",
    override val advanced: Boolean = false, val required: Boolean = false,
) : Param {
    override fun check(value: String) =
        if (value.isBlank()) (if (required) "$label is required" else null) else PageSpec.syntaxError(value)
}

/** One or more drawn rectangles: "page;x;y;w;h" joined with "|"; fractions of the displayed page, origin top-left. */
data class RegionP(
    override val id: String, override val label: String, override val help: String = "",
    val multiple: Boolean = false, val required: Boolean = true, override val advanced: Boolean = false,
) : Param {
    override val default = ""
    override fun check(value: String) =
        if (value.isBlank()) (if (required) "Draw an area for: $label" else null)
        else runCatching { Region.parse(value) }.fold({ null }, { "Invalid area" })
}

/** "start-end" in seconds. Blank end means the end of the file. The UI shows a waveform. */
data class RangeP(
    override val id: String, override val label: String, override val help: String = "",
    val required: Boolean = false, override val advanced: Boolean = false,
) : Param {
    override val default = ""
    override fun check(value: String): String? {
        if (value.isBlank()) return if (required) "Select a section first" else null
        return runCatching { TimeRange.parse(value) }.fold({ null }, { it.message ?: "Invalid time range" })
    }
}

/** Installed text-recognition languages joined with "+", e.g. "eng+fra". The UI lists what is installed. */
data class LangP(override val id: String, override val label: String, override val help: String = "") : Param {
    override val default = "eng"; override val advanced = false
    override fun check(value: String) = if (Regex("[a-z_]{3,14}(\\+[a-z_]{3,14}){0,4}").matches(value)) null else "Choose between one and five languages"
}

/** How each input picture is cut out and turned: one [Shape] per file, joined with "|". Blank means automatic. */
data class ShapesP(override val id: String, override val label: String) : Param {
    override val default = ""; override val help = ""; override val advanced = false
    override fun check(value: String) = if (value.isBlank()) null else runCatching { value.split('|').forEach(Shape::parse) }.fold({ null }, { "Invalid page corners" })
}

/** [corners]: eight fractions of the upright picture, clockwise from the page's top left. Null = detect; [turn] null = detect. */
class Shape(val corners: List<Float>?, val turn: Int?) {
    override fun toString() = (corners?.joinToString(",") ?: "auto") + (turn?.let { "@$it" } ?: "")
    companion object {
        val FULL = listOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        fun parse(s: String): Shape {
            val c = s.substringBefore('@'); val t = s.substringAfter('@', "")
            val p = if (c == "auto") null else c.split(',').map { it.toFloat().also { v -> require(v in 0f..1f) } }.also { require(it.size == 8) }
            return Shape(p, t.ifEmpty { null }?.toInt()?.also { require(it in setOf(0, 90, 180, 270)) })
        }
    }
}

data class Region(val page: Int, val x: Float, val y: Float, val w: Float, val h: Float) {
    override fun toString() = "$page;$x;$y;$w;$h"
    companion object {
        fun parse(s: String) = s.split('|').filter { it.isNotBlank() }.map { r ->
            val p = r.split(';')
            require(p.size == 5)
            val f = p.drop(1).map { it.toFloat().also { v -> require(v in 0f..1f) } }
            require(p[0].toInt() >= 1 && f[2] > 0 && f[3] > 0)
            Region(p[0].toInt(), f[0], f[1], f[2], f[3])
        }
    }
}

data class TimeRange(val start: Double, val end: Double?) {
    companion object {
        /** Accepts seconds or [hh:]mm:ss[.mmm] on both sides of the dash. */
        fun parse(s: String): TimeRange {
            val i = s.indexOf('-')
            if (i < 0) fail("Use start-end, for example 0:10-1:25")
            val a = s.take(i).trim().ifEmpty { "0" }.let(::seconds)
            val b = s.substring(i + 1).trim().takeIf { it.isNotEmpty() }?.let(::seconds)
            if (b != null && b <= a) fail("The end must be after the start")
            return TimeRange(a, b)
        }
        fun seconds(t: String): Double {
            val p = t.split(':')
            if (p.size > 3) fail("Invalid time: $t")
            return p.fold(0.0) { acc, x ->
                acc * 60 + (x.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: fail("Invalid time: $t"))
            }
        }
    }
}

object PageSpec {
    private val part = Regex("""(\d{1,6})?\s*(-)?\s*(\d{1,6})?""")
    fun syntaxError(s: String): String? = s.split(',').map { it.trim() }.firstOrNull {
        it.isEmpty() || it == "-" || !part.matches(it)
    }?.let { "\"$it\" is not a page or page range" }

    /** Zero-based indices in the order written; "5-1" counts down; repeats are kept. */
    fun parse(s: String, count: Int): List<Int> {
        if (s.isBlank()) return (0 until count).toList()
        syntaxError(s)?.let { fail(it) }
        return s.split(',').flatMap { raw ->
            val t = raw.trim()
            val dash = t.indexOf('-')
            val a = (if (dash < 0) t else t.take(dash).trim()).ifEmpty { "1" }.toInt()
            val b = if (dash < 0) a else t.substring(dash + 1).trim().ifEmpty { "$count" }.toInt()
            for (n in listOf(a, b)) if (n !in 1..count) fail("Page $n does not exist; this document has $count pages")
            (if (a <= b) (a..b) else (a downTo b)).map { it - 1 }
        }
    }
}

class Args(private val map: Map<String, String>) {
    fun str(id: String) = map[id].orEmpty()
    fun num(id: String) = str(id).toDoubleOrNull() ?: fail("Missing number: $id")
    fun int(id: String) = num(id).toInt()
    fun bool(id: String) = str(id).toBoolean()
}

/** The contract every operation implements; screens, share menu and the job queue all run tools through it. */
class ToolSpec(
    val id: String,
    val name: String,
    val category: Category,
    val description: String,
    /** Lower-case extensions; "*" accepts anything. Empty means the tool takes no input file. */
    val accepts: Set<String>,
    val engine: String,
    val params: List<Param> = emptyList(),
    val minInputs: Int = 1,
    val maxInputs: Int = 1,
    val network: Boolean = false,
    /** When true, selecting N files queues N independent jobs. */
    val batch: Boolean = false,
    val run: suspend ToolContext.() -> Unit,
) {
    init { require(params.map { it.id }.toSet().size == params.size) { "Tool $id has two settings with the same id" } }
    fun defaults() = params.associate { it.id to it.default }
    fun problems(values: Map<String, String>) =
        params.mapNotNull { p -> p.check(values[p.id] ?: p.default)?.let { p.id to it } }.toMap()
    fun accepts(name: String) = "*" in accepts || Names.ext(name) in accepts
}

class ToolContext(
    val app: Context, val inputs: List<File>, val args: Args,
    /** Private scratch folder, deleted when the job ends. */
    val work: File,
    private val outDir: File, private val outName: String,
    private val report: (Float, String) -> Unit,
) {
    val outputs = mutableListOf<File>()
    val warnings = mutableListOf<String>()
    /** Facts about a good result; unlike [warnings], they do not mark the job as needing attention. */
    val notes = mutableListOf<String>()
    val input get() = inputs.first()

    /** Registers a result. The user's chosen name wins over [base] when there is one result. */
    fun output(base: String, ext: String, single: Boolean = true): File {
        val stem = Names.safe(if (single && outName.isNotBlank()) outName else base)
        return Names.unique(outDir, stem, ext).also { outputs += it }
    }
    fun adopt(dir: File) { dir.walkTopDown().filter { it.isFile }.sortedBy { it.name }.forEach { outputs += it } }
    val adoptDir get() = outDir
    fun warn(message: String) { if (message !in warnings) warnings += message }
    /** Non-suspending progress, for callbacks from process output. */
    fun tick(fraction: Float, message: String) = report(fraction.coerceIn(0f, 1f), message)
    suspend fun progress(fraction: Float, message: String = "") {
        currentCoroutineContext().ensureActive()
        report(fraction.coerceIn(0f, 1f), message)
    }
}

object Names {
    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    fun stem(name: String) = name.substringBeforeLast('.').ifEmpty { name }
    fun safe(name: String): String = name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
        .trim().trimStart('.').trimEnd('.', ' ').take(120).ifEmpty { "file" }
    fun unique(dir: File, stem: String, ext: String): File {
        val dot = if (ext.isEmpty()) "" else ".$ext"
        return generateSequence(0) { it + 1 }.map { File(dir, if (it == 0) "$stem$dot" else "$stem ($it)$dot") }
            .first { !it.exists() }
    }
}

fun Double.neat() = if (this == Math.rint(this) && Math.abs(this) < 1e12) toLong().toString() else toString()

fun bytes(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> "%.1f KB".format(n / 1024.0)
    n < 1L shl 30 -> "%.1f MB".format(n / 1048576.0)
    else -> "%.2f GB".format(n / 1073741824.0)
}
