package mihon.core.archive

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.Closeable
import java.io.InputStream
import java.net.URLDecoder

/**
 * Wrapper over ArchiveReader to load files in epub format.
 */
class EpubReader(/* Chimahon --> */ private val reader: ArchiveFile /* Chimahon <-- */) : Closeable by reader {

    /**
     * Path separator used by this epub.
     */
    private val pathSeparator = getPathSeparator()

    /**
     * Returns an input stream for reading the contents of the specified zip file entry.
     */
    fun getInputStream(entryName: String): InputStream? {
        return reader.getInputStream(entryName)
    }

    /**
     * Returns the path of all the images found in the epub file.
     */
    fun getImagesFromPages(): List<String> {
        // Chimahon -->
        return spine.flatMap { it.images }
        // Chimahon <--
    }

    // Chimahon -->
    val packageDocument: Document by lazy { getPackageDocument(packagePath) }

    val sections: List<EpubSection> by lazy {
        val items = packageDocument.manifestItems().associateBy { it.attr("id") }
        packageDocument.elementsByLocalName("itemref")
            .filter { it.parent()?.hasLocalName("spine") == true }
            .mapNotNull { reference ->
                val item = items[reference.attr("idref")] ?: return@mapNotNull null
                EpubSection(
                    path = resolveSection(item.attr("href")) ?: return@mapNotNull null,
                    mediaType = item.attr("media-type"),
                    isLinear = !reference.attr("linear").equals("no", ignoreCase = true),
                )
            }
    }

    private fun resolveSection(href: String): String? {
        val literalPath = resolveZipPath(getParentDirectory(packagePath), href)
        if (href.any { it in "%#?" } && reader.hasEntry(literalPath)) return literalPath
        return resolveHref(packagePath, href)
    }

    fun hasEncryptedSections(): Boolean {
        val encrypted = parseXml(resolveZipPath("META-INF", "encryption.xml"))
            ?.elementsByLocalName("CipherReference")
            ?.mapTo(mutableSetOf()) { resolveZipPath("", decodeHrefPath(it.attr("URI"))) }
            ?: return false
        return sections.any { it.path in encrypted }
    }

    /**
     * Resolves an in-book [href] found in [documentPath]. Returns null for external links and
     * for fragment-only links, which do not name a document.
     */
    fun resolveHref(documentPath: String, href: String): String? {
        if (href.contains("://") || href.startsWith("mailto:")) return null
        val path = decodeHrefPath(href).takeIf { it.isNotEmpty() } ?: return null
        return resolveZipPath(getParentDirectory(documentPath), path)
    }

    fun getTocLinks(): List<TocLink> {
        val paths = sections.mapTo(mutableSetOf()) { it.path }
        return tocLinkCandidates()
            .map { links -> links.filter { it.href in paths } }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
    }

    /**
     * Returns the table of contents declared by the EPUB 3 navigation document, or by the EPUB 2
     * NCX when there is no usable navigation document. Page indices follow [getImagesFromPages].
     */
    fun getTableOfContents(): List<TocEntry> {
        return tocLinkCandidates()
            .map { mapTocLinks(it, spine) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
    }

    private fun tocLinkCandidates(): Sequence<List<TocLink>> = sequenceOf(
        ::getNavDocumentPath to ::parseNavToc,
        ::getNcxPath to ::parseNcxToc,
    ).mapNotNull { (findPath, parse) ->
        val path = findPath() ?: return@mapNotNull null
        resolveTocLinks(path, parse(parseXml(path) ?: return@mapNotNull null))
    }

    /**
     * Spine documents with their images, parsed once and shared by page and contents lookups.
     */
    private val spine: List<SpineDocument> by lazy {
        imageSections().map { SpineDocument(it, getImagesFromPage(it)) }
    }

    private fun imageSections() = sections.filter { it.mediaType == "application/xhtml+xml" }.map { it.path }

    private val packagePath by lazy { getPackageHref() }

    private fun getNavDocumentPath(): String? {
        val href = packageDocument.manifestItems()
            .firstOrNull { item -> "nav" in item.attr("properties").split(Regex("\\s+")) }
            ?.attr("href")
            ?: return null
        return resolveHref(packagePath, href)
    }

    private fun getNcxPath(): String? {
        val manifestItems = packageDocument.manifestItems()
        val tocId = packageDocument.elementsByLocalName("spine").firstOrNull()?.attr("toc").orEmpty()
        val item = manifestItems.firstOrNull { tocId.isNotEmpty() && it.attr("id") == tocId }
            ?: manifestItems.firstOrNull { it.attr("media-type") == "application/x-dtbncx+xml" }
            ?: return null
        return resolveHref(packagePath, item.attr("href"))
    }

    private fun resolveTocLinks(tocPath: String, links: List<TocLink>): List<TocLink> {
        return links.mapNotNull { link ->
            val fragment = link.href.substringAfter('#', "").takeIf { it.isNotEmpty() }?.let(::decodeHref)
            resolveHref(tocPath, link.href)?.let { link.copy(href = it, fragment = fragment) }
        }
    }

    fun parseXml(path: String): Document? {
        return getInputStream(path)?.use { Jsoup.parse(it, null, "", Parser.xmlParser()) }
    }

    private fun Document.manifestItems(): List<Element> {
        return elementsByLocalName("item").filter { it.parent()?.hasLocalName("manifest") == true }
    }
    // Chimahon <--

    /**
     * Returns the cover image path declared by the package metadata, or the first image in the
     * first spine page when no usable cover metadata is present.
     */
    fun getCoverImage(): String? {
        findMetadataCover(packageDocument, packagePath)?.let { return it }

        // Stop at the first page with an image instead of parsing the whole book.
        return imageSections().asSequence()
            .flatMap { getImagesFromPage(it) }
            .firstOrNull()
    }

    /**
     * Returns the path to the package document.
     */
    fun getPackageHref(): String {
        val meta = getInputStream(resolveZipPath("META-INF", "container.xml"))
        if (meta != null) {
            val metaDoc = meta.use { Jsoup.parse(it, null, "", Parser.xmlParser()) }
            val path = metaDoc.elementsByLocalName("rootfile").firstOrNull()?.attr("full-path")
            if (path != null) {
                return /* Chimahon --> */ path.replace("/", pathSeparator) /* Chimahon <-- */
            }
        }
        return resolveZipPath("OEBPS", "content.opf")
    }

    /**
     * Returns the package document where all the files are listed.
     */
    fun getPackageDocument(ref: String): Document {
        return getInputStream(ref)!!.use { Jsoup.parse(it, null, "", Parser.xmlParser()) }
    }

    /**
     * Returns all image paths referenced by one XHTML/SVG document.
     */
    private fun getImagesFromPage(entryPath: String): List<String> {
        val document = getInputStream(entryPath)!!.use { Jsoup.parse(it, null, "") }
        val imageBasePath = getParentDirectory(entryPath)

        return document.allElements.mapNotNull { element ->
            when {
                element.hasLocalName("img") -> element.attr("src")
                element.hasLocalName("image") -> element.attr("xlink:href").ifEmpty { element.attr("href") }
                else -> ""
            }
                .takeIf { it.isNotEmpty() }
                ?.let(::decodeHrefPath)
                ?.takeIf { it.isNotEmpty() }
                ?.let { resolveZipPath(imageBasePath, it) }
        }
    }

    /**
     * Selects EPUB3, EPUB2, and legacy guide cover declarations in that order.
     */
    private fun findMetadataCover(document: Document, packageHref: String): String? {
        val manifestItems = document.elementsByLocalName("item")
            .filter { it.parent()?.hasLocalName("manifest") == true }

        // EPUB 3: the manifest item itself is the cover image.
        manifestItems
            .firstOrNull { item ->
                item.attr("properties")
                    .split(Regex("\\s+"))
                    .any { it.equals("cover-image", ignoreCase = true) }
            }
            ?.let { item ->
                resolveMetadataItem(item, packageHref)?.let { return it }
            }

        // EPUB 2: metadata names the manifest item by id.
        document.elementsByLocalName("meta")
            .firstOrNull { it.attr("name").equals("cover", ignoreCase = true) }
            ?.attr("content")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { coverId ->
                manifestItems.firstOrNull { it.attr("id") == coverId }
                    ?.let { item -> resolveMetadataItem(item, packageHref)?.let { return it } }

                // Some generators put the cover href directly in content instead of a
                // manifest id. Accept it as a compatibility fallback.
                resolveMetadataReference(packageHref, coverId)?.let { return it }
            }

        // EPUB 2 legacy guide: the reference usually points to a cover XHTML page, but it can
        // also point directly at an image.
        document.elementsByLocalName("reference")
            .firstOrNull { it.attr("type").equals("cover", ignoreCase = true) }
            ?.attr("href")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { href -> resolveMetadataReference(packageHref, href)?.let { return it } }

        return null
    }

    private fun resolveMetadataItem(item: Element, packageHref: String): String? {
        val href = item.attr("href").trim()
        if (href.isEmpty()) return null

        val entryPath = resolveMetadataHref(packageHref, href) ?: return null
        return if (item.attr("media-type").startsWith("image/", ignoreCase = true)) {
            entryPath
        } else {
            getImagesFromPage(entryPath).firstOrNull()
        }
    }

    private fun resolveMetadataHref(packageHref: String, href: String): String? {
        val path = decodeHrefPath(href)
        if (path.isEmpty()) return null

        val entryPath = resolveZipPath(getParentDirectory(packageHref), path)
        return /* Chimahon --> */ entryPath.takeIf(reader::hasEntry) /* Chimahon <-- */
    }

    // Chimahon -->
    private fun decodeHrefPath(href: String): String {
        return decodeHref(href.substringBefore('#').substringBefore('?').trim())
    }

    private fun decodeHref(raw: String): String = runCatching {
        URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8.name())
    }.getOrDefault(raw)
    // Chimahon <--

    private fun resolveMetadataReference(packageHref: String, href: String): String? {
        val entryPath = resolveMetadataHref(packageHref, href) ?: return null
        return if (isImagePath(entryPath)) {
            entryPath
        } else {
            getImagesFromPage(entryPath).firstOrNull()
        }
    }

    private fun isImagePath(path: String): Boolean {
        return path.substringAfterLast('.', "").lowercase() in setOf(
            "avif",
            "gif",
            "jpeg",
            "jpg",
            "png",
            "svg",
            "webp",
        )
    }

    // Chimahon -->
    /**
     * Returns the path separator used by the epub file.
     */
    private fun getPathSeparator(): String =
        if (!reader.hasEntry("META-INF/container.xml") && reader.hasEntry("META-INF\\container.xml")) "\\" else "/"
    // Chimahon <--

    /**
     * Resolves a zip path from base and relative components and a path separator.
     */
    private fun resolveZipPath(basePath: String, relativePath: String): String {
        if (relativePath.startsWith(pathSeparator)) {
            // Path is absolute, so return as-is.
            return relativePath
        }

        // Chimahon -->
        val segments = ArrayDeque<String>()
        (basePath.split(pathSeparator) + relativePath.split("/", pathSeparator)).forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> segments.removeLastOrNull()
                else -> segments.addLast(segment)
            }
        }
        return segments.joinToString(pathSeparator)
        // Chimahon <--
    }

    /**
     * Gets the parent directory of a path.
     */
    private fun getParentDirectory(path: String): String {
        val separatorIndex = path.lastIndexOf(pathSeparator)
        return if (separatorIndex >= 0) {
            path.substring(0, separatorIndex)
        } else {
            ""
        }
    }
}
