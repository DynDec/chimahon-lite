package eu.kanade.tachiyomi.ui.reader.epub

import kotlin.math.ceil
import kotlin.math.roundToInt

class BookLength(sectionCharacters: List<Int>) {
    private val sectionStarts = sectionCharacters.runningFold(0, Int::plus)
    private val lastSection = sectionCharacters.lastIndex

    val characters: Int = sectionStarts.last()

    fun charactersBefore(section: Int, fraction: Double): Int {
        val start = sectionStarts[section]
        return start + ((sectionStarts[section + 1] - start) * fraction).roundToInt()
    }

    fun percentBefore(section: Int, fraction: Double): Int {
        val percent = if (characters > 0) {
            charactersBefore(section, fraction) * 100.0 / characters
        } else {
            (section + fraction) * 100 / (lastSection + 1)
        }
        return if (percent < 100) percent.roundToInt().coerceAtMost(99) else 100
    }

    fun locate(percent: Int): Pair<Int, Double> {
        if (characters == 0) return (lastSection * percent / 100) to 0.0
        if (percent >= 100) return (sectionStarts.indexOf(characters) - 1) to 1.0
        val position = ceil(characters * percent / 100.0).toInt().coerceAtMost(characters - 1)
        val section = (0..lastSection).first { sectionStarts[it + 1] > position }
        val start = sectionStarts[section]
        return section to (position - start).toDouble() / (sectionStarts[section + 1] - start)
    }
}
