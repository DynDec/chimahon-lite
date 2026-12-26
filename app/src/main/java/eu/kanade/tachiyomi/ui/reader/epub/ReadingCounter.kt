package eu.kanade.tachiyomi.ui.reader.epub

class ReadingCounter(private val now: () -> Long) {
    data class Reading(val characters: Int, val time: Long) {
        operator fun plus(other: Reading) = Reading(characters + other.characters, time + other.time)
    }

    private var turnedAt = now()
    private var countedTo: Int? = null

    fun resume() {
        turnedAt = now()
    }

    fun reset() {
        countedTo = null
    }

    fun startAt(position: Int?) {
        countedTo = countedTo ?: position
    }

    fun readTo(position: Int?): Reading? {
        val time = (now() - turnedAt).coerceAtMost(LONGEST_PAGE)
        turnedAt = now()
        val counted = countedTo
        val characters = if (counted != null && position != null) (position - counted).coerceAtLeast(0) else 0
        countedTo = counted?.plus(characters)
        return if (time < SHORTEST_PAGE) null else Reading(characters, time)
    }

    private companion object {
        const val SHORTEST_PAGE = 500L
        const val LONGEST_PAGE = 120_000L
    }
}
