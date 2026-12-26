package chimahon.novel.ui.reader

import eu.kanade.tachiyomi.util.system.dpToPx

private const val MENU_ZONE_HEIGHT = 64

enum class TapZone { FORWARD, BACKWARD, EDGE, MENU, CENTER }

fun tapZoneAt(
    x: Float,
    y: Float,
    width: Int,
    height: Int,
    settings: ReaderSettings,
    rightToLeft: Boolean,
): TapZone {
    val menuZoneHeight = MENU_ZONE_HEIGHT.dpToPx
    val sideZone = width * settings.tapZonePercent / 100f
    val onLeft = x < sideZone
    val onRight = x > width - sideZone
    return when {
        settings.tapHudZone.edges && (y < menuZoneHeight || y > height - menuZoneHeight) -> TapZone.EDGE
        onLeft || onRight ->
            if ((onLeft == rightToLeft) != settings.invertTapZones) TapZone.FORWARD else TapZone.BACKWARD
        settings.tapHudZone.center -> TapZone.MENU
        else -> TapZone.CENTER
    }
}

fun TapZone.dispatch(listener: ReaderListener, turn: (forward: Boolean) -> Unit) = when (this) {
    TapZone.FORWARD -> turn(true)
    TapZone.BACKWARD -> turn(false)
    TapZone.EDGE, TapZone.MENU -> listener.onToggleMenu()
    TapZone.CENTER -> listener.onTap()
}
