package com.search.browser.ui

import android.os.Bundle

private const val KEY_TABS = "open_tabs"
private const val KEY_ACTIVE_TAB = "open_tabs_active"

/** Persists normal (non-private) tabs so they survive an unexpected process death. */
internal fun MainActivity.saveTabSession() {
    if (!tabSessionReady || activityDestroying) return
    val tabs = browserWindows.filter { !it.incognito && isSupportedWebUrl(it.url) }
    preferences.edit()
        .putString(KEY_TABS, tabs.joinToString("\n") { it.url })
        .putInt(KEY_ACTIVE_TAB, tabs.indexOfFirst { it.id == activeWindowId })
        .apply()
}

internal fun MainActivity.savedTabSession(): Pair<List<String>, Int> {
    val urls = preferences.getString(KEY_TABS, "").orEmpty()
        .split("\n")
        .filter { isSupportedWebUrl(it) }
        .take(MAX_BROWSER_WINDOWS)
    return urls to preferences.getInt(KEY_ACTIVE_TAB, -1)
}

/** Recreates saved tabs. Background tabs load only when the user opens them. */
internal fun MainActivity.restoreTabs(urls: List<String>, active: Int, activeState: Bundle?) {
    var activeId = -1
    urls.forEachIndexed { index, url ->
        attachBrowser(url, loadInitialUrl = false)
        val window = browserWindows.first { it.id == activeWindowId }
        window.pendingUrl = url
        if (index == active) activeId = window.id
    }
    val targetId = if (activeId >= 0) activeId else activeWindowId
    val target = browserWindows.firstOrNull { it.id == targetId }
    if (target != null && activeState != null) {
        // Restores the back/forward history of the tab that was open.
        target.pendingUrl = null
        target.browser.restoreState(activeState)
    }
    if (targetId != activeWindowId) switchWindow(targetId) else loadPendingUrl()
}

internal fun MainActivity.loadPendingUrl() {
    val window = browserWindows.firstOrNull { it.id == activeWindowId } ?: return
    val url = window.pendingUrl ?: return
    window.pendingUrl = null
    window.browser.loadUrl(url)
}
