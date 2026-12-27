package com.search.browser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockRulesTest {
    @Test
    fun matchesAdDomainsAndSubdomains() {
        assertTrue(AdBlockRules.isAdUrl("https://popads.net/x"))
        assertTrue(AdBlockRules.isAdUrl("https://g.doubleclick.net:443/ads?a=1"))
    }

    @Test
    fun leavesNormalSitesAlone() {
        assertFalse(AdBlockRules.isAdUrl("https://example.com/?u=popads.net"))
        assertFalse(AdBlockRules.isAdUrl("https://notpopads.net/"))
        assertFalse(AdBlockRules.isAdUrl("about:blank"))
    }

    @Test
    fun normalizesHost() {
        assertEquals("example.com", AdBlockRules.host("https://user@WWW.Example.com:8080/a"))
    }
}
