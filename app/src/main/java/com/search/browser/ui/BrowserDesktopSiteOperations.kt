package com.search.browser.ui

import android.os.Build
import android.util.Log
import android.widget.Toast
import com.cefrium.CefriumBrowser
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal fun MainActivity.updateWindowsButton() {
        if (!isWindowsButtonInitialized()) return
        windowsButton.text = browserWindows.size.toString()
        val active = browserWindows.firstOrNull { it.id == activeWindowId }
        windowsButton.contentDescription = if (active?.incognito == true) {
            "${browserWindows.size} windows, incognito active"
        } else {
            "${browserWindows.size} windows"
        }
    }

internal fun MainActivity.updateDesktopSiteButton() {
        if (!isDesktopSiteButtonInitialized()) return
        val activeWindow = browserWindows.firstOrNull { it.id == activeWindowId }
        val enabled = activeWindow?.desktopMode == true
        val supported = activeWindow != null && (
            isSupportedWebUrl(activeWindow.browser.getUrl()) || isSupportedWebUrl(activeWindow.url)
        )
        desktopSiteButton.isEnabled = supported
        desktopSiteButton.alpha = if (supported) 1f else 0.45f
        desktopSiteButton.setTextColor(if (enabled) COLOR_ACCENT else COLOR_TEXT_PRIMARY)
        desktopSiteButton.background = roundedBackground(
            if (enabled) COLOR_ACCENT_SURFACE else COLOR_SURFACE,
            dp(14)
        )
        desktopSiteButton.contentDescription = if (enabled) {
            "Desktop site enabled. Tap to use mobile site"
        } else {
            "Show desktop site"
        }
    }

internal fun MainActivity.toggleDesktopSite() {
        val activeWindow = browserWindows.firstOrNull { it.id == activeWindowId } ?: return
        val currentUrl = activeWindow.browser.getUrl()?.takeIf(this::isSupportedWebUrl)
            ?: activeWindow.url.takeIf(this::isSupportedWebUrl)
        if (currentUrl == null) {
            Toast.makeText(this, "Desktop mode is available for websites only", Toast.LENGTH_SHORT).show()
            return
        }

        val enabled = !activeWindow.desktopMode
        activeWindow.desktopMode = enabled
        // Keep the PC toggle scoped to this tab; new tabs always start in mobile mode.
        applyDesktopSiteSettings(activeWindow.browser, enabled)
        activeWindow.url = currentUrl
        lastRequestedUrl = currentUrl
        searchField.setText(currentUrl)
        updateDesktopSiteButton()
        activeWindow.browser.loadUrl(currentUrl)
        Toast.makeText(
            this,
            if (enabled) "Desktop site enabled" else "Mobile site enabled",
            Toast.LENGTH_SHORT
        ).show()
        Log.i(TAG, "DESKTOP_SITE_MODE window=${activeWindow.id} enabled=$enabled url=$currentUrl")
    }

internal fun MainActivity.applyDesktopSiteSettings(target: CefriumBrowser, enabled: Boolean) {
        if (enabled) {
            target.setUserAgentOverride(DESKTOP_USER_AGENT)
            val brandVersions = JSONArray()
                .put(JSONObject().put("brand", "Chromium").put("version", DESKTOP_CHROME_MAJOR))
            val fullBrandVersions = JSONArray()
                .put(JSONObject().put("brand", "Chromium").put("version", DESKTOP_CHROME_VERSION))
            val userAgentMetadata = JSONObject()
                .put("brands", brandVersions)
                .put("fullVersionList", fullBrandVersions)
                .put("platform", "Windows")
                .put("platformVersion", "10.0.0")
                .put("architecture", "x86")
                .put("model", "")
                .put("mobile", false)
                .put("bitness", "64")
                .put("wow64", false)
            val userAgentParams = JSONObject()
                .put("userAgent", DESKTOP_USER_AGENT)
                .put("platform", "Win32")
                .put("userAgentMetadata", userAgentMetadata)
            target.executeDevToolsMethod(
                "Emulation.setUserAgentOverride",
                userAgentParams.toString(),
                null
            )
        } else {
            // Restore the physical Android viewport and device scale before reloading.
            target.executeDevToolsMethod(
                "Emulation.clearDeviceMetricsOverride",
                "{}"
            ) { success, resultJson ->
                val activeWindow = browserWindows.firstOrNull { it.browser === target }
                if (success) {
                    Log.i(TAG, "MOBILE_DEVICE_METRICS_RESTORED window=${activeWindow?.id ?: -1}")
                } else {
                    Log.e(TAG, "MOBILE_DEVICE_METRICS_RESTORE_FAILED window=${activeWindow?.id ?: -1} result=$resultJson")
                }
            }
            // Restore Chromium's default mobile scale and user agent before reloading.
            target.setUserAgentOverride(null)
            val activeWindow = browserWindows.firstOrNull { it.browser === target }
            val mobileUserAgent = activeWindow?.mobileUserAgent
            if (mobileUserAgent.isNullOrBlank()) {
                // Do not silently preserve a desktop override if the per-tab Android
                // baseline was not captured. The emulator test asserts this path is not used.
                target.executeDevToolsMethod(
                    "Emulation.setUserAgentOverride",
                    JSONObject().put("userAgent", "").toString(),
                    null
                )
                Log.e(TAG, "MOBILE_USER_AGENT_BASELINE_MISSING window=${activeWindow?.id ?: -1}")
            } else {
                val versionParts = Build.VERSION.RELEASE.orEmpty().split(".")
                val platformVersion = when (versionParts.size) {
                    0 -> "0.0.0"
                    1 -> "${versionParts[0]}.0.0"
                    2 -> "${versionParts[0]}.${versionParts[1]}.0"
                    else -> versionParts.take(3).joinToString(".")
                }
                val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
                val architecture = when {
                    primaryAbi.contains("x86", ignoreCase = true) -> "x86"
                    else -> "arm"
                }
                val bitness = if (primaryAbi.contains("64")) "64" else "32"
                val mobileMetadata = JSONObject()
                    .put("platform", "Android")
                    .put("platformVersion", platformVersion)
                    .put("architecture", architecture)
                    .put("model", Build.MODEL.orEmpty())
                    .put("mobile", true)
                    .put("bitness", bitness)
                    .put("wow64", false)
                val mobileParams = JSONObject()
                    .put("userAgent", mobileUserAgent)
                    .put("platform", "Android")
                    .put("userAgentMetadata", mobileMetadata)
                target.executeDevToolsMethod(
                    "Emulation.setUserAgentOverride",
                    mobileParams.toString(),
                    null
                )
                Log.i(
                    TAG,
                    "MOBILE_USER_AGENT_OVERRIDE_RESTORED window=${activeWindow.id} platform=Android platformVersion=$platformVersion architecture=$architecture bitness=$bitness mobile=true"
                )
            }
            target.setZoomLevel(0.0)
            Log.i(TAG, "MOBILE_VIEWPORT_ZOOM_RESET window=${activeWindow?.id ?: -1}")
        }
    }

internal fun MainActivity.applyDesktopPageZoom(target: CefriumBrowser) {
        fun applyWhenSurfaceIsReady(attempt: Int) {
            val activeWindow = browserWindows.firstOrNull {
                it.id == activeWindowId && it.browser === target && it.desktopMode
            } ?: return
            val surfaceWidthPx = browserSlot.width
            val surfaceHeightPx = browserSlot.height
            if (surfaceWidthPx <= 0 || surfaceHeightPx <= 0) {
                if (attempt < 8) {
                    browserSlot.postDelayed({ applyWhenSurfaceIsReady(attempt + 1) }, 100L)
                } else {
                    Log.w(
                        TAG,
                        "DESKTOP_VIEWPORT_ZOOM_SKIPPED window=${activeWindow.id} widthPx=$surfaceWidthPx heightPx=$surfaceHeightPx"
                    )
                }
                return
            }

            // Keep a real desktop CSS viewport and a normal desktop DPR. The
            // separate CDP `scale` transform fits the rendered desktop canvas into
            // the Android surface and applies the inverse mapping to touch events.
            // Using a sub-1 deviceScaleFactor here changes DPR/font metrics instead
            // of expressing the output fit, and can leave mobile/desktop scales mixed.
            val targetCssWidth = DESKTOP_VIEWPORT_WIDTH
            val targetCssHeight = Math.round(
                targetCssWidth.toDouble() * surfaceHeightPx.toDouble() / surfaceWidthPx.toDouble()
            ).toInt().coerceAtLeast(1)
            val outputScale = (surfaceWidthPx.toDouble() / targetCssWidth.toDouble())
                .coerceIn(0.1, 10.0)
            val deviceMetrics = JSONObject()
                .put("width", targetCssWidth)
                .put("height", targetCssHeight)
                .put("screenWidth", targetCssWidth)
                .put("screenHeight", targetCssHeight)
                .put("deviceScaleFactor", 1.0)
                .put("scale", outputScale)
                .put("mobile", false)

            // Clear any native page zoom left by a previous tab/site before applying
            // the desktop viewport. setZoomLevel(0) alone does not reset page scale.
            target.setZoomLevel(0.0)
            target.executeDevToolsMethod(
                "Emulation.setDeviceMetricsOverride",
                deviceMetrics.toString()
            ) metricsCallback@ { success, resultJson ->
                val currentWindow = browserWindows.firstOrNull {
                    it.id == activeWindowId && it.browser === target && it.desktopMode
                } ?: return@metricsCallback
                if (success) {
                    target.executeDevToolsMethod(
                        "Emulation.resetPageScaleFactor",
                        "{}"
                    ) resetCallback@ { resetSuccess, resetResult ->
                        val stillActive = browserWindows.firstOrNull {
                            it.id == activeWindowId && it.browser === target && it.desktopMode
                        } ?: return@resetCallback
                        target.setZoomLevel(0.0)
                        val scaleText = String.format(Locale.ROOT, "%.4f", outputScale)
                        Log.i(
                            TAG,
                            "DESKTOP_PAGE_SCALE_RESET window=${stillActive.id} success=$resetSuccess result=${resetResult.orEmpty()}"
                        )
                        Log.i(
                            TAG,
                            "DESKTOP_DEVICE_METRICS_APPLIED window=${stillActive.id} cssWidth=$targetCssWidth cssHeight=$targetCssHeight deviceScaleFactor=1.0000 outputScale=$scaleText mobile=false"
                        )
                        Log.i(
                            TAG,
                            "DESKTOP_VIEWPORT_ZOOM_APPLIED window=${stillActive.id} surfaceWidthPx=$surfaceWidthPx surfaceHeightPx=$surfaceHeightPx cssViewportWidth=$targetCssWidth cssViewportHeight=$targetCssHeight deviceScaleFactor=1.0000 outputScale=$scaleText zoomLevel=0.0000 pageScaleReset=$resetSuccess targetCssWidth=$targetCssWidth appliedAfterLoad=true"
                        )
                    }
                } else {
                    // Do not pretend the desktop viewport was applied if Chromium
                    // rejected it. Retain a legible native zoom fallback and log it.
                    val density = resources.displayMetrics.density.toDouble().coerceAtLeast(0.1)
                    val viewportWidthDp = surfaceWidthPx.toDouble() / density
                    val fallbackFactor = (viewportWidthDp / targetCssWidth.toDouble()).coerceIn(0.1, 1.0)
                    val fallbackLevel = (kotlin.math.ln(fallbackFactor) / kotlin.math.ln(1.2))
                        .coerceIn(-10.0, 0.0)
                    target.setZoomLevel(fallbackLevel)
                    Log.e(
                        TAG,
                        "DESKTOP_DEVICE_METRICS_FAILED window=${currentWindow.id} result=$resultJson; using legacy page zoom"
                    )
                    Log.i(
                        TAG,
                        "DESKTOP_VIEWPORT_ZOOM_APPLIED window=${currentWindow.id} surfaceWidthPx=$surfaceWidthPx surfaceHeightPx=$surfaceHeightPx density=$density viewportWidthDp=$viewportWidthDp zoomFactor=$fallbackFactor zoomLevel=$fallbackLevel targetCssWidth=$targetCssWidth appliedAfterLoad=true fallback=true"
                    )
                }
            }
        }

        // The navigation callback normally runs after layout. Keep bounded retries for
        // restored tabs whose Surface has not been measured yet.
        browserSlot.post { applyWhenSurfaceIsReady(0) }
    }
