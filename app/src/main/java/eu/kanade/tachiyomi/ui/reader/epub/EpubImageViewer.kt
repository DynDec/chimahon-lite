package eu.kanade.tachiyomi.ui.reader.epub

import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import chimahon.anki.AnkiProfile
import chimahon.novel.ui.reader.setImage
import chimahon.ocr.OcrLanguage
import chimahon.ocr.effectiveScanResolution
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.data.ocr.recognizePage
import eu.kanade.tachiyomi.ui.player.controls.toPlayerVideoOcrBlocks
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun EpubImageViewer(
    image: ByteArray,
    profile: AnkiProfile,
    onDismissRequest: () -> Unit,
    onCopy: () -> Unit,
    onSave: () -> Unit,
    onLookup: (text: String, sentence: String, offset: Int, anchor: RectF, isVertical: Boolean) -> Unit,
    onDismissLookup: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf<ReaderPageImageView?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    BackHandler(onBack = onDismissRequest)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        key(image) {
            AndroidView(
                factory = {
                    ReaderPageImageView(it).apply {
                        ocrEnabled = true
                        ocrOutlineVisible = true
                        ocrScanResolution = effectiveScanResolution(profile.scanResolution, profile.languageCode)
                        setImage(image)
                        view = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.recycle() },
                update = {
                    it.onShowOcrPopup = { text, sentence, offset, x, y, width, height, isVertical, _, _ ->
                        onLookup(text, sentence, offset, RectF(x, y, x + width, y + height), isVertical)
                    }
                    it.onDismissOcrPopup = onDismissLookup
                },
            )
        }
        if (isScanning) CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .systemBarsPadding(),
        ) {
            ImageAction(Icons.Outlined.Close, MR.strings.action_close, onClick = onDismissRequest)
            Spacer(modifier = Modifier.weight(1f))
            ImageAction(Icons.Outlined.DocumentScanner, MR.strings.epub_find_text, enabled = !isScanning) {
                scope.launch {
                    isScanning = true
                    val language = OcrLanguage.entries.find { it.bcp47.equals(profile.languageCode, ignoreCase = true) }
                        ?: OcrLanguage.JAPANESE
                    try {
                        val blocks = withIOContext {
                            recognizePage(image, language).toPlayerVideoOcrBlocks(language.bcp47)
                        }
                        view?.setOcrBlocks(blocks)
                        context.toast(if (blocks.isEmpty()) MR.strings.ocr_no_text else MR.strings.ocr_tap_text)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e)
                        context.toast(MR.strings.ocr_capture_failed)
                    } finally {
                        isScanning = false
                    }
                }
            }
            ImageAction(Icons.Outlined.ContentCopy, MR.strings.action_copy_to_clipboard, onClick = onCopy)
            ImageAction(Icons.Outlined.Save, MR.strings.action_save, onClick = onSave)
        }
    }
}

@Composable
private fun ImageAction(icon: ImageVector, titleRes: StringResource, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.Black.copy(alpha = 0.5f),
            contentColor = Color.White,
        ),
    ) {
        Icon(icon, contentDescription = stringResource(titleRes))
    }
}
