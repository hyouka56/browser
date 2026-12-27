package com.search.browser.ui

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.search.browser.downloads.DownloadProgress
import com.search.browser.downloads.DownloadUrlPolicy

private const val KEY_ENGINE_DOWNLOADS = "engine_downloads"
private const val REFRESH_MS = 1000L

internal data class DownloadEntry(
    val id: Long?,
    val name: String,
    val status: Int,
    val downloaded: Long,
    val total: Long,
    val uri: String? = null,
    val mimeType: String? = null,
    val reason: Int = 0
) {
    val key: String get() = id?.toString() ?: uri.orEmpty()
    val active: Boolean
        get() = status != DownloadManager.STATUS_SUCCESSFUL && status != DownloadManager.STATUS_FAILED
}

/** Remembers files saved by Chromium itself (blob/data/POST), which DownloadManager does not track. */
internal fun Context.rememberEngineDownload(uri: Uri, name: String, size: Long, mimeType: String) {
    val preferences = getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    val saved = preferences.getStringSet(KEY_ENGINE_DOWNLOADS, emptySet()).orEmpty()
    preferences.edit()
        .putStringSet(KEY_ENGINE_DOWNLOADS, saved + "$uri\n$size\n$mimeType\n$name")
        .apply()
}

private fun MainActivity.forgetEngineDownload(uri: String) {
    val saved = preferences.getStringSet(KEY_ENGINE_DOWNLOADS, emptySet()).orEmpty()
    preferences.edit()
        .putStringSet(KEY_ENGINE_DOWNLOADS, saved.filterNot { it.startsWith("$uri\n") }.toSet())
        .apply()
}

private fun MainActivity.queryDownloads(): List<DownloadEntry> {
    val entries = mutableListOf<DownloadEntry>()
    val manager = getSystemService(DownloadManager::class.java)
    runCatching {
        manager?.query(DownloadManager.Query())?.use { cursor ->
            fun column(name: String) = cursor.getColumnIndexOrThrow(name)
            while (cursor.moveToNext()) {
                entries += DownloadEntry(
                    id = cursor.getLong(column(DownloadManager.COLUMN_ID)),
                    name = cursor.getString(column(DownloadManager.COLUMN_TITLE)).orEmpty(),
                    status = cursor.getInt(column(DownloadManager.COLUMN_STATUS)),
                    downloaded = cursor.getLong(column(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                    total = cursor.getLong(column(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                    reason = cursor.getInt(column(DownloadManager.COLUMN_REASON))
                )
            }
        }
    }
    entries.sortByDescending { it.id }
    preferences.getStringSet(KEY_ENGINE_DOWNLOADS, emptySet()).orEmpty().forEach { line ->
        val parts = line.split("\n", limit = 4)
        if (parts.size == 4) {
            val size = parts[1].toLongOrNull() ?: 0L
            entries += DownloadEntry(
                null, parts[3], DownloadManager.STATUS_SUCCESSFUL, size, size, parts[0], parts[2]
            )
        }
    }
    return entries
}

/** Shows the overall percentage on the toolbar button while something is downloading. */
internal fun MainActivity.refreshDownloadsButton() {
    val button = downloadsButton ?: return
    button.removeCallbacks(downloadsButtonTick)
    val active = queryDownloads().filter { it.active }
    if (active.isEmpty()) {
        button.text = "↓"
        button.textSize = 18f
        return
    }
    val sized = active.filter { it.total > 0L }
    val percent = DownloadProgress.percent(sized.sumOf { it.downloaded }, sized.sumOf { it.total })
    button.text = percent?.let { "$it%" } ?: "↓…"
    button.textSize = 11f
    button.postDelayed(downloadsButtonTick, REFRESH_MS)
}

private class DownloadRow(val info: TextView, val bar: ProgressBar)

internal fun MainActivity.showDownloadsDialog() {
    val list = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(8))
    }
    val dialog = AlertDialog.Builder(this)
        .setTitle("Downloads")
        .setView(ScrollView(this).apply { addView(list) })
        .setPositiveButton("Close", null)
        .setNeutralButton("Download link") { _, _ -> showDownloadLinkDialog() }
        .create()

    val rows = mutableMapOf<String, DownloadRow>()
    val samples = mutableMapOf<String, Pair<Long, Long>>()
    var signature: List<Pair<String, Int>>? = null

    fun describe(entry: DownloadEntry): String {
        val percent = DownloadProgress.percent(entry.downloaded, entry.total)
        val size = if (entry.total > 0L) {
            "${formatBytes(entry.downloaded)} / ${formatBytes(entry.total)}"
        } else {
            formatBytes(entry.downloaded)
        }
        return when (entry.status) {
            DownloadManager.STATUS_SUCCESSFUL -> "Completed · ${formatBytes(entry.total)}"
            DownloadManager.STATUS_FAILED ->
                if (entry.reason in 100..599) "Failed · HTTP ${entry.reason}" else "Failed · code ${entry.reason}"
            DownloadManager.STATUS_PAUSED -> "Waiting · ${percent ?: 0}% · $size"
            DownloadManager.STATUS_PENDING -> "Starting…"
            else -> {
                val now = SystemClock.elapsedRealtime()
                val previous = samples.put(entry.key, now to entry.downloaded)
                val speed = previous?.let { (time, bytes) ->
                    if (now > time) (entry.downloaded - bytes) * 1000 / (now - time) else 0L
                } ?: 0L
                listOfNotNull(percent?.let { "$it%" }, size, formatSpeed(speed)).joinToString(" · ")
            }
        }
    }

    fun update() {
        val entries = queryDownloads()
        val current = entries.map { it.key to it.status }
        if (current != signature) {
            signature = current
            list.removeAllViews()
            rows.clear()
            if (entries.isEmpty()) {
                list.addView(textView("No downloads yet", 14f, COLOR_TEXT_SECONDARY))
            }
            entries.forEach { entry ->
                val name = textView(entry.name, 14f, COLOR_TEXT_PRIMARY, bold = true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    setPadding(0, dp(10), 0, dp(2))
                }
                val info = textView("", 12f, COLOR_TEXT_SECONDARY)
                val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    progressTintList = android.content.res.ColorStateList.valueOf(COLOR_ACCENT)
                    indeterminateTintList = android.content.res.ColorStateList.valueOf(COLOR_ACCENT)
                    scaleY = 1.8f
                }
                val actions = LinearLayout(this)
                fun action(label: String, onClick: () -> Unit) {
                    actions.addView(textView(label, 12f, COLOR_ACCENT, bold = true).apply {
                        setPadding(0, dp(8), dp(24), dp(8))
                        isFocusable = true
                        setOnClickListener { onClick() }
                    })
                }
                if (entry.status == DownloadManager.STATUS_SUCCESSFUL) {
                    action("OPEN") { openDownload(entry) }
                }
                action(if (entry.active) "CANCEL" else "DELETE") {
                    confirmRemoveDownload(entry) { update() }
                }
                list.addView(name)
                list.addView(info)
                if (entry.active) list.addView(bar)
                list.addView(actions)
                rows[entry.key] = DownloadRow(info, bar)
            }
        }
        entries.forEach { entry ->
            val row = rows[entry.key] ?: return@forEach
            val percent = DownloadProgress.percent(entry.downloaded, entry.total)
            row.info.text = describe(entry)
            row.bar.isIndeterminate = percent == null
            row.bar.progress = percent ?: 0
        }
    }

    val tick = object : Runnable {
        override fun run() {
            if (!dialog.isShowing) return
            update()
            list.postDelayed(this, REFRESH_MS)
        }
    }
    dialog.setOnShowListener { tick.run() }
    dialog.setOnDismissListener {
        list.removeCallbacks(tick)
        refreshDownloadsButton()
    }
    dialog.show()
}

private fun MainActivity.openDownload(entry: DownloadEntry) {
    val manager = getSystemService(DownloadManager::class.java)
    val uri = entry.id?.let { manager?.getUriForDownloadedFile(it) } ?: entry.uri?.let(Uri::parse)
    if (uri == null) {
        Toast.makeText(this, "File is no longer available", Toast.LENGTH_SHORT).show()
        return
    }
    val type = entry.id?.let { manager?.getMimeTypeForDownloadedFile(it) } ?: entry.mimeType
    try {
        startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    } catch (error: ActivityNotFoundException) {
        Toast.makeText(this, "No app can open this file", Toast.LENGTH_SHORT).show()
    } catch (error: SecurityException) {
        Toast.makeText(this, "Unable to open this file", Toast.LENGTH_SHORT).show()
    }
}

private fun MainActivity.confirmRemoveDownload(entry: DownloadEntry, onRemoved: () -> Unit) {
    AlertDialog.Builder(this)
        .setTitle(if (entry.active) "Cancel download?" else "Delete file?")
        .setMessage(entry.name)
        .setNegativeButton("Keep", null)
        .setPositiveButton(if (entry.active) "Cancel download" else "Delete") { _, _ ->
            if (entry.id != null) {
                getSystemService(DownloadManager::class.java)?.remove(entry.id)
            } else if (entry.uri != null) {
                runCatching { contentResolver.delete(Uri.parse(entry.uri), null, null) }
                forgetEngineDownload(entry.uri)
            }
            onRemoved()
        }
        .show()
}

private fun MainActivity.showDownloadLinkDialog() {
    val input = EditText(this).apply {
        hint = "https://example.com/file.zip"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        setSingleLine(true)
    }
    AlertDialog.Builder(this)
        .setTitle("Download from link")
        .setView(input)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Download") { _, _ ->
            val url = input.text.toString().trim()
            if (url.startsWith("https://", ignoreCase = true) &&
                DownloadUrlPolicy.usesAndroidDownloadManager(url)
            ) {
                enqueueSystemDownload(url, "", "", null)
            } else {
                Toast.makeText(this, "Enter a valid https:// link", Toast.LENGTH_LONG).show()
            }
        }
        .show()
}
