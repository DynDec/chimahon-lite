package eu.kanade.tachiyomi.ui.reader.epub

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import chimahon.novel.ui.reader.TapHudZone
import com.canopus.chimareader.data.FontManager
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import eu.kanade.tachiyomi.ui.reader.setting.EpubReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import tachiyomi.core.common.preference.Preference
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

@Composable
fun EpubAppearanceSheet(
    preferences: EpubReaderPreferences,
    readerPreferences: ReaderPreferences,
    onDismissRequest: () -> Unit,
) {
    val tabTitles = persistentListOf(
        stringResource(MR.strings.epub_tab_text),
        stringResource(MR.strings.epub_tab_layout),
        stringResource(MR.strings.pref_category_general),
    )
    TabbedDialog(
        modifier = Modifier.heightIn(max = 420.dp),
        onDismissRequest = onDismissRequest,
        tabTitles = tabTitles,
    ) { page ->
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) { window?.setDimAmount(0f) }
        Column(
            modifier = Modifier
                .padding(vertical = TabbedDialogPaddings.Vertical)
                .verticalScroll(rememberScrollState()),
        ) {
            when (page) {
                0 -> TextPage(preferences)
                1 -> LayoutPage(preferences)
                2 -> GeneralPage(preferences, readerPreferences)
            }
        }
    }
}

@Composable
private fun TextPage(preferences: EpubReaderPreferences) {
    ChoiceItem(
        MR.strings.pref_category_theme,
        preferences.theme(),
        EpubReaderPreferences.Theme.entries,
        EpubReaderPreferences.Theme::titleRes,
    )
    FontItem(preferences.font())
    StepItem(MR.strings.pref_player_subtitle_font_size, preferences.fontSize(), 10..40)
    StepItem(MR.strings.epub_line_height, preferences.lineHeightTenths(), 10..30) { "${it / 10}.${it % 10}" }
    CheckboxItem(stringResource(MR.strings.epub_hide_furigana), preferences.hideFurigana())
}

@Composable
private fun LayoutPage(preferences: EpubReaderPreferences) {
    ChoiceItem(
        MR.strings.epub_writing_direction,
        preferences.writingDirection(),
        EpubReaderPreferences.WritingDirection.entries,
        EpubReaderPreferences.WritingDirection::titleRes,
    )
    CheckboxItem(stringResource(MR.strings.epub_continuous_scroll), preferences.continuousScroll())
    CheckboxItem(stringResource(MR.strings.epub_justify_text), preferences.justifyText())
    StepItem(MR.strings.epub_horizontal_margin, preferences.horizontalMargin(), 0..40) { "$it%" }
    StepItem(MR.strings.epub_vertical_margin, preferences.verticalMargin(), 0..40) { "$it%" }
    StepItem(MR.strings.epub_character_spacing, preferences.characterSpacingHundredths(), 0..30) { "$it%" }
    StepItem(MR.strings.epub_paragraph_spacing, preferences.paragraphSpacingTenths(), 0..20) { "${it * 10}%" }
}

@Composable
private fun GeneralPage(preferences: EpubReaderPreferences, readerPreferences: ReaderPreferences) {
    ChoiceItem(
        MR.strings.epub_progress,
        preferences.progressFormat(),
        EpubReaderPreferences.ProgressFormat.entries,
        EpubReaderPreferences.ProgressFormat::titleRes,
    )
    ChoiceItem(MR.strings.epub_menu_tap_zone, preferences.menuTapZone(), TapHudZone.entries) {
        when (it) {
            TapHudZone.EDGES -> MR.strings.epub_menu_tap_zone_edges
            TapHudZone.CENTER -> MR.strings.zoom_start_center
            TapHudZone.BOTH -> MR.strings.tapping_inverted_both
        }
    }
    StepItem(MR.strings.epub_tap_zone_size, preferences.tapZonePercent(), 0..40) { "$it%" }
    CheckboxItem(stringResource(MR.strings.pref_read_with_tapping_inverted), preferences.invertTapZones())
    CheckboxItem(stringResource(MR.strings.pref_read_with_volume_keys), readerPreferences.readWithVolumeKeys())
    CheckboxItem(
        stringResource(MR.strings.pref_read_with_volume_keys_inverted),
        readerPreferences.readWithVolumeKeysInverted(),
    )
    CheckboxItem(stringResource(MR.strings.pref_fullscreen), readerPreferences.fullscreen())
    CheckboxItem(stringResource(MR.strings.pref_keep_screen_on), readerPreferences.keepScreenOn())
}

@Composable
private fun FontItem(preference: Preference<String>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val selected by preference.collectAsState()
    var imported by remember { mutableStateOf(FontManager.getImportedFonts(context)) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            FontManager.importFont(context, uri)
            val fonts = FontManager.getImportedFonts(context)
            fonts.firstOrNull { it !in imported }?.let(preference::set)
            imported = fonts
        }
    }
    SettingsChipRow(MR.strings.pref_player_subtitle_font) {
        (FontManager.defaultFonts + imported).forEach { font ->
            FilterChip(
                selected = font == selected,
                onClick = { preference.set(font) },
                label = { Text(font) },
                trailingIcon = if (font == selected && font in imported) {
                    {
                        IconButton(
                            onClick = {
                                preference.delete()
                                FontManager.deleteFont(context, font)
                                imported = imported - font
                            },
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(MR.strings.action_delete))
                        }
                    }
                } else {
                    null
                },
            )
        }
        FilterChip(
            selected = false,
            onClick = { picker.launch("*/*") },
            label = { Icon(Icons.Outlined.Add, contentDescription = stringResource(MR.strings.action_add)) },
        )
    }
}

@Composable
private fun <T> ChoiceItem(
    titleRes: StringResource,
    preference: Preference<T>,
    choices: List<T>,
    choiceTitle: (T) -> StringResource,
) {
    val selected by preference.collectAsState()
    SettingsChipRow(titleRes) {
        choices.forEach { choice ->
            FilterChip(
                selected = choice == selected,
                onClick = { preference.set(choice) },
                label = { Text(stringResource(choiceTitle(choice))) },
            )
        }
    }
}

@Composable
private fun StepItem(
    titleRes: StringResource,
    preference: Preference<Int>,
    range: IntRange,
    format: (Int) -> String = Int::toString,
) {
    val value by preference.collectAsState()
    SliderItem(
        value = value,
        valueRange = range,
        label = stringResource(titleRes),
        valueString = format(value),
        onChange = preference::set,
    )
}
