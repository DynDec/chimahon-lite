package eu.kanade.tachiyomi.ui.reader.epub

import android.content.Context
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chimahon.DictionaryRepository
import chimahon.DictionaryRepository.LookupResult2
import chimahon.MediaInfo
import chimahon.anki.AnkiProfile
import chimahon.ocr.shouldScanWholeWord
import eu.kanade.tachiyomi.data.cache.MangaCoverReader
import eu.kanade.tachiyomi.ui.dictionary.DictionaryNativeWarmup
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.dictionary.getDictionaryPaths
import eu.kanade.tachiyomi.ui.reader.viewer.OcrLookupPopup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class EpubLookup(private val context: Context, private val scope: CoroutineScope) {
    private data class Request(
        val text: String,
        val sentence: String,
        val offset: Int,
        val anchor: RectF,
        val isVertical: Boolean,
        val profile: AnkiProfile,
        val result: Deferred<LookupResult2>,
    )

    private val dictionaryPreferences: DictionaryPreferences = Injekt.get()
    private val repository: DictionaryRepository = Injekt.get()
    private var request by mutableStateOf<Request?>(null)
    private var navigate: ((Int) -> Unit)? = null

    val isActive: Boolean
        get() = request != null

    fun profile(manga: Manga): AnkiProfile =
        dictionaryPreferences.profileResolver.resolve(mangaId = manga.id, sourceId = manga.source)

    fun scansWholeWords(manga: Manga): Boolean =
        profile(manga).let { shouldScanWholeWord(it.scanResolution, it.languageCode) }

    fun warmUp(manga: Manga) {
        DictionaryNativeWarmup.warm(context)
        scope.launch(Dispatchers.Default) {
            val profile = profile(manga)
            repository.warmUp(getDictionaryPaths(context, profile), profile.id)
        }
    }

    fun lookUp(
        manga: Manga,
        text: String,
        sentence: String,
        anchor: RectF,
        isVertical: Boolean,
        offset: Int = sentence.positionOf(text),
    ) {
        dismiss()
        val profile = profile(manga)
        val result = scope.async(Dispatchers.Default) {
            repository.lookupWithSearchResolution(text, getDictionaryPaths(context, profile), profile)
        }
        request = Request(text, sentence, offset, anchor, isVertical, profile, result)
    }

    fun moveAnchor(anchor: RectF) {
        request = request?.copy(anchor = anchor)
    }

    fun dismiss() {
        request?.result?.cancel()
        request = null
    }

    val usesVolumeKeys: Boolean
        get() = isActive && dictionaryPreferences.volumeKeyNavigation().get()

    fun showEntry(step: Int) {
        navigate?.invoke(step)
    }

    @Composable
    fun Popup(manga: Manga, mediaInfo: MediaInfo, onDismiss: () -> Unit, onTermMatched: (charCount: Int) -> Unit) {
        val request = request ?: return
        BackHandler(onBack = onDismiss)
        OcrLookupPopup(
            lookupString = request.text,
            fullText = request.sentence,
            charOffset = request.offset,
            onDismiss = onDismiss,
            repository = repository,
            anchorX = request.anchor.left,
            anchorY = request.anchor.top,
            anchorWidth = request.anchor.width(),
            anchorHeight = request.anchor.height(),
            isVertical = request.isVertical,
            activeProfile = request.profile,
            type = "novel",
            mediaInfo = mediaInfo,
            onRequestCover = { MangaCoverReader().read(manga) },
            initialLookupDeferred = request.result,
            usePopup = false,
            onTermMatched = { charCount, _ ->
                if (this.request?.result === request.result) onTermMatched(charCount)
            },
            onNativeNavigateReady = { navigate = it },
            titleId = manga.id.toString(),
        )
    }

    private companion object {
        const val SENTENCE_MATCH_LENGTH = 8

        fun String.positionOf(text: String): Int =
            indexOf(text).takeIf { it >= 0 } ?: indexOf(text.take(SENTENCE_MATCH_LENGTH)).coerceAtLeast(0)
    }
}
