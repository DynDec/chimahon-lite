package mihon.core.archive

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubTextTest {
    private val cover = "cover.xhtml" to page("""<img src="cover.jpg"/>""")
    private val chapter = page("<p>${"吾輩は猫である。".repeat(200)}</p>")
    private val picture = page("""<svg><image xlink:href="page.jpg"/></svg>""")

    @Test
    fun `a book of prose is text`() {
        assertTrue(book(cover, "one.xhtml" to chapter).isTextBook())
    }

    @Test
    fun `a single section of prose is text`() {
        assertTrue(book("one.xhtml" to chapter).isTextBook())
    }

    @Test
    fun `an illustrated book of prose is text`() {
        val sections = (1..40).map { "$it.xhtml" to if (it % 4 == 0) chapter else picture }
        assertTrue(book(cover, *sections.toTypedArray()).isTextBook())
    }

    @Test
    fun `a book of pictures with an afterword is not text`() {
        val pages = (1..60).map { "$it.xhtml" to picture }
        assertFalse(book(cover, *pages.toTypedArray(), "afterword.xhtml" to chapter).isTextBook())
    }

    @Test
    fun `a book of pictures with a long bonus story is not text`() {
        val pages = (1..200).map { "$it.xhtml" to picture }
        val story = page("<p>${"x".repeat(12_000)}</p>")
        assertFalse(book(cover, *pages.toTypedArray(), "story.xhtml" to story).isTextBook())
    }

    @Test
    fun `a fixed layout book is not text`() {
        val current = """<meta property="rendition:layout">pre-paginated</meta>"""
        val legacy = """<meta name="fixed-layout" content="true"/>"""
        listOf(current, legacy).forEach { metadata ->
            assertFalse(book(cover, "one.xhtml" to chapter, metadata = metadata).isTextBook())
        }
        val reflowable = """<meta property="rendition:layout">reflowable</meta>"""
        assertTrue(book(cover, "one.xhtml" to chapter, metadata = reflowable).isTextBook())
    }

    @Test
    fun `titles, styles and scripts are not counted as text`() {
        val filler = "x".repeat(5_000)
        val page = "<html><head><title>$filler</title></head><body><style>$filler</style>" +
            "<script>$filler</script><img src=\"page.jpg\"/></body></html>"
        assertFalse(book(cover, "one.xhtml" to page).isTextBook())
    }

    @Test
    fun `an empty title element does not hide the body`() {
        val page = "<html><head><title/><script src=\"a.js\"/></head><body><p>${"文".repeat(500)}</p></body></html>"
        assertTrue(book(cover, "one.xhtml" to page).isTextBook())
    }

    @Test
    fun `malformed and missing sections are skipped`() {
        val sections = arrayOf(cover, "broken.xhtml" to "<html><body <p>&nope;", "one.xhtml" to chapter)
        assertTrue(book(*sections, missing = setOf("gone.xhtml")).isTextBook())
        assertFalse(book(cover, missing = setOf("gone.xhtml")).isTextBook())
    }

    @Test
    fun `only encrypted sections count as protected`() {
        val fonts = book(cover, "one.xhtml" to chapter, encrypted = "OEBPS/font.otf")
        assertFalse(fonts.hasEncryptedSections())
        assertTrue(fonts.isTextBook())

        val sections = book(cover, "a b.xhtml" to "\u0001\u0002", encrypted = "OEBPS/a%20b.xhtml")
        assertTrue(sections.hasEncryptedSections())
        assertTrue(sections.isTextBook())
    }

    @Test
    fun `sections keep their order and number, linear or not`() {
        val reader = book(cover, "notes.xhtml" to chapter, "a b.xhtml" to chapter, nonLinear = setOf("notes.xhtml"))
        assertEquals(
            listOf(
                EpubSection("OEBPS/cover.xhtml", XHTML, true),
                EpubSection("OEBPS/notes.xhtml", XHTML, false),
                EpubSection("OEBPS/a b.xhtml", XHTML, true),
            ),
            reader.sections,
        )
    }

    @Test
    fun `contents links keep their fragment and drop missing sections`() {
        val nav = page(
            """<nav epub:type="toc"><ol><li><a href="a%20b.xhtml#%E7%AB%A0">章</a></li>
            <li><a href="missing.xhtml">Missing</a></li></ol></nav>""",
        )
        val reader = book(cover, "a b.xhtml" to chapter, nav = nav)
        assertEquals(listOf(TocLink("章", "OEBPS/a b.xhtml", 0, "章")), reader.getTocLinks())
    }

    @Test
    fun `picture pages resolve against their own section`() {
        assertEquals(
            listOf("OEBPS/cover.jpg", "OEBPS/text/page.jpg"),
            book(cover, "text/a b.xhtml" to picture).getImagesFromPages(),
        )
    }

    @Test
    fun `an archive with backslash entry names is read`() {
        val reader = book(cover, "text/a b.xhtml" to picture, separator = "\\")
        assertEquals(listOf("OEBPS\\cover.jpg", "OEBPS\\text\\page.jpg"), reader.getImagesFromPages())
    }

    @Test
    fun `sections whose entry names match the link as written are found`() {
        val names = listOf("a%20b.xhtml", "part #1.xhtml", "why?.xhtml")
        names.forEach { name ->
            val reader = book(cover, name to picture, escape = false)
            assertEquals(listOf("OEBPS/cover.xhtml", "OEBPS/$name"), reader.sections.map { it.path })
            assertEquals(listOf("OEBPS/cover.jpg", "OEBPS/page.jpg"), reader.getImagesFromPages())
        }
    }

    @Test
    fun `the package decides the writing direction before the language does`() {
        fun isVertical(metadata: String, spine: String = "") =
            book("page.xhtml" to page("text"), metadata = metadata, spineAttributes = spine).isVertical()
        val japanese = "<dc:language>ja-JP</dc:language>"

        assertTrue(isVertical(japanese))
        assertFalse(isVertical("<dc:language>en</dc:language>"))
        assertFalse(isVertical(japanese, """page-progression-direction="ltr""""))
        assertTrue(isVertical("", """page-progression-direction="rtl""""))
        assertFalse(isVertical("<dc:language>he-IL</dc:language>", """page-progression-direction="rtl""""))
        assertFalse(
            isVertical(
                """<meta name="primary-writing-mode" content="horizontal-rl"/>""",
                """page-progression-direction="rtl"""",
            ),
        )
    }

    private fun page(body: String) = "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body>$body</body></html>"

    private fun book(
        vararg sections: Pair<String, String>,
        metadata: String = "",
        missing: Set<String> = emptySet(),
        nonLinear: Set<String> = emptySet(),
        encrypted: String? = null,
        nav: String? = null,
        separator: String = "/",
        escape: Boolean = true,
        spineAttributes: String = "",
    ): EpubReader {
        val hrefs = sections.map { it.first } + missing
        val items = hrefs.mapIndexed { i, name ->
            """<item id="s$i" href="${if (escape) name.replace(" ", "%20") else name}" media-type="$XHTML"/>"""
        }
        val references = hrefs.mapIndexed { i, name ->
            """<itemref idref="s$i"${if (name in nonLinear) " linear=\"no\"" else ""}/>"""
        }
        val files = buildMap {
            put("META-INF/container.xml", """<container><rootfile full-path="OEBPS/content.opf"/></container>""")
            put(
                "OEBPS/content.opf",
                "<package><metadata>$metadata</metadata><manifest>${items.joinToString("")}" +
                    """<item id="nav" href="nav.xhtml" media-type="$XHTML" properties="nav"/></manifest>""" +
                    "<spine $spineAttributes>${references.joinToString("")}</spine></package>",
            )
            nav?.let { put("OEBPS/nav.xhtml", it) }
            encrypted?.let {
                put(
                    "META-INF/encryption.xml",
                    "<encryption><enc:EncryptedData><enc:CipherData>" +
                        """<enc:CipherReference URI="$it"/></enc:CipherData></enc:EncryptedData></encryption>""",
                )
            }
            sections.forEach { (name, content) -> put("OEBPS/$name", content) }
        }
        val bytes = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                files.forEach { (name, content) ->
                    zip.putNextEntry(ZipEntry(name.replace("/", separator)))
                    zip.write(content.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        return EpubReader(
            ZipIndex.load(bytes.size.toLong()) { position, buffer, offset, length ->
                minOf(length.toLong(), bytes.size - position).toInt()
                    .also { System.arraycopy(bytes, position.toInt(), buffer, offset, it) }
            }!!,
        )
    }

    private companion object {
        const val XHTML = "application/xhtml+xml"
    }
}
