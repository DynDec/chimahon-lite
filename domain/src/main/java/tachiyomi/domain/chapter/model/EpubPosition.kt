package tachiyomi.domain.chapter.model

data class EpubPosition(
    val sectionPath: String,
    val sectionIndex: Int,
    val fraction: Double,
)
