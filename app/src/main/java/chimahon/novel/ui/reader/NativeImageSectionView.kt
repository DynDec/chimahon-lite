package chimahon.novel.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import chimahon.novel.data.epub.NativeEpubBook
import eu.kanade.tachiyomi.ui.reader.viewer.GestureDetectorWithLongTap
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import okio.buffer
import okio.source
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.ImageUtil

@Composable
fun NativeImageSectionView(
    book: NativeEpubBook,
    section: Int,
    settings: ReaderSettings,
    controller: ReaderController,
    listener: ReaderListener,
    modifier: Modifier = Modifier,
    isMenuVisible: Boolean = false,
) {
    val image by produceState<ByteArray?>(null, book, section) {
        value = null
        value = withIOContext { book.readBytes(book.sections[section].path) }
    }
    LaunchedEffect(book, section) {
        listener.onPositionChanged(section, progress = 0.0, page = 0, pageCount = 1, atEnd = true)
    }
    DisposableEffect(controller, listener) {
        val commands = object : ReaderCommands {
            override fun paginate(forward: Boolean) = listener.turnSection(forward)
        }
        controller.commands = commands
        onDispose { if (controller.commands === commands) controller.commands = null }
    }
    AndroidView(
        factory = { ImageSectionView(it, listener) },
        modifier = modifier,
        onRelease = { it.show(null, null) },
        update = {
            it.settings = settings
            it.isMenuVisible = isMenuVisible
            it.show(image, book.sections[section].path)
        },
    )
}

internal fun ReaderListener.turnSection(forward: Boolean) = if (forward) onNextSection() else onPreviousSection()

internal fun ReaderPageImageView.setImage(image: ByteArray) {
    val source = image.inputStream().source().buffer()
    setImage(source, ImageUtil.isAnimatedAndSupported(source.peek()), ReaderPageImageView.Config(zoomDuration = 500))
}

@SuppressLint("ViewConstructor")
private class ImageSectionView(context: Context, private val listener: ReaderListener) : ReaderPageImageView(context) {
    var settings = ReaderSettings()
    var isMenuVisible = false
    private var image: ByteArray? = null
    private var path: String? = null
    private val detector = GestureDetectorWithLongTap(context, Gestures())

    fun show(newImage: ByteArray?, newPath: String?) {
        path = newPath
        if (newImage === image) return
        recycle()
        image = newImage ?: return
        setImage(newImage)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        detector.onTouchEvent(event)
        super.dispatchTouchEvent(event)
        return true
    }

    private inner class Gestures : GestureDetectorWithLongTap.Listener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val zone = tapZoneAt(e.x, e.y, width, height, settings, settings.verticalWriting)
            if (zone == TapZone.CENTER && !isMenuVisible) {
                openImage()
            } else {
                zone.dispatch(listener) { listener.turnSection(it) }
            }
            return true
        }

        override fun onLongTapConfirmed(ev: MotionEvent) = openImage()

        private fun openImage() {
            path?.let(listener::onImageClicked)
        }

        override fun onFling(start: MotionEvent?, end: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (canPanLeft() || canPanRight()) return false
            val forward = swipeDirection(
                start ?: return false,
                end,
                velocityX,
                settings.swipeThreshold,
                settings.verticalWriting,
            ) ?: return false
            listener.turnSection(forward)
            return true
        }
    }
}
