package eu.kanade.tachiyomi.data.dictionary

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DictionaryBackupManagerTest {

    private fun makeTempDir(): File {
        val dir = java.nio.file.Files.createTempDirectory("dict-test").toFile()
        dir.deleteOnExit()
        return dir
    }

    private fun zipOf(vararg entries: Pair<String, String>) = File(makeTempDir(), "backup.zip").apply {
        ZipOutputStream(outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
    }

    @Test
    fun `an update replaces the installed folder instead of adding to it`() {
        val dictionaries = makeTempDir()
        File(dictionaries, "term/jmdict").mkdirs()
        File(dictionaries, "term/jmdict/phf.table").writeText("installed")
        File(dictionaries, "kanji/jmdict").mkdirs()

        DictionaryBackupManager.extractZip(
            zipOf("term/jmdict/hash.table" to "backup", "term/jmdict/blobs.bin" to "backup"),
            dictionaries,
            mapOf("jmdict" to DictionaryBackupManager.Action.UPDATE),
        )

        File(dictionaries, "term").list()!!.toList() shouldBe listOf("jmdict")
        File(dictionaries, "term/jmdict").list()!!.sorted() shouldBe listOf("blobs.bin", "hash.table")
        File(dictionaries, "kanji").list()!!.toList() shouldBe emptyList()
    }

    @Test
    fun `a backup that cannot be extracted leaves the installed folder in place`() {
        val dictionaries = makeTempDir()
        File(dictionaries, "term/jmdict").mkdirs()
        File(dictionaries, "term/jmdict/phf.table").writeText("installed")

        shouldThrow<IllegalStateException> {
            DictionaryBackupManager.extractZip(
                zipOf("term/jmdict/hash.table" to "backup", "../outside" to "unsafe"),
                dictionaries,
                mapOf("jmdict" to DictionaryBackupManager.Action.UPDATE),
            )
        }

        File(dictionaries, "term").list()!!.toList() shouldBe listOf("jmdict")
        File(dictionaries, "term/jmdict/phf.table").readText() shouldBe "installed"
        File(dictionaries, "term/jmdict/hash.table").exists() shouldBe false
    }

    @Test
    fun `rejects backups with an unsupported format version`() {
        val plainZip = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry(DictionaryBackupManager.MANIFEST_NAME))
                zip.write("""{"format":99,"app":"test","exportedAt":0,"dictionaries":[]}""".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()

        val result = DictionaryBackupManager.import(
            input = ByteArrayInputStream(plainZip),
            tempZip = File(makeTempDir().parentFile, "tmp.zip"),
            dictionariesDir = makeTempDir(),
        )

        (result as DictionaryBackupManager.ImportResult.Failure).message shouldBe
            "Unsupported backup format (99). Expected 1."
    }

    @Test
    fun `rejects a zip without a manifest`() {
        val plainZip = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("term/jmdict/hash.table"))
                zip.write("data".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()

        val result = DictionaryBackupManager.import(
            input = ByteArrayInputStream(plainZip),
            tempZip = File(makeTempDir().parentFile, "tmp.zip"),
            dictionariesDir = makeTempDir(),
        )

        (result as DictionaryBackupManager.ImportResult.Failure).message shouldBe
            "No manifest.json found - not a dictionary backup"
    }
}
