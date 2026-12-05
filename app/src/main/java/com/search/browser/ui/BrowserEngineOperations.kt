package com.search.browser.ui

import com.search.browser.BuildConfig
import com.search.browser.downloads.DownloadRecord
import com.search.browser.downloads.DownloadFileSupport
import com.search.browser.downloads.DownloadHandoffPolicy
import com.search.browser.downloads.DownloadUrlPolicy
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.FrameLayout
import android.widget.Toast
import com.cefrium.CefriumBrowser
import com.cefrium.CefriumChromeClient
import com.cefrium.CefriumDownloadClient
import com.cefrium.CefriumNavigationClient
import com.cefrium.CefriumPermissionRequest
import com.cefrium.CefriumRendererTerminationStatus
import java.io.File

internal fun MainActivity.attachBrowser(
        initialUrl: String,
        savedState: Bundle? = null,
        incognito: Boolean = false,
        replaceWindowId: Int? = null,
        existingBrowser: CefriumBrowser? = null,
        loadInitialUrl: Boolean = true,
        previousBrowserAlreadyClosed: Boolean = false,
        desktopMode: Boolean? = null
    ) {
        val previousWindow = browserWindows.firstOrNull { it.id == activeWindowId }
        if (!previousBrowserAlreadyClosed && previousWindow != null && previousWindow.browser !== existingBrowser) {
            exitPageFullscreen()
        }
        if (!previousBrowserAlreadyClosed && previousWindow != null && previousWindow.browser !== existingBrowser &&
            !hasActiveDownloadForBrowser(previousWindow.browser)
        ) {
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
        } ?: MainActivity.BrowserWindow(
            windowId, instance, "New tab", displayUrl, incognito, initialDesktopMode
        ).also {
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
        if (BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_TEST_DOWNLOAD_PAGE, false)) {
            instance.addDocumentStartJavaScript(
                """
                (() => {
                    const installDownloadTest = () => {
                        if (!document.body) return;
                        document.title = "Download Test";
                        document.body.replaceChildren();
                        Object.assign(document.body.style, {
                            margin: "0",
                            padding: "0",
                            background: "#fff",
                            color: "#202124",
                            overflow: "hidden"
                        });

                        const addDownloadButton = (id, label, fileName, mimeType, content, top, height = "45vh") => {
                            const button = document.createElement("button");
                            button.id = id;
                            button.textContent = label;
                            button.style.cssText = `position:fixed;left:0;width:100vw;top:${'$'}{top};height:${'$'}{height};font-size:20px;background:#f1f3f4;color:#202124;border:2px solid #dadce0;z-index:2147483647;`;
                            button.addEventListener("click", () => {
                                const dataUrl = `data:${'$'}{mimeType};charset=utf-8,${'$'}{encodeURIComponent(content)}`;
                                const link = document.createElement("a");
                                link.href = dataUrl;
                                link.download = fileName;
                                document.body.appendChild(link);
                                link.click();
                                link.remove();
                            });
                            document.body.appendChild(button);
                        };

                        addDownloadButton(
                            "download-file-test",
                            "Download test file",
                            "download-test.txt",
                            "text/plain",
                            "Browser download integration test\n",
                            "0",
                            "30vh"
                        );
                        addDownloadButton(
                            "download-apk-test",
                            "Download APK test file",
                            "download-test.apk",
                            "application/vnd.android.package-archive",
                            "APK download notification fixture",
                            "32vh",
                            "25vh"
                        );
                        addDownloadButton(
                            "download-concurrent-test",
                            "Download while another file is pending",
                            "download-concurrent-test.txt",
                            "text/plain",
                            "A second download completed while the first was waiting.\n",
                            "60vh",
                            "20vh"
                        );
                        addDownloadButton(
                            "download-background-test",
                            "Background download test",
                            "download-background-test.txt",
                            "text/plain",
                            "This download completed after the Browser task was removed.\n",
                            "90vh",
                            "9vh"
                        );
                    };

                    if (document.readyState === "loading") {
                        document.addEventListener("DOMContentLoaded", installDownloadTest, { once: true });
                    } else {
                        installDownloadTest();
                    }
                })();
                """.trimIndent(),
                setOf("*")
            )
        }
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

        if (!BuildConfig.TV_LITE) instance.setAdBlockEnabled(adBlockingEnabled)
        Log.i(TAG, "AD_BLOCK_CONFIG enabled=$adBlockingEnabled tvLite=${BuildConfig.TV_LITE}")
        browserSlot.addView(
            instance.getSurfaceContainer(),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        instance.setNavigationClient(object : CefriumNavigationClient {
            override fun onUrlChanged(browser: CefriumBrowser, url: String) {
                // Cefrium first reports about:blank while it replaces the initial page with loadHtml's data: document.
                // Keep the imported-file marker and display URL through both callbacks.
                val isLocalHtmlNavigation = window.localHtmlDisplayName != null &&
                    (url == "about:blank" || url.startsWith("data:"))
                if (!isLocalHtmlNavigation) {
                    window.localHtmlDisplayName = null
                    window.url = url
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
                if (!isLoading) {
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
                    if (isActiveWindow && window.desktopMode && isSupportedWebUrl(pageUrl)) {
                        applyDesktopPageZoom(instance)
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
                if (browserWindows.size >= MAX_BROWSER_WINDOWS) {
                    popup.close()
                    Toast.makeText(this@attachBrowser, "Close a tab before opening another", Toast.LENGTH_SHORT).show()
                    return true
                }
                val popupUrl = popup.getUrl().orEmpty().ifBlank { url }
                attachBrowser(
                    popupUrl,
                    incognito = window.incognito,
                    existingBrowser = popup,
                    loadInitialUrl = false,
                    desktopMode = window.desktopMode
                )
                Log.i(TAG, "POPUP_TAB_OPENED parent=$windowId userGesture=$userGesture incognito=${window.incognito}")
                return true
            }

            override fun onCloseWindow(browser: CefriumBrowser, popup: CefriumBrowser) {
                val popupWindow = browserWindows.firstOrNull { it.browser === popup } ?: return
                closeWindow(popupWindow.id, closeBrowser = false)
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


        Log.i(TAG, "DOWNLOAD_HANDLER_REGISTERING")
        instance.setDownloadClient(object : CefriumDownloadClient {
            override fun onBeforeDownload(
                browser: CefriumBrowser,
                item: CefriumBrowser.DownloadItem,
                callback: CefriumBrowser.BeforeDownloadCallback
            ) {
                Log.i(
                    TAG,
                    "DOWNLOAD_BEFORE_CALLBACK id=${item.getId()} suggested=${if (window.incognito) "<private>" else item.getSuggestedName()} " +
                        "url=${if (window.incognito) "<private>" else item.getUrl()} mimeType=${item.getMimeType()}"
                )
                val suggestedName = item.getSuggestedName().orEmpty()
                val urlName = Uri.parse(item.getUrl().orEmpty()).lastPathSegment.orEmpty()
                val mimeType = item.getMimeType().orEmpty()
                val name = DownloadFileSupport.normalizedName(suggestedName, urlName, mimeType)
                val downloadId = item.getId()

                // Android DownloadManager only accepts HTTP(S). Keep data:, blob:, and other
                // non-HTTP(S) downloads on Browser's existing staging path.
                if (!window.incognito && DownloadUrlPolicy.usesAndroidDownloadManager(item.getUrl().orEmpty())) {
                    val existingRecord = downloadRecords[downloadId]
                    if (existingRecord?.systemDownloadId != null) {
                        Log.i(
                            TAG,
                            "SYSTEM_DOWNLOAD_DUPLICATE_CALLBACK_IGNORED browserId=$downloadId systemId=${existingRecord.systemDownloadId}"
                        )
                        callback.cancel()
                        return
                    }
                    val systemName = DownloadFileSupport.uniqueName(
                        name,
                        downloadRecords.values.filter { it.id != downloadId }.map { it.name }
                    )
                    val record = existingRecord ?: DownloadRecord(
                        id = downloadId, name = systemName, url = item.getUrl().orEmpty(), path = "",
                        totalBytes = 0L, receivedBytes = 0L, speedBytesPerSecond = 0L, percent = 0,
                        complete = false, paused = false, canceled = false, interrupted = false,
                        updatedAt = System.currentTimeMillis(),
                        mimeType = DownloadFileSupport.mimeTypeFor(name, mimeType)
                    )
                    record.name = systemName
                    record.url = item.getUrl().orEmpty()
                    record.mimeType = DownloadFileSupport.mimeTypeFor(systemName, mimeType)
                    record.updatedAt = System.currentTimeMillis()
                    // Chromium's callback is canceled after handing the request to Android.
                    // Ignore its terminal update while the asynchronous cookie/enqueue handoff is pending.
                    pendingSystemDownloadIds.add(downloadId)
                    // Use cookies from the same Chromium profile that owns this page.
                    // android.webkit.CookieManager is a separate WebView store and does
                    // not contain Cefrium's session cookies.
                    instance.getProfile().getCookieManager().getCookie(record.url) { cookieHeader ->
                        val systemId = enqueueSystemDownload(record, cookieHeader)
                        if (systemId == null) {
                            pendingSystemDownloadIds.remove(downloadId)
                            Log.e(TAG, "SYSTEM_DOWNLOAD_ENQUEUE_FAILED id=" + downloadId)
                            callback.cancel()
                            Toast.makeText(
                                this@attachBrowser,
                                "Android Download Manager is unavailable or rejected this download",
                                Toast.LENGTH_LONG
                            ).show()
                            return@getCookie
                        }
                        record.systemDownloadId = systemId
                        record.path = ""
                        downloadRecords[downloadId] = record
                        pendingSystemDownloadIds.remove(downloadId)
                        activeDownloadItems.remove(downloadId)
                        persistDownloads()
                        if (showingDownloads) renderDownloads()
                        Log.i(
                            TAG,
                            "SYSTEM_DOWNLOAD_ENQUEUED browserId=" + downloadId +
                                " systemId=" + systemId + " name=" + name
                        )
                        callback.cancel()
                    }
                    return
                }

                val otherBrowserDownload = activeDownloadItems.entries.firstOrNull { (activeId, activeItem) ->
                    activeId != downloadId &&
                        downloadBrowserOwners[activeId] !== instance &&
                        !activeItem.isComplete() && !activeItem.isCanceled() && !activeItem.isInterrupted()
                }
                if (otherBrowserDownload != null) {
                    Log.w(
                        TAG,
                        "DOWNLOAD_REQUEST_REJECTED id=$downloadId name=${if (window.incognito) "<private>" else name} " +
                            "reason=another_browser_has_active_download activeId=${otherBrowserDownload.key}"
                    )
                    runOnUiThread {
                        Toast.makeText(
                            this@attachBrowser,
                            "A download is already running in another tab. Wait for it to finish.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    callback.cancel()
                    return
                }
                val stagingDirectory = if (window.incognito) {
                    privateDownloadStagingDirectory()
                } else {
                    publicDownloadStagingDirectory()
                }
                if (!stagingDirectory.exists() && !stagingDirectory.mkdirs()) {
                    Log.e(TAG, "DOWNLOAD_REQUEST_REJECTED id=$downloadId name=${if (window.incognito) "<private>" else name} reason=staging_directory_unavailable")
                    callback.cancel()
                    return
                }

                val target = File(stagingDirectory, "$downloadId-$name")
                target.delete()
                downloadStagingFiles[downloadId] = target
                activeDownloadItems[downloadId] = item
                downloadBrowserOwners[downloadId] = instance
                if (window.incognito) privateDownloadIds.add(downloadId)
                downloadSuggestedNames[downloadId] = name
                if (!startDownloadKeepAliveService(name, privateMode = window.incognito)) {
                    activeDownloadItems.remove(downloadId)
                    downloadBrowserOwners.remove(downloadId)
                    downloadStagingFiles.remove(downloadId)
                    downloadSpeedTrackers.remove(downloadId)
                    privateDownloadIds.remove(downloadId)
                    downloadSuggestedNames.remove(downloadId)
                    Log.e(TAG, "DOWNLOAD_REQUEST_REJECTED id=$downloadId name=${if (window.incognito) "<private>" else name} reason=background_service_unavailable")
                    callback.cancel()
                    runOnUiThread {
                        Toast.makeText(this@attachBrowser, "Unable to keep this download running in the background", Toast.LENGTH_LONG).show()
                    }
                    return
                }
                if (!window.incognito) downloadRecords[downloadId]?.let { record ->
                    record.name = name
                    record.url = item.getUrl().orEmpty()
                    record.mimeType = DownloadFileSupport.mimeTypeFor(name, mimeType)
                    record.updatedAt = System.currentTimeMillis()
                    publishDownloadNotification(record)
                    persistDownloads()
                    if (showingDownloads) renderDownloads()
                }
                Log.i(TAG, "DOWNLOAD_REQUEST_ACCEPTED name=${if (window.incognito) "Private download" else name} id=$downloadId mimeType=${DownloadFileSupport.mimeTypeFor(name, mimeType)} target=${if (window.incognito) "<private>" else target.absolutePath}")
                if (BuildConfig.DEBUG && name == BACKGROUND_DOWNLOAD_TEST_FILE) {
                    Log.i(TAG, "DOWNLOAD_BACKGROUND_ALLOW_DELAYED id=$downloadId delayMs=$BACKGROUND_DOWNLOAD_TEST_DELAY_MS")
                    Handler(Looper.getMainLooper()).postDelayed({
                        Log.i(TAG, "DOWNLOAD_BACKGROUND_ALLOWING id=$downloadId")
                        callback.allow(target.absolutePath)
                    }, BACKGROUND_DOWNLOAD_TEST_DELAY_MS)
                } else {
                    callback.allow(target.absolutePath)
                }
            }

            override fun onDownloadUpdated(browser: CefriumBrowser, item: CefriumBrowser.DownloadItem) {
                val path = item.getFullPath().orEmpty()
                val downloadId = item.getId()
                val pathName = path.takeIf { it.isNotBlank() }?.let { File(it).name }
                    ?.removePrefix("$downloadId-")
                val suggestedName = downloadSuggestedNames[downloadId]
                    ?: item.getSuggestedName().orEmpty().ifBlank { pathName.orEmpty() }
                val urlName = Uri.parse(item.getUrl().orEmpty()).lastPathSegment.orEmpty()
                val mimeType = item.getMimeType().orEmpty()
                val name = DownloadFileSupport.normalizedName(suggestedName, urlName, mimeType)
                runOnUiThread {
                    if (DownloadHandoffPolicy.shouldIgnoreBrowserUpdate(
                            pendingSystemDownloadIds.contains(downloadId),
                            downloadRecords[downloadId]?.systemDownloadId
                        )) {
                        return@runOnUiThread
                    }
                    downloadRecords[downloadId]?.takeIf { it.systemDownloadId != null }?.let { systemRecord ->
                            syncSystemDownloadRecords()
                            return@runOnUiThread
                        }
                        activeDownloadItems[downloadId] = item
                        if (item.isComplete() || item.isCanceled() || item.isInterrupted()) {
                        Log.i(
                            TAG,
                            "DOWNLOAD_ITEM_TERMINAL id=$downloadId name=${if (window.incognito) "<private>" else name} complete=${item.isComplete()} " +
                                "canceled=${item.isCanceled()} interrupted=${item.isInterrupted()} " +
                                "reason=${item.getInterruption()} path=${if (window.incognito) "<private>" else path}"
                        )
                    }
                    updateDownloadRecord(
                        downloadId = downloadId,
                        name = name,
                        path = path,
                        percent = item.getPercentComplete().coerceIn(0, 100),
                        complete = item.isComplete(),
                        canceled = item.isCanceled(),
                        mimeType = mimeType
                    )
                    maybeStopDownloadKeepAliveService()
                }
            }
        })
        Log.i(TAG, "DOWNLOAD_HANDLER_REGISTERED")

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
