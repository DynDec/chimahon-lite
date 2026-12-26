package chimahon.novel.data.epub

import android.content.Context
import chimahon.nativeepub.NativeEpub
import com.hippo.unifile.UniFile
import mihon.core.archive.ArchiveFile
import mihon.core.archive.EpubReader
import mihon.core.archive.EpubSection
import mihon.core.archive.TocLink
import mihon.core.archive.openFileDescriptor
import org.jsoup.nodes.Document
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class EpubBook(private val archive: ArchiveFile) : Closeable by archive {
    private val reader = EpubReader(archive)
    private val sectionStyles = ConcurrentHashMap<Int, List<String>>()
    private val styles = ConcurrentHashMap<String, List<String>>()
    private val characterCounts = ConcurrentHashMap<Int, Int>()

    val sections: List<EpubSection> = reader.sections
    val contents: List<TocLink> by lazy { reader.getTocLinks() }

    init {
        if (reader.hasEncryptedSections()) throw ProtectedEpubException()
        if (sections.isEmpty()) throw IOException("The book has no sections")
    }

    fun readBytes(path: String): ByteArray? = archive.readBytes(path)

    fun resolve(basePath: String, href: String): String? = reader.resolveHref(basePath, href)

    fun stylesheets(section: Int): List<String> = sectionStyles.getOrPut(section) {
        val path = sections[section].path
        parse(section)
            ?.select("link[href]")
            .orEmpty()
            .filter { link ->
                val relations = link.attr("rel").lowercase().split(whitespace)
                "stylesheet" in relations && "alternate" !in relations && appliesToScreen(link.attr("media"))
            }
            .mapNotNull { resolve(path, it.attr("href")) }
            .flatMap { stylesheet(it, emptySet()) }
    }

    private fun stylesheet(path: String, importers: Set<String>): List<String> {
        if (path in importers) return emptyList()
        styles[path]?.let { return it }
        val css = readBytes(path)?.decodeToString()?.removePrefix("\uFEFF")?.replace(cssComment, " ")
            ?: return emptyList()
        val imported = cssImport.findAll(css)
            .filter { appliesToScreen(it.groupValues[4]) }
            .mapNotNull { match -> resolve(path, match.groupValues.slice(1..3).first { it.isNotEmpty() }) }
            .flatMap { stylesheet(it, importers + path) }
            .toList()
        return (imported + sanitizeReaderCss(css.replace(cssImport, "")))
            .also { if (importers.isEmpty()) styles[path] = it }
    }

    fun characterCount(section: Int): Int = characterCounts.getOrPut(section) {
        val body = parse(section)?.selectFirst("body") ?: return@getOrPut 0
        body.select("rt, script, style").remove()
        val text = body.wholeText().replace(uncountedCharacters, "")
        text.codePointCount(0, text.length)
    }

    private fun parse(section: Int): Document? =
        sections[section].takeUnless { it.isImage }?.let { reader.parseXml(it.path) }

    companion object {
        private val whitespace = Regex("\\s+")
        private val cssComment = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        private val cssImport = Regex(
            """@import\s*(?:url\(\s*)?(?:"([^"]+)"|'([^']+)'|([^"')\s;]+))\s*\)?([^;]*);""",
            RegexOption.IGNORE_CASE,
        )
        private val screenMedia = Regex("\\b(all|screen)\\b", RegexOption.IGNORE_CASE)
        private val uncountedCharacters =
            Regex("[^0-9A-Za-z○◯々-〇〻ぁ-ゖゝ-ゞァ-ヺー０-９Ａ-Ｚａ-ｚｦ-ﾝ\\p{IsHan}\\p{IsHangul}]")

        private fun appliesToScreen(media: String) = media.isBlank() || screenMedia.containsMatchIn(media)

        fun open(context: Context, file: UniFile): EpubBook {
            val archive = file.openFileDescriptor(context, "r").use { NativeEpubArchive(NativeEpub.openBookFd(it.fd)) }
            return try {
                EpubBook(archive).also { book -> archive.setSections(book.sections) }
            } catch (e: Throwable) {
                archive.close()
                throw e
            }
        }
    }
}

class ProtectedEpubException : IOException("The book is protected by DRM")

private class NativeEpubArchive(private var handle: Long) : ArchiveFile {
    private val lock = ReentrantReadWriteLock()

    fun setSections(sections: List<EpubSection>) = lock.write {
        NativeEpub.setSpine(
            handle,
            Array(sections.size) { sections[it].path },
            Array(sections.size) { if (sections[it].isImage) "image/*" else "application/xhtml+xml" },
        )
    }

    override fun readBytes(entryName: String): ByteArray? = lock.read {
        if (handle == 0L) null else NativeEpub.readResource(handle, entryName)
    }

    override fun getInputStream(entryName: String): InputStream? = readBytes(entryName)?.inputStream()

    override fun close() = lock.write {
        if (handle != 0L) NativeEpub.closeBook(handle)
        handle = 0L
    }
}
