package eu.kanade.tachiyomi.ui.reader.epub

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BookLengthTest {

    @Test
    fun `counts the characters before a place`() {
        val length = BookLength(listOf(0, 100, 0, 300))

        length.characters shouldBe 400
        length.charactersBefore(1, 0.5) shouldBe 50
        length.charactersBefore(2, 1.0) shouldBe 100
        length.charactersBefore(3, 0.5) shouldBe 250
        length.percentBefore(3, 0.5) shouldBe 63
        length.percentBefore(3, 0.995) shouldBe 99
        length.percentBefore(3, 1.0) shouldBe 100
    }

    @Test
    fun `finds the place of every percentage`() {
        val length = BookLength(listOf(0, 1_234, 0, 77, 98_765, 0))

        (0..99).forEach { percent ->
            val (section, fraction) = length.locate(percent)
            length.percentBefore(section, fraction) shouldBe percent
        }
        length.locate(100) shouldBe (4 to 1.0)
    }

    @Test
    fun `counts sections when the book has no characters`() {
        val length = BookLength(listOf(0, 0, 0, 0))

        length.percentBefore(2, 0.5) shouldBe 63
        length.locate(100) shouldBe (3 to 0.0)
    }
}
