package com.search.browser.ui

import android.util.Log
import android.widget.Toast
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumExperimental
import com.cefrium.CefriumUserAgentMetadata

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

@OptIn(CefriumExperimental::class)
internal fun MainActivity.applyDesktopSiteSettings(target: CefriumBrowser, enabled: Boolean) {
        val activeWindow = browserWindows.firstOrNull { it.browser === target }
        if (enabled) {
            val desktopMetadata = CefriumUserAgentMetadata.Builder()
                .addBrand("Chromium", DESKTOP_CHROME_VERSION)
                .setFullVersion(DESKTOP_CHROME_VERSION)
                .setPlatform("Windows")
                .setPlatformVersion("10.0.0")
                .setArchitecture("x86")
                .setModel("")
                .setMobile(false)
                .setBitness("64")
                .addFormFactor("Desktop")
                .build()
            target.setUserAgentOverride(DESKTOP_USER_AGENT, desktopMetadata)
            target.setZoomLevel(0.0)
            Log.i(TAG, "DESKTOP_BROWSER_UA_APPLIED window=${activeWindow?.id ?: -1} platform=Windows mobile=false formFactor=Desktop")
        } else {
            val mobileUserAgent = activeWindow?.mobileUserAgent
            if (mobileUserAgent.isNullOrBlank()) {
                target.setUserAgentOverride(null)
                Log.i(TAG, "MOBILE_BROWSER_UA_RESET window=${activeWindow?.id ?: -1} source=engine_default")
            } else {
                target.setUserAgentOverride(
                    mobileUserAgent,
                    CefriumUserAgentMetadata.engineDefault()
                )
                Log.i(TAG, "MOBILE_BROWSER_UA_RESTORED window=${activeWindow.id} source=engine_default_hints")
            }
            target.setZoomLevel(0.0)
        }
    }
