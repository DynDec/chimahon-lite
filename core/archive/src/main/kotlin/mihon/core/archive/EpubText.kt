package mihon.core.archive

import android.content.Context
import com.hippo.unifile.UniFile
import java.util.concurrent.ConcurrentHashMap
import tachiyomi.core.common.util.system.logcat

private const val ENOUGH_TEXT = 10_000
private const val TEXT_PER_IMAGE = 200
private val RIGHT_TO_LEFT_LANGUAGES = setOf("ar", "fa", "he", "iw", "ps", "ug", "ur", "yi")

private val textEpubs = ConcurrentHashMap<String, Boolean>()

fun UniFile.isTextEpub(context: Context): Boolean {
    val version = "$uri ${lastModified()} ${length()}"
    textEpubs[version]?.let { return it }
    return try {
        epubReader(context).use { it.isTextBook() }.also { textEpubs[version] = it }
    } catch (e: Exception) {
        logcat(throwable = e) { "Could not inspect $name" }
        false
    }
}

internal fun EpubReader.isTextBook(): Boolean {
    if (isFixedLayout()) return false
    if (hasEncryptedSections()) return true

    var text = 0
    var images = 0
    for (section in sections.drop(1).ifEmpty { sections }) {
        if (section.isImage) {
            images++
            continue
        }
        val body = runCatching { parseXml(section.path) }.getOrNull()?.elementsByLocalName("body")?.firstOrNull() ?: continue
        body.allElements.forEach { element ->
            when {
                element.hasLocalName("img") || element.hasLocalName("image") -> images++
                element.hasLocalName("script") || element.hasLocalName("style") -> Unit
                else -> text += element.textNodes().sumOf { node -> node.wholeText.count { !it.isWhitespace() } }
            }
        }
        if (text >= ENOUGH_TEXT && text > images * TEXT_PER_IMAGE) return true
    }
    return text > images * TEXT_PER_IMAGE
}

fun EpubReader.isVertical(): Boolean {
    val writingMode = packageDocument.elementsByLocalName("meta")
        .firstOrNull { it.attr("name") == "primary-writing-mode" }
        ?.attr("content")
        .orEmpty()
    if (writingMode.isNotBlank()) return writingMode.startsWith("vertical")
    val language = packageDocument.elementsByLocalName("language")
        .firstOrNull()
        ?.text()
        .orEmpty()
        .trim()
        .take(2)
        .lowercase()
    return when (packageDocument.elementsByLocalName("spine").firstOrNull()?.attr("page-progression-direction")) {
        "rtl" -> language !in RIGHT_TO_LEFT_LANGUAGES
        "ltr" -> false
        else -> language == "ja"
    }
}

private fun EpubReader.isFixedLayout(): Boolean = packageDocument.elementsByLocalName("meta").any { meta ->
    when {
        meta.attr("property") == "rendition:layout" -> meta.text().trim() == "pre-paginated"
        meta.attr("name") == "rendition:layout" -> meta.attr("content").trim() == "pre-paginated"
        meta.attr("name") == "fixed-layout" -> meta.attr("content").trim().equals("true", ignoreCase = true)
        else -> false
    }
}
