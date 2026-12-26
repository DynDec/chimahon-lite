package eu.kanade.tachiyomi.ui.reader.epub

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import chimahon.MediaInfo
import chimahon.novel.ui.reader.NativeImageSectionView
import chimahon.novel.ui.reader.NativeReaderView
import chimahon.novel.ui.reader.ReaderController
import chimahon.novel.ui.reader.ReaderListener
import chimahon.novel.ui.reader.ReaderTarget
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.reader.ReaderProgressIndicator
import eu.kanade.presentation.reader.components.ChapterNavigator
import eu.kanade.tachiyomi.ui.reader.setting.EpubReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
fun EpubReaderScreen(
    viewModel: EpubReaderViewModel,
    lookup: EpubLookup,
    controller: ReaderController,
    listener: ReaderListener,
    navigateUp: () -> Unit,
    onClickTitle: () -> Unit,
) {
    val preferences = remember { Injekt.get<EpubReaderPreferences>() }
    val readerPreferences = remember { Injekt.get<ReaderPreferences>() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isFullscreen by readerPreferences.fullscreen().collectAsState()
    val theme by preferences.theme().collectAsState()
    val progressFormat by preferences.progressFormat().collectAsState()
    val book = state.book
    val target = state.target
    val manga = state.manga
    val scanWholeWord = remember(manga?.id) { manga != null && lookup.scansWholeWords(manga) }
    val settings = state.settings.copy(scanWholeWord = scanWholeWord).run {
        if (theme != EpubReaderPreferences.Theme.SYSTEM) return@run this
        copy(
            backgroundColor = MaterialTheme.colorScheme.background.toArgb(),
            textColor = MaterialTheme.colorScheme.onBackground.toArgb(),
        )
    }
    LaunchedEffect(manga?.id) { manga?.let(lookup::warmUp) }
    LaunchedEffect(target?.id) { lookup.dismiss() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(settings.backgroundColor)),
    ) {
        val pageModifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(if (isFullscreen) WindowInsets.displayCutout else WindowInsets.systemBars)
        when {
            book == null || target == null -> LoadingScreen()
            book.sections[target.section].isImage -> NativeImageSectionView(
                book = book,
                section = target.section,
                settings = settings,
                controller = controller,
                listener = listener,
                modifier = pageModifier,
                isMenuVisible = state.isMenuVisible,
            )
            else -> NativeReaderView(
                book = book,
                target = target,
                settings = settings,
                controller = controller,
                listener = listener,
                modifier = pageModifier,
                isPopupActive = lookup.isActive,
                isMenuVisible = state.isMenuVisible,
            )
        }
        if (!state.isMenuVisible) {
            state.progressText(progressFormat)?.let {
                ReaderProgressIndicator(
                    text = it,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding(),
                )
            }
        }
        ReaderBars(
            state = state,
            navigateUp = navigateUp,
            onClickTitle = onClickTitle,
            onSeek = viewModel::seek,
            onClickNextChapter = viewModel::openNextChapter,
            onClickPreviousChapter = viewModel::openPreviousChapter,
            onClickDialog = viewModel::showDialog,
        )
        ReaderDialogs(state, viewModel, preferences, readerPreferences)
        val image = state.image
        if (image != null && manga != null) {
            EpubImageViewer(
                image = image.bytes,
                profile = remember(manga.id) { lookup.profile(manga) },
                onDismissRequest = {
                    lookup.dismiss()
                    viewModel.closeImage()
                },
                onCopy = viewModel::copyImage,
                onSave = viewModel::saveImage,
                onLookup = { text, sentence, offset, anchor, isVertical ->
                    lookup.lookUp(manga, text, sentence, anchor, isVertical, offset)
                },
                onDismissLookup = lookup::dismiss,
            )
        }
        if (manga != null) {
            lookup.Popup(
                manga = manga,
                mediaInfo = MediaInfo(
                    mangaTitle = manga.title,
                    chapterName = state.chapter?.name.orEmpty(),
                    progress = state.percent?.div(100.0),
                ),
                onDismiss = listener::onDismissPopup,
                onTermMatched = { charCount ->
                    if (image == null) controller.commands?.highlightSelection(charCount)?.let(lookup::moveAnchor)
                },
            )
        }
    }
}

private fun EpubReaderViewModel.State.progressText(format: EpubReaderPreferences.ProgressFormat): String? {
    val place = place ?: return null
    return when (format) {
        EpubReaderPreferences.ProgressFormat.PAGES -> "${place.page + 1} / ${place.pageCount}"
        EpubReaderPreferences.ProgressFormat.CHARACTERS ->
            length?.let { "${it.charactersBefore(place.section, place.fraction)} / ${it.characters}" }
        EpubReaderPreferences.ProgressFormat.PERCENTAGE -> percent?.let { "$it%" }
        EpubReaderPreferences.ProgressFormat.NONE -> null
    }
}

@Composable
private fun ReaderDialogs(
    state: EpubReaderViewModel.State,
    viewModel: EpubReaderViewModel,
    preferences: EpubReaderPreferences,
    readerPreferences: ReaderPreferences,
) {
    val onDismissRequest = { viewModel.showDialog(null) }
    val onJump = { target: ReaderTarget ->
        viewModel.showDialog(null)
        viewModel.jumpTo(target)
    }
    when (state.dialog) {
        EpubReaderViewModel.Dialog.CONTENTS -> EpubContentsSheet(state, onDismissRequest, onJump)
        EpubReaderViewModel.Dialog.SEARCH ->
            state.book?.let { EpubSearchSheet(it, onDismissRequest, onJump) }
        EpubReaderViewModel.Dialog.SETTINGS ->
            EpubAppearanceSheet(preferences, readerPreferences, onDismissRequest)
        null -> Unit
    }
}

@Composable
private fun BoxScope.ReaderBars(
    state: EpubReaderViewModel.State,
    navigateUp: () -> Unit,
    onClickTitle: () -> Unit,
    onSeek: (percent: Int) -> Unit,
    onClickNextChapter: () -> Unit,
    onClickPreviousChapter: () -> Unit,
    onClickDialog: (EpubReaderViewModel.Dialog) -> Unit,
) {
    val barColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp).copy(alpha = 0.95f)
    AnimatedVisibility(
        visible = state.isMenuVisible,
        enter = slideInVertically { -it },
        exit = slideOutVertically { -it },
    ) {
        AppBar(
            title = state.manga?.title,
            subtitle = state.chapter?.name,
            navigateUp = navigateUp,
            backgroundColor = Color.Transparent,
            modifier = Modifier
                .background(barColor)
                .clickable(onClick = onClickTitle),
        )
    }
    AnimatedVisibility(
        visible = state.isMenuVisible,
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val percent = state.percent ?: 0
        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
            ChapterNavigator(
                isRtl = state.settings.verticalWriting,
                isVerticalSlider = false,
                onNextChapter = onClickNextChapter,
                enabledNext = state.hasNextChapter,
                onPreviousChapter = onClickPreviousChapter,
                enabledPrevious = state.hasPreviousChapter,
                currentPage = percent.coerceAtLeast(1),
                currentPageText = "$percent",
                totalPages = if (state.length == null) 0 else 100,
                onPageIndexChange = { onSeek(it + 1) },
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(barColor)
                    .pointerInput(Unit) {}
                    .navigationBarsPadding(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BarButton(
                    icon = Icons.Outlined.FormatListNumbered,
                    titleRes = MR.strings.contents,
                    enabled = state.contents.isNotEmpty(),
                    onClick = { onClickDialog(EpubReaderViewModel.Dialog.CONTENTS) },
                )
                BarButton(
                    icon = Icons.Outlined.Search,
                    titleRes = MR.strings.action_search,
                    onClick = { onClickDialog(EpubReaderViewModel.Dialog.SEARCH) },
                )
                BarButton(
                    icon = Icons.Outlined.Settings,
                    titleRes = MR.strings.action_settings,
                    onClick = { onClickDialog(EpubReaderViewModel.Dialog.SETTINGS) },
                )
            }
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, titleRes: StringResource, onClick: () -> Unit, enabled: Boolean = true) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary),
    ) {
        Icon(icon, contentDescription = stringResource(titleRes))
    }
}
