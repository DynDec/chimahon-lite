package chimahon.dictionary

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

class DictionaryCommitterTest {

    @TempDir
    lateinit var root: File

    private val dictionaries get() = File(root, "dictionaries")

    private fun imported(name: String) = File(root, "import/$name").apply {
        mkdirs()
        File(this, "blobs.bin").writeText("new")
    }

    @Test
    fun `an update under a new title removes the old folder`() {
        val old = File(dictionaries, "term/Old").apply { mkdirs() }

        val report = DictionaryCommitter.commit(
            imported("New"),
            dictionaries,
            "New",
            listOf(DictionaryType.TERM),
            replacesFolderName = "Old",
        )

        assertFalse(old.exists())
        assertEquals("new", File(report.writtenDir, "blobs.bin").readText())
    }

    @Test
    fun `an import keeps a dictionary of another kind that has the same title`() {
        val terms = File(dictionaries, "term/Shared").apply { mkdirs() }
        writeDictionaryTypes(terms, listOf(DictionaryType.TERM, DictionaryType.FREQUENCY))

        val report = DictionaryCommitter.commit(
            imported("Shared"),
            dictionaries,
            "Shared",
            listOf(DictionaryType.FREQUENCY),
        )

        assertEquals(
            mapOf(DictionaryType.TERM to terms, DictionaryType.FREQUENCY to report.writtenDir),
            scanDictionaryFolders(dictionaries).single().dirs,
        )
    }

    @Test
    fun `an import removes the copies it replaces`() {
        val duplicate = File(dictionaries, "frequency/Mixed").apply { mkdirs() }

        val report = DictionaryCommitter.commit(
            imported("Mixed"),
            dictionaries,
            "Mixed",
            listOf(DictionaryType.TERM, DictionaryType.FREQUENCY),
        )

        assertFalse(duplicate.exists())
        assertEquals(listOf(duplicate), report.removedDuplicates)
    }

    @Test
    fun `an update whose old name still leads to the new folder keeps it`() {
        // Stands in for storage that ignores case, where both names are one folder.
        val target = File(dictionaries, "term/JMdict").apply { mkdirs() }
        val alias = File(dictionaries, "term/Jmdict")
        if (!alias.exists()) Files.createSymbolicLink(alias.toPath(), target.toPath())

        val report = DictionaryCommitter.commit(
            imported("JMdict"),
            dictionaries,
            "JMdict",
            listOf(DictionaryType.TERM),
            replacesFolderName = "Jmdict",
        )

        assertEquals("new", File(report.writtenDir, "blobs.bin").readText())
    }
}
