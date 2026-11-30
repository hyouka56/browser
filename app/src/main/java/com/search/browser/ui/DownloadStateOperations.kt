package com.search.browser.ui

import com.search.browser.BuildConfig
import com.search.browser.R
import com.search.browser.browser.BrowserAddressResolver
import com.search.browser.browser.BrowserWindowLabel
import com.search.browser.browser.HtmlDocumentSupport
import com.search.browser.downloads.ApkDownloadArchive
import com.search.browser.downloads.DownloadFileSupport
import com.search.browser.downloads.DownloadKeepAliveService
import com.search.browser.downloads.DownloadRecord
import com.search.browser.downloads.DownloadSpeedTracker
import com.search.browser.downloads.DownloadStoragePolicy
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.app.role.RoleManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.content.pm.PackageManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumChromeClient
import com.cefrium.CefriumDownloadClient
import com.cefrium.CefriumNavigationClient
import com.cefrium.CefriumPermission
import com.cefrium.CefriumPermissionRequest
import com.cefrium.CefriumRendererTerminationStatus
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

internal fun MainActivity.toggleDownloads() {
        if (showingDownloads) showBrowser() else showDownloadsPanel()
    }

internal fun MainActivity.showDownloadsPanel() {
        showingDownloads = true
        downloadsPanel.visibility = View.VISIBLE
        downloadsSwipeRefresh.visibility = View.VISIBLE
        searchField.clearFocus()
        renderDownloads()
    }

internal fun MainActivity.showBrowser() {
        showingDownloads = false
        selectedDownloadIds.clear()
        downloadsSwipeRefresh.visibility = View.GONE
        downloadsPanel.visibility = View.GONE
    }

internal fun MainActivity.updateDownloadRecord(
        downloadId: Int,
        name: String,
        path: String,
        percent: Int,
        complete: Boolean,
        canceled: Boolean,
        mimeType: String
    ) {
        val isPrivateDownload = privateDownloadIds.contains(downloadId)
        if (!isPrivateDownload) requestDownloadNotificationPermissionIfNeeded()
        val item = activeDownloadItems[downloadId]
        val id = downloadId
        val record = downloadRecords[id] ?: DownloadRecord(
            id = id,
            name = downloadSuggestedNames[downloadId] ?: name.ifBlank { "Download" },
            url = item?.getUrl().orEmpty(),
            path = path,
            totalBytes = 0L,
            receivedBytes = 0L,
            speedBytesPerSecond = 0L,
            percent = 0,
            complete = false,
            paused = false,
            canceled = false,
            interrupted = false,
            updatedAt = System.currentTimeMillis(),
            privateMode = isPrivateDownload
        )

        record.privateMode = isPrivateDownload
        record.name = downloadSuggestedNames[downloadId] ?: name.ifBlank { record.name }
        record.mimeType = DownloadFileSupport.mimeTypeFor(
            record.name,
            item?.getMimeType().orEmpty().ifBlank { mimeType }
        )
        record.url = item?.getUrl().orEmpty().ifBlank { record.url }
        val incomingPath = path.ifBlank {
            item?.getFullPath().orEmpty().ifBlank {
                downloadStagingFiles[downloadId]?.absolutePath.orEmpty()
            }
        }
        if (!record.path.startsWith("content://") && incomingPath.isNotBlank()) {
            record.path = incomingPath
        }
        record.totalBytes = item?.getTotalBytes() ?: record.totalBytes
        record.receivedBytes = item?.getReceivedBytes() ?: record.receivedBytes
        record.percent = (item?.getPercentComplete() ?: percent).coerceIn(0, 100)
        record.complete = complete || (item?.isComplete() == true)
        if (record.complete) record.saveFailed = false
        record.paused = item?.isPaused() == true
        record.canceled = canceled || (item?.isCanceled() == true)
        record.interrupted = item?.isInterrupted() == true
        record.speedBytesPerSecond = if (
            record.complete || record.paused || record.canceled || record.interrupted
        ) {
            downloadSpeedTrackers.remove(downloadId)
            0L
        } else if (item != null) {
            downloadSpeedTrackers.getOrPut(downloadId) { DownloadSpeedTracker() }
                .update(record.receivedBytes, SystemClock.elapsedRealtime())
        } else {
            0L
        }
        record.updatedAt = System.currentTimeMillis()
        record.liveItem = if (record.complete || record.canceled || record.interrupted) null else item

        downloadRecords[id] = record
        if (record.complete || record.canceled || record.interrupted) {
            activeDownloadItems.remove(downloadId)
        }
        if (record.canceled) {
            deleteCanceledPartialDownload(record)
            downloadStagingFiles.remove(downloadId)
        } else if (record.interrupted && !record.complete) {
            downloadStagingFiles.remove(downloadId)
        }
        if (record.privateMode) {
            if (showingDownloads) renderDownloads()
            if (BuildConfig.DEBUG &&
                intent.getBooleanExtra(EXTRA_TEST_CLOSE_PRIVATE_AFTER_DOWNLOAD, false) &&
                record.complete
            ) {
                val privateFileExists = DownloadStoragePolicy.isOwnedStagingFile(
                    downloadId,
                    record.path,
                    listOf(privateDownloadStagingDirectory())
                ) && File(record.path).isFile
                Log.i(TAG, "TEST_PRIVATE_DOWNLOAD_STAGED id=$downloadId exists=$privateFileExists")
                val owner = downloadBrowserOwners[downloadId]
                val privateWindow = browserWindows.firstOrNull { it.browser === owner && it.incognito }
                if (privateWindow != null) {
                    Log.i(TAG, "TEST_PRIVATE_DOWNLOAD_CLOSE_REQUESTED id=$downloadId")
                    browserSlot.post { closeWindow(privateWindow.id) }
                }
            }
            return
        }
        if (record.shouldSaveToPublicDownloads()) {
            persistDownloads()
            if (showingDownloads) renderDownloads()
            saveCompletedDownloadToPublicDownloads(record)
            return
        }

        if (!isPrivateDownload) publishDownloadNotification(record)
        persistDownloads()
        if (showingDownloads) renderDownloads()
    }

internal fun MainActivity.retryCompletedStagingSavesAfterRestore() {
        val pending = downloadRecords.values.filter { record ->
            (record.complete || record.saveFailed) && isOwnedStagingDownload(record)
        }
        if (pending.isNotEmpty()) {
            Log.i(TAG, "DOWNLOAD_PUBLIC_SAVE_RECOVERY count=${pending.size}")
            pending.forEach { record ->
                record.complete = true
                record.interrupted = false
                record.saveFailed = false
                record.percent = 100
                saveCompletedDownloadToPublicDownloads(record)
            }
        }
    }

internal fun MainActivity.publicDownloadStagingDirectory(): File =
        getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(filesDir, "downloads")

internal fun MainActivity.privateDownloadStagingDirectory(): File = File(filesDir, "private-downloads")

internal fun MainActivity.stagingDirectoriesForDeletion(): List<File> = listOf(
        publicDownloadStagingDirectory(),
        privateDownloadStagingDirectory()
    )

internal fun MainActivity.isOwnedStagingDownload(record: DownloadRecord): Boolean {
        val file = record.path.takeIf { it.isNotBlank() && !it.startsWith("content://") }
            ?.let(::File) ?: return false
        return file.isFile && DownloadStoragePolicy.isOwnedStagingFile(
            record.id,
            record.path,
            listOf(publicDownloadStagingDirectory())
        )
    }

internal fun MainActivity.deletePrivateDownloadStagingFile(downloadId: Int) {
        val path = downloadRecords[downloadId]?.path
            ?.takeIf { it.isNotBlank() && !it.startsWith("content://") }
            ?: downloadStagingFiles[downloadId]?.absolutePath
            ?: return
        val directory = privateDownloadStagingDirectory()
        if (!DownloadStoragePolicy.isOwnedStagingFile(downloadId, path, listOf(directory))) {
            Log.w(TAG, "Refusing to delete private download outside private staging storage id=$downloadId")
            return
        }
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return
        if (file.exists() && !file.delete()) {
            Log.w(TAG, "Unable to delete private download staging file id=$downloadId")
        }
    }

internal fun MainActivity.cleanupAbandonedPrivateDownloads() {
        if (DownloadKeepAliveService.isRunning) return
        val directory = privateDownloadStagingDirectory()
        if (!directory.exists()) return
        val root = runCatching { filesDir.canonicalFile }.getOrNull() ?: return
        val canonicalDirectory = runCatching { directory.canonicalFile }.getOrNull() ?: return
        if (canonicalDirectory.parentFile != root || canonicalDirectory.name != "private-downloads") {
            Log.w(TAG, "Refusing to clean an unexpected private download directory")
            return
        }
        canonicalDirectory.listFiles()?.forEach { child ->
            val canonicalChild = runCatching { child.canonicalFile }.getOrNull()
            if (canonicalChild?.parentFile == canonicalDirectory && child.isFile && !child.delete()) {
                Log.w(TAG, "Unable to remove an abandoned private download staging file")
            }
        }
        canonicalDirectory.delete()
    }

internal fun MainActivity.retrySaveCompletedDownload(record: DownloadRecord) {
        if (pendingPublicSaveIds.contains(record.id)) return
        if (!record.saveFailed || !isOwnedStagingDownload(record)) {
            Toast.makeText(this, "The temporary download file is no longer available", Toast.LENGTH_LONG).show()
            return
        }
        record.complete = true
        record.interrupted = false
        record.saveFailed = false
        record.percent = 100
        record.updatedAt = System.currentTimeMillis()
        persistDownloads()
        if (showingDownloads) renderDownloads()
        saveCompletedDownloadToPublicDownloads(record)
    }

internal fun MainActivity.saveCompletedDownloadToPublicDownloads(record: DownloadRecord) {
        if (record.privateMode) {
            Log.w(TAG, "Refusing to export a private download id=${record.id}")
            return
        }
        if (!pendingPublicSaveIds.add(record.id)) return
        val downloadedFile = record.path.takeIf { it.isNotBlank() }?.let(::File)
        if (downloadedFile == null || !downloadedFile.isFile) {
            pendingPublicSaveIds.remove(record.id)
            record.interrupted = true
            record.complete = false
            record.saveFailed = false
            record.updatedAt = System.currentTimeMillis()
            publishDownloadNotification(record)
            persistDownloads()
            if (showingDownloads) renderDownloads()
            Log.e(TAG, "DOWNLOAD_FILE_SAVE_FAILED name=${if (privateDownloadIds.contains(record.id)) "<private>" else record.name} reason=missing_source")
            maybeStopDownloadKeepAliveService()
            return
        }

        Thread({
            var savedUri: Uri? = null
            var extractedApk: File? = null
            var extractionDirectory: File? = null
            var sourceFile = downloadedFile
            if (downloadedFile.extension.equals("zip", true)) {
                val directory = File(cacheDir, "apk-download-${record.id}")
                val extraction = runCatching {
                    ApkDownloadArchive.extractSingleApk(downloadedFile, directory)
                }
                if (extraction.isSuccess) {
                    val extractedFile = extraction.getOrThrow()
                    extractedApk = extractedFile
                    extractionDirectory = directory
                    sourceFile = extractedFile
                } else {
                    directory.deleteRecursively()
                    Log.i(TAG, "Downloaded ZIP is a regular file, not a single-APK archive: ${if (privateDownloadIds.contains(record.id)) "<private>" else record.name}")
                }
            }
            val displayName = if (sourceFile == downloadedFile) record.name else sourceFile.name
            val mimeType = DownloadFileSupport.mimeTypeFor(
                displayName,
                if (sourceFile.extension.equals("apk", true)) APK_MIME_TYPE else record.mimeType
            )
            try {
                val expectedBytes = sourceFile.length()
                for (attempt in 1..3) {
                    var attemptUri: Uri? = null
                    try {
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val createdUri = contentResolver.insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            values
                        ) ?: throw IllegalStateException("Unable to create a Downloads entry")
                        attemptUri = createdUri

                        val output = contentResolver.openOutputStream(createdUri, "w")
                            ?: throw IllegalStateException("Unable to open the Downloads file")
                        val copiedBytes = output.use { stream ->
                            sourceFile.inputStream().buffered().use { input -> input.copyTo(stream) }
                        }
                        if (copiedBytes != expectedBytes) {
                            throw IllegalStateException(
                                "Incomplete Downloads copy: copied=$copiedBytes expected=$expectedBytes"
                            )
                        }

                        val ready = ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }
                        val updated = contentResolver.update(createdUri, ready, null, null)
                        if (updated <= 0) throw IllegalStateException("Unable to publish the Downloads file")

                        savedUri = createdUri
                        Log.i(
                            TAG,
                            "DOWNLOAD_PUBLIC_SAVE_VERIFIED id=${record.id} attempt=$attempt bytes=$copiedBytes"
                        )
                        break
                    } catch (error: Throwable) {
                        attemptUri?.let { uri ->
                            runCatching { contentResolver.delete(uri, null, null) }
                        }
                        Log.w(
                            TAG,
                            "DOWNLOAD_PUBLIC_SAVE_RETRY id=${record.id} attempt=$attempt/3",
                            error
                        )
                        if (attempt < 3) {
                            runCatching { Thread.sleep(400L * attempt) }
                        }
                    }
                }

                if (savedUri != null && downloadedFile.exists() && !downloadedFile.delete()) {
                    Log.w(
                        TAG,
                        "Temporary download could not be deleted: " +
                            if (privateDownloadIds.contains(record.id)) "<private>" else downloadedFile.absolutePath
                    )
                }
            } finally {
                extractedApk?.let { if (it.exists()) it.delete() }
                extractionDirectory?.deleteRecursively()
            }

            runOnUiThread {
                pendingPublicSaveIds.remove(record.id)
                val publicUri = savedUri
                if (publicUri != null) {
                    record.name = displayName
                    record.path = publicUri.toString()
                    record.mimeType = mimeType
                    record.complete = true
                    record.interrupted = false
                    record.saveFailed = false
                    record.percent = 100
                    downloadStagingFiles.remove(record.id)
                    downloadSpeedTrackers.remove(record.id)
                    Log.i(TAG, "DOWNLOAD_FILE_SAVED name=${if (privateDownloadIds.contains(record.id)) "<private>" else record.name} mimeType=$mimeType bytes=${record.receivedBytes} uri=${if (privateDownloadIds.contains(record.id)) "<private>" else publicUri}")
                } else {
                    record.complete = false
                    record.interrupted = true
                    record.saveFailed = downloadedFile.isFile
                    Log.e(TAG, "DOWNLOAD_FILE_SAVE_FAILED name=${if (privateDownloadIds.contains(record.id)) "<private>" else record.name} retryable=${record.saveFailed}")
                    if (record.saveFailed) {
                        runCatching {
                            Toast.makeText(
                                this,
                                "File downloaded but could not be moved to Downloads. Tap Retry save.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
                record.updatedAt = System.currentTimeMillis()
                val privateDownload = privateDownloadIds.contains(record.id)
                if (!privateDownload) {
                    publishDownloadNotification(record)
                    persistDownloads()
                }
                downloadSuggestedNames.remove(record.id)
                if (showingDownloads) renderDownloads()
                maybeStopDownloadKeepAliveService()
            }
        }, "public-download-copy").start()
    }
