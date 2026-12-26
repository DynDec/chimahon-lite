package mihon.core.archive

import java.io.Closeable
import java.io.InputStream

interface ArchiveFile : Closeable {
    fun getInputStream(entryName: String): InputStream?

    fun readBytes(entryName: String): ByteArray? = getInputStream(entryName)?.use { it.readBytes() }

    fun hasEntry(entryName: String): Boolean = getInputStream(entryName)?.use { true } ?: false
}
