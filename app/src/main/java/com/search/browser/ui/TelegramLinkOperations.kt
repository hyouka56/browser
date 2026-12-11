package com.search.browser.ui

import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import java.net.URI
import java.util.Locale

internal object TelegramLinkPolicy {
    fun isTelegramUrl(value: String): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme == "tg") return true
        if (scheme != "http" && scheme != "https") return false

        val host = uri.host?.lowercase(Locale.ROOT)?.removeSuffix(".") ?: return false
        return host == "t.me" || host.endsWith(".t.me") ||
            host == "telegram.me" || host.endsWith(".telegram.me") ||
            host == "telegram.dog" || host.endsWith(".telegram.dog")
    }
}

internal fun MainActivity.openTelegramLink(url: String): Boolean {
    if (!TelegramLinkPolicy.isTelegramUrl(url)) return false

    val uri = Uri.parse(url)
    val isTelegramScheme = uri.scheme.equals("tg", ignoreCase = true)
    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        setPackage("org.telegram.messenger")
    }
    if (intent.resolveActivity(packageManager) == null) {
        if (isTelegramScheme) {
            Toast.makeText(this, "Telegram is not installed", Toast.LENGTH_LONG).show()
            return true
        }
        return false
    }
    return runCatching {
        startActivity(intent)
        true
    }.getOrElse { error ->
        Log.w(TAG, "Unable to open Telegram link", error)
        if (isTelegramScheme) {
            Toast.makeText(this, "Unable to open Telegram", Toast.LENGTH_LONG).show()
            true
        } else {
            false
        }
    }
}
