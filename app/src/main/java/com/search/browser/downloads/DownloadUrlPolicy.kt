package com.search.browser.downloads

import java.net.URI
import java.util.Locale

internal object DownloadUrlPolicy {
    /** Mirrors the browser default: full page URL on the same host, only the origin across hosts. */
    fun referer(pageUrl: String, downloadUrl: String): String? {
        val page = runCatching { URI(pageUrl) }.getOrNull() ?: return null
        if (!"https".equals(page.scheme, ignoreCase = true) || page.host.isNullOrBlank()) return null
        val target = runCatching { URI(downloadUrl) }.getOrNull() ?: return null
        if (!"https".equals(target.scheme, ignoreCase = true)) return null
        return if (page.authority == target.authority) pageUrl.substringBefore('#')
        else "https://${page.authority}/"
    }

    fun usesAndroidDownloadManager(url: String, method: String = "GET"): Boolean {
        if (!method.equals("GET", ignoreCase = true)) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }
}
