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

internal fun MainActivity.handleWebPermissionRequest(request: CefriumPermissionRequest) {
        if (pendingWebPermission != null || request.permissions.isEmpty()) {
            request.deny()
            return
        }

        val requested = request.permissions
        if (requested.contains(CefriumPermission.OTHER) ||
            (requested.contains(CefriumPermission.NFC) &&
                !packageManager.hasSystemFeature(PackageManager.FEATURE_NFC))
        ) {
            request.deny()
            return
        }

        val runtimePermissions = mutableListOf<String>()
        val labels = requested.map { permission ->
            when (permission) {
                CefriumPermission.GEOLOCATION -> {
                    runtimePermissions += Manifest.permission.ACCESS_COARSE_LOCATION
                    "Location"
                }
                CefriumPermission.CAMERA -> {
                    runtimePermissions += Manifest.permission.CAMERA
                    "Camera"
                }
                CefriumPermission.MICROPHONE -> {
                    runtimePermissions += Manifest.permission.RECORD_AUDIO
                    "Microphone"
                }
                CefriumPermission.NOTIFICATIONS -> {
                    if (Build.VERSION.SDK_INT >= 33) {
                        runtimePermissions += Manifest.permission.POST_NOTIFICATIONS
                    }
                    "Notifications"
                }
                CefriumPermission.CLIPBOARD_READ -> "Clipboard access"
                CefriumPermission.NFC -> "NFC"
                CefriumPermission.OTHER -> "Other"
            }
        }
        if (labels.isEmpty() || labels.contains("Other")) {
            request.deny()
            return
        }

        val pending = MainActivity.PendingWebPermission(request, runtimePermissions.distinct())
        pendingWebPermission = pending
        permissionPrompt = AlertDialog.Builder(this)
            .setTitle("Allow site access?")
            .setMessage("${request.origin} wants to use: ${labels.joinToString()}. You can block this request.")
            .setPositiveButton("Allow") { _, _ ->
                permissionPrompt = null
                val missing = pending.runtimePermissions.filter { permission ->
                    ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED
                }
                if (missing.isEmpty()) {
                    pendingWebPermission = null
                    request.grant()
                } else {
                    webPermissionLauncher.launch(missing.toTypedArray())
                }
            }
            .setNegativeButton("Block") { _, _ ->
                permissionPrompt = null
                pendingWebPermission = null
                request.deny()
            }
            .setOnCancelListener {
                if (pendingWebPermission?.request === request) {
                    permissionPrompt = null
                    pendingWebPermission = null
                    request.deny()
                }
            }
            .create()
        permissionPrompt?.show()
    }

internal fun MainActivity.exitPageFullscreen() {
        if (!pageFullscreen) return
        if (isBrowserInitialized()) {
            runCatching { browser.exitFullscreen() }
                .onFailure { Log.w(TAG, "Unable to exit page fullscreen", it) }
        }
        setPageFullscreen(false)
    }

internal fun MainActivity.setPageFullscreen(fullscreen: Boolean) {
        if (pageFullscreen == fullscreen) return
        pageFullscreen = fullscreen
        if (isBottomBarInitialized()) {
            bottomBar.visibility = if (fullscreen) View.GONE else View.VISIBLE
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) hide(WindowInsetsCompat.Type.systemBars())
            else show(WindowInsetsCompat.Type.systemBars())
        }
        if (isRootLayoutInitialized()) ViewCompat.requestApplyInsets(rootLayout)
    }

internal fun MainActivity.installBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    pageFullscreen -> {
                        exitPageFullscreen()
                    }
                    showingDownloads -> showBrowser()
                    isBrowserInitialized() && browser.canGoBack() -> browser.goBack()
                    browserWindows.size > 1 -> closeWindow(activeWindowId)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }
