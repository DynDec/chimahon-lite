package eu.kanade.presentation.util

import androidx.compose.runtime.Composable
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun chapterProgressText(lastPageRead: Long, isPercent: Boolean): String = if (isPercent) {
    stringResource(MR.strings.chapter_progress_percent, lastPageRead)
} else {
    stringResource(MR.strings.chapter_progress, lastPageRead + 1)
}
