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

internal fun MainActivity.mediaSessionPendingIntent(windowId: Int): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_MEDIA_WINDOW_ID, windowId)
        }
        return PendingIntent.getActivity(
            this,
            MEDIA_SESSION_REQUEST_CODE_BASE + windowId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

internal fun MainActivity.startDownloadKeepAliveService(name: String, privateMode: Boolean = false): Boolean {
        val displayName = if (privateMode) "Private download in progress" else name
        return runCatching {
            val started = DownloadKeepAliveService.start(this, displayName)
            if (started) {
                downloadKeepAliveStarted = true
                Log.i(TAG, "DOWNLOAD_KEEP_ALIVE_REQUESTED name=$displayName")
            }
            started
        }.onFailure {
            Log.e(TAG, "DOWNLOAD_KEEP_ALIVE_START_FAILED name=$displayName", it)
        }.getOrDefault(false)
    }

internal fun MainActivity.hasActiveDownloadWork(): Boolean =
        activeDownloadItems.values.any { !it.isComplete() && !it.isCanceled() && !it.isInterrupted() } ||
            pendingPublicSaveIds.isNotEmpty()

internal fun MainActivity.maybeStopDownloadKeepAliveService() {
        if (hasActiveDownloadWork()) return

        if (downloadKeepAliveStarted) {
            DownloadKeepAliveService.stop(this)
            downloadKeepAliveStarted = false
            Log.i(TAG, "DOWNLOAD_KEEP_ALIVE_RELEASED")
        }

        if (activityDestroying && browserCloseDeferredForDownload) {
            DownloadKeepAliveService.releaseBrowser(this)
            val retained = browserToCloseAfterDownload
            runCatching { retained?.close() }
                .onFailure { Log.e(TAG, "BROWSER_CLOSE_AFTER_DOWNLOAD_FAILED", it) }
            browserToCloseAfterDownload = null
            browserCloseDeferredForDownload = false
            Log.i(TAG, "BROWSER_CLOSED_AFTER_DOWNLOAD")
        }
        if (!activityDestroying) downloadBrowserOwners.clear()
    }

internal fun MainActivity.handleRendererTermination(
        failedBrowser: CefriumBrowser,
        status: CefriumRendererTerminationStatus,
        errorCode: Int
    ) {
        if (isFinishing || isDestroyed || showingDownloads ||
            !isBrowserInitialized() || browser !== failedBrowser
        ) return

        val failedWindow = browserWindows.firstOrNull { it.id == activeWindowId }
        Log.e(
            TAG,
            "CHROMIUM_RENDERER_TERMINATED status=$status errorCode=$errorCode " +
                "url=${if (failedWindow?.incognito == true) "<private>" else lastRequestedUrl} activeRenderers=" +
                CefriumBrowser.activeRenderProcessCount()
        )

        if (rendererRecoveryAttempts >= 1) {
            rendererErrorPanel.visibility = View.VISIBLE
            return
        }

        rendererRecoveryAttempts++
        rendererRecoveryPending = true
        val currentWindow = browserWindows.firstOrNull { it.id == activeWindowId }
        val restoreUrl = (if (currentWindow?.incognito == true) currentWindow.url else lastSuccessfulUrl)
            .takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?: "about:blank"

        runCatching { failedBrowser.close() }
            .onFailure { Log.w(TAG, "Closing the terminated Chromium browser reported an error", it) }
        browserSlot.removeAllViews()
        rendererErrorPanel.visibility = View.GONE

        Log.i(TAG, "CHROMIUM_RECOVERY_STARTED restoreUrl=${if (currentWindow?.incognito == true) "<private>" else restoreUrl}")
        attachBrowser(
            restoreUrl,
            incognito = currentWindow?.incognito == true,
            replaceWindowId = currentWindow?.id,
            previousBrowserAlreadyClosed = true
        )
    }

internal fun MainActivity.isActiveBrowserForDiagnostics(
        windowId: Int,
        target: CefriumBrowser,
        expectedDesktopMode: Boolean
    ): Boolean {
        if (activityDestroying || isFinishing || isDestroyed || activeWindowId != windowId ||
            !isBrowserInitialized() || browser !== target
        ) return false

        return browserWindows.any { window ->
            window.id == windowId && window.browser === target && window.desktopMode == expectedDesktopMode
        }
    }

internal fun MainActivity.captureAndVerifyPage(instance: CefriumBrowser, url: String) {
        if (activityDestroying || isFinishing || isDestroyed || showingDownloads ||
            !isBrowserInitialized() || browser !== instance ||
            browserWindows.none { it.browser === instance }
        ) return

        runCatching {
            instance.captureBitmap { bitmap ->
            if (!isBrowserInitialized() || browser !== instance) {
                bitmap?.recycle()
                return@captureBitmap
            }
            if (bitmap == null) {
                Log.w(TAG, "PAGE_BITMAP_CAPTURE_FAILED url=$url")
                return@captureBitmap
            }

            val stepX = maxOf(1, bitmap.width / 80)
            val stepY = maxOf(1, bitmap.height / 80)
            var sampled = 0
            var visible = 0
            for (y in 0 until bitmap.height step stepY) {
                for (x in 0 until bitmap.width step stepX) {
                    val pixel = bitmap.getPixel(x, y)
                    sampled++
                    if (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel) > 70) {
                        visible++
                    }
                }
            }
            val visibleRatio = if (sampled > 0) visible.toDouble() / sampled else 0.0
            val ratioText = String.format(Locale.ROOT, "%.4f", visibleRatio)
            Log.i(
                TAG,
                "PAGE_BITMAP_CAPTURED url=$url width=" + bitmap.width +
                    " height=" + bitmap.height + " visibleRatio=$ratioText"
            )
            bitmap.recycle()

            // captureBitmap may omit Surface-backed compositor pixels on some Android
            // releases. Use load-state and device screenshots for page verification.
            }
        }.onFailure { error ->
            Log.w(TAG, "PAGE_BITMAP_CAPTURE_SKIPPED url=$url because the browser window is no longer available", error)
        }
    }

internal fun MainActivity.scheduleRendererCrashTest(instance: CefriumBrowser, url: String) {
        if (!testCrashRenderer || testCrashTriggered ||
            !url.startsWith("https://example.com")
        ) return

        testCrashTriggered = true
        Log.i(TAG, "TEST_RENDERER_CRASH_ARMED url=$url")
        browserSlot.postDelayed({
            if (!isFinishing && !isDestroyed &&
                isBrowserInitialized() && browser === instance
            ) {
                Log.i(TAG, "TEST_TRIGGER_RENDERER_CRASH url=$url")
                instance.loadUrl("chrome://crash")
            }
        }, 5000L)
    }
