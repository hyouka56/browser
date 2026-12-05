package com.search.browser.ui

import com.search.browser.downloads.DownloadFileSupport
import com.search.browser.downloads.DownloadKeepAliveService
import com.search.browser.downloads.DownloadRecord
import com.search.browser.downloads.DownloadStoragePolicy
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import com.cefrium.CefriumBrowser
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun MainActivity.findLiveDownload(record: DownloadRecord): CefriumBrowser.DownloadItem? =
        activeDownloadItems[record.id] ?: record.liveItem

internal fun MainActivity.pauseDownload(record: DownloadRecord) {
        if (record.systemDownloadId != null) {
            Toast.makeText(this, "Pause is managed by Android Download Manager and is unavailable in Browser", Toast.LENGTH_SHORT).show()
            return
        }
        val item = findLiveDownload(record)
        if (item == null || record.complete || record.canceled || record.interrupted) {
            Toast.makeText(this, "This download can no longer be paused", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { item.pause() }
            .onSuccess {
                record.paused = true
                record.speedBytesPerSecond = 0L
                downloadSpeedTrackers.remove(record.id)
                record.updatedAt = System.currentTimeMillis()
                publishDownloadNotification(record)
                persistDownloads()
                if (showingDownloads) renderDownloads()
                Log.i(TAG, "DOWNLOAD_PAUSE_REQUESTED id=${record.id} name=${record.name}")
            }
            .onFailure {
                Log.e(TAG, "Unable to pause download id=${record.id}", it)
                Toast.makeText(this, "Unable to pause download", Toast.LENGTH_SHORT).show()
            }
    }

internal fun MainActivity.resumeDownload(record: DownloadRecord) {
        if (record.systemDownloadId != null) {
            Toast.makeText(this, "Resume is managed by Android Download Manager and is unavailable in Browser", Toast.LENGTH_SHORT).show()
            return
        }
        val item = findLiveDownload(record)
        if (item == null || !record.paused || record.complete || record.canceled || record.interrupted) {
            Toast.makeText(this, "This download cannot be resumed", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { item.resume() }
            .onSuccess {
                record.paused = false
                downloadSpeedTrackers.remove(record.id)
                record.updatedAt = System.currentTimeMillis()
                publishDownloadNotification(record)
                persistDownloads()
                if (showingDownloads) renderDownloads()
                Log.i(TAG, "DOWNLOAD_RESUME_REQUESTED id=${record.id} name=${record.name}")
            }
            .onFailure {
                Log.e(TAG, "Unable to resume download id=${record.id}", it)
                Toast.makeText(this, "Unable to resume download", Toast.LENGTH_SHORT).show()
            }
    }

internal fun MainActivity.cancelDownload(record: DownloadRecord) {
        record.systemDownloadId?.let { systemId ->
            val removed = runCatching {
                getSystemService(android.app.DownloadManager::class.java)?.remove(systemId) ?: 0
            }.getOrDefault(0)
            if (removed > 0) {
                record.canceled = true
                record.paused = false
                record.interrupted = false
                record.complete = false
                record.percent = 0
                record.systemDownloadId = null
                record.updatedAt = System.currentTimeMillis()
                persistDownloads()
                if (showingDownloads) renderDownloads()
                Toast.makeText(this, "Download canceled", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Android Download Manager could not cancel this download", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val item = findLiveDownload(record)
        if (item == null || record.complete || record.canceled || record.interrupted) {
            Toast.makeText(this, "This download can no longer be canceled", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { item.cancel() }
            .onSuccess {
                record.canceled = true
                record.paused = false
                record.speedBytesPerSecond = 0L
                downloadSpeedTrackers.remove(record.id)
                record.updatedAt = System.currentTimeMillis()
                publishDownloadNotification(record)
                persistDownloads()
                if (showingDownloads) renderDownloads()
                Log.i(TAG, "DOWNLOAD_CANCEL_REQUESTED id=${record.id} name=${record.name}")
            }
            .onFailure {
                Log.e(TAG, "Unable to cancel download id=${record.id}", it)
                Toast.makeText(this, "Unable to cancel download", Toast.LENGTH_SHORT).show()
            }
    }

internal fun MainActivity.deleteCanceledPartialDownload(record: DownloadRecord) {
        val path = record.path.takeIf { it.isNotBlank() && !it.startsWith("content://") } ?: return
        val isOwnedStagingFile = DownloadStoragePolicy.isOwnedStagingFile(
            record.id,
            path,
            stagingDirectoriesForDeletion()
        )
        val partialFile = runCatching { File(path).canonicalFile }.getOrNull() ?: return
        if (isOwnedStagingFile && partialFile.exists() && !partialFile.delete()) {
            Log.w(TAG, "Unable to delete canceled partial download: ${partialFile.absolutePath}")
        }
    }

internal fun MainActivity.openDownloadedFile(record: DownloadRecord) {
        runCatching {
            val uri = if (record.path.startsWith("content://")) {
                Uri.parse(record.path)
            } else {
                val file = record.path.takeIf { it.isNotBlank() }?.let(::File)
                    ?: throw IllegalStateException("Downloaded file path is missing")
                if (!file.exists()) throw IllegalStateException("Downloaded file is missing")
                FileProvider.getUriForFile(this, "$packageName.files", file)
            }
            val isApk = DownloadFileSupport.isApk(record.name, record.mimeType)
            val needsInstallPermission = isApk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !packageManager.canRequestPackageInstalls()
            val openIntent = if (isApk) {
                createApkInstallIntent(uri)
            } else {
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, record.mimeType.ifBlank { "application/octet-stream" })
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            startActivity(if (isApk) openIntent else Intent.createChooser(openIntent, "Open ${record.name}"))
            if (needsInstallPermission) {
                Toast.makeText(
                    this,
                    "Allow installs from Browser, then open the APK again",
                    Toast.LENGTH_LONG
                ).show()
            }
        }.onFailure {
            val message = if (DownloadFileSupport.isApk(record.name, record.mimeType)) {
                "Unable to open the APK installer"
            } else {
                "No app can open this file"
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            Log.e(TAG, "Unable to open downloaded file", it)
        }
    }

internal fun MainActivity.persistDownloads() {
        val array = JSONArray()
        downloadRecords.values.filterNot { privateDownloadIds.contains(it.id) || it.privateMode }.forEach { record ->
            array.put(JSONObject().apply {
                put("id", record.id)
                put("name", record.name)
                put("url", record.url)
                put("path", record.path)
                put("mime", record.mimeType)
                put("total", record.totalBytes)
                put("received", record.receivedBytes)
                put("speed", record.speedBytesPerSecond)
                put("percent", record.percent)
                put("complete", record.complete)
                put("paused", record.paused)
                put("canceled", record.canceled)
                put("interrupted", record.interrupted)
                put("saveFailed", record.saveFailed)
                put("systemDownloadId", record.systemDownloadId ?: -1L)
                put("updated", record.updatedAt)
            })
        }
        preferences.edit().putString(KEY_DOWNLOADS, array.toString()).apply()
    }

internal fun MainActivity.restoreSavedDownloads() {
        val raw = preferences.getString(KEY_DOWNLOADS, null) ?: return
        runCatching {
            val array = JSONArray(raw)
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val complete = item.optBoolean("complete")
                val systemDownloadId = item.optLong("systemDownloadId", -1L).takeIf { it >= 0L }
                val record = DownloadRecord(
                    id = item.optInt("id"),
                    name = item.optString("name", "Download"),
                    url = item.optString("url"),
                    path = item.optString("path"),
                    totalBytes = item.optLong("total"),
                    receivedBytes = item.optLong("received"),
                    speedBytesPerSecond = 0L,
                    percent = item.optInt("percent").coerceIn(0, 100),
                    complete = complete,
                    paused = false,
                    canceled = item.optBoolean("canceled"),
                    interrupted = item.optBoolean("interrupted") ||
                (!complete && systemDownloadId == null && !DownloadKeepAliveService.isRunning),
                    updatedAt = item.optLong("updated"),
                    saveFailed = item.optBoolean("saveFailed"),
                    mimeType = item.optString("mime", "application/octet-stream"),
                    systemDownloadId = systemDownloadId
                )
                downloadRecords[record.id] = record
            }
        }
    }
