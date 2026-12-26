package eu.kanade.tachiyomi.ui.reader

import android.content.Context
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.chapter.removeDuplicates
import mihon.core.archive.isTextEpub
import tachiyomi.core.common.storage.extension
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.applyFilter
import tachiyomi.source.local.io.LocalSourceFileSystem
import tachiyomi.source.local.isLocal

internal fun List<Chapter>.forReader(
    manga: Manga,
    selectedChapter: Chapter,
    preferences: ReaderPreferences,
): List<Chapter> {
    val skipRead = preferences.skipRead().get()
    val skipFiltered = preferences.skipFiltered().get()
    return filterNot {
        it.id != selectedChapter.id && ((skipRead && it.read) || (skipFiltered && it.isFilteredOut(manga)))
    }
        .sortedWith(getChapterSort(manga, sortDescending = false))
        .run { if (preferences.skipDupe().get()) removeDuplicates(selectedChapter) else this }
}

private val NAMELESS_DOCUMENT = Regex("""\w+(%3A|:)\d+""", RegexOption.IGNORE_CASE)

private fun Chapter.isFilteredOut(manga: Manga): Boolean =
    !applyFilter(manga.unreadFilter) { !read } || !applyFilter(manga.bookmarkedFilter) { bookmark }

internal fun List<Chapter>.unreadCopiesOf(chapterNumber: Float): List<Chapter> =
    filter { !it.read && it.isRecognizedNumber && it.chapterNumber.toFloat() == chapterNumber }

internal fun LocalSourceFileSystem.isTextEpub(context: Context, manga: Manga, chapterUrl: String): Boolean {
    if (!manga.isLocal()) return false
    if (chapterUrl.endsWith(".epub", ignoreCase = true)) {
        return getChapterFile(manga.url, chapterUrl)?.isTextEpub(context) == true
    }
    if (!chapterUrl.substringAfterLast('/').matches(NAMELESS_DOCUMENT)) return false
    val file = getChapterFile(manga.url, chapterUrl) ?: return false
    return file.extension.equals("epub", ignoreCase = true) && file.isTextEpub(context)
}
