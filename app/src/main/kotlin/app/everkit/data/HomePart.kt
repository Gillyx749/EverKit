package app.everkit.data

/** One part of the home page. The order and choice are saved in the vault. */
enum class HomePart(val key: String, val label: String, /** Section it belongs to, or null. */ val module: String? = null) {
    SAYING("saying", "An old saying"),
    TODAY("today", "To do", "tasks"),
    FAVOURITES("favourites", "Favourites"),
    INBOX("inbox", "Inbox"),
    HABITS("habits", "Habits today", "tools"),
    DAYS("days", "Days until", "tools"),
    PROJECTS("projects", "Active projects", "projects"),
    NOTES("notes", "Recent notes"),
    SHORTCUTS("shortcuts", "Go to"),
    SHOPPING("shopping", "Shopping list", "tools"),
    TOOLS("tools", "Tools you use most", "tools"),
    BACKUP("backup", "Last backup"),
    PHONE("phone", "This phone");

    companion object {
        val usual = listOf(SAYING, SHORTCUTS, PROJECTS, TODAY, SHOPPING, TOOLS, INBOX, FAVOURITES, HABITS, DAYS, NOTES)
        private const val NONE = "none"
        /** Written with every choice from 1.0.0-beta2 on. A choice without it was made before the saying and the shopping list existed, so those are added to it once. */
        private const val SECOND = "v2"
        /** Null means never changed. Names this version does not know are dropped. */
        fun read(saved: String?): List<HomePart> = saved?.split(',')?.mapNotNull { k -> entries.firstOrNull { it.key == k } }?.distinct()?.let { l -> if (SECOND in saved.split(',')) l else listOf(SAYING) + (if (TODAY in l) l.flatMap { if (it == TODAY) listOf(it, SHOPPING) else listOf(it) } else l + SHOPPING) } ?: usual
        fun write(parts: List<HomePart>) = parts.joinToString(",") { it.key }.ifEmpty { NONE } + ",$SECOND"
    }
}
