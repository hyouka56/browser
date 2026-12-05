package com.search.browser.ui

import android.app.DownloadManager
import android.net.Uri
import android.os.Environment
import android.util.Log
import android.webkit.WebSettings
import android.widget.Toast
import com.search.browser.downloads.DownloadRecord

internal fun MainActivity.enqueueSystemDownload(record: DownloadRecord, cookieHeader: String?): Long? = runCatching {
    val manager = getSystemService(DownloadManager::class.java)
        ?: throw IllegalStateException("Android DownloadManager service is unavailable")
    val uri = Uri.parse(record.url)
    require(uri.scheme == "https" || uri.scheme == "http") { "Unsupported download URL" }
    val request = DownloadManager.Request(uri)
        .setTitle(record.name)
        .setDescription("Downloading with Android Download Manager")
        .setMimeType(record.mimeType)
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setAllowedOverMetered(true)
        .setAllowedOverRoaming(false)
        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, record.name)
    cookieHeader?.takeIf { it.isNotBlank() }?.let {
        request.addRequestHeader("Cookie", it)
    }
    request.addRequestHeader("User-Agent", WebSettings.getDefaultUserAgent(this))
    manager.enqueue(request)
}.onFailure { error ->
    Log.e(TAG, "SYSTEM_DOWNLOAD_ENQUEUE_ERROR", error)
    runOnUiThread {
        Toast.makeText(this, "Android Download Manager could not start this download", Toast.LENGTH_LONG).show()
    }
}.getOrNull()

internal fun MainActivity.syncSystemDownloadRecords() {
    val manager = getSystemService(DownloadManager::class.java) ?: return
    var changed = false
    downloadRecords.values.filter { it.systemDownloadId != null }.forEach { record ->
        val systemId = record.systemDownloadId ?: return@forEach
        val cursor = runCatching {
            manager.query(DownloadManager.Query().setFilterById(systemId))
        }.getOrNull() ?: return@forEach
        cursor.use { result ->
            if (!result.moveToFirst()) {
                // A missing query row is not a DownloadManager failure status. Keep the
                // current state until an explicit STATUS_FAILED result is observed.
                Log.w(TAG, "SYSTEM_DOWNLOAD_QUERY_EMPTY id=$systemId")
                return@use
            }
            val status = result.getInt(result.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val bytes = result.getLong(result.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)).coerceAtLeast(0L)
            val total = result.getLong(result.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            record.receivedBytes = bytes
            record.totalBytes = total.coerceAtLeast(0L)
            record.percent = if (total > 0L) ((bytes * 100L) / total).toInt().coerceIn(0, 100) else record.percent
            record.speedBytesPerSecond = 0L
            when (status) {
                DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING -> {
                    record.complete = false
                    record.paused = false
                    record.canceled = false
                    record.interrupted = false
                }
                DownloadManager.STATUS_PAUSED -> {
                    record.complete = false
                    record.paused = true
                    record.canceled = false
                    record.interrupted = false
                }
                DownloadManager.STATUS_SUCCESSFUL -> {
                    record.complete = true
                    record.paused = false
                    record.canceled = false
                    record.interrupted = false
                    record.percent = 100
                    manager.getUriForDownloadedFile(systemId)?.let { record.path = it.toString() }
                }
                DownloadManager.STATUS_FAILED -> {
                    val reason = result.getInt(result.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    record.complete = false
                    record.paused = false
                    record.canceled = false
                    record.interrupted = true
                    Log.w(TAG, "SYSTEM_DOWNLOAD_FAILED id=" + systemId + " reason=" + reason)
                }
            }
            record.updatedAt = System.currentTimeMillis()
            changed = true
        }
    }
    if (changed) {
        persistDownloads()
        if (showingDownloads && isDownloadsListInitialized()) renderDownloads()
    }
    scheduleSystemDownloadRefresh()
}

internal fun MainActivity.scheduleSystemDownloadRefresh() {
    systemDownloadRefreshHandler.removeCallbacksAndMessages(null)
    if (!showingDownloads || isFinishing || isDestroyed) return
    val hasPendingSystemDownloads = downloadRecords.values.any { record ->
        record.systemDownloadId != null && !record.complete && !record.interrupted && !record.canceled
    }
    if (!hasPendingSystemDownloads) return
    systemDownloadRefreshHandler.postDelayed({
        if (showingDownloads && !isFinishing && !isDestroyed) syncSystemDownloadRecords()
    }, 1_000L)
}
