package tachiyomi.domain.chapter.repository

import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.chapter.model.EpubPosition

interface EpubPositionRepository {

    fun subscribeChapterIds(): Flow<Set<Long>>

    fun subscribeChapterIds(mangaId: Long): Flow<Set<Long>>

    suspend fun get(chapterId: Long): EpubPosition?

    suspend fun save(chapterId: Long, position: EpubPosition, percent: Int, read: Boolean)
}
