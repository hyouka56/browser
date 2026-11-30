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

class MainActivity : AppCompatActivity() {

    internal data class PendingWebPermission(
        val request: CefriumPermissionRequest,
        val runtimePermissions: List<String>
    )

    internal data class BrowserWindow(
        val id: Int,
        var browser: CefriumBrowser,
        var title: String,
        var url: String,
        val incognito: Boolean,
        var desktopMode: Boolean = false,
        var localHtmlDisplayName: String? = null,
        var mobileUserAgent: String? = null
    )

    internal lateinit var browser: CefriumBrowser
    internal lateinit var rootLayout: LinearLayout
    internal lateinit var bottomBar: View
    internal lateinit var browserSlot: FrameLayout
    internal lateinit var downloadsPanel: ScrollView
    internal lateinit var downloadsSwipeRefresh: SwipeRefreshLayout
    internal lateinit var downloadsList: LinearLayout
    internal lateinit var searchField: EditText
    internal lateinit var shieldButton: ImageButton
    internal lateinit var rendererErrorPanel: FrameLayout
    internal lateinit var desktopSiteButton: TextView
    internal lateinit var windowsButton: TextView

    internal val browserWindows = mutableListOf<BrowserWindow>()
    internal val downloadBrowserOwners = LinkedHashMap<Int, CefriumBrowser>()
    internal val privateDownloadIds = mutableSetOf<Int>()
    internal var activeWindowId = -1
    internal var nextWindowId = 1
    internal var browserToCloseAfterDownload: CefriumBrowser? = null

    internal var rendererRecoveryAttempts = 0
    internal var rendererRecoveryPending = false
    internal var defaultBrowserPromptAttempted = false
    internal var lastRequestedUrl = "about:blank"
    internal var lastSuccessfulUrl = HOME_URL
    internal var testCrashRenderer = false
    internal var testCrashTriggered = false
    internal val preferences by lazy { getSharedPreferences(PREFERENCES, MODE_PRIVATE) }
    internal val downloadRecords = LinkedHashMap<Int, DownloadRecord>()
    internal val activeDownloadItems = LinkedHashMap<Int, CefriumBrowser.DownloadItem>()
    internal val downloadSuggestedNames = LinkedHashMap<Int, String>()
    internal val downloadStagingFiles = LinkedHashMap<Int, File>()
    internal val downloadSpeedTrackers = LinkedHashMap<Int, DownloadSpeedTracker>()
    internal val selectedDownloadIds = linkedSetOf<Int>()
    internal val pendingPublicSaveIds = mutableSetOf<Int>()
    internal var adBlockingEnabled = true
    internal var adBlockTestWindowCreated = false
    internal var showingDownloads = false
    internal var pageFullscreen = false
    internal var pendingWebPermission: PendingWebPermission? = null
    internal var permissionPrompt: AlertDialog? = null
    internal var notificationPermissionRequested = false
    internal var downloadKeepAliveStarted = false
    internal var activityDestroying = false
    internal var browserCloseDeferredForDownload = false
    internal val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionRequested = false
        if (granted) {
            downloadRecords.values.filterNot { privateDownloadIds.contains(it.id) || it.privateMode }
                .maxByOrNull { it.updatedAt }
                ?.takeIf { it.path.startsWith("content://") || it.canceled || it.interrupted }
                ?.let(this::publishDownloadNotification)
        }
    }
    internal val webPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val pending = pendingWebPermission ?: return@registerForActivityResult
        pendingWebPermission = null
        permissionPrompt = null
        val granted = pending.runtimePermissions.all { permission ->
            results[permission] == true ||
                ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) pending.request.grant() else pending.request.deny()
    }
    internal val browserRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        Log.i(
            TAG,
            "DEFAULT_BROWSER_ROLE_RESULT resultCode=${result.resultCode} isDefault=${isDefaultBrowser()}"
        )
    }

    internal fun isBrowserInitialized(): Boolean = this::browser.isInitialized
    internal fun isWindowsButtonInitialized(): Boolean = this::windowsButton.isInitialized
    internal fun isDesktopSiteButtonInitialized(): Boolean = this::desktopSiteButton.isInitialized
    internal fun isBottomBarInitialized(): Boolean = this::bottomBar.isInitialized
    internal fun isRootLayoutInitialized(): Boolean = this::rootLayout.isInitialized
    internal fun isShieldButtonInitialized(): Boolean = this::shieldButton.isInitialized
    internal fun isDownloadsListInitialized(): Boolean = this::downloadsList.isInitialized

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.enableEdgeToEdge(window)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        adBlockingEnabled = if (BuildConfig.TV_LITE) false else preferences.getBoolean(KEY_AD_BLOCK, true)
        lastSuccessfulUrl = preferences.getString(KEY_LAST_URL, HOME_URL).orEmpty()
            .takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: HOME_URL
        lastRequestedUrl = lastSuccessfulUrl
        cleanupAbandonedPrivateDownloads()
        restoreSavedDownloads()
        createDownloadNotificationChannel()
        buildLayout()
        installBackHandler()

        testCrashRenderer = BuildConfig.DEBUG &&
            intent.getBooleanExtra(EXTRA_TEST_CRASH_RENDERER, false)
        val testUrl = if (BuildConfig.DEBUG) {
            intent.getStringExtra(EXTRA_TEST_URL)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val incomingHtmlUri = intent.data?.takeIf { uri ->
            intent.action == Intent.ACTION_VIEW && isLocalHtmlDocument(uri, intent.type)
        }
        val incomingHtmlFile = incomingHtmlUri?.let { copyHtmlDocument(it, intent.type) }
        val testHtmlFile = if (BuildConfig.DEBUG &&
            intent.getBooleanExtra(EXTRA_TEST_OPEN_HTML_FILE, false)
        ) {
            copyHtmlDocument(Uri.fromFile(createHtmlFileTestFixture()))?.also {
                Log.i(TAG, "LOCAL_HTML_TEST_FILE_IMPORTED name=${it.name}")
            }
        } else {
            null
        }
        val incomingUrl = intent.dataString?.takeIf(this::isSupportedWebUrl)
        val localHtmlFile = incomingHtmlFile ?: testHtmlFile
        val startUrl = testUrl ?: incomingUrl
            ?: if (localHtmlFile != null) "about:blank" else lastSuccessfulUrl
        if (incomingHtmlUri != null && incomingHtmlFile == null) {
            Toast.makeText(this, "Unable to open this HTML file", Toast.LENGTH_LONG).show()
        }
        attachBrowser(
            startUrl,
            savedInstanceState?.getBundle(KEY_BROWSER_STATE),
            incognito = BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_TEST_INCOGNITO_DOWNLOAD_PAGE, false)
        )
        localHtmlFile?.let(this::loadHtmlDocumentFile)
        if (intent.getBooleanExtra(EXTRA_SHOW_DOWNLOADS, false)) showDownloadsPanel()
        retryCompletedStagingSavesAfterRestore()

        Log.i(
            TAG,
            "CEF_ENGINE version=0.21.0 chromium=156.0.8078.96 " +
                "abi=" + android.os.Build.SUPPORTED_ABIS.joinToString()
        )
        updateShieldButton()
        renderDownloads()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val mediaWindowId = intent.getIntExtra(EXTRA_MEDIA_WINDOW_ID, -1)
        if (mediaWindowId >= 0) {
            if (browserWindows.any { it.id == mediaWindowId }) {
                switchWindow(mediaWindowId)
                showBrowser()
            }
            return
        }
        if (intent.getBooleanExtra(EXTRA_SHOW_DOWNLOADS, false)) {
            showDownloadsPanel()
            return
        }
        val incomingDocument = intent.data?.takeIf { uri ->
            intent.action == Intent.ACTION_VIEW && isLocalHtmlDocument(uri, intent.type)
        }
        if (incomingDocument != null) {
            openHtmlDocument(incomingDocument, intent.type)
            return
        }
        val url = intent.dataString?.takeIf(this::isSupportedWebUrl) ?: return
        showBrowser()
        rendererRecoveryAttempts = 0
        rendererRecoveryPending = false
        lastRequestedUrl = url
        browser.loadUrl(url)
        browserWindows.firstOrNull { it.id == activeWindowId }?.url = url
        searchField.setText(url)
    }

    override fun onPause() {
        // Keep only browser instances that own an active transfer running.
        exitPageFullscreen()
        browserWindows.forEach { window ->
            if (!hasActiveDownloadForBrowser(window.browser)) {
                window.browser.setFocus(false)
                window.browser.onPause()
            }
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        browserWindows.forEach { window ->
            if (window.id == activeWindowId) {
                window.browser.setMediaSessionEnabled(true)
                window.browser.setFocus(true)
                window.browser.setPageVisible(true)
                window.browser.onResume()
            } else if (!hasActiveDownloadForBrowser(window.browser)) {
                window.browser.setMediaSessionEnabled(false)
                window.browser.setFocus(false)
                window.browser.onPause()
            }
        }
        if (DownloadKeepAliveService.isRunning) {
            restoreSavedDownloads()
            renderDownloads()
            Log.i(TAG, "DOWNLOADS_RESTORED_WHILE_BACKGROUND_TRANSFER_ACTIVE")
        }
        maybeRequestDefaultBrowserOnLaunch()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val activeWindow = browserWindows.firstOrNull { it.id == activeWindowId }
        if (activeWindow != null && !activeWindow.incognito) {
            outState.putBundle(KEY_BROWSER_STATE, activeWindow.browser.saveState())
            preferences.edit().putString(KEY_LAST_URL, lastSuccessfulUrl).apply()
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        activityDestroying = true
        if (hasActiveDownloadWork() && downloadKeepAliveStarted) {
            // The service owns the one browser instance whose download callback is still active.
            val retained = downloadBrowserOwners.entries.firstOrNull { (id, _) ->
                activeDownloadItems.containsKey(id) || pendingPublicSaveIds.contains(id)
            }?.value ?: browser
            DownloadKeepAliveService.retainBrowser(this, retained)
            browserToCloseAfterDownload = retained
            browserCloseDeferredForDownload = true
            browserWindows.forEach { window ->
                if (window.browser !== retained) runCatching { window.browser.close() }
            }
            Log.i(TAG, "BROWSER_CLOSE_DEFERRED_FOR_DOWNLOAD pendingSave=${pendingPublicSaveIds.isNotEmpty()}")
        } else {
            if (downloadKeepAliveStarted) DownloadKeepAliveService.stop(this)
            DownloadKeepAliveService.releaseBrowser(this)
            downloadKeepAliveStarted = false
            browserWindows.forEach { window ->
                runCatching { window.browser.close() }
            }
        }
        browserWindows.clear()
        super.onDestroy()
    }

}
