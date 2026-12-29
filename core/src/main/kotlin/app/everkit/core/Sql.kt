package app.everkit.core

/** Splits a script into statements and turns away the ones that reach outside the practice database. */
object Sql {
    private val CAN = setOf("SELECT", "WITH", "VALUES", "INSERT", "UPDATE", "DELETE", "REPLACE", "CREATE", "DROP", "ALTER", "EXPLAIN", "PRAGMA", "ANALYZE", "REINDEX")
    private val PRAGMAS = setOf("TABLE_INFO", "TABLE_XINFO", "TABLE_LIST", "INDEX_LIST", "INDEX_INFO", "FOREIGN_KEY_LIST", "FOREIGN_KEY_CHECK", "INTEGRITY_CHECK", "QUICK_CHECK")
    class Statement(val text: String, val line: Int, /** Only looks, and changes nothing. */ val reads: Boolean)

    fun read(script: String): List<Statement> {
        val out = mutableListOf<Statement>(); var i = 0; var start = 0; val bare = StringBuilder()
        fun end(to: Int) {
            val w = Regex("[A-Za-z_]+").findAll(bare).map { it.value.uppercase() }.toList()
            if (bare.isNotBlank()) {
                val lead = script.substring(start, to).let { s -> var k = 0; while (true) { while (k < s.length && s[k].isWhitespace()) k++; if (s.startsWith("--", k)) k = s.indexOf('\n', k).let { if (it < 0) s.length else it } else if (s.startsWith("/*", k)) k = s.indexOf("*/", k).let { if (it < 0) s.length else it + 2 } else break }; k }
                val line = 1 + script.substring(0, start + lead).count { it == '\n' }; val first = w.firstOrNull().orEmpty()
                val why = when {
                    first in setOf("BEGIN", "COMMIT", "END", "ROLLBACK", "SAVEPOINT", "RELEASE") -> "Each run is already one transaction: if anything fails, all of it is undone. Turn on “Undo afterwards” to try something without keeping it."
                    first == "ATTACH" || first == "DETACH" -> "This page only works in the practice database, so $first is not allowed."
                    first == "PRAGMA" && (w.getOrNull(1).let { it == "MAIN" || it == "TEMP" }.let { w.getOrNull(if (it) 2 else 1) } !in PRAGMAS || '=' in bare) -> "Only the PRAGMAs that look at tables can be used here, such as table_info."
                    first !in CAN -> "“${first.ifEmpty { bare.trim().take(10) }}” is not a statement that can be used here."
                    else -> null
                }
                if (why != null) throw InputError("Line $line: $why")
                out += Statement(script.substring(start + lead, to).trim(), line, first == "SELECT" || first == "VALUES" || first == "EXPLAIN" || first == "PRAGMA" || first == "WITH" && w.none { it == "INSERT" || it == "UPDATE" || it == "DELETE" || it == "REPLACE" })
            }
            bare.clear()
        }
        fun trigger(): Boolean = Regex("\\s*CREATE\\s+(TEMP\\s+|TEMPORARY\\s+)?TRIGGER\\b.*", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matches(bare)
        while (i < script.length) {
            val c = script[i]
            when {
                script.startsWith("--", i) -> { i = script.indexOf('\n', i).let { if (it < 0) script.length else it }; bare.append(' ') }
                script.startsWith("/*", i) -> { i = script.indexOf("*/", i + 2).let { if (it < 0) script.length else it + 2 }; bare.append(' ') }
                c == '\'' || c == '"' || c == '`' || c == '[' -> {
                    val close = if (c == '[') ']' else c; var k = i + 1
                    while (true) { k = script.indexOf(close, k); if (k < 0) throw InputError("Line ${1 + script.substring(0, i).count { it == '\n' }}: the $c that opens is not closed."); if (c != '[' && script.getOrNull(k + 1) == c) k += 2 else break }
                    i = k + 1; bare.append(" ? ")
                }
                // The statements inside a trigger end with ; too, so it is over only at END.
                c == ';' && !(trigger() && !Regex("\\bEND\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(bare)) -> { end(i); i++; start = i }
                else -> { bare.append(c); i++ }
            }
        }
        end(script.length)
        return out
    }
    fun name(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
    /** A table made from a spreadsheet: every row as text, except columns that hold only numbers. */
    fun fromCsv(table: String, rows: List<List<String>>): Pair<String, List<List<String?>>> {
        val head = rows.firstOrNull()?.map { it.trim() } ?: throw InputError("There is nothing in that file.")
        if (head.any { it.isEmpty() }) throw InputError("Every column needs a name in the first row."); if (head.size > 100) throw InputError("That has more than 100 columns.")
        head.groupBy { it.lowercase() }.values.firstOrNull { it.size > 1 }?.let { throw InputError("Two columns are called “${it[0]}”.") }
        val body = rows.drop(1); body.indexOfFirst { it.size > head.size }.let { if (it >= 0) throw InputError("Row ${it + 2} has more cells than there are names.") }
        // 007 and long card numbers would be changed by turning them into numbers.
        fun number(s: String) = Regex("-?(0|[1-9]\\d{0,14})(\\.\\d{1,9})?").matches(s)
        val kinds = head.indices.map { c -> val v = body.mapNotNull { it.getOrNull(c)?.ifEmpty { null } }; if (v.isEmpty() || !v.all(::number)) "TEXT" else if (v.any { '.' in it }) "REAL" else "INTEGER" }
        return "CREATE TABLE ${name(table)} (${head.zip(kinds).joinToString(", ") { (h, k) -> "${name(h)} $k" }})" to body.map { r -> head.indices.map { r.getOrNull(it)?.ifEmpty { null } } }
    }
    const val SAMPLE = """CREATE TABLE makers (id INTEGER PRIMARY KEY, name TEXT NOT NULL, country TEXT);
CREATE TABLE parts (id INTEGER PRIMARY KEY, name TEXT NOT NULL, maker INTEGER REFERENCES makers(id), price REAL, stock INTEGER DEFAULT 0);
INSERT INTO makers VALUES (1, 'Northwind Tools', 'Australia'), (2, 'Brightfield', 'Japan'), (3, 'Kestrel', NULL);
INSERT INTO parts VALUES (1, 'M8 bolt', 1, 0.45, 200), (2, 'Bearing', 2, 12.50, 14), (3, 'Drive belt', 2, 31.00, 0), (4, 'Switch', 3, 8.20, 25), (5, 'Grease', NULL, 9.95, 6);"""
    /** Ready to run once the sample tables are there. */
    val examples = listOf(
        "Sort and filter" to "SELECT name, price, stock\nFROM parts\nWHERE price > 5\nORDER BY price DESC;",
        "Join" to "SELECT parts.name, makers.name AS maker\nFROM parts\nLEFT JOIN makers ON makers.id = parts.maker;",
        "Group" to "SELECT COALESCE(makers.name, 'Unknown') AS maker,\n  COUNT(*) AS parts,\n  ROUND(SUM(price * stock), 2) AS worth\nFROM parts\nLEFT JOIN makers ON makers.id = parts.maker\nGROUP BY makers.id\nHAVING worth > 0;",
        "Change" to "UPDATE parts SET stock = stock + 10 WHERE stock < 10;\nSELECT name, stock FROM parts;",
        "Running total" to "SELECT name, stock,\n  SUM(stock) OVER (ORDER BY id) AS so_far\nFROM parts;",
        "Count with WITH" to "WITH RECURSIVE n(x) AS (\n  SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 10\n)\nSELECT x, x * x AS squared FROM n;")
}
