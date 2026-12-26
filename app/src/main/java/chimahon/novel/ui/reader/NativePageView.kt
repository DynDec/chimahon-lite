package chimahon.novel.ui.reader

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.R
import androidx.core.animation.doOnEnd
import androidx.core.content.withStyledAttributes
import androidx.core.graphics.withTranslation
import chimahon.nativeepub.LongPressGate
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot

data class HighlightRect(val rect: RectF, val color: Int)

enum class SelectionHandle { START, END }

data class SelectionHandles(val start: PointF, val end: PointF) {
    fun tipOf(handle: SelectionHandle): PointF = if (handle == SelectionHandle.START) start else end
}

class NativePageView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onTap(view: NativePageView, x: Float, y: Float)
        fun onSwipe(forward: Boolean)
        fun onSelectionStart(view: NativePageView, x: Float, y: Float): Boolean
        fun onSelectionExtend(view: NativePageView, x: Float, y: Float)
        fun onHandleDrag(view: NativePageView, handle: SelectionHandle, x: Float, y: Float): SelectionHandle
        fun onSelectionEnd()
        fun onSelectionCleared()
    }

    var page = 0
    var contentLeft = 0
    var contentTop = 0
    var rightToLeft = true
    var swipeThreshold: Int? = null

    val hasBitmap: Boolean
        get() = bitmap != null

    private var bitmap: Bitmap? = null
    private var pageTurn: PageTurn? = null

    private var highlights = emptyList<HighlightRect>()
    private var selection = emptyList<RectF>()
    private var handles: SelectionHandles? = null

    private var touch: Touch = Touch.Free

    private val density = resources.displayMetrics.density
    private val handleRadius = density * 10f
    private val handleTouchRadius = density * 24f
    private val dragSlop = density * 3f
    private val handlePath = Path()
    private val handleBounds = RectF()

    private val highlightPaint by lazy { Paint() }
    private val selectionPaint by lazy { Paint().apply { color = 0x553F7DFF } }
    private val handlePaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF3F7DFF.toInt()
            context.withStyledAttributes(attrs = intArrayOf(R.attr.colorPrimary)) { color = getColor(0, color) }
        }
    }
    private val handleShadowPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000 } }

    private val detector by lazy {
        GestureDetector(context, GestureListener()).apply { setIsLongpressEnabled(false) }
    }
    private val longPress = lazy {
        LongPressGate(this) { x, y ->
            listener.onSelectionStart(this, x, y).also { started ->
                touch = if (started) Touch.Selecting(x, y) else Touch.Ignored
                if (started) {
                    claimGesture(true)
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
            }
        }
    }

    fun setBitmap(newBitmap: Bitmap?, animate: Boolean = false, forward: Boolean = true) {
        pageTurn?.animator?.cancel()
        val previous = bitmap.takeIf { animate && newBitmap != null }
        bitmap = newBitmap
        if (previous != null) {
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 160L
                interpolator = DecelerateInterpolator()
                addUpdateListener { invalidate() }
                doOnEnd {
                    pageTurn = null
                    invalidate()
                }
            }
            pageTurn = PageTurn(previous, forward, animator)
            animator.start()
        }
        invalidate()
    }

    fun setHighlights(rects: List<HighlightRect>) {
        if (highlights == rects) return
        highlights = rects
        invalidate()
    }

    fun setSelection(rects: List<RectF>, handles: SelectionHandles?) {
        if (selection == rects && this.handles == handles) return
        selection = rects
        this.handles = handles
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = bitmap ?: return
        val left = contentLeft.toFloat()
        val top = contentTop.toFloat()
        pageTurn?.let { turn ->
            val direction = if (turn.forward == rightToLeft) -1f else 1f
            canvas.drawBitmap(turn.previous, left - direction * width * turn.progress, top, null)
            canvas.drawBitmap(bitmap, left + direction * width * (1f - turn.progress), top, null)
            return
        }
        canvas.drawBitmap(bitmap, left, top, null)
        highlights.forEach { (rect, color) ->
            highlightPaint.color = color
            canvas.drawRect(rect, highlightPaint)
        }
        selection.forEach { rect ->
            val corner = (minOf(rect.width(), rect.height()) * 0.22f).coerceAtMost(density * 6f)
            canvas.drawRoundRect(rect, corner, corner, selectionPaint)
        }
        handles?.let { current ->
            SelectionHandle.entries.forEach { handle ->
                val tip = current.tipOf(handle)
                drawHandle(canvas, tip, handleCentre(tip, handle))
            }
        }
    }

    private fun drawHandle(canvas: Canvas, tip: PointF, centre: PointF) {
        val dx = tip.x - centre.x
        val dy = tip.y - centre.y
        val axis = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
        val wedge = Math.toDegrees(acos((handleRadius / hypot(dx, dy)).coerceIn(0f, 1f)).toDouble()).toFloat()
        handleBounds.set(
            centre.x - handleRadius,
            centre.y - handleRadius,
            centre.x + handleRadius,
            centre.y + handleRadius,
        )
        handlePath.rewind()
        handlePath.arcTo(handleBounds, axis + wedge, 360f - 2f * wedge)
        handlePath.lineTo(tip.x, tip.y)
        handlePath.close()
        canvas.withTranslation(handleRadius * 0.12f, handleRadius * 0.18f) {
            drawPath(handlePath, handleShadowPaint)
        }
        canvas.drawPath(handlePath, handlePaint)
    }

    private fun handleCentre(tip: PointF, handle: SelectionHandle): PointF {
        val distance = handleRadius * 1.35f
        return when {
            !rightToLeft -> PointF(tip.x, tip.y + distance)
            handle == SelectionHandle.START -> PointF(tip.x - distance, tip.y)
            else -> PointF(tip.x + distance, tip.y)
        }
    }

    private fun handleAt(x: Float, y: Float): SelectionHandle? {
        val current = handles ?: return null
        fun distance(handle: SelectionHandle): Float {
            val tip = current.tipOf(handle)
            val centre = handleCentre(tip, handle)
            return minOf(hypot(x - tip.x, y - tip.y), hypot(x - centre.x, y - centre.y))
        }
        return SelectionHandle.entries.minBy(::distance).takeIf { distance(it) <= handleTouchRadius }
    }

    private fun grab(handle: SelectionHandle, x: Float, y: Float): Touch.MovingHandle {
        val tip = handles?.tipOf(handle) ?: PointF(x, y)
        return Touch.MovingHandle(handle, tip.x - x, tip.y - y, x, y)
    }

    private fun claimGesture(claim: Boolean) {
        parent?.requestDisallowInterceptTouchEvent(claim)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touch = Touch.Free
                val handle = handleAt(event.x, event.y)
                if (handle != null) {
                    touch = grab(handle, event.x, event.y)
                    claimGesture(true)
                    return true
                }
                if (handles != null) {
                    touch = Touch.Ignored
                    claimGesture(true)
                    listener.onSelectionCleared()
                    return true
                }
                longPress.value.onDown(event)
            }
            MotionEvent.ACTION_POINTER_DOWN -> longPress.value.cancel()
            MotionEvent.ACTION_MOVE -> when (val current = touch) {
                Touch.Free -> longPress.value.onMove(event)
                Touch.Ignored -> return true
                is Touch.Dragging -> {
                    drag(current, event.x, event.y)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                longPress.value.cancel()
                val finished = touch
                if (finished != Touch.Free) {
                    touch = Touch.Free
                    claimGesture(false)
                    if (finished is Touch.Dragging) listener.onSelectionEnd()
                    event.action = MotionEvent.ACTION_CANCEL
                    detector.onTouchEvent(event)
                    return true
                }
            }
        }
        detector.onTouchEvent(event)
        return true
    }

    private fun drag(current: Touch.Dragging, x: Float, y: Float) {
        if (hypot(x - current.x, y - current.y) < dragSlop) return
        current.x = x
        current.y = y
        when (current) {
            is Touch.Selecting -> listener.onSelectionExtend(this, x, y)
            is Touch.MovingHandle -> {
                val handle = listener.onHandleDrag(this, current.handle, x + current.offsetX, y + current.offsetY)
                if (handle != current.handle) touch = grab(handle, x, y)
            }
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        if (longPress.isInitialized()) longPress.value.cancel()
        pageTurn?.animator?.cancel()
        super.onDetachedFromWindow()
    }

    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            listener.onTap(this@NativePageView, e.x, e.y)
            return performClick()
        }

        override fun onFling(start: MotionEvent?, end: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val threshold = swipeThreshold ?: return false
            val forward = swipeDirection(start ?: return false, end, velocityX, threshold, rightToLeft) ?: return false
            longPress.value.cancel()
            listener.onSwipe(forward)
            return true
        }
    }

    private class PageTurn(val previous: Bitmap, val forward: Boolean, val animator: ValueAnimator) {
        val progress: Float
            get() = animator.animatedValue as Float
    }

    private sealed interface Touch {
        data object Free : Touch
        data object Ignored : Touch
        sealed class Dragging(var x: Float, var y: Float) : Touch
        class Selecting(x: Float, y: Float) : Dragging(x, y)
        class MovingHandle(
            val handle: SelectionHandle,
            val offsetX: Float,
            val offsetY: Float,
            x: Float,
            y: Float,
        ) : Dragging(x, y)
    }
}

private const val MIN_SWIPE_VELOCITY = 400f

fun swipeDirection(
    start: MotionEvent,
    end: MotionEvent,
    velocityX: Float,
    threshold: Int,
    rightToLeft: Boolean,
): Boolean? {
    val dx = end.x - start.x
    val dy = end.y - start.y
    if (abs(dx) < abs(dy) || abs(dx) < threshold || abs(velocityX) < MIN_SWIPE_VELOCITY) return null
    return (dx > 0f) == rightToLeft
}
