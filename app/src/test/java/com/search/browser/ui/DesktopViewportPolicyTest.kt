package com.search.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class DesktopViewportPolicyTest {
    @Test
    fun zoomsOutToFitDesktopCssWidthOnPortraitDisplay() {
        val zoomLevel = DesktopViewportPolicy.zoomLevelForSurface(1080, 3.0)

        assertTrue(zoomLevel != null && zoomLevel < 0.0)
        assertEquals(
            (1080.0 / 3.0) / DesktopViewportPolicy.TARGET_DESKTOP_CSS_WIDTH,
            1.2.pow(zoomLevel!!),
            1e-9
        )
    }

    @Test
    fun landscapeDisplayNeedsLessZoomOutThanPortrait() {
        val portrait = DesktopViewportPolicy.zoomLevelForSurface(1080, 3.0)!!
        val landscape = DesktopViewportPolicy.zoomLevelForSurface(2400, 3.0)!!

        assertTrue(landscape > portrait)
        assertTrue(landscape < 0.0)
    }

    @Test
    fun doesNotZoomInWhenDisplayIsAlreadyWideEnough() {
        assertEquals(0.0, DesktopViewportPolicy.zoomLevelForSurface(3840, 3.0)!!, 0.0)
    }

    @Test
    fun rejectsInvalidSurfaceWidthOrDensity() {
        assertNull(DesktopViewportPolicy.zoomLevelForSurface(0, 3.0))
        assertNull(DesktopViewportPolicy.zoomLevelForSurface(-1, 3.0))
        assertNull(DesktopViewportPolicy.zoomLevelForSurface(1080, 0.0))
        assertNull(DesktopViewportPolicy.zoomLevelForSurface(1080, -1.0))
        assertNull(DesktopViewportPolicy.zoomLevelForSurface(1080, Double.NaN))
        assertNull(DesktopViewportPolicy.zoomLevelForSurface(1080, Double.POSITIVE_INFINITY))
    }
}
