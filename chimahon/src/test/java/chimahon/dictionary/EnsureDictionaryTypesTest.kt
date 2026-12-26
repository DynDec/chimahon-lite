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

    @Test
    fun `a different dictionary with the same title keeps its own folder`() {
        val terms = folder("term", "Shared")
        val frequencies = folder("frequency", "Shared")

        DictionaryRepository.ensureDictionaryTypes(dictionaries) { path ->
            if (path == terms.absolutePath) longArrayOf(10, 0, 0, 0) else longArrayOf(0, 5, 0, 0)
        }

        val shared = scanDictionaryFolders(dictionaries).single()
        assertEquals(mapOf(DictionaryType.TERM to terms, DictionaryType.FREQUENCY to frequencies), shared.dirs)
    }

    @Test
    fun `a different dictionary is kept even when the first one also serves its type`() {
        val mixed = folder("term", "Shared").also { File(it, "blobs.bin").writeText("terms and frequencies") }
        val copy = folder("pitch", "Shared").also { File(it, "blobs.bin").writeText("terms and frequencies") }
        val frequencies = folder("frequency", "Shared").also { File(it, "blobs.bin").writeText("frequencies") }

        DictionaryRepository.ensureDictionaryTypes(dictionaries) { path ->
            if (path == frequencies.absolutePath) longArrayOf(0, 7, 0, 0) else longArrayOf(10, 5, 3, 0)
        }

        assertEquals(
            mapOf(
                DictionaryType.TERM to mixed,
                DictionaryType.FREQUENCY to frequencies,
                DictionaryType.PITCH to mixed,
            ),
            scanDictionaryFolders(dictionaries).single().dirs,
        )
        assertFalse(copy.exists())
    }

    @Test
    fun `a readable copy is kept over an unreadable one`() {
        folder("term", "Broken").also { File(it, "blobs.bin").writeText("cut") }
        val readable = folder("frequency", "Broken").also { File(it, "blobs.bin").writeText("whole") }

        DictionaryRepository.ensureDictionaryTypes(dictionaries) { path ->
            if (path == readable.absolutePath) longArrayOf(10, 5, 0, 0) else longArrayOf(0, 0, 0, 0)
        }

        val kept = scanDictionaryFolders(dictionaries).single()
        assertEquals(mapOf(DictionaryType.TERM to readable, DictionaryType.FREQUENCY to readable), kept.dirs)
    }
}
