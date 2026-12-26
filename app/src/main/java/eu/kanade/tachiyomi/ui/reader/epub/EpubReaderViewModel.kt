package eu.kanade.tachiyomi.ui.reader.epub

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import chimahon.novel.data.epub.NativeEpubBook
import chimahon.novel.ui.reader.ReaderSettings
import chimahon.novel.ui.reader.ReaderTarget
import com.canopus.chimareader.data.MangaStatsStorage
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.saver.ImageSaver
import eu.kanade.tachiyomi.data.saver.Location
import eu.kanade.tachiyomi.data.sync.SyncDataJob
import eu.kanade.tachiyomi.data.sync.models.SyncTriggerOptions
import eu.kanade.tachiyomi.ui.reader.ReadingTimer
import eu.kanade.tachiyomi.ui.reader.epub.ReadingCounter.Reading
import eu.kanade.tachiyomi.ui.reader.forReader
import eu.kanade.tachiyomi.ui.reader.isTextEpub
import eu.kanade.tachiyomi.ui.reader.setting.EpubReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.unreadCopiesOf
import eu.kanade.tachiyomi.util.lang.byteSize
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.DiskUtil.MAX_FILE_NAME_BYTES
import eu.kanade.tachiyomi.util.storage.cacheImageDir
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.model.EpubPosition
import tachiyomi.domain.chapter.repository.EpubPositionRepository
import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.io.LocalSourceFileSystem
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.FileNotFoundException
import eu.kanade.tachiyomi.data.saver.Image as SavedImage

class EpubReaderViewModel @JvmOverloads constructor(
    private val savedState: SavedStateHandle,
    private val application: Application = Injekt.get(),
    private val fileSystem: LocalSourceFileSystem = Injekt.get(),
    private val readerPreferences: ReaderPreferences = Injekt.get(),
    private val epubPreferences: EpubReaderPreferences = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    private val trackPreferences: TrackPreferences = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val getChapter: GetChapter = Injekt.get(),
    private val getChaptersByMangaId: GetChaptersByMangaId = Injekt.get(),
    private val updateChapter: UpdateChapter = Injekt.get(),
    private val trackChapter: TrackChapter = Injekt.get(),
    private val positions: EpubPositionRepository = Injekt.get(),
    private val getIncognitoState: GetIncognitoState = Injekt.get(),
    private val imageSaver: ImageSaver = Injekt.get(),
    private val syncPreferences: SyncPreferences = Injekt.get(),
    upsertHistory: UpsertHistory = Injekt.get(),
    historyRepository: HistoryRepository = Injekt.get(),
) : ViewModel() {

    data class State(
        val manga: Manga? = null,
        val chapter: Chapter? = null,
        val book: NativeEpubBook? = null,
        val length: BookLength? = null,
        val contents: List<ContentsEntry> = emptyList(),
        val target: ReaderTarget? = null,
        val place: Place? = null,
        val settings: ReaderSettings = ReaderSettings(),
        val isMenuVisible: Boolean = false,
        val dialog: Dialog? = null,
        val image: Image? = null,
        val hasNextChapter: Boolean = false,
        val hasPreviousChapter: Boolean = false,
    ) {
        val percent: Int?
            get() = when {
                place == null -> null
                place.isBookEnd -> 100
                else -> length?.percentBefore(place.section, place.fraction)
            }

        val currentContentsEntry: Int
            get() {
                val place = place ?: return -1
                val pageEnd = place.fraction + 1.0 / place.pageCount
                return contents.indexOfLast {
                    it.section < place.section || (it.section == place.section && it.fraction < pageEnd)
                }
            }
    }

    data class Place(
        val section: Int,
        val fraction: Double,
        val page: Int,
        val pageCount: Int,
        val isBookEnd: Boolean,
    )

    data class ContentsEntry(
        val title: String,
        val level: Int,
        val section: Int,
        val fragment: String?,
        val fraction: Double,
    )

    class Image(val path: String, val bytes: ByteArray)

    enum class Dialog { CONTENTS, SEARCH, SETTINGS }

    sealed interface Event {
        data class CopyImage(val uri: Uri) : Event
        data object ImageSaved : Event
        data class OpenManga(val mangaId: Long, val chapterId: Long) : Event
        data class NoAdjacentChapter(val step: Int) : Event
        data class OpenFailed(val message: String?) : Event
    }

    private val mutableState = MutableStateFlow(State(settings = epubPreferences.settings(application, true)))
    val state = mutableState.asStateFlow()

    private val readingTimer = ReadingTimer(upsertHistory, historyRepository)
    private val counter = ReadingCounter(SystemClock::elapsedRealtime)
    private val saveMutex = Mutex()
    private var chapters = emptyList<Chapter>()
    private var completedNow = false
    private val isRead: Boolean
        get() = completedNow || state.value.chapter?.read == true
    private var isIncognito = false
    private var opening: Job? = null
    private var measuring: Job? = null
    private var place: Place? = null
    private var unsavedReading = Reading(0, 0)
    private val charactersRead: Int?
        get() = place?.let { state.value.length?.charactersBefore(it.section, it.fraction) }
    private val eventChannel = Channel<Event>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    init {
        epubPreferences.changes()
            .onEach {
                mutableState.update {
                    it.copy(settings = epubPreferences.settings(application, it.book?.isVertical ?: true))
                }
            }
            .launchIn(viewModelScope)
    }

    fun open(mangaId: Long, chapterId: Long) {
        if (opening != null) return
        opening = viewModelScope.launchIO {
            try {
                val manga = getManga.await(mangaId) ?: throw FileNotFoundException("$mangaId")
                isIncognito = getIncognitoState.await(manga.source)
                val openedId = savedState[CHAPTER_ID] ?: chapterId
                val allChapters = getChaptersByMangaId.await(manga.id, applyFilter = true)
                val chapter = allChapters.first { it.id == openedId }
                chapters = allChapters.forReader(manga, chapter, readerPreferences)
                open(manga, chapter, savedPosition())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                eventChannel.send(Event.OpenFailed(e.message))
            }
        }
    }

    private suspend fun open(manga: Manga, chapter: Chapter, restored: EpubPosition?) {
        val file = fileSystem.getChapterFile(manga.url, chapter.url) ?: throw FileNotFoundException(chapter.name)
        val book = NativeEpubBook.open(application, file)
        var unusedBook: NativeEpubBook? = book
        try {
            val current = getChapter.await(chapter.id) ?: chapter
            val isFinished = current.read && current.lastPageRead >= 100
            val position = restored ?: saveMutex.withLock { positions.get(chapter.id) }.takeUnless { isFinished }
            withUIContext { unusedBook = show(manga, current, book, position) }
            if (!isIncognito && current.lastPageRead == 0L) syncIf { it.syncOnChapterOpen }
        } finally {
            unusedBook?.close()
        }
    }

    private fun show(
        manga: Manga,
        chapter: Chapter,
        book: NativeEpubBook,
        position: EpubPosition?,
    ): NativeEpubBook? {
        val previousBook = state.value.book
        if (previousBook != null) {
            onPause()
            onResume()
        }
        completedNow = false
        place = null
        counter.reset()
        savedState[CHAPTER_ID] = chapter.id
        savedState.remove<String>(SECTION_PATH)
        val index = chapters.indexOfFirst { it.id == chapter.id }
        val section = position?.let { book.sectionOf(it) }
            ?: book.sections.indexOfFirst { it.isLinear }.coerceAtLeast(0)
        mutableState.update {
            it.copy(
                manga = manga,
                chapter = chapter,
                book = book,
                length = null,
                contents = emptyList(),
                image = null,
                target = ReaderTarget(section, position?.fraction ?: 0.0, id = nextTargetId(it)),
                place = null,
                settings = epubPreferences.settings(application, book.isVertical),
                hasNextChapter = index < chapters.lastIndex,
                hasPreviousChapter = index > 0,
            )
        }
        measure(book)
        return previousBook
    }

    private fun measure(book: NativeEpubBook) {
        measuring?.cancel()
        measuring = viewModelScope.launchIO {
            val contents = book.contentsEntries()
            withUIContext { mutableState.update { it.copy(contents = contents) } }
            val length = BookLength(
                book.sections.mapIndexed { index, section ->
                    ensureActive()
                    if (section.isLinear) book.characterCount(index) else 0
                },
            )
            withUIContext {
                mutableState.update { it.copy(length = length, place = place) }
                if (place?.section == state.value.target?.section) counter.startAt(charactersRead)
            }
        }
    }

    private fun NativeEpubBook.contentsEntries(): List<ContentsEntry> {
        val linked = contents.mapNotNull { link ->
            sections.indexOfFirst { it.path == link.href }.takeIf { it >= 0 }?.let { it to link }
        }
        val positions = linked.groupBy({ it.first }, { it.second.fragment }).mapValues { (section, fragments) ->
            fragments.filterNotNull().toSet().takeIf { it.isNotEmpty() }?.let { fragmentPositions(section, it) }
        }
        return linked.map { (section, link) ->
            ContentsEntry(link.title, link.level, section, link.fragment, positions[section]?.get(link.fragment) ?: 0.0)
        }
    }

    private fun NativeEpubBook.sectionOf(position: EpubPosition): Int? =
        position.sectionIndex.takeIf { sections.getOrNull(it)?.path == position.sectionPath }
            ?: sections.indexOfFirst { it.path == position.sectionPath }.takeIf { it >= 0 }
            ?: position.sectionIndex.takeIf { it in sections.indices }

    private fun savedPosition(): EpubPosition? = savedState.get<String>(SECTION_PATH)?.let {
        EpubPosition(it, savedState[SECTION_INDEX] ?: 0, savedState[FRACTION] ?: 0.0)
    }

    fun onViewCreated() {
        val place = place ?: return
        show(ReaderTarget(place.section, place.fraction))
    }

    fun onPositionChanged(section: Int, fraction: Double, page: Int, pageCount: Int, atEnd: Boolean) {
        val current = state.value
        val book = current.book ?: return
        if (current.target?.section != section) return
        val isFinished = atEnd && book.sections[section].isLinear && book.nextSection(section) == null
        moveTo(Place(section, fraction, page, pageCount, isFinished))
        savedState[SECTION_PATH] = book.sections[section].path
        savedState[SECTION_INDEX] = section
        savedState[FRACTION] = fraction
        counter.startAt(charactersRead)
        if (isFinished && !isRead) complete()
    }

    private fun moveTo(newPlace: Place) {
        place = newPlace
        val current = state.value
        val moved = current.copy(place = newPlace)
        if (current.place?.copy(fraction = newPlace.fraction) != newPlace || current.percent != moved.percent) {
            mutableState.update { it.copy(place = newPlace) }
        }
    }

    fun onPageTurned() {
        hideMenu()
        if (place?.isBookEnd == false) completedNow = false
        recordReading(charactersRead)
        savePosition()
    }

    private fun recordReading(position: Int?) {
        counter.readTo(position)?.let { unsavedReading += it }
    }

    private fun saveReading() {
        val reading = unsavedReading
        unsavedReading = Reading(0, 0)
        val mangaId = state.value.manga?.id ?: return
        if (isIncognito) return
        viewModelScope.launchNonCancellable {
            MangaStatsStorage.addStats(application, reading.characters, reading.time, mangaId)
        }
    }

    fun nextSection() {
        val current = state.value
        val book = current.book ?: return
        val section = current.target?.section ?: return
        recordReading(current.length?.charactersBefore(section, 1.0))
        val next = book.nextSection(section)
        if (next != null) turnTo(ReaderTarget(next)) else openNextChapter()
    }

    fun previousSection() {
        val current = state.value
        val book = current.book ?: return
        val section = current.target?.section ?: return
        val previous = (section - 1 downTo 0).firstOrNull { book.sections[it].isLinear } ?: return
        recordReading(charactersRead)
        turnTo(ReaderTarget(previous, progress = 1.0))
    }

    fun openNextChapter() = openAdjacentChapter(1)

    fun openPreviousChapter() = openAdjacentChapter(-1)

    private fun openAdjacentChapter(step: Int) {
        val current = state.value
        val manga = current.manga ?: return
        val chapter = current.chapter ?: return
        if (opening?.isActive == true) return
        val adjacent = chapters.getOrNull(chapters.indexOfFirst { it.id == chapter.id } + step)
        if (adjacent == null) {
            eventChannel.trySend(Event.NoAdjacentChapter(step))
            return
        }
        opening = viewModelScope.launchIO {
            try {
                val isMissing = fileSystem.getChapterFile(manga.url, adjacent.url) == null
                if (isMissing || fileSystem.isTextEpub(application, manga, adjacent.url)) {
                    open(manga, adjacent, restored = null)
                } else {
                    eventChannel.send(Event.OpenManga(manga.id, adjacent.id))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                eventChannel.send(Event.OpenFailed(e.message))
            }
        }
    }

    private fun turnTo(target: ReaderTarget) {
        hideMenu()
        completedNow = false
        show(target)
    }

    fun jumpTo(target: ReaderTarget) {
        recordReading(charactersRead)
        counter.reset()
        completedNow = false
        show(target)
    }

    fun seek(percent: Int) {
        val (section, fraction) = state.value.length?.locate(percent) ?: return
        jumpTo(ReaderTarget(section, fraction))
        moveTo(Place(section, fraction, page = 0, pageCount = 1, isBookEnd = false))
    }

    fun openLink(href: String) {
        val current = state.value
        val book = current.book ?: return
        val section = current.target?.section ?: return
        val fragment = href.substringAfter('#', "").takeIf { it.isNotEmpty() }?.let(Uri::decode)
        val path = book.resolve(book.sections[section].path, href)
        val linked = if (path == null) section else book.sections.indexOfFirst { it.path == path }
        if (linked >= 0 && (path != null || href.startsWith('#'))) jumpTo(ReaderTarget(linked, fragment = fragment))
    }

    private fun show(target: ReaderTarget) {
        mutableState.update { it.copy(target = target.copy(id = nextTargetId(it))) }
    }

    private fun nextTargetId(state: State): Int = (state.target?.id ?: 0) + 1

    private fun NativeEpubBook.nextSection(section: Int): Int? =
        (section + 1..sections.lastIndex).firstOrNull { sections[it].isLinear }

    fun showDialog(dialog: Dialog?) {
        mutableState.update { it.copy(dialog = dialog, isMenuVisible = it.isMenuVisible && dialog == null) }
    }

    fun openImage(path: String) {
        val book = state.value.book ?: return
        viewModelScope.launchIO {
            val bytes = book.readBytes(path) ?: return@launchIO
            mutableState.update { if (it.book === book) it.copy(image = Image(path, bytes)) else it }
        }
    }

    fun closeImage() {
        mutableState.update { it.copy(image = null) }
    }

    fun copyImage() = storeImage(Location.Cache) { Event.CopyImage(it) }

    fun saveImage() {
        val title = state.value.manga?.title?.takeIf { readerPreferences.folderPerManga().get() }
        storeImage(Location.Pictures.create(title?.let(DiskUtil::buildValidFilename).orEmpty())) { Event.ImageSaved }
    }

    private fun storeImage(location: Location, onStored: (Uri) -> Event) {
        val current = state.value
        val image = current.image ?: return
        val title = "${current.manga?.title} - ${current.chapter?.name}"
        val suffix = " - ${image.path.substringAfterLast('/').substringBeforeLast('.')}"
        viewModelScope.launchNonCancellable {
            try {
                val name = DiskUtil.buildValidFilename(title, MAX_FILE_NAME_BYTES - suffix.byteSize()) + suffix
                if (location == Location.Cache) application.cacheImageDir.deleteRecursively()
                val uri = imageSaver.save(SavedImage.Page(image.bytes::inputStream, name, location))
                eventChannel.send(onStored(uri))
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
            }
        }
    }

    fun showMenu(visible: Boolean) {
        mutableState.update { it.copy(isMenuVisible = visible) }
    }

    private fun hideMenu() {
        if (state.value.isMenuVisible) showMenu(false)
    }

    private fun complete() {
        completedNow = true
        savePosition()
        val chapter = state.value.chapter ?: return
        if (isIncognito) return
        viewModelScope.launchNonCancellable {
            if (trackPreferences.autoUpdateTrack().get()) {
                trackChapter.await(application, chapter.mangaId, chapter.chapterNumber)
            }
            val markCopies = LibraryPreferences.MARK_DUPLICATE_CHAPTER_READ_EXISTING in
                libraryPreferences.markDuplicateReadChapterAsRead().get()
            if (markCopies) {
                val copies = getChaptersByMangaId.await(chapter.mangaId)
                    .filter { it.id != chapter.id }
                    .unreadCopiesOf(chapter.chapterNumber.toFloat())
                updateChapter.awaitAll(copies.map { ChapterUpdate(id = it.id, read = true) })
            }
            syncIf { it.syncOnChapterRead }
        }
    }

    private fun syncIf(isTriggered: (SyncTriggerOptions) -> Boolean) {
        if (syncPreferences.isSyncEnabled() && isTriggered(syncPreferences.getSyncTriggerOptions())) {
            SyncDataJob.startNow(application)
        }
    }

    private fun savePosition() {
        if (isIncognito) return
        val current = state.value
        val chapter = current.chapter ?: return
        val book = current.book ?: return
        val place = place ?: return
        val percent = current.copy(place = place).percent
            ?: ((place.section + place.fraction) * 100 / book.sections.size).toInt()
        val position = EpubPosition(book.sections[place.section].path, place.section, place.fraction)
        val read = isRead
        viewModelScope.launchNonCancellable {
            saveMutex.withLock { positions.save(chapter.id, position, percent, read) }
        }
    }

    fun onResume() {
        readingTimer.restart()
        counter.resume()
    }

    fun onPause() {
        recordReading(charactersRead)
        saveReading()
        savePosition()
        val session = state.value.chapter?.let { readingTimer.stop(it.id) } ?: return
        if (isIncognito) return
        viewModelScope.launchNonCancellable { readingTimer.save(session) }
    }

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCleared() {
        val book = state.value.book ?: return
        launchIO { book.close() }
    }

    private companion object {
        const val CHAPTER_ID = "chapter_id"
        const val SECTION_PATH = "section_path"
        const val SECTION_INDEX = "section_index"
        const val FRACTION = "fraction"
    }
}
