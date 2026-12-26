package eu.kanade.tachiyomi.ui.reader.epub

import eu.kanade.tachiyomi.ui.reader.epub.ReadingCounter.Reading
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ReadingCounterTest {
    private var now = 0L
    private val counter = ReadingCounter { now }

    private fun readTo(position: Int?, time: Long = 1_000): Reading? {
        now += time
        return counter.readTo(position)
    }

    @Test
    fun `counts the characters between page turns`() {
        counter.startAt(100)

        readTo(300) shouldBe Reading(200, 1_000)
        readTo(450) shouldBe Reading(150, 1_000)
    }

    @Test
    fun `leaves out jumps and pages read twice`() {
        counter.startAt(0)
        readTo(200)

        readTo(100) shouldBe Reading(0, 1_000)
        readTo(200) shouldBe Reading(0, 1_000)
        counter.reset()
        counter.startAt(5_000)
        readTo(5_100) shouldBe Reading(100, 1_000)
    }

    @Test
    fun `leaves out skimmed pages and time away`() {
        counter.startAt(0)

        readTo(200, time = 100) shouldBe null
        readTo(300, time = 1_000_000) shouldBe Reading(100, 120_000)
        now += 50_000
        counter.resume()
        readTo(400) shouldBe Reading(100, 1_000)
    }
}
