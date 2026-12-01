package com.search.browser.ui

import com.search.browser.R
import com.search.browser.downloads.DownloadRecord
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

internal fun MainActivity.createApkInstallIntent(uri: Uri): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            return Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

internal fun MainActivity.createDownloadNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            DOWNLOAD_NOTIFICATION_CHANNEL,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Download progress and completed files"
            setShowBadge(true)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

internal fun MainActivity.requestDownloadNotificationPermissionIfNeeded(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return true

        val alreadyAsked = preferences.getBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, false)
        if (!alreadyAsked && !notificationPermissionRequested) {
            notificationPermissionRequested = true
            preferences.edit().putBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        return false
    }

internal fun MainActivity.downloadNotificationPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_SHOW_DOWNLOADS, true)
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_OPEN_DOWNLOADS,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

internal fun MainActivity.publishDownloadNotification(record: DownloadRecord) {
        if (privateDownloadIds.contains(record.id)) return
        if (!requestDownloadNotificationPermissionIfNeeded()) return
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return

        val ongoing = !record.complete && !record.canceled && !record.interrupted && !record.paused
        val title = when {
            record.complete -> "Download complete"
            record.canceled -> "Download canceled"
            record.interrupted -> "Download failed"
            record.paused -> "Download paused"
            else -> "Downloading ${record.name}"
        }
        val detail = when {
            record.complete -> "${record.name} saved to Downloads"
            record.canceled -> record.name
            record.interrupted -> "${record.name} could not be saved"
            record.paused -> "${record.name} · ${record.percent}% paused"
            record.totalBytes > 0L -> "${record.percent}% · ${formatBytes(record.receivedBytes)} of ${formatBytes(record.totalBytes)}"
            record.receivedBytes > 0L -> "${formatBytes(record.receivedBytes)} downloaded"
            else -> "Preparing ${record.name}"
        }
        val builder = NotificationCompat.Builder(this, DOWNLOAD_NOTIFICATION_CHANNEL)
            .setSmallIcon(R.drawable.ic_download_arrow)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(downloadNotificationPendingIntent())
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
        if (ongoing) {
            builder.setProgress(100, record.percent.coerceIn(0, 100), record.totalBytes <= 0L)
        }
        val notification = builder.build()

        try {
            if (privateDownloadIds.contains(record.id)) return
            manager.notify(DOWNLOAD_NOTIFICATION_ID, notification)
            Log.i(TAG, "DOWNLOAD_NOTIFICATION_POSTED name=${record.name} complete=${record.complete} percent=${record.percent}")
        } catch (error: SecurityException) {
            Log.w(TAG, "Download notification permission is unavailable", error)
        }
    }
