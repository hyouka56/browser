package com.search.browser.ui

import android.view.View

/** Reflects the active tab's load state in the progress line and the reload/stop button. */
internal fun MainActivity.updateLoadingUi() {
    if (!isLoadingUiInitialized()) return
    val window = browserWindows.firstOrNull { it.id == activeWindowId }
    val loading = window?.loading == true
    pageProgress.visibility = if (loading && !pageFullscreen) View.VISIBLE else View.GONE
    pageProgress.setProgress(window?.progress?.coerceIn(5, 100) ?: 0, true)
    reloadButton.text = if (loading) "✕" else "↻"
    reloadButton.contentDescription = if (loading) "Stop loading" else "Reload page"
}

internal fun MainActivity.reloadOrStop() {
    val window = browserWindows.firstOrNull { it.id == activeWindowId } ?: return
    when {
        window.loading -> {
            window.browser.stopLoading()
            window.loading = false
        }
        window.localHtmlDisplayName == null -> window.browser.reload()
    }
    updateLoadingUi()
}
