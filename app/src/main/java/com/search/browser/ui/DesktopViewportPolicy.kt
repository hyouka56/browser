package com.search.browser.ui

internal data class DesktopViewportSize(
    val widthPx: Int,
    val heightPx: Int
)

internal object DesktopViewportPolicy {
    fun fromSurface(widthPx: Int, heightPx: Int): DesktopViewportSize? {
        if (widthPx <= 0 || heightPx <= 0) return null
        return DesktopViewportSize(widthPx = widthPx, heightPx = heightPx)
    }
}
