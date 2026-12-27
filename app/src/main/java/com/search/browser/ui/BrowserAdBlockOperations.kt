package com.search.browser.ui

import android.util.Log
import android.widget.Toast
import com.cefrium.CefriumBrowser
import com.search.browser.BuildConfig
import com.search.browser.adblock.AdBlockRules

internal fun MainActivity.isAdBlockActive(): Boolean =
    !BuildConfig.TV_LITE && adBlockingEnabled

/** Applies the global switch to one tab. UI thread only. */
internal fun MainActivity.applyAdBlock(window: MainActivity.BrowserWindow) {
    if (BuildConfig.TV_LITE) return
    val active = isAdBlockActive()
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
            // Top-level navigations are handled by the navigation client.
            return !request.isMainFrame
        }
    })
}

internal fun MainActivity.onPopupBlocked() {
    Toast.makeText(this, "Pop-up blocked", Toast.LENGTH_SHORT).show()
}
