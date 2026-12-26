package com.canopus.chimareader.data

import java.io.File

object BookStorage {

    fun getBooksDirectory(context: android.content.Context): File {
        return File(context.filesDir, "novels")
    }

    fun getBookDirectory(context: android.content.Context, bookId: String): File {
        return File(getBooksDirectory(context), bookId)
    }

    inline fun <reified T> save(`object`: T, directory: File, fileName: String) where T : Any {
        val targetFile = File(directory, fileName)
        directory.mkdirs()
        val data = kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.serializer<T>(),
            `object`,
        )
        targetFile.writeText(data)
        if (fileName == FileNames.statistics) chimahon.widget.ImmersionWidgetSignals.notifyStatsChanged()
    }

    inline fun <reified T> load(directory: File, fileName: String): T? {
        val file = File(directory, fileName)
        if (!file.exists()) return null
        return try {
            val content = file.readText()
            kotlinx.serialization.json.Json.decodeFromString<T>(content)
        } catch (e: Exception) {
            null
        }
    }
    fun saveBookmark(bookmark: Bookmark, directory: File) {
        save(bookmark, directory, FileNames.bookmark)
    }

    fun loadBookmark(directory: File): Bookmark? {
        return load(directory, FileNames.bookmark)
    }

    fun loadBookInfo(directory: File): BookInfo? {
        return load(directory, FileNames.bookinfo)
    }

    fun saveMetadata(metadata: BookMetadata, directory: File) {
        save(metadata, directory, FileNames.metadata)
    }

    fun loadMetadata(directory: File): BookMetadata? {
        return load(directory, FileNames.metadata)
    }

    fun saveStatistics(statistics: List<Statistics>, directory: File) {
        save(statistics, directory, FileNames.statistics)
    }

    fun loadStatistics(directory: File): List<Statistics>? {
        return load(directory, FileNames.statistics)
    }

    fun loadAllBooks(context: android.content.Context): List<BookMetadata> {
        val booksDir = getBooksDirectory(context)
        if (!booksDir.exists()) return emptyList()

        return loadStoredBookDirs(booksDir)
            .groupBy { bookIdentityKey(it.metadata) }
            .map { (_, dupes) ->
                if (dupes.size == 1) {
                    dupes.first().metadata
                } else {
                    dupes.minWith(
                        compareBy<StoredBookDir>(
                            { it.metadata.isGhost },
                            { it.directory.name != bookIdentityKey(it.metadata) },
                            { -it.metadata.lastAccess },
                        ),
                    ).metadata
                }
            }
    }

    fun bookIdentityKey(metadata: BookMetadata): String {
        val titleKey = metadata.title?.trim()?.lowercase().orEmpty()
        val authorKey = metadata.author?.trim()?.lowercase().orEmpty()
        if (titleKey.isNotEmpty() || authorKey.isNotEmpty()) {
            return md5Hex("$titleKey|$authorKey")
        }

        metadata.hash?.takeIf { it.isNotBlank() }?.let { return it }

        return metadata.id
    }

    private fun loadStoredBookDirs(booksDir: File): List<StoredBookDir> {
        if (!booksDir.exists()) return emptyList()

        return booksDir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { bookDir ->
                val metadata = loadMetadata(bookDir)?.copy(id = bookDir.name, folder = bookDir.name)
                    ?: return@mapNotNull null
                StoredBookDir(bookDir, metadata)
            }
            .orEmpty()
    }

    private data class StoredBookDir(
        val directory: File,
        val metadata: BookMetadata,
    )
}
