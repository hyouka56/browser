package com.search.browser.downloads

internal object DownloadProgress {
    /** Returns null while the server has not reported a total size. */
    fun percent(downloaded: Long, total: Long): Int? =
        if (total <= 0L || downloaded < 0L) null else (downloaded * 100 / total).coerceIn(0L, 100L).toInt()
}
