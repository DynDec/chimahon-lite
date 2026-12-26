package eu.kanade.tachiyomi.data.cache

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.image.LocalCoverManager
import java.io.File
import java.io.IOException

class MangaCoverReaderTest {
    @TempDir
    lateinit var directory: File

    private val manager = mockk<LocalCoverManager>()
    private val cache = mockk<CoverCache>()
    private val reference = "chimahon-cover://archive?file=content%3A%2F%2Fbook.epub&entry=cover.jpg&v=2"
    private val image = byteArrayOf(1, 2, 3)
    private lateinit var custom: File

    @BeforeEach
    fun setup() {
        custom = File(directory, "custom")
        every { cache.getCustomCoverFile(5) } returns custom
        every { cache.getCoverFile(any()) } returns null
    }

    @Test
    fun `covers inside a book are read through the cover manager`() = runTest {
        every { manager.read(reference) } returns image

        assertArrayEquals(image, read(reference))
    }

    @Test
    fun `a custom cover wins over the one inside the book`() = runTest {
        custom.writeBytes(image)

        assertArrayEquals(image, read(reference))
        verify(exactly = 0) { manager.read(any()) }
    }

    @Test
    fun `cover files are read directly`() = runTest {
        val cover = File(directory, "cover.jpg").apply { writeBytes(image) }

        assertArrayEquals(image, read(cover.path))
    }

    @Test
    fun `unreadable and missing covers give nothing`() = runTest {
        every { manager.read(reference) } throws IOException("broken archive")

        assertNull(read(reference))
        assertNull(read(null))
        assertNull(read(File(directory, "missing.jpg").path))
    }

    private suspend fun read(url: String?) = MangaCoverReader(manager, cache, mockk())
        .read(Manga.create().copy(id = 5, ogThumbnailUrl = url))
}
