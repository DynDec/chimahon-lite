package chimahon.novel.data.epub

import mihon.core.archive.ArchiveFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class EpubBookTest {
    private val reads = mutableListOf<String>()

    @Test
    fun `stylesheets follow imports, are cleaned and read once`() {
        val book = book(
            "OEBPS/one.xhtml" to
                """<html><head><link rel="stylesheet" href="css/book.css"/>
                <link rel="alternate stylesheet" href="css/night.css"/></head><body/></html>""",
            "OEBPS/css/book.css" to
                """@charset "utf-8"; /* @import "skipped.css"; */
                @import "reset.css"; @import url('sub/base.css') screen; @import url(print.css) print;
                p { -epub-writing-mode: vertical-rl; writing-mode: vertical-rl; color: red; }""",
            "OEBPS/css/reset.css" to """@import "book.css"; b { margin: 0; }""",
            "OEBPS/css/sub/base.css" to "i { white-space: nowrap; margin: 1em; }",
        )

        val sheets = book.stylesheets(0)
        assertEquals(3, sheets.size)
        assertTrue("b { margin: 0; }" in sheets[0]) { sheets[0] }
        assertTrue("margin: 1em" in sheets[1] && "nowrap" !in sheets[1]) { sheets[1] }
        assertTrue("color: red" in sheets[2]) { sheets[2] }
        assertTrue("writing-mode" !in sheets[2] && "@import" !in sheets[2]) { sheets[2] }

        assertEquals(sheets, book.stylesheets(0))
        assertEquals(1, reads.count { it == "OEBPS/css/book.css" })
        assertTrue(reads.none { "night" in it || "print" in it || "skipped" in it }) { "$reads" }
    }

    @Test
    fun `a byte order mark, quoted names and print links are handled`() {
        val book = book(
            "OEBPS/one.xhtml" to
                """<html><head><link rel="stylesheet" href="book.css" media="screen"/>
                <link rel="stylesheet" href="print.css" media="print"/></head><body/></html>""",
            "OEBPS/book.css" to
                "\uFEFF@import \"my style.css\"; @import url('it.css');@import\"tight.css\"; p { color: red; }",
            "OEBPS/my style.css" to "\uFEFFa { margin: 1px; }",
            "OEBPS/it.css" to "b { margin: 2px; }",
            "OEBPS/tight.css" to "i { margin: 3px; }",
            "OEBPS/print.css" to "u { margin: 4px; }",
        )

        assertEquals(
            listOf("a { margin: 1px; }", "b { margin: 2px; }", "i { margin: 3px; }", "p { color: red; }"),
            book.stylesheets(0).map { it.trim() },
        )
    }

    @Test
    fun `characters are counted without readings, markup or punctuation`() {
        val body = "<p><ruby>漢字<rt>かんじ</rt></ruby>を、&amp;読む。ABC 12</p><style>p{}</style>"
        val book = book("OEBPS/one.xhtml" to "<html><head><title>題</title></head><body>$body</body></html>")
        assertEquals("漢字を読むABC12".length, book.characterCount(0))
    }

    @Test
    fun `headings are found by id or name in the body`() {
        val half = "あ".repeat(100)
        val text = "<p id=\"first\">$half</p><h2 class='x' id='第二章'>$half</h2><a name=\"end\"/>"
        val book = book("OEBPS/one.xhtml" to "<html><head id=\"end\"/><body>$text</body></html>")
        val positions = book.fragmentPositions(0, setOf("first", "第二章", "end", "missing"))

        assertEquals(setOf("first", "第二章", "end"), positions.keys)
        assertEquals(0.0, positions.getValue("first"), 0.02)
        assertEquals(0.5, positions.getValue("第二章"), 0.03)
        assertEquals(1.0, positions.getValue("end"), 0.03)
    }

    @Test
    fun `unreadable sections count no characters and have no stylesheets`() {
        val book = book()
        assertEquals(0, book.characterCount(0))
        assertEquals(emptyList<String>(), book.stylesheets(0))
    }

    @Test
    fun `protected books and books without sections are rejected`() {
        val protection = "<encryption><CipherReference URI=\"OEBPS/one.xhtml\"/></encryption>"
        assertThrows(ProtectedEpubException::class.java) { book("META-INF/encryption.xml" to protection) }
        assertThrows(IOException::class.java) { book("OEBPS/content.opf" to "<package><manifest/><spine/></package>") }
    }

    private fun book(vararg files: Pair<String, String>): EpubBook {
        val entries = mapOf(
            "META-INF/container.xml" to """<container><rootfile full-path="OEBPS/content.opf"/></container>""",
            "OEBPS/content.opf" to
                """<package><manifest><item id="a" href="one.xhtml" media-type="application/xhtml+xml"/></manifest>
                <spine><itemref idref="a"/></spine></package>""",
        ) + files
        return EpubBook(
            object : ArchiveFile {
                override fun getInputStream(entryName: String) = entries[entryName]
                    ?.also { reads += entryName }
                    ?.byteInputStream()
                override fun close() = Unit
            },
        )
    }
}
