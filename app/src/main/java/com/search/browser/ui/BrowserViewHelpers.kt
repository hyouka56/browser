package com.search.browser.ui

import com.search.browser.BuildConfig
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import java.util.Locale

internal fun MainActivity.textView(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean = false
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

internal fun MainActivity.roundedBackground(fill: Int, radius: Int): android.graphics.drawable.Drawable =
        if (BuildConfig.TV_LITE) {
            android.graphics.drawable.ColorDrawable(fill)
        } else {
            GradientDrawable().apply {
                setColor(fill)
                cornerRadius = radius.toFloat()
            }
        }

internal fun MainActivity.formatBytes(value: Long): String {
        if (value <= 0L) return "—"
        val kb = value / 1024.0
        if (kb < 1024) return String.format(Locale.ROOT, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb)
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0)
    }

internal fun MainActivity.formatSpeed(value: Long): String {
        if (value <= 0L) return "Starting…"
        if (value < 1024) return "$value B/s"
        if (value < 1024L * 1024L) return String.format(Locale.ROOT, "%.0f KB/s", value / 1024.0)
        return String.format(Locale.ROOT, "%.1f MB/s", value / (1024.0 * 1024.0))
    }

internal fun MainActivity.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
