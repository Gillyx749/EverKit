package app.everkit.data

/** One part of the home page. The order and choice are saved in the vault. */
enum class HomePart(val key: String, val label: String, /** Section it belongs to, or null. */ val module: String? = null) {
    TODAY("today", "To do", "tasks"),
    FAVOURITES("favourites", "Favourites"),
    INBOX("inbox", "Inbox"),
    HABITS("habits", "Habits today", "tools"),
    DAYS("days", "Days until", "tools"),
    PROJECTS("projects", "Active projects", "projects"),
    NOTES("notes", "Recent notes"),
    SHORTCUTS("shortcuts", "Go to"),
    TOOLS("tools", "Tools you use most", "tools"),
    BACKUP("backup", "Last backup"),
    PHONE("phone", "This phone");

    companion object {
        val usual = listOf(SHORTCUTS, PROJECTS, TODAY, TOOLS, INBOX, FAVOURITES, HABITS, DAYS, NOTES)
        private const val NONE = "none"
        /** Null means never changed. Names this version does not know are dropped. */
        fun read(saved: String?): List<HomePart> = saved?.split(',')?.mapNotNull { k -> entries.firstOrNull { it.key == k } }?.distinct() ?: usual
        fun write(parts: List<HomePart>) = parts.joinToString(",") { it.key }.ifEmpty { NONE }
    }
}
