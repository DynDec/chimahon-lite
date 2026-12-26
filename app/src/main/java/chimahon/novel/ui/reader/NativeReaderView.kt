package chimahon.novel.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import chimahon.nativeepub.NativeEpub
import chimahon.novel.data.epub.NativeEpubBook
import logcat.LogPriority
import org.json.JSONObject
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.nextDown
import kotlin.math.roundToInt

@Composable
fun NativeReaderView(
    book: NativeEpubBook,
    target: ReaderTarget,
    settings: ReaderSettings,
    controller: ReaderController,
    listener: ReaderListener,
    modifier: Modifier = Modifier,
    isPopupActive: Boolean = false,
    isMenuVisible: Boolean = false,
    highlights: List<ReaderHighlight> = emptyList(),
) {
    key(book) {
        AndroidView(
            factory = { context ->
                NativeReaderLayout(context, book, listener).also { controller.commands = it.session }
            },
            modifier = modifier,
            onRelease = {
                if (controller.commands === it.session) controller.commands = null
                it.session.close()
            },
            update = { it.session.update(target, settings, highlights, isPopupActive, isMenuVisible) },
        )
    }
}

@SuppressLint("ViewConstructor")
private class NativeReaderLayout(
    context: Context,
    book: NativeEpubBook,
    listener: ReaderListener,
) : FrameLayout(context) {
    val session = NativeReaderSession(this, book, listener)
    val pagedView = NativePageView(context, session)
    val verticalPages = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val horizontalPages = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    val verticalScroll = PageScrollView(context).apply { configure(verticalPages) }
    val horizontalScroll = HorizontalScrollView(context).apply { configure(horizontalPages) }

    init {
        addView(pagedView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(verticalScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(horizontalScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        session.attach()
    }

    private fun FrameLayout.configure(pages: LinearLayout) {
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        isVisible = false
        addView(pages, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        session.onResized()
    }
}

private class PageScrollView(context: Context) : ScrollView(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downY = 0f

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) downY = event.y
        return super.onInterceptTouchEvent(event) || isSwipedInPlace(event)
    }

    private fun isSwipedInPlace(event: MotionEvent): Boolean =
        event.actionMasked == MotionEvent.ACTION_MOVE &&
            !canScrollVertically(1) &&
            !canScrollVertically(-1) &&
            abs(event.y - downY) > touchSlop
}

private class NativeReaderSession(
    private val container: NativeReaderLayout,
    private val book: NativeEpubBook,
    private val listener: ReaderListener,
) : NativePageView.Listener, ReaderCommands {

    private class Geometry(width: Int, height: Int, density: Float, settings: ReaderSettings) {
        val fontScale = (settings.fontSize / BASE_FONT_SIZE * density).toFloat()
        val marginX = (width * settings.horizontalPadding / 200).toInt()
        val marginY = (height * settings.verticalPadding / 200).toInt()
        val contentWidth = (width - 2 * marginX).coerceAtLeast(1)
        val contentHeight = (height - 2 * marginY - 2 - columnOverlap(density, settings)).coerceAtLeast(1)
        val marginRight = width - marginX - contentWidth
        val marginBottom = height - marginY - contentHeight

        private fun columnOverlap(density: Float, settings: ReaderSettings): Int =
            if (settings.verticalWriting && !settings.continuousMode) ceil(settings.fontSize * density).toInt() else 0
    }

    private class Layout(
        val document: Long,
        val section: Int,
        val geometry: Geometry,
        val isContinuous: Boolean,
    ) {
        val isVertical = NativeEpub.isVertical(document)
        val isRightToLeft = isVertical && NativeEpub.isVerticalRtl(document)
        val pageCount = NativeEpub.pageCount(document).coerceAtLeast(1)
        val pageSpan = if (isVertical) geometry.contentWidth else geometry.contentHeight
        private val anchors = IntArray(pageCount) { NativeEpub.pageAnchor(document, it) }.also { anchors ->
            var previous = anchors.firstOrNull { it >= 0 } ?: 0
            anchors.indices.forEach { page ->
                if (anchors[page] < 0) anchors[page] = previous
                previous = anchors[page]
            }
        }
        private val firstAnchor = anchors.first()
        private val lastAnchor = anchors.last()

        fun locate(target: ReaderTarget): Position {
            val fragmentPage = target.fragment?.let { NativeEpub.pageForId(document, it) }
            return when {
                fragmentPage != null && fragmentPage in 0 until pageCount -> Position(fragmentPage)
                target.offset != null -> positionOf(target.offset)
                target.progress <= 0.0 -> Position(0)
                target.progress >= 1.0 -> Position(pageCount - 1)
                lastAnchor > firstAnchor ->
                    positionOf(firstAnchor + (target.progress * (lastAnchor - firstAnchor)).roundToInt())
                else -> Position((target.progress * (pageCount - 1)).roundToInt())
            }
        }

        fun locate(place: Place): Position =
            Position((pageOf(place.offset) + place.pagesAfter).coerceIn(0, pageCount - 1), place.fraction)

        fun scrollOffset(page: Int): Int = (if (isRightToLeft) pageCount - 1 - page else page) * pageSpan

        fun placeOf(position: Position): Place {
            val anchor = anchors[position.page]
            return Place(anchor, position.fraction, pagesAfter = position.page - pageOf(anchor))
        }

        fun progressOf(position: Position): Double {
            if (lastAnchor <= firstAnchor) {
                return if (pageCount == 1) 0.0 else position.page.toDouble() / (pageCount - 1)
            }
            val anchor = anchors[position.page]
            val next = anchorAfter(position.page).coerceAtLeast(anchor)
            val read = anchor - firstAnchor + position.fraction * (next - anchor).toDouble()
            return (read / (lastAnchor - firstAnchor)).coerceIn(
                if (position.page == 0) 0.0 else Double.MIN_VALUE,
                if (position.page == pageCount - 1) 1.0 else 1.0.nextDown(),
            )
        }

        private fun positionOf(offset: Int): Position {
            val page = pageOf(offset)
            val anchor = anchors[page]
            val next = anchorAfter(page)
            val fraction = if (anchor in 0 until next) (offset - anchor).toFloat() / (next - anchor) else 0f
            return Position(page, fraction.coerceIn(0f, 1f))
        }

        private fun pageOf(offset: Int): Int = NativeEpub.pageForSource(document, offset).coerceIn(0, pageCount - 1)

        private fun anchorAfter(page: Int): Int = anchors.getOrElse(page + 1) { lastAnchor }
    }

    private data class Position(val page: Int, val fraction: Float = 0f)

    private data class Place(val offset: Int, val fraction: Float, val pagesAfter: Int)

    private data class PendingLayout(val section: Int, val locate: Layout.() -> Position)

    private data class Selection(
        val page: Int,
        val begin: Int,
        val end: Int,
        val anchorBegin: Int = begin,
        val anchorEnd: Int = end,
        val hasHandles: Boolean,
    )

    private val density = container.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private var renderBuffer = ByteBuffer.allocateDirect(0)

    @Volatile
    private var layout: Layout? = null

    @Volatile
    private var layoutRequest = 0

    @Volatile
    private var renderRequest = 0
    private var pendingLayout: PendingLayout? = null
    private var failedLayout: PendingLayout? = null
    private var restoredPlace: Place? = null
    private var handledTarget: Int? = null

    private var settings = ReaderSettings()
    private var highlights = emptyList<ReaderHighlight>()
    private var isPopupActive = false
    private var isMenuVisible = false

    @Volatile
    private var currentPage = 0
    private var selection: Selection? = null
    private var lookedUp: Selection? = null
    private val scrollPages = ArrayList<NativePageView>()
    private val loadingPages = HashSet<Int>()
    private var isAutoScrolling = false
    private val finishAutoScroll = Runnable { isAutoScrolling = false }

    fun attach() {
        val swipes = EdgeSwipes()
        container.verticalScroll.setOnTouchListener(swipes)
        container.horizontalScroll.setOnTouchListener(swipes)
        container.verticalScroll.setOnScrollChangeListener { _, _, _, _, _ -> onScrolled() }
        container.horizontalScroll.setOnScrollChangeListener { _, _, _, _, _ -> onScrolled() }
    }

    fun update(
        target: ReaderTarget,
        settings: ReaderSettings,
        highlights: List<ReaderHighlight>,
        isPopupActive: Boolean,
        isMenuVisible: Boolean,
    ) {
        this.isPopupActive = isPopupActive
        this.isMenuVisible = isMenuVisible
        val needsLayout = settings.needsNewLayout(this.settings)
        this.settings = settings
        container.setBackgroundColor(settings.backgroundColor)
        container.pagedView.swipeThreshold = settings.swipeThreshold
        if (highlights != this.highlights) {
            this.highlights = highlights
            showHighlights()
        }
        if (target.id != handledTarget) {
            handledTarget = target.id
            show(target, needsLayout)
        } else if (needsLayout) {
            relayout()
        }
    }

    fun onResized() = relayout()

    fun close() {
        layoutRequest++
        renderRequest++
        pendingLayout = null
        failedLayout = null
        handler.removeCallbacks(finishAutoScroll)
        clearSelection()
        replaceLayout(null)
    }

    private fun replaceLayout(newLayout: Layout?) {
        val old = layout
        layout = newLayout
        old?.close()
    }

    private fun Layout.close() = worker.execute { NativeEpub.closeDocument(document) }

    private fun show(target: ReaderTarget, needsLayout: Boolean = false) {
        restoredPlace = null
        clearSelection()
        val current = layout
        if (current?.section == target.section && pendingLayout == null && !needsLayout) {
            moveTo(current.locate(target))
        } else {
            requestLayout(PendingLayout(target.section) { locate(target) }, 0)
        }
    }

    private fun relayout() {
        val pending = pendingLayout ?: failedLayout ?: run {
            val current = layout ?: return
            val place = restoredPlace ?: current.placeOf(position())
            restoredPlace = place
            PendingLayout(current.section) { locate(place) }
        }
        requestLayout(pending, if (layout == null) 0 else RELAYOUT_DELAY)
    }

    private fun requestLayout(pending: PendingLayout, delay: Long) {
        pendingLayout = pending
        val request = ++layoutRequest
        val width = container.width
        val height = container.height
        if (width == 0 || height == 0) return
        val settings = settings
        val geometry = Geometry(width, height, density, settings)
        handler.postDelayed(
            {
                if (request == layoutRequest) {
                    worker.execute { layOut(request, pending, settings, geometry) }
                }
            },
            delay,
        )
    }

    private fun layOut(request: Int, pending: PendingLayout, settings: ReaderSettings, geometry: Geometry) {
        if (request != layoutRequest) return
        val newLayout = try {
            val document = book.openDocument(
                section = pending.section,
                width = geometry.contentWidth,
                height = geometry.contentHeight,
                fontPath = fontPath(settings),
                fontScale = geometry.fontScale,
                baseCss = baseCss(settings),
                settings = settings,
            )
            if (request != layoutRequest) {
                NativeEpub.closeDocument(document)
                return
            }
            Layout(document, pending.section, geometry, settings.continuousMode)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to lay out section ${pending.section}" }
            null
        }
        handler.post {
            if (request == layoutRequest) {
                install(newLayout, pending)
            } else {
                newLayout?.close()
            }
        }
    }

    private fun install(newLayout: Layout?, pending: PendingLayout) {
        pendingLayout = null
        failedLayout = pending.takeIf { newLayout == null }
        replaceLayout(newLayout)
        clearScrollPages()
        clearLookup()
        container.pagedView.isVisible = newLayout?.isContinuous != true
        if (newLayout == null) {
            container.pagedView.setBitmap(null)
            return
        }
        val position = pending.locate(newLayout)
        currentPage = position.page
        if (newLayout.isContinuous) {
            container.pagedView.setBitmap(null)
            showScrollPages(newLayout, position)
        } else {
            with(container.pagedView) {
                contentLeft = newLayout.geometry.marginX
                contentTop = newLayout.geometry.marginY
                rightToLeft = newLayout.isRightToLeft
            }
            showPage(position.page)
            reportPosition()
        }
    }

    private fun moveTo(position: Position) {
        restoredPlace = null
        if (layout?.isContinuous == true) {
            currentPage = position.page
            loadScrollPages()
            withoutPageTurns { scrollTo(position, smooth = false) }
        } else {
            showPage(position.page)
        }
        reportPosition()
    }

    private fun position(): Position =
        Position(currentPage, if (layout?.isContinuous == true) scrolledFraction() else 0f)

    private fun reportPosition() {
        val current = layout ?: return
        val atEnd = if (current.isContinuous) !canScroll(forward = true) else currentPage == current.pageCount - 1
        listener.onPositionChanged(
            current.section,
            current.progressOf(position()),
            currentPage,
            current.pageCount,
            atEnd,
        )
    }

    override fun seekToPage(index: Int) {
        val current = layout ?: return
        moveTo(Position(index.coerceIn(0, current.pageCount - 1)))
    }

    override fun paginate(forward: Boolean) {
        if (pendingLayout != null) return
        restoredPlace = null
        clearSelection()
        val current = layout
        val page = currentPage + if (forward) 1 else -1
        if (current == null || page !in 0 until current.pageCount) {
            listener.turnSection(forward)
            return
        }
        if (current.isContinuous) {
            currentPage = page
            loadScrollPages()
            scrollSmoothlyTo(page)
        } else {
            showPage(page, animate = true, forward = forward)
        }
        reportPosition()
        listener.onPageTurned()
    }

    private fun showPage(page: Int, animate: Boolean = false, forward: Boolean = true) {
        val current = layout ?: return
        currentPage = page
        val request = ++renderRequest
        worker.execute {
            if (request != renderRequest) return@execute
            val bitmap = render(current, page)
            if (request != renderRequest) return@execute
            handler.post {
                if (request != renderRequest || layout !== current) return@post
                container.pagedView.page = page
                container.pagedView.setBitmap(bitmap, animate, forward)
                showSelection()
                showHighlights()
            }
        }
    }

    private fun render(target: Layout, page: Int): Bitmap? {
        if (layout !== target) return null
        val width = target.geometry.contentWidth
        val height = target.geometry.contentHeight
        val size = width * height * BYTES_PER_PIXEL
        if (renderBuffer.capacity() < size) renderBuffer = ByteBuffer.allocateDirect(size)
        renderBuffer.clear()
        try {
            if (NativeEpub.renderPageInto(target.document, page, renderBuffer) != size) return null
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to draw page $page of section ${target.section}" }
            return null
        }
        return createBitmap(width, height).apply { copyPixelsFromBuffer(renderBuffer) }
    }

    private fun showScrollPages(current: Layout, position: Position) {
        val geometry = current.geometry
        val scroller = scroller(current)
        val pages = if (current.isVertical) container.horizontalPages else container.verticalPages
        repeat(current.pageCount) { index ->
            scrollPages += NativePageView(container.context, this).apply {
                page = index
                rightToLeft = current.isRightToLeft
            }
        }
        val ordered = if (current.isRightToLeft) scrollPages.asReversed() else scrollPages
        ordered.forEachIndexed { slot, view ->
            val hasStart = slot == 0
            val hasEnd = slot == ordered.lastIndex
            view.contentLeft = if (hasStart || !current.isVertical) geometry.marginX else 0
            view.contentTop = if (hasStart || current.isVertical) geometry.marginY else 0
            val right = if (hasEnd || !current.isVertical) geometry.marginRight else 0
            val bottom = if (hasEnd || current.isVertical) geometry.marginBottom else 0
            pages.addView(
                view,
                view.contentLeft + geometry.contentWidth + right,
                view.contentTop + geometry.contentHeight + bottom,
            )
        }
        isAutoScrolling = true
        scroller.isVisible = true
        scroller.doOnNextLayout {
            if (layout !== current) return@doOnNextLayout
            withoutPageTurns { scrollTo(position, smooth = false) }
            reportPosition()
        }
        loadScrollPages()
    }

    private fun clearScrollPages() {
        scrollPages.clear()
        loadingPages.clear()
        container.verticalPages.removeAllViews()
        container.horizontalPages.removeAllViews()
        container.verticalScroll.isVisible = false
        container.horizontalScroll.isVisible = false
    }

    private fun loadScrollPages() {
        val current = layout ?: return
        val visible = currentPage - PRELOADED_PAGES..currentPage + PRELOADED_PAGES
        scrollPages.forEach { view -> if (view.page !in visible && view.hasBitmap) view.setBitmap(null) }
        visible.forEach { page ->
            val view = scrollPages.getOrNull(page) ?: return@forEach
            if (view.hasBitmap || !loadingPages.add(page)) return@forEach
            worker.execute {
                val isSkipped = !isNearby(page)
                val bitmap = if (isSkipped) null else render(current, page)
                handler.post {
                    if (layout !== current) return@post
                    loadingPages -= page
                    if (!isNearby(page)) return@post
                    if (isSkipped) {
                        loadScrollPages()
                    } else {
                        view.setBitmap(bitmap)
                        showSelection()
                        showHighlights()
                    }
                }
            }
        }
    }

    private fun isNearby(page: Int): Boolean = abs(page - currentPage) <= PRELOADED_PAGES

    private fun scroller(current: Layout): FrameLayout =
        if (current.isVertical) container.horizontalScroll else container.verticalScroll

    private fun canScroll(forward: Boolean): Boolean {
        val current = layout ?: return false
        val direction = if (forward == current.isRightToLeft) -1 else 1
        return with(scroller(current)) {
            if (current.isVertical) canScrollHorizontally(direction) else canScrollVertically(direction)
        }
    }

    private fun scrollPosition(current: Layout): Int =
        if (current.isVertical) container.horizontalScroll.scrollX else container.verticalScroll.scrollY

    private fun scrolledFraction(): Float {
        val current = layout ?: return 0f
        val scrolled = scrollPosition(current) - current.scrollOffset(currentPage)
        return ((if (current.isRightToLeft) -scrolled else scrolled).toFloat() / current.pageSpan).coerceIn(0f, 1f)
    }

    private fun scrollTo(position: Position, smooth: Boolean) {
        val current = layout ?: return
        val start = current.scrollOffset(position.page)
        val scrolled = (position.fraction * current.pageSpan).toInt()
        val target = (if (current.isRightToLeft) start - scrolled else start + scrolled).coerceAtLeast(0)
        if (current.isVertical) {
            with(container.horizontalScroll) { if (smooth) smoothScrollTo(target, 0) else scrollTo(target, 0) }
        } else {
            with(container.verticalScroll) { if (smooth) smoothScrollTo(0, target) else scrollTo(0, target) }
        }
    }

    private fun scrollSmoothlyTo(page: Int) {
        handler.removeCallbacks(finishAutoScroll)
        isAutoScrolling = true
        scrollTo(Position(page), smooth = true)
        handler.postDelayed(finishAutoScroll, SMOOTH_SCROLL_DURATION)
    }

    private inline fun withoutPageTurns(scroll: () -> Unit) {
        handler.removeCallbacks(finishAutoScroll)
        isAutoScrolling = true
        scroll()
        isAutoScrolling = false
    }

    private fun onScrolled() {
        val current = layout?.takeIf { it.isContinuous } ?: return
        if (isAutoScrolling) {
            reportPosition()
            return
        }
        restoredPlace = null
        listener.onScrollMoved()
        if (isPopupActive) listener.onDismissPopup()
        val slot = (scrollPosition(current) + current.pageSpan / 2) / current.pageSpan
        val page = (if (current.isRightToLeft) current.pageCount - 1 - slot else slot)
            .coerceIn(0, current.pageCount - 1)
        val isTurned = page != currentPage
        currentPage = page
        if (isTurned) loadScrollPages()
        reportPosition()
        if (isTurned) listener.onPageTurned()
    }

    private inner class EdgeSwipes : View.OnTouchListener {
        private var start: PointF? = null

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> start = PointF(event.x, event.y)
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> start = null
                MotionEvent.ACTION_MOVE -> if (start == null) start = PointF(event.x, event.y)
                MotionEvent.ACTION_UP -> {
                    start?.let { turnSection(event.x - it.x, event.y - it.y) }
                    start = null
                }
            }
            return false
        }

        private fun turnSection(dx: Float, dy: Float) {
            val current = layout?.takeIf { pendingLayout == null } ?: return
            val along = if (current.isVertical) dx else dy
            val across = if (current.isVertical) dy else dx
            if (abs(along) < settings.swipeThreshold || abs(along) < abs(across) * 1.2f) return
            val forward = (along > 0f) == current.isRightToLeft
            if (canScroll(forward)) return
            listener.turnSection(forward)
        }
    }

    override fun onSwipe(forward: Boolean) = paginate(forward)

    override fun onTap(view: NativePageView, x: Float, y: Float) {
        val point = Rect(x.toInt(), y.toInt(), x.toInt(), y.toInt())
        container.offsetDescendantRectToMyCoords(view, point)
        val current = layout
        val zone = zoneAt(point.left.toFloat(), point.top.toFloat())
        when {
            current != null && openLinkAt(current, view, x, y) -> Unit
            zone == TapZone.EDGE -> tapZone(zone)
            isMenuVisible && (zone == TapZone.CENTER || zone == TapZone.MENU) -> tapZone(zone)
            zone == TapZone.CENTER && openImageAt(view, x, y) -> Unit
            current != null && lookUpAt(current, view, x, y) -> Unit
            else -> tapZone(zone)
        }
    }

    private fun zoneAt(x: Float, y: Float): TapZone =
        tapZoneAt(x, y, container.width, container.height, settings, layout?.isRightToLeft ?: settings.verticalWriting)

    private fun tapZone(zone: TapZone) {
        if (isPopupActive) listener.onDismissPopup() else zone.dispatch(listener, ::paginate)
    }

    private fun openLinkAt(current: Layout, view: NativePageView, x: Float, y: Float): Boolean {
        val link = NativeEpub.linkAt(current.document, view.page, x - view.contentLeft, y - view.contentTop)
        if (link.isEmpty()) return false
        if (isPopupActive) listener.onDismissPopup()
        listener.onLinkClicked(link)
        return true
    }

    private fun openImageAt(view: NativePageView, x: Float, y: Float): Boolean {
        val document = layout?.document ?: return false
        val image = NativeEpub.imageAt(document, view.page, x - view.contentLeft, y - view.contentTop)
            .takeIf { it.length > EMPTY_JSON.length }
            ?.let { JSONObject(it).optString("resource") }
            .orEmpty()
        if (image.isEmpty()) return false
        if (isPopupActive) listener.onDismissPopup()
        listener.onImageClicked(image)
        return true
    }

    private fun wordAt(view: NativePageView, x: Float, y: Float, mode: Int, hasHandles: Boolean): Selection? {
        val document = layout?.document ?: return null
        val word = NativeEpub.wordAt(document, view.page, x - view.contentLeft, y - view.contentTop, mode)
        if (word == NOTHING) return null
        return Selection(view.page, begin = (word shr 32).toInt(), end = word.toInt(), hasHandles = hasHandles)
    }

    private fun lookUpAt(current: Layout, view: NativePageView, x: Float, y: Float): Boolean {
        val mode = if (settings.scanWholeWord) SENTENCE_FROM_WORD_START else SENTENCE_FROM_CHARACTER
        val word = wordAt(view, x, y, mode, hasHandles = false) ?: return false
        val previous = selection
        if (previous != null && !previous.hasHandles && word.begin in previous.begin until previous.end) {
            clearSelection()
            listener.onDismissPopup()
            return true
        }
        clearSelection()
        selection = word
        vibrate()
        readSelection(current, word, listener::onLookup)
        return true
    }

    private fun readSelection(
        current: Layout,
        selected: Selection,
        onRead: (text: String, sentence: String, anchor: RectF) -> Unit,
    ) {
        worker.execute {
            if (layout !== current) return@execute
            val json = NativeEpub.selectionLookup(current.document, selected.page, selected.begin, selected.end)
            if (json.isEmpty()) return@execute
            val result = JSONObject(json)
            val sentence = book.sentenceAt(current.section, selected.begin).ifEmpty { result.optString("sentence") }
            val rects = result.optJSONArray("rects")?.let { array ->
                List(array.length()) { index ->
                    val rect = array.getJSONArray(index)
                    FloatArray(4) { rect.getDouble(it).toFloat() }.rectAt(0)
                }
            }.orEmpty()
            handler.post {
                if (selection != selected || layout !== current) return@post
                val view = viewOf(selected.page) ?: return@post
                val anchor = boundsOf(rects) ?: return@post
                anchor.offset(view.contentLeft.toFloat(), view.contentTop.toFloat())
                lookedUp = selected
                onRead(result.optString("word"), sentence, view.toWindow(anchor))
            }
        }
    }

    private fun View.toWindow(rect: RectF): RectF {
        val location = IntArray(2)
        getLocationInWindow(location)
        return rect.apply { offset(location[0].toFloat(), location[1].toFloat()) }
    }

    private fun boundsOf(rects: List<RectF>): RectF? =
        rects.takeIf { it.isNotEmpty() }?.let { all -> RectF(all.first()).apply { all.forEach(::union) } }

    override fun onSelectionStart(view: NativePageView, x: Float, y: Float): Boolean {
        val word = wordAt(view, x, y, SINGLE_WORD, hasHandles = true)
        if (word == null) {
            openImageAt(view, x, y)
            return false
        }
        if (isPopupActive) listener.onDismissPopup()
        selection = word
        showSelection()
        return true
    }

    override fun onSelectionExtend(view: NativePageView, x: Float, y: Float) {
        val current = selection?.takeIf { it.page == view.page } ?: return
        val caret = caretAt(view, x, y) ?: return
        select(
            current.copy(begin = minOf(current.anchorBegin, caret), end = maxOf(current.anchorEnd, caret)),
        )
        scrollAtEdge(view, x, y)
    }

    override fun onHandleDrag(view: NativePageView, handle: SelectionHandle, x: Float, y: Float): SelectionHandle {
        val current = selection?.takeIf { it.page == view.page } ?: return handle
        val caret = caretAt(view, x, y) ?: return handle
        val fixed = if (handle == SelectionHandle.START) current.end else current.begin
        if (caret != fixed) {
            val begin = minOf(caret, fixed)
            val end = maxOf(caret, fixed)
            select(current.copy(begin = begin, end = end, anchorBegin = begin, anchorEnd = end))
        }
        scrollAtEdge(view, x, y)
        return when {
            caret == fixed -> handle
            caret < fixed -> SelectionHandle.START
            else -> SelectionHandle.END
        }
    }

    private fun caretAt(view: NativePageView, x: Float, y: Float): Int? {
        val document = layout?.document ?: return null
        return NativeEpub.caretAt(document, view.page, x - view.contentLeft, y - view.contentTop).takeIf { it >= 0 }
    }

    private fun select(newSelection: Selection) {
        val previous = selection
        if (previous == newSelection) return
        selection = newSelection
        if (previous?.begin != newSelection.begin || previous.end != newSelection.end) {
            vibrate()
            listener.onSelectionCleared()
        }
        showSelection()
    }

    override fun onSelectionEnd() {
        val current = layout ?: return
        val selected = selection ?: return
        readSelection(current, selected) { text, sentence, anchor ->
            if (text.isNotBlank()) listener.onSelection(text, sentence, anchor)
        }
    }

    override fun onSelectionCleared() = clearLookup()

    private fun clearLookup() {
        if (isPopupActive) listener.onDismissPopup()
        clearSelection()
    }

    override fun clearSelection() {
        if (selection == null) return
        selection = null
        showSelection()
        listener.onSelectionCleared()
    }

    override fun highlightSelection(charCount: Int): RectF? {
        val current = layout ?: return null
        val selected = selection?.takeIf { it == lookedUp }?.copy(hasHandles = false) ?: return null
        val matched =
            NativeEpub.selectionTrim(current.document, selected.page, selected.begin, selected.end, 0, charCount)
        val shown = if (matched == NOTHING) {
            selected
        } else {
            val begin = (matched shr 32).toInt()
            val end = matched.toInt()
            selected.copy(begin = begin, end = end, anchorBegin = begin, anchorEnd = end)
        }
        selection = shown
        lookedUp = shown
        showSelection()
        val view = viewOf(shown.page) ?: return null
        return boundsOf(rectsOf(current, view, shown.begin, shown.end))?.let { view.toWindow(it) }
    }

    private fun scrollAtEdge(view: NativePageView, x: Float, y: Float) {
        val current = layout?.takeIf { it.isContinuous } ?: return
        val point = Rect(x.toInt(), y.toInt(), x.toInt(), y.toInt())
        container.offsetDescendantRectToMyCoords(view, point)
        val position = if (current.isVertical) point.left else point.top
        val length = if (current.isVertical) container.width else container.height
        val edge = density * 90f
        val step = (density * 28f).toInt()
        val distance = when {
            position < edge -> -step
            position > length - edge -> step
            else -> return
        }
        scroller(current).scrollBy(if (current.isVertical) distance else 0, if (current.isVertical) 0 else distance)
    }

    private fun viewOf(page: Int): NativePageView? =
        if (layout?.isContinuous == true) scrollPages.getOrNull(page) else container.pagedView

    private fun shownPages(): List<NativePageView> =
        if (layout?.isContinuous == true) scrollPages.filter { it.hasBitmap } else listOf(container.pagedView)

    private fun showSelection() {
        val current = layout
        val selected = selection
        shownPages().forEach { view ->
            if (current == null || selected == null || view.page != selected.page) {
                view.setSelection(emptyList(), null)
                return@forEach
            }
            val rects = rectsOf(current, view, selected.begin, selected.end)
            view.setSelection(rects, if (selected.hasHandles) handlesOf(current, view, selected) else null)
        }
    }

    private fun showHighlights() {
        val current = layout ?: return
        val visible = highlights.filter { it.section == current.section }
        shownPages().forEach { view ->
            view.setHighlights(
                visible.flatMap { highlight ->
                    val color = ColorUtils.setAlphaComponent(highlight.color, HIGHLIGHT_ALPHA)
                    rectsOf(current, view, highlight.begin, highlight.end).map { HighlightRect(it, color) }
                },
            )
        }
    }

    private fun rectsOf(current: Layout, view: NativePageView, begin: Int, end: Int): List<RectF> {
        val values = NativeEpub.selectionRects(current.document, view.page, begin, end)
        return List(values.size / 4) { index ->
            values.rectAt(index * 4)
                .apply { offset(view.contentLeft.toFloat(), view.contentTop.toFloat()) }
        }
    }

    private fun handlesOf(current: Layout, view: NativePageView, selected: Selection): SelectionHandles? {
        val values = NativeEpub.selectionEndpoints(current.document, view.page, selected.begin, selected.end)
        if (values.size < 8) return null
        val first = values.rectAt(0)
        val last = values.rectAt(4)
        val (start, end) = if (current.isVertical) {
            PointF(first.centerX(), first.top) to PointF(last.centerX(), last.bottom)
        } else {
            PointF(first.left, first.bottom) to PointF(last.right, last.bottom)
        }
        start.offset(view.contentLeft.toFloat(), view.contentTop.toFloat())
        end.offset(view.contentLeft.toFloat(), view.contentTop.toFloat())
        return SelectionHandles(start, end)
    }

    private fun FloatArray.rectAt(index: Int): RectF {
        val left = this[index]
        val top = this[index + 1]
        return RectF(left, top, left + this[index + 2], top + this[index + 3])
    }

    private fun vibrate() {
        container.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun fontPath(settings: ReaderSettings): String {
        val systemFonts = if (settings.sansSerif) SANS_SERIF_FONTS else SERIF_FONTS
        return (listOfNotNull(settings.fontPath) + systemFonts).firstOrNull { File(it).isFile } ?: systemFonts.last()
    }

    private fun baseCss(settings: ReaderSettings): String = buildString {
        if (settings.fontPath != null) appendLine("body * { font-family: inherit !important; }")
        appendLine("html, body { margin: 0 !important; padding: 0 !important; }")
        appendLine("body { letter-spacing: ${settings.characterSpacing}em; }")
        appendLine("p, div, span, a, li, td, th, blockquote, h1, h2, h3, h4, h5, h6, pre, code {")
        appendLine("overflow-wrap: anywhere !important; }")
        appendLine("pre, code { white-space: pre-wrap !important; }")
        appendLine("p { margin-block-start: 0 !important;")
        appendLine("margin-block-end: ${settings.paragraphSpacing}em !important; }")
        appendLine("img, svg { max-width: 100% !important; max-height: 100% !important; }")
        if (settings.avoidPageBreak) appendLine("img, svg, figure, table { break-inside: avoid !important; }")
        if (settings.justifyText) appendLine("p, div, li, blockquote { text-align: justify !important; }")
    }

    private companion object {
        const val BASE_FONT_SIZE = 16.0
        const val BYTES_PER_PIXEL = 4
        const val HIGHLIGHT_ALPHA = 0x66
        const val PRELOADED_PAGES = 2
        const val RELAYOUT_DELAY = 120L
        const val SMOOTH_SCROLL_DURATION = 800L
        const val NOTHING = -1L
        const val EMPTY_JSON = "{}"
        const val SINGLE_WORD = 0
        const val SENTENCE_FROM_CHARACTER = 1
        const val SENTENCE_FROM_WORD_START = 2

        val worker: ExecutorService =
            Executors.newSingleThreadExecutor { Thread(it, "EpubReader").apply { isDaemon = true } }

        val SERIF_FONTS = listOf(
            "/system/fonts/NotoSerifCJK-Regular.ttc",
            "/system/fonts/NotoSansCJK-Regular.ttc",
            "/system/fonts/NotoSerif-Regular.ttf",
            "/system/fonts/Roboto-Regular.ttf",
        )
        val SANS_SERIF_FONTS = listOf(
            "/system/fonts/NotoSansCJK-Regular.ttc",
            "/system/fonts/NotoSerifCJK-Regular.ttc",
            "/system/fonts/Roboto-Regular.ttf",
        )
    }
}
