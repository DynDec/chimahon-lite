package eu.kanade.tachiyomi.ui.reader

import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.history.model.ReadingSession
import tachiyomi.domain.history.repository.HistoryRepository
import java.util.Date

class ReadingTimer(
    private val upsertHistory: UpsertHistory,
    private val historyRepository: HistoryRepository,
) {
    private var startTime: Long? = null

    fun restart() {
        startTime = System.currentTimeMillis()
    }

    fun stop(chapterId: Long): ReadingSession? {
        val start = startTime ?: return null
        startTime = null
        val end = Date()
        return ReadingSession(0, chapterId, end, end.time - start).takeIf { it.duration > 0 }
    }

    suspend fun save(session: ReadingSession) {
        upsertHistory.await(HistoryUpdate(session.chapterId, session.readAt, session.duration))
        historyRepository.insertSession(session)
    }
}
