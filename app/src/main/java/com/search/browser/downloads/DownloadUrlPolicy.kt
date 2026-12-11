package com.search.browser.downloads

import java.net.URI
import java.util.Locale

internal object DownloadUrlPolicy {
    fun usesAndroidDownloadManager(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }
}
