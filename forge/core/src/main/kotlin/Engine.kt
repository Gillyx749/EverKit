package com.fileforge.core

import android.annotation.SuppressLint
import android.content.Context
import java.io.File

data class Health(val ok: Boolean, val detail: String)

/** A processing library or bundled program. */
interface Engine {
    val id: String
    val name: String
    val licence: String
    val source: String
    val about: String
    suspend fun version(): String
    /** Actually exercises the engine rather than checking that files exist. */
    suspend fun health(): Health
    val updater: EngineUpdater? get() = null
}

data class Release(val version: String, val channel: String, val url: String, val sumsUrl: String, val notes: String)

interface EngineUpdater {
    val channels: List<String>
    var channel: String
    val active: String
    val previous: String?
    val lastCheck: Long
    fun log(): String
    suspend fun releases(): List<Release>
    suspend fun install(release: Release, progress: (Float, String) -> Unit)
    suspend fun rollback()
    suspend fun reset()
}

/** Central registry. Modules register themselves at start-up, so each edition lists only what it contains. */
@SuppressLint("StaticFieldLeak") // application context only
object Forge {
    lateinit var app: Context private set
    lateinit var db: ForgeDb private set
    private val toolMap = linkedMapOf<String, ToolSpec>()
    private val engineMap = linkedMapOf<String, Engine>()
    /** Extension -> check that re-opens a finished output and throws when it is unusable. */
    val validators = mutableMapOf<String, suspend (File) -> Unit>()
    val tools get() = toolMap.values.toList()
    val engines get() = engineMap.values.toList()

    fun init(context: Context) {
        app = context.applicationContext
        db = ForgeDb.open(app)
    }
    fun add(engine: Engine) { engineMap[engine.id] = engine }
    fun add(tool: ToolSpec) {
        check(toolMap.put(tool.id, tool) == null) { "Duplicate tool ${tool.id}" }
        check(tool.engine in engineMap) { "Unknown engine for ${tool.id}" }
    }
    fun tool(id: String) = toolMap[id]
    fun engine(id: String) = engineMap[id]
    fun forFiles(names: List<String>) = tools.filter { t ->
        t.accepts.isNotEmpty() && names.all(t::accepts) && names.size >= t.minInputs && (t.batch || names.size <= t.maxInputs)
    }
}
