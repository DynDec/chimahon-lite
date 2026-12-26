package eu.kanade.domain.manga.interactor

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.storage.areSameFileUris

class RelinkUriIdentityTest {
    @Test
    fun `same document reached through different tree grants has one identity`() {
        assertTrue(
            areSameFileUris(
                "content://provider/tree/primary%3Alibrary/document/primary%3Alibrary%2FBook",
                "content://provider/tree/primary%3Alibrary%2FBook",
            ),
        )
    }

    @Test
    fun `a shared storage path and its document have one identity`() {
        val documents = "content://com.android.externalstorage.documents"
        assertTrue(
            areSameFileUris(
                "file:///storage/emulated/0/My%20Books/A+B",
                "$documents/tree/primary%3AMy%20Books%2FA%2BB",
            ),
        )
        assertTrue(areSameFileUris("file:///storage/emulated/0", "$documents/tree/primary%3A"))
        assertTrue(areSameFileUris("file:///storage/1A2B-3C4D/Manga/", "$documents/tree/1A2B-3C4D%3AManga"))
        assertFalse(areSameFileUris("file:///storage/1A2B-3C4D/Manga", "$documents/tree/primary%3AManga"))
        assertFalse(areSameFileUris("file:///data/Manga", "$documents/tree/primary%3AManga"))
    }

    @Test
    fun `different providers or document IDs remain distinct`() {
        assertFalse(areSameFileUris("content://first/tree/book", "content://second/tree/book"))
        assertFalse(areSameFileUris("content://provider/tree/book1", "content://provider/tree/book2"))
    }

    @Test
    fun `unrelated URIs cannot compare equal through a missing document key`() {
        assertFalse(areSameFileUris("file:///old/Book", "file:///new/Book"))
        assertFalse(areSameFileUris("content://provider/other/Book", "content://provider/other2/Book"))
    }
}
