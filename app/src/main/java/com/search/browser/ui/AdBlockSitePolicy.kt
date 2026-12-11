package com.search.browser.ui

import java.net.URI
import java.util.Locale

internal object AdBlockSitePolicy {
    fun hostForUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        return uri.host
            ?.lowercase(Locale.ROOT)
            ?.trimEnd('.')
            ?.takeIf { it.isNotBlank() }
    }

    fun toggleHost(host: String, exceptions: Set<String>): Set<String> {
        val normalizedHost = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (normalizedHost.isBlank()) return exceptions
        return if (normalizedHost in exceptions) {
            exceptions - normalizedHost
        } else {
            exceptions + normalizedHost
        }
    }
}
