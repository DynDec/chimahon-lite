package chimahon.novel.data.epub

import android.content.Context
import chimahon.nativeepub.NativeEpub
import chimahon.novel.ui.reader.ReaderSettings
import com.hippo.unifile.UniFile
import mihon.core.archive.ArchiveFile
import mihon.core.archive.EpubSection
import mihon.core.archive.openFileDescriptor
import org.json.JSONArray
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class NativeEpubBook private constructor(private val archive: NativeEpubArchive) : EpubBook(archive) {

    init {
        archive.setSections(sections)
    }

    fun openDocument(
        section: Int,
        width: Int,
        height: Int,
        fontPath: String,
        fontScale: Float,
        baseCss: String,
        settings: ReaderSettings,
    ): Long {
        val stylesheets = stylesheets(section).joinToString("") { it + STYLESHEET_END }.ifEmpty { STYLESHEET_END }
        val document = archive.withHandle { book ->
            NativeEpub.openDocument(
                book = book,
                spine = section,
                width = width,
                height = height,
                fontPath = fontPath,
                fontScale = fontScale,
                lineHeight = settings.lineHeight.toFloat(),
                textColor = settings.textColor,
                backgroundColor = settings.backgroundColor,
                verticalOverride = if (settings.verticalWriting) "vertical-rl" else "horizontal-tb",
                hideFurigana = settings.hideFurigana,
                sanitizedSheets = stylesheets,
                baseCss = baseCss,
                continuous = settings.continuousMode,
            )
        }
        if (document == 0L) throw IOException("Could not lay out ${sections[section].path}")
        return document
    }

    fun search(query: String, limit: Int): List<SearchResult> {
        val results = JSONArray(archive.ifOpen { NativeEpub.search(it, query, limit) } ?: return emptyList())
        return List(results.length()) { index ->
            val result = results.getJSONObject(index)
            SearchResult(result.getInt("spine"), result.getInt("offset"), result.getString("snippet"))
        }
    }

    fun sentenceAt(section: Int, offset: Int): String =
        archive.ifOpen { NativeEpub.textAround(it, section, offset, MAX_SENTENCE_BYTES) }.orEmpty()

    data class SearchResult(val section: Int, val offset: Int, val text: String)

    companion object {
        private const val MAX_SENTENCE_BYTES = 900
        private const val STYLESHEET_END = "\u0000"

        fun open(context: Context, file: UniFile): NativeEpubBook {
            val archive = file.openFileDescriptor(context, "r").use { NativeEpubArchive(NativeEpub.openBookFd(it.fd)) }
            return try {
                NativeEpubBook(archive)
            } catch (e: Throwable) {
                archive.close()
                throw e
            }
        }
    }
}

private class NativeEpubArchive(private var handle: Long) : ArchiveFile {
    private val lock = ReentrantReadWriteLock()

    fun setSections(sections: List<EpubSection>) = lock.write {
        NativeEpub.setSpine(
            handle,
            Array(sections.size) { sections[it].path },
            Array(sections.size) { if (sections[it].isImage) "image/*" else "application/xhtml+xml" },
        )
    }

    fun <T : Any> ifOpen(block: (Long) -> T?): T? = lock.read { if (handle == 0L) null else block(handle) }

    fun <T : Any> withHandle(block: (Long) -> T): T = ifOpen(block) ?: throw IOException("The book is closed")

    override fun readBytes(entryName: String): ByteArray? = ifOpen { NativeEpub.readResource(it, entryName) }

    override fun getInputStream(entryName: String): InputStream? = readBytes(entryName)?.inputStream()

    override fun close() = lock.write {
        if (handle != 0L) NativeEpub.closeBook(handle)
        handle = 0L
    }
}
