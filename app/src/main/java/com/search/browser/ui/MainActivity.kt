package com.search.browser.ui

import com.search.browser.BuildConfig
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumPermissionRequest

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
        var mobileUserAgent: String? = null,
        var openerId: Int? = null,
        var pendingUrl: String? = null,
        var loading: Boolean = false,
        var progress: Int = 0,
        var cosmeticScript: CefriumBrowser.ScriptHandler? = null
    )

    internal lateinit var browser: CefriumBrowser
    internal lateinit var rootLayout: LinearLayout
    internal lateinit var bottomBar: View
    internal lateinit var browserSlot: FrameLayout
    internal lateinit var searchField: EditText
    internal lateinit var shieldButton: ImageButton
    internal lateinit var rendererErrorPanel: FrameLayout
    internal lateinit var desktopSiteButton: TextView
    internal lateinit var windowsButton: TextView
    internal var downloadsButton: TextView? = null
    internal val downloadsButtonTick = Runnable { refreshDownloadsButton() }

    internal val browserWindows = mutableListOf<BrowserWindow>()
    internal var activeWindowId = -1
    internal var nextWindowId = 1

    internal var rendererRecoveryAttempts = 0
    internal var rendererRecoveryPending = false
    internal var defaultBrowserPromptAttempted = false
    internal var lastRequestedUrl = "about:blank"
    internal var lastSuccessfulUrl = HOME_URL
    internal var testCrashRenderer = false
    internal var testCrashTriggered = false
    internal val preferences by lazy { getSharedPreferences(PREFERENCES, MODE_PRIVATE) }
    @Volatile internal var adBlockingEnabled = true
    @Volatile internal var adAllowedSites: Set<String> = emptySet()
    internal val adRequestsBlocked = java.util.concurrent.atomic.AtomicInteger()
    internal var popupsBlocked = 0
    internal lateinit var pageProgress: android.widget.ProgressBar
    internal lateinit var reloadButton: TextView
    internal var lastBackPressedAt = 0L
    internal var tabSessionReady = false
    internal var adBlockTestWindowCreated = false
    internal var pageFullscreen = false
    internal var pendingWebPermission: PendingWebPermission? = null
    internal var permissionPrompt: AlertDialog? = null
    internal var activityDestroying = false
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

    internal fun isLoadingUiInitialized(): Boolean = this::pageProgress.isInitialized && this::reloadButton.isInitialized
    internal fun isBrowserInitialized(): Boolean = this::browser.isInitialized
    internal fun isWindowsButtonInitialized(): Boolean = this::windowsButton.isInitialized
    internal fun isDesktopSiteButtonInitialized(): Boolean = this::desktopSiteButton.isInitialized
    internal fun isBottomBarInitialized(): Boolean = this::bottomBar.isInitialized
    internal fun isRootLayoutInitialized(): Boolean = this::rootLayout.isInitialized
    internal fun isShieldButtonInitialized(): Boolean = this::shieldButton.isInitialized

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent.action == Intent.ACTION_VIEW) {
            val incomingTelegramUrl = intent.dataString
            if (incomingTelegramUrl != null && openTelegramLink(incomingTelegramUrl)) {
                finish()
                return
            }
        }

        WindowCompat.enableEdgeToEdge(window)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        adBlockingEnabled = if (BuildConfig.TV_LITE) false else preferences.getBoolean(KEY_AD_BLOCK, true)
        lastSuccessfulUrl = preferences.getString(KEY_LAST_URL, HOME_URL).orEmpty()
            .takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: HOME_URL
        lastRequestedUrl = lastSuccessfulUrl
        adAllowedSites = preferences.getStringSet(KEY_AD_ALLOWED_SITES, emptySet()).orEmpty().toSet()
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
        val (savedTabs, savedActive) = savedTabSession()
        val external = testUrl != null || incomingUrl != null || localHtmlFile != null
        if (testUrl == null && savedTabs.isNotEmpty()) {
            // Keep one slot free for a link or file opened from another app.
            val tabs = if (external) savedTabs.take(MAX_BROWSER_WINDOWS - 1) else savedTabs
            restoreTabs(tabs, savedActive, savedInstanceState?.getBundle(KEY_BROWSER_STATE).takeUnless { external })
            if (external) attachBrowser(startUrl)
        } else {
            attachBrowser(startUrl, savedInstanceState?.getBundle(KEY_BROWSER_STATE))
        }
        tabSessionReady = true
        saveTabSession()
        localHtmlFile?.let(this::loadHtmlDocumentFile)

        Log.i(
            TAG,
            "CEF_ENGINE version=0.21.0 chromium=156.0.8078.96 " +
                "abi=" + android.os.Build.SUPPORTED_ABIS.joinToString()
        )
        updateShieldButton()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incomingTelegramUrl = intent.dataString
        if (incomingTelegramUrl != null && openTelegramLink(incomingTelegramUrl)) return
        val mediaWindowId = intent.getIntExtra(EXTRA_MEDIA_WINDOW_ID, -1)
        if (mediaWindowId >= 0) {
            if (browserWindows.any { it.id == mediaWindowId }) {
                switchWindow(mediaWindowId)
            }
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
        rendererRecoveryAttempts = 0
        rendererRecoveryPending = false
        lastRequestedUrl = url
        browser.loadUrl(url)
        browserWindows.firstOrNull { it.id == activeWindowId }?.url = url
        searchField.setText(url)
    }

    override fun onPause() {
        saveTabSession()
        downloadsButton?.removeCallbacks(downloadsButtonTick)
        exitPageFullscreen()
        browserWindows.forEach { window ->
            window.browser.setFocus(false)
            window.browser.onPause()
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
            } else {
                window.browser.setMediaSessionEnabled(false)
                window.browser.setFocus(false)
                window.browser.onPause()
            }
        }
        maybeRequestDefaultBrowserOnLaunch()
        refreshDownloadsButton()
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
        browserWindows.forEach { window ->
            runCatching { window.browser.close() }
        }
        browserWindows.clear()
        super.onDestroy()
    }

}
