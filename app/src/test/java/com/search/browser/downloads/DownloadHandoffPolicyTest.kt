package com.search.browser.downloads

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadHandoffPolicyTest {
    @Test
    fun ignoresBrowserUpdateWhileSystemHandoffIsPending() {
        assertTrue(DownloadHandoffPolicy.shouldIgnoreBrowserUpdate(handoffPending = true, systemDownloadId = null))
    }

    @Test
    fun ignoresBrowserUpdateAfterSystemDownloadWasEnqueued() {
        assertTrue(DownloadHandoffPolicy.shouldIgnoreBrowserUpdate(handoffPending = false, systemDownloadId = 42L))
    }

    @Test
    fun processesOrdinaryBrowserDownloadUpdates() {
        assertFalse(DownloadHandoffPolicy.shouldIgnoreBrowserUpdate(handoffPending = false, systemDownloadId = null))
    }
}
