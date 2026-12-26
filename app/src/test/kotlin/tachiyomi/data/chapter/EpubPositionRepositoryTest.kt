package tachiyomi.data.chapter

import app.cash.sqldelight.db.QueryResult
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupEpubPosition
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import tachiyomi.data.Database
import tachiyomi.data.TestDatabase
import tachiyomi.data.manga.MangaMapper
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.model.EpubPosition
import tachiyomi.domain.manga.interactor.FetchInterval
import tachiyomi.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.repository.CustomMangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory

class EpubPositionRepositoryTest {
    private val database = TestDatabase()
    private val positions = EpubPositionRepositoryImpl(database.handler)
    private val chapters = ChapterRepositoryImpl(database.handler)
    private val position = EpubPosition("OEBPS/two.xhtml", 3, 0.25)
    private val other = EpubPosition("OEBPS/five.xhtml", 6, 0.5)

    @AfterEach
    fun close() = database.close()

    @Test
    fun `migration creates the same schema as a new database`() {
        val fresh = schema()
        database.driver.execute(null, "DROP TRIGGER epub_positions_clear_unread", 0)
        database.driver.execute(null, "DROP TABLE epub_positions", 0)
        Database.Schema.migrate(database.driver, 51, 52)
        assertEquals(fresh, schema())
    }

    @Test
    fun `progress is stored as a percentage that is never zero`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 0, read = false)

        assertEquals(position, positions.get(chapter.id))
        assertEquals(1L, chapter(chapter.id).lastPageRead)
        assertEquals(setOf(chapter.id), positions.subscribeChapterIds().first())
    }

    @Test
    fun `mark as unread clears the position`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 43, read = false)
        chapters.update(ChapterUpdate(id = chapter.id, read = false, lastPageRead = 0))

        assertNull(positions.get(chapter.id))
    }

    @Test
    fun `unrelated updates of an unread chapter keep the position`() = runBlocking {
        val chapter = addChapter()
        database.handler.await {
            epub_positionsQueries.upsert(chapter.id, position.sectionPath, position.sectionIndex.toLong(), position.fraction)
        }
        chapters.update(ChapterUpdate(id = chapter.id, name = "Renamed"))

        assertEquals(position, positions.get(chapter.id))
    }

    @Test
    fun `completed chapters keep their position`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 100, read = true)
        positions.save(chapter.id, other, percent = 60, read = true)

        assertEquals(other, positions.get(chapter.id))
        assertEquals(true, chapter(chapter.id).read)
    }

    @Test
    fun `the position follows a relinked chapter and leaves with a removed one`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 43, read = false)
        chapters.update(ChapterUpdate(id = chapter.id, url = "file:///new/01.epub"))
        assertEquals(position, positions.get(chapter.id))

        chapters.removeChaptersWithIds(listOf(chapter.id))
        assertEquals(emptySet<Long>(), positions.subscribeChapterIds().first())
    }

    @Test
    fun `saving the position of a removed chapter is ignored`() = runBlocking {
        val chapter = addChapter()
        chapters.removeChaptersWithIds(listOf(chapter.id))
        positions.save(chapter.id, position, percent = 43, read = false)

        assertNull(positions.get(chapter.id))
    }

    @Test
    fun `a merged entry lists the positions of its parts`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 43, read = false)
        assertEquals(setOf(chapter.id), positions.subscribeChapterIds(1).first())

        restore(null, url = "merged")
        assertEquals(emptySet<Long>(), positions.subscribeChapterIds(2).first())
        database.handler.await { mergedQueries.insert(false, true, 0, 0, false, 2, "merged", 1, MANGA_URL, 1) }
        assertEquals(setOf(chapter.id), positions.subscribeChapterIds(2).first())
    }

    @Test
    fun `restoring a new chapter brings its position`() = runBlocking {
        restore(backup(percent = 43, position))
        val restored = chapters.getChapterByMangaId(1).single()

        assertEquals(position, positions.get(restored.id))
        assertEquals(43L, restored.lastPageRead)
    }

    @Test
    fun `restoring over local progress uses the backup's position with the backup's progress`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 20, read = false)
        restore(backup(percent = 60, other))

        assertEquals(60L, chapter(chapter.id).lastPageRead)
        assertEquals(other, positions.get(chapter.id))
    }

    @Test
    fun `restoring keeps the local position when local progress is kept`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 100, read = true)
        restore(backup(percent = 60, other))
        assertEquals(position, positions.get(chapter.id))

        restore(backup(percent = 0, position = null))
        assertEquals(position, positions.get(chapter.id))
        assertEquals(100L, chapter(chapter.id).lastPageRead)
    }

    @Test
    fun `sync replaces progress and position with the remote ones`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 80, read = false)
        restore(backup(percent = 60, other), isSync = true)
        assertEquals(other, positions.get(chapter.id))

        restore(backup(percent = 0, position = null), isSync = true)
        assertNull(positions.get(chapter.id))
    }

    @Test
    fun `sync takes the remote position when the percentage is the same`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 60, read = false)
        restore(backup(percent = 60, position = null), isSync = true)
        assertEquals(position, positions.get(chapter.id))

        restore(backup(percent = 60, other), isSync = true)
        assertEquals(other, positions.get(chapter.id))
    }

    @Test
    fun `restoring keeps the local position when the percentage is the same`() = runBlocking {
        val chapter = addChapter()
        positions.save(chapter.id, position, percent = 60, read = false)
        restore(backup(percent = 60, other))
        assertEquals(position, positions.get(chapter.id))
    }

    @Test
    fun `backups keep the position and older backups have none`() {
        val decoded = ProtoBuf.decodeFromByteArray(
            BackupChapter.serializer(),
            ProtoBuf.encodeToByteArray(BackupChapter.serializer(), backup(percent = 43, position)),
        )
        assertEquals("OEBPS/two.xhtml", decoded.epubPosition?.sectionPath)
        assertEquals(3, decoded.epubPosition?.sectionIndex)
        assertEquals(0.25, decoded.epubPosition?.fraction)

        val without = ProtoBuf.encodeToByteArray(BackupChapter.serializer(), backup(percent = 43, position = null))
        assertNull(ProtoBuf.decodeFromByteArray(BackupChapter.serializer(), without).epubPosition)
    }

    private fun schema(): Set<String> = database.driver.executeQuery(
        null,
        "SELECT type || ' ' || name || ' ' || coalesce(sql, '') FROM sqlite_master",
        { cursor ->
            val result = mutableSetOf<String>()
            while (cursor.next().value) result += cursor.getString(0)!!.replace(Regex("\\s+"), " ")
            QueryResult.Value(result)
        },
        0,
    ).value

    private suspend fun addChapter(): Chapter {
        restore(null)
        return chapters.addAll(listOf(Chapter.create().copy(mangaId = 1, url = CHAPTER_URL, name = "01"))).single()
    }

    private suspend fun chapter(id: Long) = chapters.getChapterById(id)!!

    private fun backup(percent: Long, position: EpubPosition?) = BackupChapter(
        url = CHAPTER_URL,
        name = "01",
        lastPageRead = percent,
        epubPosition = position?.let { BackupEpubPosition(it.sectionPath, it.sectionIndex, it.fraction) },
    )

    private suspend fun restore(chapter: BackupChapter?, isSync: Boolean = false, url: String = MANGA_URL) {
        val findManga = mockk<GetMangaByUrlAndSourceId>()
        coEvery { findManga.await(any(), any()) } coAnswers {
            database.handler.awaitOneOrNull {
                mangasQueries.getMangaByUrlAndSource(firstArg(), secondArg(), MangaMapper::mapManga)
            }
        }
        val fetchInterval = mockk<FetchInterval>()
        every { fetchInterval.getWindow(any()) } returns (0L to 0L)
        MangaRestorer(
            isSync = isSync,
            handler = database.handler,
            getCategories = mockk { coEvery { await() } returns emptyList() },
            getMangaByUrlAndSourceId = findManga,
            getChaptersByMangaId = GetChaptersByMangaId(chapters),
            updateManga = mockk(relaxed = true),
            getTracks = mockk { coEvery { await(any<Long>()) } returns emptyList() },
            insertTrack = mockk(),
            fetchInterval = fetchInterval,
            setCustomMangaInfo = mockk(relaxed = true),
            insertFlatMetadata = mockk(),
            getFlatMetadataById = mockk(),
        ).restore(
            BackupManga(source = 1, url = url, title = "Book", chapters = listOfNotNull(chapter)),
            emptyList(),
        )
    }

    companion object {
        private const val MANGA_URL = "file:///book"
        private const val CHAPTER_URL = "$MANGA_URL/01.epub"

        @JvmStatic
        @BeforeAll
        fun registerCustomInfo() {
            val customInfo = mockk<CustomMangaRepository>()
            every { customInfo.get(any()) } returns null
            Injekt.addSingletonFactory { GetCustomMangaInfo(customInfo) }
        }
    }
}
