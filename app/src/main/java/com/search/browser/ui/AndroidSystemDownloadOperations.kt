package com.search.browser.ui

import android.app.DownloadManager
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.cefrium.CefriumBrowser
import java.io.File
import android.webkit.WebSettings
import android.widget.Toast
import com.search.browser.downloads.DownloadFileSupport
import com.search.browser.downloads.DownloadUrlPolicy

// onDownloadUpdated can report completion more than once for the same file.
private val publishingPaths: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf<String>())

internal fun MainActivity.enqueueSystemDownload(
    url: String,
    suggestedName: String,
    mimeType: String,
    cookieHeader: String?,
    userAgent: String? = null,
    referer: String? = null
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
        // Download hosts often reject a request whose identity differs from the page that started it.
        request.addRequestHeader(
            "User-Agent",
            userAgent ?: WebSettings.getDefaultUserAgent(this).replace("; wv", "").replace("Version/4.0 ", "")
        )
        referer?.let { request.addRequestHeader("Referer", it) }
        manager.enqueue(request)
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(this, "Downloading $name", Toast.LENGTH_SHORT).show()
                refreshDownloadsButton()
            }
        }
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


internal fun MainActivity.publishEngineDownload(item: CefriumBrowser.DownloadItem) {
    if (!item.isComplete) return
    val source = File(item.getFullPath())
    if (!source.isFile) return
    if (!publishingPaths.add(source.path)) return

    val appContext = applicationContext
    Thread({
        var destination: Uri? = null
        try {
            val name = DownloadFileSupport.normalizedName(
                item.getSuggestedName(),
                source.name,
                item.getMimeType()
            )
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, DownloadFileSupport.mimeTypeFor(name, item.getMimeType()))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            destination = appContext.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw IllegalStateException("Unable to create Downloads entry")

            appContext.contentResolver.openOutputStream(destination, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Unable to open Downloads output")

            val ready = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            appContext.contentResolver.update(destination, ready, null, null)
            appContext.rememberEngineDownload(
                destination, name, source.length(),
                DownloadFileSupport.mimeTypeFor(name, item.getMimeType())
            )
            source.delete()
            runOnUiThread { Toast.makeText(appContext, "Saved to Downloads: $name", Toast.LENGTH_SHORT).show() }
            Log.i(TAG, "ENGINE_DOWNLOAD_PUBLISHED name=$name")
        } catch (error: Exception) {
            destination?.let { runCatching { appContext.contentResolver.delete(it, null, null) } }
            Log.e(TAG, "ENGINE_DOWNLOAD_PUBLISH_ERROR", error)
            runOnUiThread { Toast.makeText(appContext, "Could not save the download", Toast.LENGTH_LONG).show() }
        } finally {
            publishingPaths.remove(source.path)
        }
    }, "browser-download-publish").start()
}
