package chimahon.dictionary

import chimahon.DictionaryRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class EnsureDictionaryTypesTest {

    @TempDir
    lateinit var dictionaries: File

    private fun folder(type: String, name: String) =
        File(dictionaries, "$type/$name").apply {
            mkdirs()
            File(this, "index.json").writeText("""{"title":"$name"}""")
        }

    @Test
    fun `duplicate copies collapse into one folder that records every type`() {
        val kept = folder("term", "Mixed")
        val duplicate = folder("frequency", "Mixed")

        DictionaryRepository.ensureDictionaryTypes(dictionaries) { longArrayOf(10, 5, 0, 0) }

        assertEquals(listOf(DictionaryType.TERM, DictionaryType.FREQUENCY), readDictionaryTypes(kept))
        assertFalse(duplicate.exists())
    }

    @Test
    fun `a folder that cannot be probed keeps the types it was filed under`() {
        val kept = folder("term", "Unreadable")
        folder("frequency", "Unreadable")

        DictionaryRepository.ensureDictionaryTypes(dictionaries) { longArrayOf(0, 0, 0, 0) }

        assertTrue(kept.exists())
        assertEquals(listOf(DictionaryType.TERM, DictionaryType.FREQUENCY), readDictionaryTypes(kept))
    }
}
