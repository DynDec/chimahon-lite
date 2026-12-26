package eu.kanade.tachiyomi.ui.dictionary.compose

import chimahon.LookupResult
import chimahon.TermResult
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NativeCardsTest {

    private fun card(expression: String) = TermCard(
        expression = expression,
        reading = expression,
        matched = expression,
        deinflected = expression,
        termTags = "",
        rules = "",
        process = emptyList(),
        dictGroups = emptyList(),
        frequencies = emptyList(),
        pitches = emptyList(),
    )

    private fun result(expression: String) = LookupResult(
        matched = expression,
        deinflected = expression,
        process = emptyArray(),
        term = TermResult(expression, expression, "", emptyArray(), emptyArray(), emptyArray()),
        preprocessorSteps = 0,
    )

    @Test
    fun `cards grouped from the same lookup match in any order`() {
        cardsMatchResults(
            listOf(card("見る"), card("見")),
            listOf(result("見"), result("見る"), result("見る")),
        ) shouldBe true
        cardsMatchResults(emptyList(), emptyList()) shouldBe true
    }

    @Test
    fun `cards of another lookup do not match`() {
        cardsMatchResults(listOf(card("聞く")), listOf(result("見る"))) shouldBe false
        cardsMatchResults(listOf(card("見る"), card("聞く")), listOf(result("見る"))) shouldBe false
        cardsMatchResults(listOf(card("見る")), listOf(result("見る"), result("見"))) shouldBe false
        cardsMatchResults(listOf(card("見る")), emptyList()) shouldBe false
    }
}
