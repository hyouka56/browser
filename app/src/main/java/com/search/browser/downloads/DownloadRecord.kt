package com.search.browser.downloads

import com.cefrium.CefriumBrowser

data class DownloadRecord(
    val id: Int,
    var name: String,
    var url: String,
    var path: String,
    var totalBytes: Long,
    var receivedBytes: Long,
    var speedBytesPerSecond: Long,
    var percent: Int,
    var complete: Boolean,
    var paused: Boolean,
    var canceled: Boolean,
    var interrupted: Boolean,
    var updatedAt: Long,
    var mimeType: String = "application/octet-stream",
    var saveFailed: Boolean = false,
    var privateMode: Boolean = false,
    var systemDownloadId: Long? = null,
    @Transient var liveItem: CefriumBrowser.DownloadItem? = null
) {
    fun isSelectableForDeletion(isSavingToPublicDownloads: Boolean): Boolean =
        !isSavingToPublicDownloads && (complete || canceled || interrupted)

    fun shouldSaveToPublicDownloads(): Boolean =
        complete && !privateMode && !path.startsWith("content://")
}
