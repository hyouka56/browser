package com.search.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopViewportPolicyTest {
    @Test
    fun usesTheFullMeasuredSurfaceSizeWithoutAnOversizedCanvas() {
        val viewport = DesktopViewportPolicy.fromSurface(1080, 2260)

        assertEquals(1080, viewport?.widthPx)
        assertEquals(2260, viewport?.heightPx)
    }

    @Test
    fun tracksLandscapeSurfaceDimensions() {
        val viewport = DesktopViewportPolicy.fromSurface(2260, 1080)

        assertEquals(2260, viewport?.widthPx)
        assertEquals(1080, viewport?.heightPx)
    }

    @Test
    fun rejectsUnmeasuredSurfaceDimensions() {
        assertNull(DesktopViewportPolicy.fromSurface(0, 2260))
        assertNull(DesktopViewportPolicy.fromSurface(1080, 0))
        assertNull(DesktopViewportPolicy.fromSurface(-1, 2260))
    }
}
