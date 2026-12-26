package tachiyomi.data.chapter

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.chapter.model.EpubPosition
import tachiyomi.domain.chapter.repository.EpubPositionRepository

class EpubPositionRepositoryImpl(
    private val handler: DatabaseHandler,
) : EpubPositionRepository {

    override fun subscribeChapterIds(): Flow<Set<Long>> {
        return handler.subscribeToList { epub_positionsQueries.getChapterIds() }
            .map { it.toSet() }
            .distinctUntilChanged()
    }

    override fun subscribeChapterIds(mangaId: Long): Flow<Set<Long>> {
        return handler.subscribeToList { epub_positionsQueries.getChapterIdsByMangaId(mangaId) }
            .map { it.toSet() }
            .distinctUntilChanged()
    }

    override suspend fun get(chapterId: Long): EpubPosition? {
        return handler.awaitOneOrNull {
            epub_positionsQueries.getByChapterId(chapterId) { path, index, fraction ->
                EpubPosition(path, index.toInt(), fraction)
            }
        }
    }

    override suspend fun save(chapterId: Long, position: EpubPosition, percent: Int, read: Boolean) {
        handler.await(inTransaction = true) {
            val updatedChapters = chaptersQueries.updateProgress(
                chapterId = chapterId,
                lastPageRead = percent.coerceIn(1, 100).toLong(),
                read = read,
            ).value
            if (updatedChapters == 0L) return@await

            epub_positionsQueries.upsert(
                chapterId = chapterId,
                sectionPath = position.sectionPath,
                sectionIndex = position.sectionIndex.toLong(),
                fraction = position.fraction,
            )
        }
    }
}
