package com.budgethq.app

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.budgethq.core.Mode
import kotlinx.coroutines.flow.*
import org.json.JSONObject

private val Context.store: DataStore<Preferences> by preferencesDataStore("budget")

data class Settings(
    val hideBalances: Boolean = false, val secureScreen: Boolean = true,
    val buffer: Long = 0, val mode: Mode = Mode.EXPECTED, val horizonDays: Int = 0, val demo: Boolean = false, val reminders: Boolean = false, val remindDays: Int = 3,
    val remindDetails: Boolean = false, val lastBackup: Long = 0,
    val remindHour: Int = 8, val quietFrom: Int = 21, val quietTo: Int = 7, /** Names of [AlertKind]s switched off. */ val remindOff: Set<String> = emptySet(),
)

class Prefs(context: Context, private val demo: Boolean) {
    private val s = context.store
    private object K {
        val hide = booleanPreferencesKey("hide"); 
        val secure = booleanPreferencesKey("secure"); val buffer = longPreferencesKey("buffer"); val mode = stringPreferencesKey("mode"); val horizon = intPreferencesKey("horizon"); 
        val rem = booleanPreferencesKey("reminders"); val days = intPreferencesKey("remindDays"); val det = booleanPreferencesKey("remindDetails"); val backup = longPreferencesKey("lastBackup")
        val hour = intPreferencesKey("remindHour"); val qf = intPreferencesKey("quietFrom"); val qt = intPreferencesKey("quietTo"); val roff = stringSetPreferencesKey("remindOff")
    }
    val settings: Flow<Settings> = s.data.map { p ->
        Settings(p[K.hide] ?: false, p[K.secure] ?: true, p[K.buffer] ?: 0, runCatching { Mode.valueOf(p[K.mode]!!) }.getOrDefault(Mode.EXPECTED),
            p[K.horizon] ?: 0, demo, p[K.rem] ?: false, p[K.days] ?: 3, p[K.det] ?: false, p[K.backup] ?: 0,
            p[K.hour] ?: 8, p[K.qf] ?: 21, p[K.qt] ?: 7, p[K.roff] ?: emptySet())
    }.distinctUntilChanged()

    suspend fun update(v: Settings) { s.edit { p ->
        p[K.hide] = v.hideBalances; p[K.secure] = v.secureScreen; p[K.buffer] = v.buffer; p[K.mode] = v.mode.name; p[K.horizon] = v.horizonDays
        p[K.rem] = v.reminders; p[K.days] = v.remindDays; p[K.det] = v.remindDetails; p[K.backup] = v.lastBackup
        p[K.hour] = v.remindHour; p[K.qf] = v.quietFrom; p[K.qt] = v.quietTo; p[K.roff] = v.remindOff } }

    suspend fun now() = settings.first()
    suspend fun portable(): Map<String, Any> = settings.first().let { mapOf("buffer" to it.buffer, "mode" to it.mode.name, "horizon" to it.horizonDays) }
    suspend fun restorePortable(j: JSONObject?) { if (j != null) update(settings.first().copy(buffer = j.optLong("buffer"), mode = runCatching { Mode.valueOf(j.getString("mode")) }.getOrDefault(Mode.EXPECTED), horizonDays = j.optInt("horizon"))) }
}
