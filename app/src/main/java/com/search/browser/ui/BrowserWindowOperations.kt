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

internal fun MainActivity.showWindowsDialog() {
        if (browserWindows.isEmpty()) return
        val windows = browserWindows.toList()
        val labels = windows.map { item ->
            val activeMark = if (item.id == activeWindowId) "● " else ""
            val mode = if (item.incognito) " · Private" else ""
            val name = BrowserWindowLabel.shortName(item.title)
            val subtitle = BrowserWindowLabel.subtitle(item.url, item.incognito)
            "$activeMark$name$mode\n$subtitle"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("All windows (${windows.size})")
            .setItems(labels) { _, index -> switchWindow(windows[index].id) }
            .setPositiveButton("New window") { _, _ -> createNewWindow(incognito = false) }
            .setNeutralButton("New incognito") { _, _ -> createNewWindow(incognito = true) }
            .setNegativeButton("Close current") { _, _ -> closeWindow(activeWindowId) }
            .show()
    }

internal fun MainActivity.hasActiveDownloadForBrowser(target: CefriumBrowser): Boolean =
        downloadBrowserOwners.any { (id, owner) ->
            owner === target && (activeDownloadItems.containsKey(id) || pendingPublicSaveIds.contains(id))
        }

internal fun MainActivity.createNewWindow(incognito: Boolean) {
        if (browserWindows.size >= MAX_BROWSER_WINDOWS) {
            Toast.makeText(this, "Close a tab before opening another", Toast.LENGTH_SHORT).show()
            return
        }
        showBrowser()
        browserSlot.removeAllViews()
        rendererErrorPanel.visibility = View.GONE
        attachBrowser(HOME_URL, incognito = incognito)
    }

internal fun MainActivity.switchWindow(windowId: Int) {
        val target = browserWindows.firstOrNull { it.id == windowId } ?: return
        if (windowId == activeWindowId) return

        browserWindows.firstOrNull { it.id == activeWindowId }?.browser?.let { current ->
            if (!hasActiveDownloadForBrowser(current)) {
                current.setFocus(false)
                current.setMediaSessionEnabled(false)
                current.onPause()
            }
        }
        exitPageFullscreen()
        browserSlot.removeAllViews()
        activeWindowId = target.id
        browser = target.browser
        target.browser.setMediaSessionEnabled(true)
        target.browser.setFocus(true)
        target.browser.setPageVisible(true)
        target.browser.onResume()
        browserSlot.addView(target.browser.getSurfaceContainer(), FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rendererErrorPanel.visibility = View.GONE
        lastRequestedUrl = target.url
        if (!target.incognito && target.url.startsWith("http")) lastSuccessfulUrl = target.url
        searchField.hint = if (target.incognito) "Incognito browsing" else "Search or enter address"
        searchField.setText(target.localHtmlDisplayName ?: target.url)
        showBrowser()
        updateWindowsButton()
        updateShieldButton()
        updateDesktopSiteButton()
    }

internal fun MainActivity.closeWindow(windowId: Int, closeBrowser: Boolean = true) {
        val target = browserWindows.firstOrNull { it.id == windowId } ?: return
        if (hasActiveDownloadForBrowser(target.browser)) {
            Toast.makeText(this, "Wait for this window's download to finish", Toast.LENGTH_SHORT).show()
            return
        }

        val wasActive = target.id == activeWindowId
        if (wasActive) exitPageFullscreen()
        if (wasActive) {
            val replacement = browserWindows.firstOrNull { it.id != target.id }
            if (replacement != null) {
                switchWindow(replacement.id)
            } else {
                browserSlot.removeAllViews()
                activeWindowId = -1
            }
        }
        browserWindows.removeAll { it.id == target.id }
        if (closeBrowser) {
            runCatching { target.browser.close() }
                .onFailure { Log.w(TAG, "Unable to close browser window id=${target.id}", it) }
        }

        if (target.incognito && browserWindows.none { it.incognito }) {
            privateDownloadIds.toList().forEach { id ->
                if (!activeDownloadItems.containsKey(id) && !pendingPublicSaveIds.contains(id)) {
                    deletePrivateDownloadStagingFile(id)
                    downloadRecords.remove(id)
                    downloadSuggestedNames.remove(id)
                    downloadStagingFiles.remove(id)
                    downloadSpeedTrackers.remove(id)
                    privateDownloadIds.remove(id)
                }
            }
            persistDownloads()
            if (showingDownloads) renderDownloads()
            Log.i(TAG, "INCOGNITO_SESSION_CLOSED")
        }

        if (browserWindows.isEmpty()) attachBrowser(HOME_URL)
        updateWindowsButton()
    }

internal fun MainActivity.navigateFromAddressBar() {
        val target = BrowserAddressResolver.resolve(searchField.text?.toString().orEmpty())
        if (target.isBlank()) return

        showBrowser()
        rendererRecoveryAttempts = 0
        rendererRecoveryPending = false
        lastRequestedUrl = target
        rendererErrorPanel.visibility = View.GONE
        browser.loadUrl(target)
        browserWindows.firstOrNull { it.id == activeWindowId }?.url = target
        searchField.setText(target)
        searchField.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(searchField.windowToken, 0)
    }

internal fun MainActivity.retryBrowserPage() {
        rendererRecoveryAttempts = 0
        rendererRecoveryPending = false
        rendererErrorPanel.visibility = View.GONE
        val oldBrowser = browser
        val currentWindow = browserWindows.firstOrNull { it.id == activeWindowId }
        val restoreUrl = currentWindow?.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?: lastSuccessfulUrl
        runCatching { oldBrowser.close() }
            .onFailure { Log.w(TAG, "Closing browser before manual retry reported an error", it) }
        browserSlot.removeAllViews()
        attachBrowser(
            restoreUrl,
            incognito = currentWindow?.incognito == true,
            replaceWindowId = currentWindow?.id
        )
    }

internal fun MainActivity.openHtmlDocument(uri: Uri, suppliedMimeType: String? = null) {
        val file = copyHtmlDocument(uri, suppliedMimeType)
        if (file == null) {
            Toast.makeText(this, "Choose a valid HTML file", Toast.LENGTH_LONG).show()
            return
        }
        loadHtmlDocumentFile(file)
    }

internal fun MainActivity.loadHtmlDocumentFile(file: File) {
        val html = runCatching { file.readText(Charsets.UTF_8) }.getOrElse { error ->
            Log.e(TAG, "Unable to read imported HTML document name=${file.name}", error)
            Toast.makeText(this, "Unable to read this HTML file", Toast.LENGTH_LONG).show()
            return
        }
        val window = browserWindows.firstOrNull { it.id == activeWindowId } ?: return
        val fileUrl = Uri.fromFile(file).toString()
        window.localHtmlDisplayName = file.name
        window.url = fileUrl
        showBrowser()
        rendererRecoveryAttempts = 0
        rendererRecoveryPending = false
        lastRequestedUrl = fileUrl
        rendererErrorPanel.visibility = View.GONE
        // Cefrium serves loadHtml content from an opaque data: origin, so Chromium's isolated renderer
        // does not need direct access to the app-private file:// path.
        browser.loadHtml(html)
        searchField.setText(file.name)
        searchField.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(searchField.windowToken, 0)
        Log.i(TAG, "LOCAL_HTML_FILE_OPENED name=${file.name} loader=loadHtml bytes=${file.length()}")
    }

internal fun MainActivity.isLocalHtmlDocument(uri: Uri, suppliedMimeType: String? = null): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "content" && scheme != "file") return false
        val displayName = getHtmlDocumentDisplayName(uri)
        val providerMimeType = runCatching { contentResolver.getType(uri) }.getOrNull()
        return HtmlDocumentSupport.isHtmlDocument(displayName, providerMimeType) ||
            HtmlDocumentSupport.isHtmlDocument(displayName, suppliedMimeType)
    }

internal fun MainActivity.getHtmlDocumentDisplayName(uri: Uri): String {
        val providerName = runCatching {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return providerName?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "page.html"
    }

internal fun MainActivity.copyHtmlDocument(uri: Uri, suppliedMimeType: String? = null): File? {
        val displayName = getHtmlDocumentDisplayName(uri)
        val providerMimeType = runCatching { contentResolver.getType(uri) }.getOrNull()
        val isHtml = HtmlDocumentSupport.isHtmlDocument(displayName, providerMimeType) ||
            HtmlDocumentSupport.isHtmlDocument(displayName, suppliedMimeType)
        if (!isHtml) {
            Log.w(TAG, "Rejected non-HTML document name=$displayName mimeType=$providerMimeType")
            return null
        }
        val directory = File(cacheDir, "local-html")
        val destination = File(
            directory,
            "${UUID.randomUUID()}-${HtmlDocumentSupport.safeFileName(displayName)}"
        )
        return runCatching {
            if (!directory.isDirectory && !directory.mkdirs()) {
                error("Unable to create local HTML cache")
            }
            val input = contentResolver.openInputStream(uri)
                ?: error("Unable to read the selected HTML file")
            input.use { source ->
                destination.outputStream().buffered().use { output ->
                    source.copyTo(output)
                }
            }
            destination
        }.onFailure { error ->
            destination.delete()
            Log.e(TAG, "Unable to import HTML file name=$displayName", error)
        }.getOrNull()
    }

internal fun MainActivity.createHtmlFileTestFixture(): File {
        val directory = File(cacheDir, "html-test-fixtures")
        if (!directory.isDirectory && !directory.mkdirs()) {
            error("Unable to create the HTML test fixture directory")
        }
        return File(directory, "local-open-test.html").apply {
            writeText(
                "<!doctype html><html><head><meta charset=\"utf-8\"><title>Local HTML Test</title></head>" +
                    "<body><main>Local HTML file rendered successfully</main></body></html>"
            )
            Log.i(TAG, "LOCAL_HTML_TEST_FIXTURE_CREATED name=$name")
        }
    }

internal fun MainActivity.isSupportedWebUrl(value: String?): Boolean {
        val scheme = value?.let { Uri.parse(it).scheme }?.lowercase(Locale.ROOT)
        return scheme == "http" || scheme == "https"
    }

internal fun MainActivity.isDefaultBrowser(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val roleManager = getSystemService(RoleManager::class.java) ?: return false
        return roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER) &&
            roleManager.isRoleHeld(RoleManager.ROLE_BROWSER)
    }

internal fun MainActivity.maybeRequestDefaultBrowserOnLaunch() {
        if (defaultBrowserPromptAttempted) return
        defaultBrowserPromptAttempted = true

        val automatedTestLaunch = BuildConfig.DEBUG && intent.extras?.keySet()?.any {
            it.startsWith("com.search.browser.TEST_")
        } == true
        if (automatedTestLaunch) {
            Log.i(TAG, "DEFAULT_BROWSER_PROMPT_SKIPPED automatedTest=true")
            return
        }
        if (isDefaultBrowser()) {
            Log.i(TAG, "DEFAULT_BROWSER_PROMPT_SKIPPED alreadyDefault=true")
            return
        }

        window.decorView.post {
            if (!isFinishing && !isDestroyed && !isDefaultBrowser()) {
                Log.i(TAG, "DEFAULT_BROWSER_PROMPT_REQUESTED")
                requestDefaultBrowserRole()
            }
        }
    }

internal fun MainActivity.requestDefaultBrowserRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(RoleManager::class.java)
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                if (roleManager.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                    Toast.makeText(this, "Browser is already the default", Toast.LENGTH_SHORT).show()
                } else {
                    runCatching {
                        browserRoleLauncher.launch(
                            roleManager.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
                        )
                    }.onFailure { error ->
                        Log.e(TAG, "Unable to open the browser-role request", error)
                        openDefaultAppsSettings()
                    }
                }
                return
            }
        }
        openDefaultAppsSettings()
    }

internal fun MainActivity.openDefaultAppsSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }.onFailure { error ->
            Log.e(TAG, "Unable to open Android default-app settings", error)
            Toast.makeText(
                this,
                "Open Android default apps settings to choose Browser",
                Toast.LENGTH_LONG
            ).show()
        }
    }

internal fun MainActivity.toggleAdBlocking() {
        adBlockingEnabled = !adBlockingEnabled
        preferences.edit().putBoolean(KEY_AD_BLOCK, adBlockingEnabled).apply()
        browserWindows.toList().forEach { target ->
            runCatching {
                target.browser.setAdBlockEnabled(adBlockingEnabled)
                Log.i(TAG, "AD_BLOCK_WINDOW_TOGGLED window=${target.id} enabled=$adBlockingEnabled")
            }.onFailure { Log.w(TAG, "Unable to update ad blocking for window=${target.id}", it) }
        }
        Log.i(TAG, "AD_BLOCK_TOGGLED enabled=$adBlockingEnabled windows=${browserWindows.size}")
        updateShieldButton()
    }

internal fun MainActivity.updateShieldButton() {
        if (!isShieldButtonInitialized()) return
        shieldButton.alpha = if (adBlockingEnabled) 1f else 0.45f
        val blockedCount = if (isBrowserInitialized()) browser.getBlockedCount() else 0
        shieldButton.contentDescription = if (adBlockingEnabled) {
            "Ad blocker on, $blockedCount requests blocked"
        } else {
            "Ad blocker off"
        }
    }
