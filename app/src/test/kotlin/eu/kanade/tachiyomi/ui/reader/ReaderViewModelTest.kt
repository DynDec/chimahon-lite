package eu.kanade.tachiyomi.ui.reader

import androidx.lifecycle.SavedStateHandle
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.io.LocalSourceFileSystem

class ReaderViewModelTest {
    private val novel = Chapter.create().copy(id = 2, mangaId = 1, url = "Series/novel.epub")
    private val sourceManager = mockk<SourceManager>(relaxed = true)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        mockkStatic("eu.kanade.tachiyomi.ui.reader.ReaderChaptersKt")
        mockkStatic("android.os.SystemClock")
        every { android.os.SystemClock.elapsedRealtime() } returns 0
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    private fun viewModel(): ReaderViewModel {
        val fileSystem = mockk<LocalSourceFileSystem> {
            every { isTextEpub(any(), any(), novel.url) } returns true
        }
        return ReaderViewModel(
            savedState = SavedStateHandle(),
            sourceManager = sourceManager,
            downloadManager = mockk(),
            downloadProvider = mockk(),
            tempFileManager = mockk(),
            imageSaver = mockk(),
            readerPreferences = ReaderPreferences(InMemoryPreferenceStore()),
            basePreferences = mockk(),
            downloadPreferences = DownloadPreferences(InMemoryPreferenceStore()),
            trackPreferences = mockk(),
            trackChapter = mockk(),
            getManga = mockk<GetManga> { coEvery { await(1) } returns Manga.create().copy(id = 1) },
            getChaptersByMangaId = mockk(),
            getChapter = mockk<GetChapter> { coEvery { await(2L) } returns novel },
            getNextChapters = mockk(),
            upsertHistory = mockk(),
            historyRepository = mockk(),
            updateChapter = mockk(),
            setMangaViewerFlags = mockk(),
            getIncognitoState = mockk(),
            libraryPreferences = mockk(),
            syncPreferences = mockk(),
            uiPreferences = mockk(),
            getFlatMetadataById = mockk(),
            getMergedMangaById = mockk(),
            getMergedReferencesById = mockk(),
            getMergedChaptersByMangaId = mockk(),
            ocrCacheManager = mockk(),
            dictionaryPreferences = mockk(),
            localFileSystem = fileSystem,
            application = mockk(),
            pageBookmarkRepository = mockk(),
            networkClient = mockk(),
        )
    }

    @Test
    fun `a novel is handed to the EPUB reader before anything is loaded`() = runBlocking<Unit> {
        val viewModel = viewModel()
        val event = async(Dispatchers.Default) { withTimeout(5_000) { viewModel.eventFlow.first() } }

        viewModel.init(mangaId = 1, initialChapterId = 2, page = null).isSuccess shouldBe true
        event.await() shouldBe ReaderViewModel.Event.OpenTextEpub(ReaderChapter(novel))
        viewModel.manga shouldBe null
        coVerify(exactly = 0) { sourceManager.getOrStub(any()) }
    }
}
