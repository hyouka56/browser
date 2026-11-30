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

internal fun MainActivity.buildLayout() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_APP_BACKGROUND)
        }
        setContentView(rootLayout)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, insets ->
            val safeInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val imeBottom = if (insets.isVisible(WindowInsetsCompat.Type.ime())) {
                insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            } else {
                0
            }
            // Keep the browser viewport above the keyboard so focused page fields stay visible.
            view.setPadding(
                safeInsets.left,
                safeInsets.top,
                safeInsets.right,
                maxOf(safeInsets.bottom, imeBottom)
            )
            insets
        }

        val content = FrameLayout(this).apply { setBackgroundColor(COLOR_APP_BACKGROUND) }
        rootLayout.addView(content, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        // Let Cefrium own browser gestures. Its native refresh only fires at the web-page top.
        browserSlot = FrameLayout(this).apply {
            setBackgroundColor(Color.WHITE)
        }
        content.addView(browserSlot, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        downloadsList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(24))
            setBackgroundColor(COLOR_APP_BACKGROUND)
        }
        downloadsPanel = ScrollView(this).apply {
            visibility = View.GONE
            isFillViewport = true
            setBackgroundColor(COLOR_APP_BACKGROUND)
            addView(downloadsList)
        }
        downloadsSwipeRefresh = SwipeRefreshLayout(this).apply {
            isEnabled = !BuildConfig.TV_LITE
            visibility = View.GONE
            setColorSchemeColors(COLOR_ACCENT)
            setProgressBackgroundColorSchemeColor(COLOR_BORDER)
            setOnChildScrollUpCallback { _, _ -> downloadsPanel.canScrollVertically(-1) }
            setOnRefreshListener { refreshDownloads() }
            addView(downloadsPanel, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        content.addView(downloadsSwipeRefresh, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        rendererErrorPanel = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(COLOR_APP_BACKGROUND)
            val message = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(28), dp(24), dp(28), dp(24))
                addView(textView("Page stopped unexpectedly", 18f, COLOR_TEXT_PRIMARY, bold = true))
                addView(textView(
                    "Chromium stopped rendering this page. Reload to continue.",
                    13f,
                    COLOR_TEXT_SECONDARY
                ).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(9), 0, dp(20))
                })
                addView(textView("RELOAD PAGE", 12f, COLOR_TEXT_PRIMARY, bold = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(20), dp(12), dp(20), dp(12))
                    background = roundedBackground(COLOR_ACCENT_SURFACE, dp(12))
                    setOnClickListener { retryBrowserPage() }
                })
            }
            addView(message, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ))
        }
        content.addView(rendererErrorPanel, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        bottomBar = buildBottomBar()
        rootLayout.addView(bottomBar)
    }

internal fun MainActivity.buildBottomBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(9), dp(8), dp(10))
            setBackgroundColor(COLOR_APP_BACKGROUND)
        }

        val searchShell = FrameLayout(this).apply {
            background = roundedBackground(COLOR_SURFACE, dp(18))
        }
        searchField = EditText(this).apply {
            hint = "Search or enter address"
            setHintTextColor(COLOR_TEXT_SECONDARY)
            setTextColor(COLOR_TEXT_PRIMARY)
            textSize = 14f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            background = null
            setPadding(dp(15), 0, dp(12), 0)
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            compoundDrawableTintList = ColorStateList.valueOf(COLOR_TEXT_SECONDARY)
            setSelectAllOnFocus(true)
        }
        searchField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_DONE
            ) {
                navigateFromAddressBar()
                true
            } else false
        }
        searchField.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && showingDownloads) showBrowser()
        }
        searchShell.addView(searchField, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        bar.addView(searchShell, LinearLayout.LayoutParams(0, dp(54), 1f))

        shieldButton = createIconButton(R.drawable.ic_shield, "Toggle ad blocker") {
            toggleAdBlocking()
        }
        if (BuildConfig.TV_LITE) shieldButton.visibility = View.GONE
        bar.addView(shieldButton, LinearLayout.LayoutParams(dp(44), dp(54)).apply {
            marginStart = dp(4)
        })

        val downloadsButton = createIconButton(
            R.drawable.ic_download_arrow,
            "Open downloads",
            transparentBackground = true
        ) {
            toggleDownloads()
        }
        bar.addView(downloadsButton, LinearLayout.LayoutParams(dp(44), dp(54)).apply {
            marginStart = dp(4)
        })

        desktopSiteButton = textView("PC", 12f, COLOR_TEXT_PRIMARY, bold = true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Show desktop site"
            background = roundedBackground(COLOR_SURFACE, dp(14))
            setOnClickListener { toggleDesktopSite() }
        }
        bar.addView(desktopSiteButton, LinearLayout.LayoutParams(dp(36), dp(54)).apply {
            marginStart = dp(4)
        })

        windowsButton = textView("1", 16f, COLOR_TEXT_PRIMARY, bold = true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Show all windows"
            background = roundedBackground(COLOR_SURFACE, dp(15))
            setOnClickListener { showWindowsDialog() }
        }
        bar.addView(windowsButton, LinearLayout.LayoutParams(dp(40), dp(54)).apply {
            marginStart = dp(4)
        })
        return bar
    }

internal fun MainActivity.createIconButton(
        icon: Int,
        description: String,
        transparentBackground: Boolean = false,
        action: () -> Unit
    ): ImageButton {
        return ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = description
            scaleType = android.widget.ImageView.ScaleType.CENTER
            background = if (transparentBackground) {
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            } else {
                roundedBackground(COLOR_SURFACE, dp(15))
            }
            imageTintList = ColorStateList.valueOf(COLOR_TEXT_PRIMARY)
            setOnClickListener { action() }
        }
    }
