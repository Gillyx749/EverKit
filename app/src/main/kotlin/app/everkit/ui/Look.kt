package app.everkit.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Which categories are open and what is used. It belongs to this phone, so it is not in the vault. */
internal class Look(c: Context) {
    private val kept = c.getSharedPreferences("look", Context.MODE_PRIVATE)
    private var open by mutableStateOf(kept.getStringSet("open", null).orEmpty().toSet())
    /** Newest first, with how often each was opened. */
    private var uses by mutableStateOf(kept.getString("uses", null).orEmpty().lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { (id, n) -> n.toIntOrNull()?.let { id to it } } })
    var wasOffered by mutableStateOf(kept.getBoolean("offered", false)); private set

    val recent get() = uses.map { it.first }
    /** Most opened first. A tie goes to the one used last. */
    val most get() = uses.sortedByDescending { it.second }.map { it.first }
    private var last = -1
    /** Any but the one shown last. */
    fun saying(): String { val all = app.everkit.core.Sayings.all; last = (all.indices - last).random(); return all[last] }
    fun isOpen(name: String) = name in open
    fun toggle(name: String) = set(listOf(name), name !in open)
    fun set(names: List<String>, on: Boolean) { open = if (on) open + names else open - names.toSet(); kept.edit().putStringSet("open", open).apply() }
    fun used(id: String) { uses = (listOf(id to (uses.firstOrNull { it.first == id }?.second ?: 0) + 1) + uses.filter { it.first != id }).take(40); kept.edit().putString("uses", uses.joinToString("\n") { "${it.first}\t${it.second}" }).apply() }
    fun offered() { wasOffered = true; kept.edit().putBoolean("offered", true).apply() }
}
