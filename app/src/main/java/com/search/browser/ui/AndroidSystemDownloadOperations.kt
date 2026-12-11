package com.search.browser.ui

import android.app.DownloadManager
import android.net.Uri
import android.os.Environment
import android.util.Log
import android.webkit.WebSettings
import android.widget.Toast
import com.search.browser.downloads.DownloadFileSupport
import com.search.browser.downloads.DownloadUrlPolicy

internal fun MainActivity.enqueueSystemDownload(
    url: String,
    suggestedName: String,
    mimeType: String,
    cookieHeader: String?
) {
    runCatching {
        require(DownloadUrlPolicy.usesAndroidDownloadManager(url)) { "Unsupported download URL" }
        val manager = getSystemService(DownloadManager::class.java)
            ?: throw IllegalStateException("Android DownloadManager service is unavailable")
        val uri = Uri.parse(url)
        val name = DownloadFileSupport.normalizedName(suggestedName, uri.lastPathSegment.orEmpty(), mimeType)
        val resolvedMimeType = DownloadFileSupport.mimeTypeFor(name, mimeType)
        val request = DownloadManager.Request(uri)
            .setTitle(name)
            .setDescription("Downloading with Android Download Manager")
            .setMimeType(resolvedMimeType)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        cookieHeader?.takeIf { it.isNotBlank() }?.let {
            request.addRequestHeader("Cookie", it)
        }
        request.addRequestHeader("User-Agent", WebSettings.getDefaultUserAgent(this))
        manager.enqueue(request)
    }.onFailure { error ->
        Log.e(TAG, "SYSTEM_DOWNLOAD_ENQUEUE_ERROR", error)
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(
                    this,
                    "Android Download Manager could not start this download",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
