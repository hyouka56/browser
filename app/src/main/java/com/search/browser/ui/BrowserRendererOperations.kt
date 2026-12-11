package com.search.browser.ui

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
import android.util.Log
import android.view.View
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumRendererTerminationStatus
import java.util.Locale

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

internal fun MainActivity.handleRendererTermination(
        failedBrowser: CefriumBrowser,
        status: CefriumRendererTerminationStatus,
        errorCode: Int
    ) {
        if (isFinishing || isDestroyed ||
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
        if (activityDestroying || isFinishing || isDestroyed ||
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
