package chimahon.novel.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import chimahon.novel.data.epub.NativeEpubBook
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
        onRelease = { it.show(null) },
        update = {
            it.settings = settings
            it.show(image)
        },
    )
}

internal fun ReaderListener.turnSection(forward: Boolean) = if (forward) onNextSection() else onPreviousSection()

@SuppressLint("ViewConstructor")
private class ImageSectionView(context: Context, private val listener: ReaderListener) : ReaderPageImageView(context) {
    var settings = ReaderSettings()
    private var image: ByteArray? = null
    private val detector = GestureDetector(context, Gestures())

    fun show(newImage: ByteArray?) {
        if (newImage === image) return
        recycle()
        image = newImage ?: return
        val source = newImage.inputStream().source().buffer()
        setImage(source, ImageUtil.isAnimatedAndSupported(source.peek()), Config(zoomDuration = 500))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        detector.onTouchEvent(event)
        super.dispatchTouchEvent(event)
        return true
    }

    private inner class Gestures : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val zone = tapZoneAt(e.x, e.y, width, height, settings, settings.verticalWriting)
            zone.dispatch(listener) { listener.turnSection(it) }
            return true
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
