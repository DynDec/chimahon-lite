package chimahon.novel.ui.reader

import android.graphics.RectF

data class ReaderTarget(
    val section: Int,
    val progress: Double = 0.0,
    val fragment: String? = null,
    val offset: Int? = null,
    val id: Int = 0,
)

data class ReaderSettings(
    val fontSize: Double = 18.0,
    val lineHeight: Double = 1.6,
    val characterSpacing: Double = 0.0,
    val paragraphSpacing: Double = 0.0,
    val horizontalPadding: Double = 10.0,
    val verticalPadding: Double = 10.0,
    val sansSerif: Boolean = false,
    val fontPath: String? = null,
    val backgroundColor: Int = 0xFFFFFFFF.toInt(),
    val textColor: Int = 0xFF000000.toInt(),
    val verticalWriting: Boolean = true,
    val justifyText: Boolean = false,
    val avoidPageBreak: Boolean = true,
    val hideFurigana: Boolean = false,
    val tapZonePercent: Int = 20,
    val tapHudZone: TapHudZone = TapHudZone.EDGES,
    val invertTapZones: Boolean = false,
    val swipeThreshold: Int = 96,
    val continuousMode: Boolean = false,
    val scanWholeWord: Boolean = false,
) {
    fun needsNewLayout(previous: ReaderSettings): Boolean = this != previous.copy(
        tapZonePercent = tapZonePercent,
        tapHudZone = tapHudZone,
        invertTapZones = invertTapZones,
        swipeThreshold = swipeThreshold,
        scanWholeWord = scanWholeWord,
    )
}

enum class TapHudZone(val edges: Boolean, val center: Boolean) {
    EDGES(edges = true, center = false),
    CENTER(edges = false, center = true),
    BOTH(edges = true, center = true),
}

data class ReaderHighlight(val section: Int, val begin: Int, val end: Int, val color: Int)

interface ReaderListener {
    fun onNextSection()
    fun onPreviousSection()
    fun onPositionChanged(section: Int, progress: Double, page: Int, pageCount: Int, atEnd: Boolean)
    fun onPageTurned()
    fun onScrollMoved()
    fun onTap()
    fun onToggleMenu()
    fun onLookup(word: String, sentence: String, anchor: RectF)
    fun onSelection(text: String, anchor: RectF)
    fun onSelectionCleared()
    fun onDismissPopup()
    fun onLinkClicked(href: String)
    fun onImageClicked(path: String)
}

interface ReaderCommands {
    fun paginate(forward: Boolean)
    fun seekToPage(index: Int) = Unit
    fun clearSelection() = Unit
    fun highlightSelection(charCount: Int) = Unit
    fun selectionRects(charCount: Int, startOffset: Int): List<RectF> = emptyList()
}

class ReaderController {
    var commands: ReaderCommands? = null
}
