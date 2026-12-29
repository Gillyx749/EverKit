package app.everkit.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.URI
import kotlin.math.abs

class KnowledgeTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun calc(s: String, vararg v: Pair<String, Double>) = Expression(s).evaluate(mapOf(*v))
    private fun fails(block: () -> Unit) = assertThrows(ExpressionError::class.java) { block() }

    @Test fun `sums follow the usual order`() {
        assertEquals(14.0, calc("2+3*4"), 0.0); assertEquals(20.0, calc("(2+3)*4"), 0.0)
        assertEquals(-4.0, calc("-2^2"), 0.0); assertEquals(512.0, calc("2^3^2"), 0.0); assertEquals(0.25, calc("2^-2"), 0.0)
        assertEquals(1.0, calc("8-4-3"), 0.0); assertEquals(1.0, calc("8/4/2"), 0.0); assertEquals(1500.0, calc("1.5e3"), 0.0)
        assertEquals(3.0, calc("sqrt(x^2)", "x" to 3.0), 0.0); assertEquals(Math.PI, calc("pi"), 0.0)
        assertEquals(setOf("Vs", "Vf", "I"), Expression("(Vs-Vf)/I").variables)
    }
    @Test fun `bad sums are refused and never crash`() {
        listOf("", "2+", "(2", "2)", "2 3", "sin 2", "sin(", "$", "1..2", "java.lang", "x()", "(".repeat(5000), "-".repeat(900), "1+".repeat(600)).forEach { fails { Expression(it) } }
        fails { calc("1/0") }; fails { calc("sqrt(-1)") }; fails { calc("x") }
    }
    @Test fun `numbers are read the way people write them`() {
        assertEquals(4700.0, Quantity.parse("4.7k")!!, 0.0); assertEquals(1e-7, Quantity.parse("100n")!!, 0.0); assertEquals(1e-4, Quantity.parse("100 µ")!!, 0.0)
        assertEquals(0.02, Quantity.parse("20m")!!, 0.0); assertEquals(2e6, Quantity.parse("2M")!!, 0.0); assertEquals(1234567.0, Quantity.parse("1,234,567")!!, 0.0); assertEquals(-3.0, Quantity.parse("-3")!!, 0.0)
        listOf("", "k", "1,5", "1.2.3", "abc", "5x", "NaN").forEach { assertNull(it, Quantity.parse(it)) }
        assertEquals("3197.28", Quantity.show(3197.278911564626)); assertEquals("150", Quantity.show(150.0)); assertEquals("0.06", Quantity.show(0.06)); assertEquals("1 × 10^-7", Quantity.show(1e-7))
    }

    @Test fun `every article is complete, sourced and leads somewhere`() {
        assertTrue(Knowledge.articles.size >= 15)
        val ids = Knowledge.articles.map { it.id } + Knowledge.guides.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (a in Knowledge.articles) {
            assertTrue(a.id, a.sources.isNotEmpty() && a.body.length > 300 && a.also.isNotEmpty())
            a.see.forEach { assertTrue("${a.id} points at $it", it in ids && it != a.id) }
            for (b in Markdown.parse(a.body)) if (b is Block.Table) b.rows.forEach { assertEquals("${a.id} $it", b.head.size, it.size) }
        }
        for (s in Knowledge.articles.flatMap { it.sources } + Knowledge.guides.flatMap { it.sources }) { assertEquals("https", URI(s.url).scheme); assertTrue(s.title.isNotBlank() && s.by.isNotBlank()) }
    }
    @Test fun `every formula gives the answer in its example`() {
        val all = Knowledge.articles.flatMap { a -> a.formulas.map { a.id to it } }
        assertTrue(all.size >= 14)
        for ((id, f) in all) {
            assertEquals("$id ${f.id}", f.variables.map { it.symbol }.toSet(), Expression(f.expression).variables)
            val got = f.solve(f.example)
            assertTrue("$id ${f.id} gave $got", abs(got - f.expected) <= 1e-9 * maxOf(1.0, abs(f.expected)))
        }
        val p = Knowledge.articleOf("kit:subnet-sizes")!!.formulas.single()
        fails { p.solve(mapOf("p" to 33.0)) }; fails { p.solve(mapOf("p" to 24.5)) }; fails { p.solve(emptyMap()) }
    }
    @Test fun `the subnet table agrees with its formula`() {
        val a = Knowledge.articleOf("kit:subnet-sizes")!!
        val t = Markdown.parse(a.body).filterIsInstance<Block.Table>().single()
        for (r in t.rows) {
            val p = r[0].drop(1).toInt()
            assertEquals(a.formulas.single().solve(mapOf("p" to p.toDouble())), r[2].replace(",", "").toDouble(), 0.0)
            assertEquals(p, r[1].split('.').sumOf { Integer.bitCount(it.toInt()) })
        }
    }
    @Test fun `no guide can strand anyone`() {
        assertTrue(Knowledge.guides.size >= 2)
        Knowledge.guides.forEach { assertEquals(it.id, emptyList<String>(), it.faults()) }
        val bad = Guide("x", "", "", emptyList(), 1, "a", mapOf("a" to Step("a", "", null, listOf(Answer("y", "b"), Answer("n", "gone"))), "b" to Step("b", "", null, listOf(Answer("y", "a"))), "c" to Step("c", "", null, emptyList())), emptyList())
        assertEquals(listOf("a leads back to itself", "gone does not exist", "nothing leads to c"), bad.faults())
    }

    @Test fun `markdown is understood`() {
        val b = Markdown.parse("# Title\n\nOne\ntwo\n\n- a\n  - b\n1. c\n- [x] d\n\n| A | B |\n|---|:-:|\n| 1 | x \\| y |\n| 2 |\n\n```\n# code\n```\n> q\n\n---\nend | here")
        assertEquals(listOf(Block.Heading(1, "Title"), Block.Text("One\ntwo"), Block.Point(0, "•", "a"), Block.Point(1, "•", "b"), Block.Point(0, "1.", "c"), Block.Point(0, "•", "d", true),
            Block.Table(listOf("A", "B"), listOf(listOf("1", "x | y"), listOf("2", ""))), Block.Code("# code"), Block.Quote("q"), Block.Rule, Block.Text("end | here")), b)
        assertEquals(listOf(Span("a "), Span("b", bold = true), Span(" "), Span("c*d", code = true), Span(" "), Span("e", link = "https://x.y"), Span(" snake_case_name 2*3*4")), Markdown.spans("a **b** `c*d` [e](https://x.y) snake_case_name 2*3*4"))
        assertEquals(listOf(Block.Table(listOf("A", ""), listOf(listOf("1", "2")))), Markdown.parse("| A |\n|---|\n| 1 | 2 |"))
        assertEquals(listOf(Block.Code("open")), Markdown.parse("```\nopen"))
    }

    @Test fun `a copy remembers what it was copied from, also after editing`() {
        val v = Vault.create(FileStorage(tmp.newFolder("v")), "t")
        val a = Knowledge.articleOf("kit:raid-levels")!!
        val n = v.createNote(a.title, Knowledge.asMarkdown(a), dir = Knowledge.FOLDER, extra = listOf(Knowledge.basedOn(a)))
        assertTrue(n.path.startsWith("Notes/Knowledge/")); assertTrue("Red Hat" in n.note.body)
        v.saveNote(n, n.note.title, "mine", emptyList(), dir = Knowledge.FOLDER)
        val again = v.scan().notes.single()
        assertEquals("mine", again.note.body); assertEquals(a.id to a.revision, Knowledge.origin(again.note)); assertTrue(again.path.startsWith("Notes/Knowledge/"))
    }

    @Test fun `a preview is the words without the marks`() = assertEquals("Result Use a new cable now See this a 1", Markdown.plain("## Result\n- Use a **new** `cable`\n  now\n\nSee [this](https://example.com)\n\n|a|1|\n|-|-|\n"))
}
