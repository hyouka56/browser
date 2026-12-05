package com.search.browser.downloads

internal object DownloadUrlPolicy {
    fun usesAndroidDownloadManager(url: String): Boolean {
        val scheme = url.substringBefore(':').lowercase()
        return scheme == "http" || scheme == "https"
    }
}
