package com.search.browser.ui

import kotlin.math.ln

internal object DesktopViewportPolicy {
    const val TARGET_DESKTOP_CSS_WIDTH = 1280.0

    fun zoomLevelForSurface(surfaceWidthPx: Int, density: Double): Double? {
        if (surfaceWidthPx <= 0 || !density.isFinite() || density <= 0.0) return null

        // At the default Android page zoom, CSS pixels map through display density.
        // Native page zoom expands the CSS layout viewport by the inverse zoom factor.
        val surfaceWidthCssPx = surfaceWidthPx.toDouble() / density
        val zoomFactor = (surfaceWidthCssPx / TARGET_DESKTOP_CSS_WIDTH).coerceAtMost(1.0)
        if (!zoomFactor.isFinite() || zoomFactor <= 0.0) return null

        // Cefrium/Chromium defines each zoom level as a 1.2x multiplier.
        return (ln(zoomFactor) / ln(1.2)).takeIf { it.isFinite() }
    }
}
