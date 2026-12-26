package eu.kanade.tachiyomi.ui.reader.epub

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import chimahon.novel.data.epub.NativeEpubBook
import chimahon.novel.ui.reader.ReaderTarget
import com.canopus.chimareader.data.MangaStatsStorage
import com.hippo.unifile.UniFile
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.ui.reader.epub.EpubReaderViewModel.Event
import eu.kanade.tachiyomi.ui.reader.isTextEpub
import eu.kanade.tachiyomi.ui.reader.setting.EpubReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mihon.core.archive.EpubSection
import mihon.core.archive.TocLink
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.EpubPosition
import tachiyomi.domain.chapter.repository.EpubPositionRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.io.LocalSourceFileSystem
import java.io.File

class EpubReaderViewModelTest {
    private val manga = Manga.create().copy(id = 1, url = "Series")
    private val chapters = listOf("novel 1.epub", "novel 2.epub", "manga 3.cbz").mapIndexed { index, name ->
        Chapter.create().copy(id = index + 1L, mangaId = 1, url = "Series/$name", chapterNumber = index + 1.0)
    }
    private val books = List(2) { index ->
        mockk<NativeEpubBook>(relaxed = true) {
            every { sections } returns listOf(
                EpubSection("one.xhtml", XHTML, isLinear = true),
                EpubSection("two.xhtml", XHTML, isLinear = true),
                EpubSection("notes.xhtml", XHTML, isLinear = false),
            )
            every { characterCount(any()) } returns 100 * (index + 1)
            every { isVertical } returns true
        }
    }
    private val positions = mockk<EpubPositionRepository>(relaxed = true) {
        coEvery { this@mockk.get(any()) } returns null
    }
    private var now = 0L

    @TempDir
    lateinit var files: File
    private val incognito = mockk<GetIncognitoState> { every { await(any()) } returns false }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        mockkObject(NativeEpubBook.Companion, MangaStatsStorage)
        every { MangaStatsStorage.addStats(any(), any(), any(), any(), any()) } just runs
        mockkStatic("eu.kanade.tachiyomi.ui.reader.ReaderChaptersKt")
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } answers { now }
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    private val missing = mutableSetOf<Long>()

    private fun viewModel(savedState: SavedStateHandle = SavedStateHandle()): EpubReaderViewModel {
        val preferences = InMemoryPreferenceStore()
        val chapterFiles = chapters.map { mockk<UniFile>() }
        val fileSystem = mockk<LocalSourceFileSystem>()
        chapters.forEachIndexed { index, chapter ->
            every { fileSystem.getChapterFile(manga.url, chapter.url) } answers {
                chapterFiles[index].takeUnless { chapter.id in missing }
            }
            every { fileSystem.isTextEpub(any(), any(), chapter.url) } returns chapter.url.endsWith(".epub")
        }
        books.forEachIndexed { index, book -> every { NativeEpubBook.open(any(), chapterFiles[index]) } returns book }
        return EpubReaderViewModel(
            savedState = savedState,
            application = mockk<Application> { every { filesDir } returns files },
            fileSystem = fileSystem,
            readerPreferences = ReaderPreferences(preferences),
            epubPreferences = EpubReaderPreferences(preferences),
            imageSaver = mockk(),
            syncPreferences = SyncPreferences(preferences),
            libraryPreferences = LibraryPreferences(preferences),
            trackPreferences = TrackPreferences(preferences),
            getManga = mockk<GetManga> { coEvery { await(1) } returns manga },
            getChapter = mockk<GetChapter> {
                coEvery { await(any<Long>()) } answers { chapters.first { it.id == firstArg() } }
            },
            getChaptersByMangaId = mockk<GetChaptersByMangaId> {
                coEvery { await(1, any()) } returns chapters
            },
            updateChapter = mockk(relaxed = true),
            trackChapter = mockk(relaxed = true),
            positions = positions,
            getIncognitoState = incognito,
            upsertHistory = mockk(relaxed = true),
            historyRepository = mockk(relaxed = true),
        )
    }

    private suspend fun EpubReaderViewModel.await(condition: (EpubReaderViewModel.State) -> Boolean) =
        withTimeout(5_000) { state.first(condition) }

    private suspend fun EpubReaderViewModel.openAndAwait(chapterId: Long) {
        open(1, chapterId)
        await { it.chapter?.id == chapterId && it.length != null }
    }

    private fun EpubReaderViewModel.readToEnd() {
        onPositionChanged(section = 0, fraction = 1.0, page = 1, pageCount = 2, atEnd = true)
        nextSection()
        onPositionChanged(section = 1, fraction = 1.0, page = 1, pageCount = 2, atEnd = true)
    }

    @Test
    fun `the page after the last linear section opens the next novel`() = runBlocking<Unit> {
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        viewModel.readToEnd()
        viewModel.nextSection()
        val state = viewModel.await { it.chapter?.id == 2L }

        state.target?.section shouldBe 0
        coVerify(timeout = 5_000) { positions.save(1, EpubPosition("two.xhtml", 1, 1.0), 100, read = true) }
        verify(timeout = 5_000) { books[0].close() }
    }

    @Test
    fun `the next manga chapter is handed to the manga reader`() = runBlocking<Unit> {
        val viewModel = viewModel()
        viewModel.openAndAwait(2)
        viewModel.openNextChapter()

        withTimeout(5_000) { viewModel.events.first() } shouldBe Event.OpenManga(mangaId = 1, chapterId = 3)
        viewModel.state.value.chapter?.id shouldBe 2L
    }

    @Test
    fun `there is no chapter before the first one`() = runBlocking<Unit> {
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        viewModel.openPreviousChapter()

        withTimeout(5_000) { viewModel.events.first() } shouldBe Event.NoAdjacentChapter(-1)
    }

    @Test
    fun `paging back from the end leaves the book unread`() = runBlocking<Unit> {
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        viewModel.readToEnd()
        viewModel.onPositionChanged(section = 1, fraction = 0.5, page = 0, pageCount = 2, atEnd = false)
        viewModel.onPageTurned()

        coVerify(timeout = 5_000) { positions.save(1, EpubPosition("two.xhtml", 1, 0.5), 75, read = false) }
    }

    @Test
    fun `a new layout of the last page keeps the book read`() = runBlocking<Unit> {
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        viewModel.readToEnd()
        viewModel.onPositionChanged(section = 1, fraction = 0.5, page = 1, pageCount = 3, atEnd = false)
        viewModel.onPause()

        coVerify(timeout = 5_000) { positions.save(1, EpubPosition("two.xhtml", 1, 0.5), 75, read = true) }
    }

    @Test
    fun `a note after the last section does not finish the book`() = runBlocking<Unit> {
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        viewModel.jumpTo(ReaderTarget(section = 2))
        viewModel.onPositionChanged(section = 2, fraction = 0.0, page = 0, pageCount = 1, atEnd = true)

        viewModel.state.value.place?.isBookEnd shouldBe false
        coVerify(exactly = 0) { positions.save(any(), any(), any(), any()) }
    }

    @Test
    fun `a next novel that cannot be read leaves the current one open`() = runBlocking<Unit> {
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        every { NativeEpubBook.open(any(), any()) } throws RuntimeException("damaged")
        viewModel.openNextChapter()

        withTimeout(5_000) { viewModel.events.first() } shouldBe Event.OpenFailed("damaged")
        viewModel.state.value.chapter?.id shouldBe 1L
    }

    @Test
    fun `a next chapter whose file is gone leaves the current one open`() = runBlocking<Unit> {
        missing += 3
        val viewModel = viewModel()
        viewModel.openAndAwait(2)
        viewModel.openNextChapter()

        withTimeout(5_000) { viewModel.events.first() }.shouldBeInstanceOf<Event.OpenFailed>()
        viewModel.state.value.chapter?.id shouldBe 2L
    }

    @Test
    fun `reading resumes at the saved section even when its number changed`() = runBlocking<Unit> {
        coEvery { positions.get(1) } returns EpubPosition("two.xhtml", 0, 0.25)
        val viewModel = viewModel()
        viewModel.openAndAwait(1)

        viewModel.state.value.target?.section shouldBe 1
        viewModel.state.value.target?.progress shouldBe 0.25
    }

    @Test
    fun `the reader returns to its place after the process is killed`() = runBlocking<Unit> {
        val savedState = SavedStateHandle()
        viewModel(savedState).apply {
            openAndAwait(1)
            nextSection()
            onPositionChanged(section = 1, fraction = 0.5, page = 1, pageCount = 3, atEnd = false)
        }
        val viewModel = viewModel(savedState)
        viewModel.openAndAwait(1)

        viewModel.state.value.target?.section shouldBe 1
        viewModel.state.value.target?.progress shouldBe 0.5
    }

    private fun EpubReaderViewModel.readForASecond() {
        onResume()
        onPositionChanged(section = 0, fraction = 0.0, page = 0, pageCount = 2, atEnd = false)
        now += 1_000
        onPositionChanged(section = 0, fraction = 0.5, page = 1, pageCount = 2, atEnd = true)
        onPageTurned()
        onPause()
    }

    @Test
    fun `characters read are recorded under the manga`() = runBlocking<Unit> {
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        viewModel.readForASecond()

        verify(timeout = 5_000) { MangaStatsStorage.addStats(any(), 50, 1_000, 1, any()) }
    }

    @Test
    fun `incognito mode keeps nothing`() = runBlocking<Unit> {
        every { incognito.await(any()) } returns true
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        viewModel.readForASecond()

        coVerify(exactly = 0) { positions.save(any(), any(), any(), any()) }
        verify(exactly = 0) { MangaStatsStorage.addStats(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `the contents show the last heading on the page as current`() = runBlocking<Unit> {
        every { books[0].contents } returns listOf(
            TocLink("Start", "one.xhtml", level = 0),
            TocLink("Middle", "one.xhtml", level = 1, fragment = "middle"),
            TocLink("Gone", "gone.xhtml", level = 0),
            TocLink("Two", "two.xhtml", level = 0),
        )
        every { books[0].fragmentPositions(0, setOf("middle")) } returns mapOf("middle" to 0.5)
        val viewModel = viewModel()
        viewModel.openAndAwait(1)
        viewModel.await { it.contents.isNotEmpty() }.contents.map { it.title to it.fraction } shouldBe
            listOf("Start" to 0.0, "Middle" to 0.5, "Two" to 0.0)

        fun currentAt(section: Int, fraction: Double): String {
            if (viewModel.state.value.target?.section != section) viewModel.jumpTo(ReaderTarget(section))
            viewModel.onPositionChanged(section, fraction, page = 0, pageCount = 10, atEnd = false)
            return viewModel.state.value.run { contents[currentContentsEntry].title }
        }
        currentAt(section = 0, fraction = 0.3) shouldBe "Start"
        currentAt(section = 0, fraction = 0.45) shouldBe "Middle"
        currentAt(section = 1, fraction = 0.0) shouldBe "Two"
    }

    private companion object {
        const val XHTML = "application/xhtml+xml"
    }
}
