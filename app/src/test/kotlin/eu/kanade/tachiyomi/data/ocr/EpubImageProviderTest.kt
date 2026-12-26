package eu.kanade.tachiyomi.data.ocr

import eu.kanade.tachiyomi.ui.reader.loader.EpubPageLoader
import kotlinx.coroutines.runBlocking
import mihon.core.archive.ArchiveFile
import mihon.core.archive.EpubReader
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EpubImageProviderTest {
    private var closed = false

    @Test
    fun `the queue scans the pages the reader shows, in the same order`() = runBlocking {
        val provider = EpubImageProvider(reader())
        val pages = EpubPageLoader(reader()).getPages()

        assertEquals(3, provider.pageCount)
        assertEquals(pages.size, provider.pageCount)
        pages.forEachIndexed { index, page ->
            assertArrayEquals(page.stream!!().readBytes(), provider.getPageBytes(index))
        }
        assertEquals(listOf("b", "c", "a"), pages.indices.map { provider.getPageBytes(it)!!.decodeToString() })
        assertNull(provider.getPageBytes(3))
        provider.close()
        assertTrue(closed)
    }

    @Test
    fun `a book with a missing section is closed when it cannot be scanned`() {
        assertThrows(NullPointerException::class.java) { EpubImageProvider(reader(missing = "a.xhtml")) }
        assertTrue(closed)
    }

    private fun reader(missing: String? = null): EpubReader {
        val sections = mapOf(
            "z.xhtml" to "<img src=\"2.jpg\"/>",
            "a.xhtml" to "<img src=\"3.jpg\"/><img src=\"1.jpg\"/>",
        )
        val entries = mapOf(
            "META-INF/container.xml" to "<container><rootfile full-path=\"content.opf\"/></container>",
            "content.opf" to "<package><manifest>" +
                sections.keys.joinToString("") { "<item id=\"$it\" href=\"$it\" media-type=\"application/xhtml+xml\"/>" } +
                "</manifest><spine>" + sections.keys.joinToString("") { "<itemref idref=\"$it\"/>" } + "</spine></package>",
            "1.jpg" to "a",
            "2.jpg" to "b",
            "3.jpg" to "c",
        ) + (sections - setOfNotNull(missing)).mapValues { "<html><body>${it.value}</body></html>" }
        return EpubReader(
            object : ArchiveFile {
                override fun getInputStream(entryName: String) = entries[entryName]?.byteInputStream()
                override fun close() {
                    closed = true
                }
            },
        )
    }
}
