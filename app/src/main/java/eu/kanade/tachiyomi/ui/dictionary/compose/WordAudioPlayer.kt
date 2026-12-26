package eu.kanade.tachiyomi.ui.dictionary.compose

import android.media.MediaPlayer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import chimahon.audio.WordAudioService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Native word-audio playback for the Compose dictionary renderer — the Kotlin
 * counterpart of the WebView's `WordAudioBridge`. Uses the same
 * [WordAudioService] backend so both renderers play identical audio.
 */
object WordAudioPlayer {
    private var mediaPlayer: MediaPlayer? = null
    private var currentAudioFd: ParcelFileDescriptor? = null
    private var activePlayback: CompletableDeferred<Boolean>? = null

    private val service: WordAudioService by Injekt.injectLazy()

    fun availableSources(language: String) = service.getEnabledSources(language)

    /** Look up the first available audio URL for [term]/[reading] in [language] (suspend). */
    suspend fun findAudio(term: String, reading: String, language: String, sourceId: String? = null): String? =
        runCatching { service.findWordAudio(term, reading, sourceId, language).firstOrNull()?.url }.getOrNull()

    /**
     * Play a resolved audio [url] and suspend until playback finishes, fails, or is stopped.
     * Handles `chimahon-local://` file descriptors. Cancelling the caller stops the playback.
     */
    suspend fun playUrlAndAwait(url: String): Boolean = withContext(Dispatchers.Main.immediate) {
        stop()
        val finished = CompletableDeferred<Boolean>()
        activePlayback = finished
        try {
            val player = mediaPlayer ?: MediaPlayer().also { mediaPlayer = it }
            player.reset()
            if (url.startsWith("chimahon-local://")) {
                val uri = Uri.parse(url)
                val sourceId = uri.host ?: return@withContext false
                val filePath = uri.path?.substring(1) ?: return@withContext false
                val pfd = withContext(Dispatchers.IO) {
                    service.getAudioDataFd(filePath, sourceId)
                } ?: return@withContext false
                currentAudioFd = pfd
                player.setDataSource(pfd.fileDescriptor)
            } else {
                player.setDataSource(url)
            }
            player.setOnPreparedListener { it.start() }
            player.setOnCompletionListener { finished.complete(true) }
            player.setOnErrorListener { _, _, _ ->
                finished.complete(false)
                true
            }
            player.prepareAsync()
            finished.await()
        } catch (e: CancellationException) {
            stop()
            throw e
        } catch (e: Exception) {
            Log.e("WordAudioPlayer", "Error playing audio: $url", e)
            false
        } finally {
            if (activePlayback === finished) {
                activePlayback = null
            }
        }
    }

    fun stop() {
        activePlayback?.complete(true)
        activePlayback = null
        try {
            mediaPlayer?.stop()
            mediaPlayer?.reset()
        } catch (_: Exception) { }
        try {
            currentAudioFd?.close()
        } catch (_: Exception) { }
        currentAudioFd = null
    }
}
