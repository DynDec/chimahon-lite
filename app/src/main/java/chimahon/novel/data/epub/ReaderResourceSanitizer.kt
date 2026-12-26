package chimahon.novel.data.epub

internal fun sanitizeReaderCss(css: String): String =
    strippedDeclarationRegex.replace(sanitizeCalibreCss(css), "")

private fun sanitizeCalibreCss(css: String): String {
    var didStripLineHeight = false
    val result = calibreRuleRegex.replace(css) { match ->
        val selector = match.groupValues[1]
        val declarations = match.groupValues[2].split(';')
        if (declarations.any { it.propertyName() == "line-height" }) {
            didStripLineHeight = true
        }
        val stripHeight = declarations.any { it.propertyName() in writingModeProperties }
        val cleaned = declarations
            .mapNotNull { it.sanitizeCalibreDeclaration(stripHeight) }
            .joinToString(separator = ";")
        "$selector{$cleaned}"
    }
    return if (didStripLineHeight) {
        result + "\nbody { line-height: 1.65; }\n"
    } else {
        result
    }
}

private fun String.sanitizeCalibreDeclaration(stripHeight: Boolean): String? =
    when (propertyName()) {
        in writingModeProperties -> null
        "line-height" -> null
        "height" -> if (stripHeight) null else this
        "text-indent" -> {
            val value = substringAfter(':', missingDelimiterValue = "").trim()
            if (value.startsWith("-")) this else " text-indent: 0"
        }
        else -> this
    }

private fun String.propertyName(): String =
    substringBefore(':')
        .trim()
        .lowercase()

private val calibreRuleRegex =
    Regex(
        """^(\s*\.(?:calibre\d*|body|c\d*|p\d+)\s*)\{(.*?)\}""",
        setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL),
    )

private val writingModeProperties = setOf(
    "writing-mode",
    "-webkit-writing-mode",
    "-epub-writing-mode",
)

private val strippedDeclarationRegex = Regex(
    """(?i)(?:^|(?<=[;{]))\s*(?:(?:-webkit-|-epub-)?writing-mode\s*:\s*[^;{}]+""" +
        """|(?:-epub-)?white-space\s*:\s*nowrap(?:\s*!\s*important)?)\s*;?""",
)
