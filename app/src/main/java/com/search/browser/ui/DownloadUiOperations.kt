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

internal fun MainActivity.renderDownloads() {
        if (!isDownloadsListInitialized()) return
        val privateMode = browserWindows.firstOrNull { it.id == activeWindowId }?.incognito == true
        val visibleRecords = downloadRecords.values.filter {
            privateDownloadIds.contains(it.id) == privateMode
        }
        val visibleIds = visibleRecords.mapTo(mutableSetOf()) { it.id }
        selectedDownloadIds.retainAll(visibleIds)
        downloadsList.removeAllViews()

        if (selectedDownloadIds.isNotEmpty()) {
            val selectionBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            selectionBar.addView(textView(
                "${selectedDownloadIds.size} selected", 18f, COLOR_TEXT_PRIMARY, bold = true
            ), LinearLayout.LayoutParams(0, dp(42), 1f))
            selectionBar.addView(
                downloadActionButton("Delete", COLOR_DANGER_SURFACE) {
                    confirmDeleteSelectedDownloads()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40))
            )
            selectionBar.addView(
                downloadActionButton("Cancel", COLOR_BUTTON_SURFACE) {
                    selectedDownloadIds.clear()
                    renderDownloads()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply {
                    marginStart = dp(8)
                }
            )
            downloadsList.addView(selectionBar)
            downloadsList.addView(textView(
                "Tap other download entries to add them to the selection.",
                12f,
                COLOR_TEXT_SECONDARY
            ).apply { setPadding(0, dp(7), 0, dp(22)) })
        } else {
            downloadsList.addView(textView("Downloads", 24f, COLOR_TEXT_PRIMARY, bold = true))
        }

        if (visibleRecords.isEmpty()) {
            downloadsList.addView(textView(
                "No downloads yet", 14f, COLOR_TEXT_SECONDARY
            ).apply { setPadding(0, dp(24), 0, 0) })
            return
        }

        visibleRecords.sortedByDescending { it.updatedAt }
            .forEach { downloadsList.addView(createDownloadCard(it)) }
    }

internal fun MainActivity.createDownloadCard(record: DownloadRecord): View {
        val isSelected = selectedDownloadIds.contains(record.id)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(12))
            background = roundedBackground(
                if (isSelected) COLOR_ACCENT_SURFACE else COLOR_CARD,
                dp(14)
            )
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(textView(
            (if (isSelected) "✓  " else "") + record.name,
            14f,
            COLOR_TEXT_PRIMARY,
            bold = true
        ).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }, LinearLayout.LayoutParams(0, -2, 1f))

        val isReadyToSelect = record.complete && !pendingPublicSaveIds.contains(record.id)
        val canSelectForDeletion = record.isSelectableForDeletion(
            pendingPublicSaveIds.contains(record.id)
        )
        val statusText = when {
            record.complete && !isReadyToSelect -> "SAVING"
            record.complete -> "DONE"
            record.saveFailed -> "SAVE FAILED"
            record.canceled -> "CANCELED"
            record.interrupted -> "INTERRUPTED"
            record.paused -> "PAUSED"
            else -> "${record.percent}%"
        }
        titleRow.addView(textView(statusText, 10f, COLOR_TEXT_SECONDARY, bold = true))
        card.addView(titleRow)

        val detail = when {
            record.complete && !isReadyToSelect -> "Saving to Downloads…"
            record.complete -> "Completed · ${formatBytes(record.receivedBytes)}"
            record.saveFailed -> "File kept temporarily · Retry saving to Downloads"
            record.canceled -> "Canceled"
            record.interrupted -> "Download interrupted"
            record.paused -> "Paused · ${formatBytes(record.receivedBytes)} received"
            else -> "${formatSpeed(record.speedBytesPerSecond)} · ${formatBytes(record.receivedBytes)} of ${formatBytes(record.totalBytes)}"
        }
        card.addView(textView(detail, 12f, COLOR_TEXT_SECONDARY).apply {
            setPadding(0, dp(8), 0, dp(10))
        })

        if (!record.complete && !record.canceled && !record.interrupted) {
            val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                this.progress = record.percent
                progressTintList = ColorStateList.valueOf(COLOR_TEXT_PRIMARY)
                progressBackgroundTintList = ColorStateList.valueOf(COLOR_BORDER)
            }
            card.addView(progress, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(4)
            ))

        } else if (canSelectForDeletion) {
            card.isClickable = true
            card.isLongClickable = true
            card.setOnClickListener {
                if (selectedDownloadIds.isNotEmpty() || !isReadyToSelect) {
                    toggleDownloadSelection(record.id)
                } else {
                    openDownloadedFile(record)
                }
            }
            card.setOnLongClickListener {
                toggleDownloadSelection(record.id)
                true
            }
        }

        if (record.saveFailed && isOwnedStagingDownload(record)) {
            val retryButton = downloadActionButton("Retry save", COLOR_BUTTON_SURFACE) {
                retrySaveCompletedDownload(record)
            }
            card.addView(
                retryButton,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply {
                    topMargin = dp(12)
                }
            )
        }

        if (!record.complete && !record.canceled && !record.interrupted && findLiveDownload(record) != null) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val primaryLabel = if (record.paused) "Resume" else "Pause"
            val primaryAction: () -> Unit = if (record.paused) {
                { resumeDownload(record) }
            } else {
                { pauseDownload(record) }
            }
            actions.addView(
                downloadActionButton(primaryLabel, COLOR_BUTTON_SURFACE, primaryAction),
                LinearLayout.LayoutParams(0, dp(42), 1f)
            )
            actions.addView(
                downloadActionButton("Cancel", COLOR_DANGER_SURFACE) { cancelDownload(record) },
                LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(9) }
            )
            card.addView(actions, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42)
            ).apply { topMargin = dp(12) })
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(10))
            addView(card)
        }
    }

internal fun MainActivity.downloadActionButton(
        label: String,
        backgroundColor: Int,
        action: () -> Unit
    ): TextView = textView(
        label, 12f, if (backgroundColor == COLOR_DANGER_SURFACE) COLOR_DANGER_TEXT else COLOR_TEXT_PRIMARY, bold = true
    ).apply {
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = roundedBackground(backgroundColor, dp(10))
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

internal fun MainActivity.toggleDownloadSelection(downloadId: Int) {
        val record = downloadRecords[downloadId] ?: return
        if (!record.isSelectableForDeletion(pendingPublicSaveIds.contains(downloadId))) return
        if (!selectedDownloadIds.add(downloadId)) selectedDownloadIds.remove(downloadId)
        renderDownloads()
    }

internal fun MainActivity.confirmDeleteSelectedDownloads() {
        val selected = selectedDownloadIds.mapNotNull(downloadRecords::get)
        confirmDeleteDownloads(selected)
    }

internal fun MainActivity.confirmDeleteDownloads(records: List<DownloadRecord>) {
        val deletable = records.filter {
            it.isSelectableForDeletion(pendingPublicSaveIds.contains(it.id))
        }
        if (deletable.isEmpty()) return

        val title = if (deletable.size == 1) "Delete download?" else "Delete ${deletable.size} downloads?"
        val message = if (deletable.size == 1) {
            "${deletable.first().name} and its temporary or saved file will be deleted."
        } else {
            "The ${deletable.size} selected downloads and their temporary or saved files will be deleted."
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> deleteSelectedDownloads(deletable) }
            .show()
    }

internal fun MainActivity.deleteSelectedDownloads(records: List<DownloadRecord>) {
        if (records.isEmpty()) return
        downloadsSwipeRefresh.isEnabled = false
        Thread({
            val deletedIds = mutableListOf<Int>()
            val failedNames = mutableListOf<String>()
            records.forEach { record ->
                if (deleteDownloadRecordFile(record)) deletedIds += record.id
                else failedNames += record.name
            }
            runOnUiThread {
                deletedIds.forEach { id ->
                    downloadRecords.remove(id)
                    selectedDownloadIds.remove(id)
                }
                selectedDownloadIds.retainAll(downloadRecords.keys)
                persistDownloads()
                downloadsSwipeRefresh.isEnabled = true

                val latestRecord = downloadRecords.values.maxByOrNull { it.updatedAt }
                if (latestRecord != null) publishDownloadNotification(latestRecord)
                else NotificationManagerCompat.from(this).cancel(DOWNLOAD_NOTIFICATION_ID)

                renderDownloads()
                val message = when {
                    failedNames.isEmpty() -> "${deletedIds.size} file(s) deleted"
                    deletedIds.isEmpty() -> "Unable to delete the selected file(s)"
                    else -> "${deletedIds.size} deleted · ${failedNames.size} could not be deleted"
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                if (failedNames.isNotEmpty()) {
                    Log.w(TAG, "DOWNLOAD_DELETE_FAILED names=${failedNames.joinToString()}")
                }
            }
        }, "delete-downloaded-files").start()
    }

internal fun MainActivity.deleteDownloadRecordFile(record: DownloadRecord): Boolean {
        if (record.path.isBlank()) return true
        return runCatching {
            if (record.path.startsWith("content://")) {
                val uri = Uri.parse(record.path)
                contentResolver.delete(uri, null, null) > 0 || !isDownloadFileAvailable(record)
            } else {
                val file = File(record.path).canonicalFile
                val isOwnedStagingFile = DownloadStoragePolicy.isOwnedStagingFile(
                    record.id,
                    record.path,
                    stagingDirectoriesForDeletion()
                )
                if (!isOwnedStagingFile) {
                    Log.w(TAG, "Refusing to delete download outside app-owned staging storage id=${record.id}")
                    false
                } else {
                    !file.exists() || file.delete()
                }
            }
        }.onFailure {
            Log.e(TAG, "Unable to delete download record id=${record.id}", it)
        }.getOrDefault(false)
    }

internal fun MainActivity.isDownloadFileAvailable(record: DownloadRecord): Boolean {
        if (record.path.isBlank()) return false
        return runCatching {
            if (record.path.startsWith("content://")) {
                contentResolver.openFileDescriptor(Uri.parse(record.path), "r")?.use { true } == true
            } else {
                File(record.path).isFile
            }
        }.getOrDefault(false)
    }

internal fun MainActivity.refreshDownloads() {
        val completedSnapshot = downloadRecords.values
            .filter { it.complete && !pendingPublicSaveIds.contains(it.id) }
            .toList()
        Thread({
            val missingIds = completedSnapshot
                .filterNot(this::isDownloadFileAvailable)
                .map { it.id }
            runOnUiThread {
                missingIds.forEach { id ->
                    downloadRecords.remove(id)
                    selectedDownloadIds.remove(id)
                }
                persistDownloads()
                renderDownloads()
                downloadsSwipeRefresh.isRefreshing = false
            }
        }, "refresh-downloads").start()
    }
