package eu.kanade.tachiyomi.ui.reader.epub

import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import chimahon.novel.data.epub.NativeEpubBook
import chimahon.novel.ui.reader.ReaderTarget
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.reader.ContentsItem
import kotlinx.coroutines.delay
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.showSoftKeyboard

@Composable
fun EpubContentsSheet(
    state: EpubReaderViewModel.State,
    onDismissRequest: () -> Unit,
    onClick: (ReaderTarget) -> Unit,
) {
    val currentEntry = state.currentContentsEntry
    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        LazyColumn(
            state = rememberLazyListState(currentEntry.coerceAtLeast(0)),
            modifier = Modifier.heightIn(min = 200.dp, max = 500.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
        ) {
            itemsIndexed(state.contents) { index, entry ->
                ContentsItem(
                    title = entry.title,
                    label = state.length?.let { "${it.percentBefore(entry.section, entry.fraction)}%" }.orEmpty(),
                    level = entry.level,
                    isCurrent = index == currentEntry,
                    onClick = { onClick(ReaderTarget(entry.section, fragment = entry.fragment)) },
                )
            }
        }
    }
}

@Composable
fun EpubSearchSheet(
    book: NativeEpubBook,
    onDismissRequest: () -> Unit,
    onClick: (ReaderTarget) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val text = query.trim()
    val results by produceState<List<NativeEpubBook.SearchResult>?>(null, book, text) {
        value = null
        if (text.isEmpty()) return@produceState
        delay(SEARCH_DELAY)
        value = withIOContext { book.search(text, MAX_SEARCH_RESULTS) }
    }
    val focusManager = LocalFocusManager.current

    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
        Column(modifier = Modifier.imePadding().heightIn(min = 200.dp, max = 500.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .showSoftKeyboard(true),
                placeholder = { Text(stringResource(MR.strings.action_search_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                singleLine = true,
            )
            if (results?.isEmpty() == true) {
                Text(
                    text = stringResource(MR.strings.no_results_found),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(16.dp),
                )
            }
            LazyColumn {
                itemsIndexed(results.orEmpty()) { index, result ->
                    if (index > 0) HorizontalDivider()
                    Text(
                        text = result.text,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onClick(ReaderTarget(result.section, offset = result.offset)) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

private const val SEARCH_DELAY = 300L
private const val MAX_SEARCH_RESULTS = 200
