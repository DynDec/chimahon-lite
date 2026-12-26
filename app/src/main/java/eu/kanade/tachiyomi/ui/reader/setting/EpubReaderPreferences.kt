package eu.kanade.tachiyomi.ui.reader.setting

import android.content.Context
import chimahon.novel.ui.reader.ReaderSettings
import chimahon.novel.ui.reader.TapHudZone
import com.canopus.chimareader.data.FontManager
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.i18n.MR

class EpubReaderPreferences(private val preferenceStore: PreferenceStore) {

    fun theme() = preferenceStore.getEnum("epub_reader_theme", Theme.SYSTEM)
    fun font() = preferenceStore.getString("epub_reader_font", FontManager.defaultFonts.first())
    fun fontSize() = preferenceStore.getInt("epub_reader_font_size", 18)
    fun lineHeightTenths() = preferenceStore.getInt("epub_reader_line_height", 16)
    fun characterSpacingHundredths() = preferenceStore.getInt("epub_reader_character_spacing", 0)
    fun paragraphSpacingTenths() = preferenceStore.getInt("epub_reader_paragraph_spacing", 0)
    fun horizontalMargin() = preferenceStore.getInt("epub_reader_horizontal_margin", 10)
    fun verticalMargin() = preferenceStore.getInt("epub_reader_vertical_margin", 10)
    fun writingDirection() = preferenceStore.getEnum("epub_reader_writing_direction", WritingDirection.AUTOMATIC)
    fun continuousScroll() = preferenceStore.getBoolean("epub_reader_continuous_scroll", false)
    fun hideFurigana() = preferenceStore.getBoolean("epub_reader_hide_furigana", false)
    fun justifyText() = preferenceStore.getBoolean("epub_reader_justify_text", false)
    fun tapZonePercent() = preferenceStore.getInt("epub_reader_tap_zone", 20)
    fun invertTapZones() = preferenceStore.getBoolean("epub_reader_invert_tap_zones", false)
    fun menuTapZone() = preferenceStore.getEnum("epub_reader_menu_tap_zone", TapHudZone.EDGES)
    fun progressFormat() = preferenceStore.getEnum("epub_reader_progress_format", ProgressFormat.PAGES)

    fun changes(): Flow<Any> = listOf(
        theme(),
        font(),
        fontSize(),
        lineHeightTenths(),
        characterSpacingHundredths(),
        paragraphSpacingTenths(),
        horizontalMargin(),
        verticalMargin(),
        writingDirection(),
        continuousScroll(),
        hideFurigana(),
        justifyText(),
        tapZonePercent(),
        invertTapZones(),
        menuTapZone(),
    ).map { it.changes().drop(1) }.merge()

    fun settings(context: Context, isVerticalBook: Boolean): ReaderSettings {
        val theme = theme().get()
        val font = font().get()
        val defaults = ReaderSettings()
        return ReaderSettings(
            fontSize = fontSize().get().toDouble(),
            lineHeight = lineHeightTenths().get() / 10.0,
            characterSpacing = characterSpacingHundredths().get() / 100.0,
            paragraphSpacing = paragraphSpacingTenths().get() / 10.0,
            horizontalPadding = horizontalMargin().get().toDouble(),
            verticalPadding = verticalMargin().get().toDouble(),
            sansSerif = font == FontManager.defaultFonts.last(),
            fontPath = font.takeIf { it !in FontManager.defaultFonts }
                ?.let { FontManager.getFontFile(context, it) }
                ?.path,
            backgroundColor = theme.background?.toInt() ?: defaults.backgroundColor,
            textColor = theme.text?.toInt() ?: defaults.textColor,
            verticalWriting = writingDirection().get().isVertical ?: isVerticalBook,
            justifyText = justifyText().get(),
            hideFurigana = hideFurigana().get(),
            tapZonePercent = tapZonePercent().get(),
            tapHudZone = menuTapZone().get(),
            invertTapZones = invertTapZones().get(),
            continuousMode = continuousScroll().get(),
        )
    }

    enum class Theme(val titleRes: StringResource, val background: Long?, val text: Long?) {
        SYSTEM(MR.strings.theme_system, null, null),
        LIGHT(MR.strings.theme_light, 0xFFFFFFFF, 0xFF000000),
        SEPIA(MR.strings.epub_theme_sepia, 0xFFF2E2C9, 0xFF000000),
        DARK(MR.strings.theme_dark, 0xFF1C1C1E, 0xFFE0E0E0),
        BLACK(MR.strings.black_background, 0xFF000000, 0xFFD0D0D0),
    }

    enum class WritingDirection(val titleRes: StringResource, val isVertical: Boolean?) {
        AUTOMATIC(MR.strings.zoom_start_automatic, null),
        VERTICAL(MR.strings.tapping_inverted_vertical, true),
        HORIZONTAL(MR.strings.tapping_inverted_horizontal, false),
    }

    enum class ProgressFormat(val titleRes: StringResource) {
        PAGES(MR.strings.epub_progress_pages),
        CHARACTERS(MR.strings.epub_progress_characters),
        PERCENTAGE(MR.strings.epub_progress_percentage),
        NONE(MR.strings.none),
    }
}
