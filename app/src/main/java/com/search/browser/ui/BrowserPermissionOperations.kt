package com.search.browser.ui

import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.cefrium.CefriumPermission
import com.cefrium.CefriumPermissionRequest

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
            override fun handleOnBackPressed() = handleBack()
        })
    }

internal fun MainActivity.handleBack() {
        if (pageFullscreen) {
            exitPageFullscreen()
            return
        }
        val window = browserWindows.firstOrNull { it.id == activeWindowId }
        when {
            isBrowserInitialized() && browser.canGoBack() -> browser.goBack()
            // Chromium's canGoBack() skips some redirect entries; the raw history still has them.
            isBrowserInitialized() && browser.canGoBackOrForward(-1) -> browser.goBackOrForward(-1)
            window != null && browserWindows.size > 1 -> closeWindow(window.id)
            SystemClock.elapsedRealtime() - lastBackPressedAt < 2000L -> {
                // Keep the activity and its tabs alive instead of destroying them.
                moveTaskToBack(true)
            }
            else -> {
                lastBackPressedAt = SystemClock.elapsedRealtime()
                Toast.makeText(this, "Press back again to leave", Toast.LENGTH_SHORT).show()
            }
        }
    }
