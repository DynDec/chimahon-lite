package chimahon.audio

import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class WordAudioServiceSourcesTest {

    private val store = InMemoryPreferenceStore()

    private val preferences = object : WordAudioPreferences {
        override fun wordAudioLanguage() = "ja"
        override fun wordAudioEnabled() = store.getBoolean("enabled", true)
        override fun wordAudioAutoplay() = store.getBoolean("autoplay", false)
        override fun wordAudioSources() = store.getString("sources", "[]")
        override fun wordAudioLocalPath() = store.getString("local_path", "")
        override fun wordAudioLocalUri() = store.getString("local_uri", "")
        override fun wordAudioLocalEnabled() = store.getBoolean("local_enabled", false)
    }

    private val service = WordAudioService(mockk(), preferences, mockk())

    @Test
    fun `default sources follow the language of the lookup`() {
        assertEquals(
            PronunciationSources.defaults("ko").map { it.url },
            service.getEnabledSources("ko").map { it.url },
        )
    }

    @Test
    fun `default sources fall back to the active profile without a language`() {
        assertEquals(
            PronunciationSources.defaults("ja").map { it.url },
            service.getEnabledSources().map { it.url },
        )
    }
}
