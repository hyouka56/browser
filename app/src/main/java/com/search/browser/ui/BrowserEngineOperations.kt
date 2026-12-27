package com.search.browser.ui

import com.search.browser.BuildConfig
import com.search.browser.adblock.AdBlockRules
import com.search.browser.downloads.DownloadUrlPolicy
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.widget.FrameLayout
import android.widget.Toast
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumChromeClient
import com.cefrium.CefriumDownloadClient
import com.cefrium.CefriumNavigationClient
import com.cefrium.CefriumNavigationRequest
import com.cefrium.CefriumPermissionRequest
import com.cefrium.CefriumRendererTerminationStatus

internal fun MainActivity.attachBrowser(
        initialUrl: String,
        savedState: Bundle? = null,
        incognito: Boolean = false,
        replaceWindowId: Int? = null,
        existingBrowser: CefriumBrowser? = null,
        loadInitialUrl: Boolean = true,
        previousBrowserAlreadyClosed: Boolean = false,
        desktopMode: Boolean? = null,
        openerId: Int? = null
    ) {
        val previousWindow = browserWindows.firstOrNull { it.id == activeWindowId }
        if (!previousBrowserAlreadyClosed && previousWindow != null && previousWindow.browser !== existingBrowser) {
            exitPageFullscreen()
        }
        if (!previousBrowserAlreadyClosed && previousWindow != null && previousWindow.browser !== existingBrowser) {
            previousWindow.browser.setFocus(false)
            previousWindow.browser.setMediaSessionEnabled(false)
            previousWindow.browser.onPause()
        }
        val instance = existingBrowser ?: CefriumBrowser.createWithSurface(this, incognito)
        val displayUrl = existingBrowser?.getUrl()?.takeIf(this::isSupportedWebUrl) ?: initialUrl
        // Native pull-to-refresh triggers only after a downward overscroll at the page top.
        instance.setPullToRefreshEnabled(!BuildConfig.TV_LITE)
        Log.i(TAG, "PULL_TO_REFRESH_CONFIG native=${!BuildConfig.TV_LITE}")
        val windowId = replaceWindowId ?: nextWindowId++
        val existingWindow = browserWindows.firstOrNull { it.id == windowId }
        // Desktop-site mode is opt-in per tab. Never inherit a stale global preference.
        val initialDesktopMode = desktopMode ?: existingWindow?.desktopMode ?: false
        val window = existingWindow?.also {
            it.browser = instance
            it.title = "New tab"
            it.url = displayUrl
            it.desktopMode = initialDesktopMode
            it.cosmeticScript = null
            it.pendingUrl = null
            it.loading = false
        } ?: MainActivity.BrowserWindow(
            windowId, instance, "New tab", displayUrl, incognito, initialDesktopMode
        ).also {
            it.openerId = openerId
            browserWindows.add(it)
        }
        activeWindowId = windowId
        browser = instance
        lastRequestedUrl = initialUrl
        searchField.hint = if (incognito) "Incognito browsing" else "Search or enter address"
        searchField.setText(displayUrl)
        browserSlot.removeAllViews()
        updateWindowsButton()
        updateDesktopSiteButton()
        // Darken app chrome only. Keep each website in its own color scheme; never inject page recoloring.
        instance.setBackgroundColor(Color.WHITE)
        instance.setDarkMode(false)
        applyDesktopSiteSettings(instance, window.desktopMode)
        Log.i(TAG, "DESKTOP_SITE_INITIAL_STATE window=$windowId enabled=${window.desktopMode}")
        Log.i(TAG, "DARK_APP_CHROME_ENABLED websiteColorsUntouched=true")
        instance.setPageVisible(true)
        instance.setFocus(true)
        instance.setMediaSessionActivity(mediaSessionPendingIntent(windowId))
        instance.setMediaSessionEnabled(true)
        if (BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_TEST_ADBLOCK_PAGE, false)) {
            instance.addDocumentStartJavaScript(
                """
                (() => {
                    if (window.__browserAdBlockProbeInstalled) return;
                    window.__browserAdBlockProbeInstalled = true;
                    const runProbe = () => {
                        const state = {
                            allowed: false,
                            allowedDone: false,
                            adFailed: false,
                            adDone: false,
                            reported: false
                        };
                        const report = () => {
                            if (state.reported || !state.allowedDone || !state.adDone) return;
                            state.reported = true;
                            document.title = "AD_BLOCK_TEST_RESULT allowed=" + state.allowed +
                                " adFailed=" + state.adFailed;
                        };
                        fetch(location.origin + "/?browser-adblock-allowed-probe=" + Date.now(), {
                            cache: "no-store"
                        }).then(response => {
                            state.allowed = response.ok;
                            state.allowedDone = true;
                            report();
                        }).catch(() => {
                            state.allowedDone = true;
                            report();
                        });
                        fetch("https://g.doubleclick.net/gampad/ads?browser-adblock-probe=" + Date.now(), {
                            mode: "no-cors",
                            cache: "no-store"
                        }).then(() => {
                            state.adFailed = false;
                            state.adDone = true;
                            report();
                        }).catch(() => {
                            state.adFailed = true;
                            state.adDone = true;
                            report();
                        });
                    };
                    // The emulator waits for the first-run filter-list load before judging this request.
                    setTimeout(runProbe, 30000);
                })();
                """.trimIndent(),
                setOf("*")
            )
            Log.i(TAG, "AD_BLOCK_RUNTIME_PROBE_INSTALLED")
        }

        applyAdBlock(window, initialUrl)
        installRequestBlocker(instance)
        Log.i(TAG, "AD_BLOCK_CONFIG enabled=$adBlockingEnabled tvLite=${BuildConfig.TV_LITE}")
        browserSlot.addView(
            instance.getSurfaceContainer(),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        instance.setNavigationClient(object : CefriumNavigationClient {
            override fun onBeforeNavigate(
                browser: CefriumBrowser,
                request: CefriumNavigationRequest
            ): Boolean {
                if (openTelegramLink(request.url)) return true
                if (request.isForMainFrame && isAdBlockActive(window.url) &&
                    AdBlockRules.isAdUrl(request.url)
                ) {
                    runOnUiThread {
                        onPopupBlocked()
                        // Drop a pop-up tab that never showed anything but the ad.
                        if (window.openerId != null && !window.browser.canGoBack()) {
                            browserSlot.post { closeWindow(window.id) }
                        }
                    }
                    return true
                }
                return false
            }

            override fun onLoadStart(browser: CefriumBrowser, url: String) {
                runOnUiThread {
                    window.progress = 0
                    if (activeWindowId == windowId) updateLoadingUi()
                }
            }

            override fun onProgressChanged(browser: CefriumBrowser, percent: Int) {
                runOnUiThread {
                    window.progress = percent
                    if (activeWindowId == windowId) updateLoadingUi()
                }
            }

            override fun onUrlChanged(browser: CefriumBrowser, url: String) {
                if (window.pendingUrl != null) return
                // Cefrium first reports about:blank while it replaces the initial page with loadHtml's data: document.
                // Keep the imported-file marker and display URL through both callbacks.
                val isLocalHtmlNavigation = window.localHtmlDisplayName != null &&
                    (url == "about:blank" || url.startsWith("data:"))
                if (!isLocalHtmlNavigation) {
                    window.localHtmlDisplayName = null
                    window.url = url
                    runOnUiThread {
                        if (window in browserWindows) {
                            applyAdBlock(window)
                            if (activeWindowId == windowId) updateShieldButton()
                            saveTabSession()
                        }
                    }
                }
                if (activeWindowId == windowId) {
                    lastRequestedUrl = if (isLocalHtmlNavigation) window.url else url
                    runOnUiThread {
                        if (activeWindowId == windowId) {
                            if (!searchField.hasFocus()) {
                                searchField.setText(window.localHtmlDisplayName ?: url)
                            }
                            updateDesktopSiteButton()
                        }
                    }
                }
                Log.i(TAG, "PAGE_URL_CHANGED window=$windowId incognito=${window.incognito} url=${if (window.incognito) "<private>" else if (isLocalHtmlNavigation) "<local-html>" else url}")
            }

            override fun onLoadingStateChanged(
                browser: CefriumBrowser,
                isLoading: Boolean,
                canGoBack: Boolean,
                canGoForward: Boolean
            ) {
                Log.i(
                    TAG,
                    "PAGE_LOAD_STATE loading=$isLoading canGoBack=$canGoBack canGoForward=$canGoForward"
                )
                runOnUiThread {
                    window.loading = isLoading && window.pendingUrl == null
                    if (activeWindowId == windowId) updateLoadingUi()
                }
                if (!isLoading && window.pendingUrl == null) {
                    val isActiveWindow = activeWindowId == windowId
                    if (isActiveWindow) {
                        updateShieldButton()
                        updateDesktopSiteButton()
                    }
                    Log.i(TAG, "AD_BLOCK_PAGE_STATS window=$windowId enabled=$adBlockingEnabled blockedRequests=${instance.getBlockedCount()}")
                    val pageUrl = instance.getUrl().orEmpty().ifBlank { window.url }
                    if (!window.desktopMode && window.mobileUserAgent.isNullOrBlank() && isSupportedWebUrl(pageUrl)) {
                        instance.evaluateJavaScript("navigator.userAgent") { result ->
                            val mobileUserAgent = result.orEmpty().trim().trim('"')
                            if (mobileUserAgent.contains("Android") && !mobileUserAgent.contains("Windows NT")) {
                                window.mobileUserAgent = mobileUserAgent
                                Log.i(TAG, "MOBILE_USER_AGENT_BASELINE_CAPTURED window=$windowId")
                            } else {
                                Log.w(TAG, "MOBILE_USER_AGENT_BASELINE_INVALID window=$windowId")
                            }
                        }
                    }
                    val isLocalHtmlNavigation = window.localHtmlDisplayName != null &&
                        (pageUrl == "about:blank" || pageUrl.startsWith("data:"))
                    val isLocalHtmlDocument = window.localHtmlDisplayName != null && pageUrl.startsWith("data:")
                    if (!isLocalHtmlNavigation) window.url = pageUrl
                    if (pageUrl.startsWith("https://") || pageUrl.startsWith("http://")) {
                        if (!window.incognito && isActiveWindow) {
                            lastSuccessfulUrl = pageUrl
                            preferences.edit().putString(KEY_LAST_URL, pageUrl).apply()
                        }
                        if (isActiveWindow) {
                            if (rendererRecoveryPending) {
                                rendererRecoveryPending = false
                                Log.i(TAG, "CHROMIUM_RECOVERY_COMPLETED url=$pageUrl")
                            }
                            scheduleRendererCrashTest(instance, pageUrl)
                        }
                    }
                    if (BuildConfig.DEBUG && isActiveWindow && !window.incognito) {
                        browserSlot.postDelayed({ captureAndVerifyPage(instance, pageUrl) }, 1000L)
                        if (window.desktopMode && (pageUrl.startsWith("https://") || pageUrl.startsWith("http://"))) {
                            browserSlot.postDelayed({
                                if (isActiveBrowserForDiagnostics(windowId, instance, expectedDesktopMode = true)) {
                                    runCatching {
                                        instance.evaluateJavaScript(
                                            """JSON.stringify({
                                                readyState: document.readyState,
                                                title: document.title || "",
                                                bodyText: (document.body?.innerText || "").trim().slice(0, 240),
                                                innerWidth: window.innerWidth,
                                                screenWidth: screen.width,
                                                devicePixelRatio: window.devicePixelRatio,
                                                clientWidth: document.documentElement?.clientWidth || 0,
                                                scrollWidth: document.documentElement?.scrollWidth || 0,
                                                visualViewportWidth: Math.round(window.visualViewport?.width || 0),
                                                visualViewportHeight: Math.round(window.visualViewport?.height || 0),
                                                visualViewportScale: Number((window.visualViewport?.scale || 0).toFixed(4)),
                                                visualViewportOffsetLeft: Number((window.visualViewport?.offsetLeft || 0).toFixed(2)),
                                                visualViewportOffsetTop: Number((window.visualViewport?.offsetTop || 0).toFixed(2)),
                                                documentElementRectWidth: Math.round(document.documentElement?.getBoundingClientRect().width || 0),
                                                bodyClientWidth: document.body?.clientWidth || 0,
                                                bodyScrollWidth: document.body?.scrollWidth || 0,
                                                bodyRectWidth: Math.round(document.body?.getBoundingClientRect().width || 0),
                                                href: location.href,
                                                screenHeight: screen.height
                                            })"""
                                        ) { result ->
                                            Log.i(TAG, "DESKTOP_DOM_DIAGNOSTICS window=$windowId result=${result.orEmpty()}")
                                        }
                                    }.onFailure { error ->
                                        Log.w(TAG, "DESKTOP_DOM_DIAGNOSTICS_SKIPPED window=$windowId browser_closed=true", error)
                                    }
                                }
                            }, 2500L)
                        }
                        if (!window.desktopMode && (pageUrl.startsWith("https://") || pageUrl.startsWith("http://"))) {
                            browserSlot.postDelayed({
                                if (isActiveBrowserForDiagnostics(windowId, instance, expectedDesktopMode = false)) {
                                    runCatching {
                                        instance.evaluateJavaScript("window.innerWidth") { result ->
                                            Log.i(
                                                TAG,
                                                "MOBILE_VIEWPORT_DIAGNOSTICS window=$windowId innerWidth=${result.orEmpty()}"
                                            )
                                        }
                                        instance.evaluateJavaScript(
                                            """JSON.stringify({
                                                userAgent: navigator.userAgent || "",
                                                mobile: navigator.userAgentData ? navigator.userAgentData.mobile : null,
                                                platform: navigator.platform || ""
                                            })"""
                                        ) { result ->
                                            Log.i(TAG, "MOBILE_USER_AGENT_DIAGNOSTICS window=$windowId result=${result.orEmpty()}")
                                        }
                                    }.onFailure { error ->
                                        Log.w(TAG, "MOBILE_VIEWPORT_DIAGNOSTICS_SKIPPED window=$windowId browser_closed=true", error)
                                    }
                                }
                            }, 1200L)
                        }
                        if (intent.getBooleanExtra(EXTRA_TEST_OPEN_HTML_FILE, false) &&
                            isLocalHtmlDocument
                        ) {
                            browserSlot.postDelayed({
                                if (isActiveBrowserForDiagnostics(windowId, instance, expectedDesktopMode = window.desktopMode)) {
                                    runCatching {
                                        instance.evaluateJavaScript(
                                            """JSON.stringify({
                                                readyState: document.readyState,
                                                title: document.title || "",
                                                bodyText: (document.body?.textContent || "").trim(),
                                                location: location.href
                                            })"""
                                        ) { result ->
                                            val diagnostics = result.orEmpty()
                                            val verified = diagnostics.contains("Local HTML Test") &&
                                                diagnostics.contains("Local HTML file rendered successfully")
                                            Log.i(TAG, "LOCAL_HTML_DOM_DIAGNOSTICS result=$diagnostics")
                                            Log.i(TAG, "LOCAL_HTML_DOCUMENT_VERIFIED success=$verified")
                                        }
                                    }.onFailure { error ->
                                        Log.w(TAG, "LOCAL_HTML_DOM_DIAGNOSTICS_SKIPPED window=$windowId browser_closed=true", error)
                                    }
                                }
                            }, 500L)
                        }
                    }
                }
            }

            override fun onRenderProcessTerminated(
                browser: CefriumBrowser,
                status: CefriumRendererTerminationStatus,
                errorCode: Int
            ) {
                // A background tab reloads the next time it is opened.
                if (activeWindowId != windowId) window.pendingUrl = window.url.takeIf { isSupportedWebUrl(it) }
                handleRendererTermination(browser, status, errorCode)
            }
        })

        instance.setChromeClient(object : CefriumChromeClient {
            override fun onTitleChanged(browser: CefriumBrowser, title: String) {
                window.title = title.ifBlank { "New tab" }
                runOnUiThread { if (activeWindowId == windowId) updateWindowsButton() }
                Log.i(TAG, "PAGE_TITLE window=$windowId title=${if (window.incognito) "<private>" else title}")
                if (!window.incognito && title.startsWith("AD_BLOCK_TEST_RESULT ")) {
                    val blockedRequests = runCatching { browser.getBlockedCount() }.getOrDefault(-1)
                    Log.i(TAG, "AD_BLOCK_RUNTIME_RESULT window=$windowId title=$title blockedRequests=$blockedRequests")
                    if (BuildConfig.DEBUG &&
                        intent.getBooleanExtra(EXTRA_TEST_ADBLOCK_MULTIWINDOW, false) &&
                        !adBlockTestWindowCreated
                    ) {
                        runOnUiThread {
                            if (!adBlockTestWindowCreated && browserWindows.size == 1) {
                                adBlockTestWindowCreated = true
                                createNewWindow(incognito = false)
                                Log.i(TAG, "AD_BLOCK_TEST_MULTIWINDOW_CREATED windows=${browserWindows.size}")
                            }
                        }
                    }
                }
            }

            override fun onCreateWindow(
                browser: CefriumBrowser,
                popup: CefriumBrowser,
                url: String,
                userGesture: Boolean
            ): Boolean {
                // Returning false makes Cefrium close the pop-up itself.
                if (isAdBlockActive(window.url) && (!userGesture || AdBlockRules.isAdUrl(url))) {
                    onPopupBlocked()
                    return false
                }
                if (browserWindows.size >= MAX_BROWSER_WINDOWS) {
                    Toast.makeText(this@attachBrowser, "Close a tab before opening another", Toast.LENGTH_SHORT).show()
                    return false
                }
                val popupUrl = popup.getUrl().orEmpty().ifBlank { url }
                attachBrowser(
                    popupUrl,
                    incognito = window.incognito,
                    existingBrowser = popup,
                    loadInitialUrl = false,
                    desktopMode = window.desktopMode,
                    openerId = windowId
                )
                Log.i(TAG, "POPUP_TAB_OPENED parent=$windowId userGesture=$userGesture incognito=${window.incognito}")
                return true
            }

            override fun onCloseWindow(browser: CefriumBrowser, popup: CefriumBrowser) {
                val popupWindow = browserWindows.firstOrNull { it.browser === popup } ?: return
                // Leave the engine callback before touching the tab's views.
                browserSlot.post { closeWindow(popupWindow.id) }
                Log.i(TAG, "POPUP_TAB_CLOSED window=${popupWindow.id}")
            }

            override fun onPermissionRequest(browser: CefriumBrowser, request: CefriumPermissionRequest) {
                handleWebPermissionRequest(request)
            }

            override fun onPermissionRequestCanceled(browser: CefriumBrowser, request: CefriumPermissionRequest) {
                if (pendingWebPermission?.request === request) {
                    permissionPrompt?.dismiss()
                    permissionPrompt = null
                    pendingWebPermission = null
                }
            }

            override fun onFullscreenChanged(browser: CefriumBrowser, fullscreen: Boolean) {
                runOnUiThread {
                    if (activeWindowId == windowId && this@attachBrowser.browser === browser) {
                        setPageFullscreen(fullscreen)
                    }
                }
            }
        })


        instance.setDownloadClient(object : CefriumDownloadClient {
            override fun onBeforeDownload(
                browser: CefriumBrowser,
                item: CefriumBrowser.DownloadItem,
                callback: CefriumBrowser.BeforeDownloadCallback
            ) {
                val url = item.getUrl().orEmpty()
                val suggestedName = item.getSuggestedName().orEmpty()
                val mimeType = item.getMimeType().orEmpty()

                if (window.incognito) {
                    callback.cancel()
                    Toast.makeText(
                        this@attachBrowser,
                        "Downloads are disabled in private tabs",
                        Toast.LENGTH_LONG
                    ).show()
                    return
                }
                if (!DownloadUrlPolicy.usesAndroidDownloadManager(url, item.getMethod())) {
                    // Blob/data URLs and POST responses cannot be replayed by Android DownloadManager.
                    // Let Chromium save them under the suggested name in the app's Downloads directory.
                    callback.allow(null)
                    Log.i(TAG, "ENGINE_DOWNLOAD_ALLOWED method=${item.getMethod()} urlScheme=${url.substringBefore(':', "").lowercase()}")
                    return
                }

                // Android DownloadManager will issue its own GET request using the page's cookies.
                callback.cancel()

                runCatching {
                    // Cefrium owns the page cookies; Android WebView's CookieManager is a separate store.
                    instance.getProfile().getCookieManager().getCookie(url) { cookieHeader ->
                        if (!isFinishing && !isDestroyed) {
                            val userAgent = if (window.desktopMode) {
                                DESKTOP_USER_AGENT
                            } else {
                                window.mobileUserAgent
                                    ?: browserWindows.firstNotNullOfOrNull { it.mobileUserAgent }
                            }
                            enqueueSystemDownload(
                                url, suggestedName, mimeType, cookieHeader,
                                userAgent, DownloadUrlPolicy.referer(window.url, url)
                            )
                        }
                    }
                }.onFailure { error ->
                    Log.e(TAG, "Unable to read Chromium cookies for system download", error)
                    Toast.makeText(
                        this@attachBrowser,
                        "Android Download Manager could not start this download",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            override fun onDownloadUpdated(browser: CefriumBrowser, item: CefriumBrowser.DownloadItem) {
                if (item.isComplete) publishEngineDownload(item)
            }
        })

        if (loadInitialUrl && existingBrowser == null) {
            if (!incognito && savedState != null && initialUrl == lastSuccessfulUrl) {
                instance.restoreState(savedState)
            } else {
                instance.loadUrl(initialUrl)
            }
        }
        Log.i(
            TAG,
            "CEF_BROWSER_CREATED url=${if (incognito) "<private>" else initialUrl} incognito=$incognito activeRenderers=" +
                CefriumBrowser.activeRenderProcessCount()
        )
    }
