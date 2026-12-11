package com.search.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdBlockSitePolicyTest {
    @Test
    fun extractsHostFromHttpAndHttpsUrls() {
        assertEquals("news.example.com", AdBlockSitePolicy.hostForUrl("https://News.Example.com/story?id=1"))
        assertEquals("example.org", AdBlockSitePolicy.hostForUrl("http://example.org:8080/path"))
    }

    @Test
    fun rejectsNonWebAndInvalidUrls() {
        assertNull(AdBlockSitePolicy.hostForUrl("about:blank"))
        assertNull(AdBlockSitePolicy.hostForUrl("file:///tmp/page.html"))
        assertNull(AdBlockSitePolicy.hostForUrl("not a url"))
    }

    @Test
    fun togglesHostExceptionWithoutChangingOtherSites() {
        val existing = setOf("example.org")
        assertEquals(setOf("example.org", "news.example.com"), AdBlockSitePolicy.toggleHost("News.Example.com", existing))
        assertEquals(emptySet<String>(), AdBlockSitePolicy.toggleHost("example.org", existing))
    }
}
