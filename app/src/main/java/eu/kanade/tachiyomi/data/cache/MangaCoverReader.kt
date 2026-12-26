package eu.kanade.tachiyomi.data.cache

import android.app.Application
import android.content.Context
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.image.LocalCoverManager
import tachiyomi.source.local.image.LocalCoverReference
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

class MangaCoverReader(
    private val coverManager: LocalCoverManager = Injekt.get(),
    private val coverCache: CoverCache = Injekt.get(),
    private val context: Context = Injekt.get<Application>(),
) {
    suspend fun read(manga: Manga): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val url = manga.thumbnailUrl
            val cached = coverCache.getCustomCoverFile(manga.id).takeIf { it.isFile }
                ?: coverCache.getCoverFile(url)?.takeIf { it.isFile }
            when {
                cached != null -> cached.readBytes()
                url == null -> null
                LocalCoverReference.isReference(url) -> coverManager.read(url)
                url.startsWith("content://") ->
                    context.contentResolver.openInputStream(url.toUri())?.use { it.readBytes() }
                else -> File(url.removePrefix("file://")).takeIf { it.isFile }?.readBytes()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Could not read the cover of manga ${manga.id}" }
            null
        }
    }
}
