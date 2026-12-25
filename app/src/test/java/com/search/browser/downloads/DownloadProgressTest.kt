package com.search.browser.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadProgressTest {
    @Test
    fun computesPercent() {
        assertEquals(0, DownloadProgress.percent(0, 200))
        assertEquals(45, DownloadProgress.percent(90, 200))
        assertEquals(100, DownloadProgress.percent(300, 200))
    }

    @Test
    fun unknownTotalHasNoPercent() {
        assertNull(DownloadProgress.percent(10, -1))
        assertNull(DownloadProgress.percent(10, 0))
    }
}
