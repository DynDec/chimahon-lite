package eu.kanade.tachiyomi.ui.reader.epub

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import chimahon.novel.ui.reader.NativeImageSectionView
import chimahon.novel.ui.reader.NativeReaderView
import chimahon.novel.ui.reader.ReaderController
import chimahon.novel.ui.reader.ReaderListener
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.reader.ReaderPageIndicator
import eu.kanade.presentation.reader.components.ChapterNavigator
import tachiyomi.presentation.core.screens.LoadingScreen

@Composable
fun EpubReaderScreen(
    state: EpubReaderViewModel.State,
    isFullscreen: Boolean,
    showPageNumber: Boolean,
    controller: ReaderController,
    listener: ReaderListener,
    navigateUp: () -> Unit,
    onClickTitle: () -> Unit,
    onSeek: (percent: Int) -> Unit,
    onClickNextChapter: () -> Unit,
    onClickPreviousChapter: () -> Unit,
) {
    val book = state.book
    val target = state.target
    val settings = state.settings.copy(
        backgroundColor = MaterialTheme.colorScheme.background.toArgb(),
        textColor = MaterialTheme.colorScheme.onBackground.toArgb(),
    )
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
            )
            else -> NativeReaderView(
                book = book,
                target = target,
                settings = settings,
                controller = controller,
                listener = listener,
                modifier = pageModifier,
                isMenuVisible = state.isMenuVisible,
            )
        }
        val place = state.place
        if (place != null && showPageNumber && !state.isMenuVisible) {
            ReaderPageIndicator(
                currentPage = "${place.page + 1}",
                totalPages = place.pageCount,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
            )
        }
        ReaderBars(
            state = state,
            navigateUp = navigateUp,
            onClickTitle = onClickTitle,
            onSeek = onSeek,
            onClickNextChapter = onClickNextChapter,
            onClickPreviousChapter = onClickPreviousChapter,
        )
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
) {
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
                .background(MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp).copy(alpha = 0.95f))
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
        Box(modifier = Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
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
        }
    }
}
