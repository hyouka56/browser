package com.search.browser.downloads

/** Prevents Chromium's handoff cancellation from being shown as a failed browser download. */
internal object DownloadHandoffPolicy {
    fun shouldIgnoreBrowserUpdate(handoffPending: Boolean, systemDownloadId: Long?): Boolean =
        handoffPending || systemDownloadId != null
}
