package com.search.browser.ui

import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.cefrium.CefriumBrowser
import com.search.browser.BuildConfig
import com.search.browser.adblock.AdBlockRules

internal fun MainActivity.isAdBlockActive(pageUrl: String?): Boolean =
    !BuildConfig.TV_LITE && adBlockingEnabled &&
        AdBlockRules.host(pageUrl)?.let { it in adAllowedSites } != true

/** Applies the global switch and the per-site exception to one tab. UI thread only. */
internal fun MainActivity.applyAdBlock(window: MainActivity.BrowserWindow, pageUrl: String = window.url) {
    if (BuildConfig.TV_LITE) return
    val active = isAdBlockActive(pageUrl)
    runCatching {
        window.browser.setAdBlockEnabled(active)
        if (active && window.cosmeticScript == null) {
            window.cosmeticScript =
                window.browser.addDocumentStartJavaScript(AdBlockRules.COSMETIC_SCRIPT, setOf("*"))
        } else if (!active) {
            window.cosmeticScript?.remove()
            window.cosmeticScript = null
        }
    }.onFailure { Log.w(TAG, "Unable to update ad blocking for window=${window.id}", it) }
}

internal fun MainActivity.installRequestBlocker(instance: CefriumBrowser) {
    if (BuildConfig.TV_LITE) return
    instance.setRequestInterceptor(object : CefriumBrowser.RequestInterceptor {
        override fun shouldBlockRequest(url: String, method: String, isMainFrame: Boolean): Boolean =
            !isMainFrame && adBlockingEnabled && AdBlockRules.isAdUrl(url)

        // Runs off the UI thread: only read thread-safe state here.
        override fun shouldBlockRequest(request: CefriumBrowser.ResourceRequest): Boolean {
            if (!adBlockingEnabled || !AdBlockRules.isAdUrl(request.url)) return false
            if (AdBlockRules.host(request.topLevelUrl)?.let { it in adAllowedSites } == true) return false
            if (!request.isMainFrame) adRequestsBlocked.incrementAndGet()
            // Top-level navigations are handled by the navigation client.
            return !request.isMainFrame
        }
    })
}

internal fun MainActivity.showAdBlockDialog() {
    val window = browserWindows.firstOrNull { it.id == activeWindowId } ?: return
    val site = AdBlockRules.host(window.url)
    val blocked = runCatching { window.browser.getBlockedCount() }.getOrDefault(0) + adRequestsBlocked.get()
    val allowed = site != null && site in adAllowedSites
    val dialog = AlertDialog.Builder(this)
        .setTitle(if (adBlockingEnabled) "Ad blocker is on" else "Ad blocker is off")
        .setMessage(
            "Requests blocked: $blocked\nPop-ups blocked: $popupsBlocked" +
                (if (allowed) "\n\nAds are allowed on $site" else "")
        )
        .setPositiveButton(if (adBlockingEnabled) "Turn off" else "Turn on") { _, _ ->
            toggleAdBlocking()
            browser.reload()
        }
        .setNegativeButton("Close", null)
    if (site != null && adBlockingEnabled) {
        dialog.setNeutralButton(if (allowed) "Block on this site" else "Allow on this site") { _, _ ->
            adAllowedSites = if (allowed) adAllowedSites - site else adAllowedSites + site
            preferences.edit().putStringSet(KEY_AD_ALLOWED_SITES, adAllowedSites).apply()
            browserWindows.toList().forEach { applyAdBlock(it) }
            updateShieldButton()
            browser.reload()
        }
    }
    dialog.show()
}

internal fun MainActivity.onPopupBlocked() {
    popupsBlocked++
    Toast.makeText(this, "Pop-up blocked", Toast.LENGTH_SHORT).show()
}
