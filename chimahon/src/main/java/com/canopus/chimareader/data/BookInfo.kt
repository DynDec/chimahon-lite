package com.canopus.chimareader.data

import kotlinx.serialization.Serializable

@Serializable
data class ChapterInfo(
    val spineIndex: Int?,
    val currentTotal: Int,
    val chapterCount: Int,
)

@Serializable
data class BookInfo(
    val characterCount: Int,
    val chapterInfo: Map<String, ChapterInfo>,
)
