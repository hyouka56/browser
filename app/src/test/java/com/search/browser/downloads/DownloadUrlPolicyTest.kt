package com.search.browser.downloads

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadUrlPolicyTest {
    @Test
    fun usesAndroidDownloadManagerOnlyForHttpAndHttps() {
        assertTrue(DownloadUrlPolicy.usesAndroidDownloadManager("https://example.com/file.txt"))
        assertTrue(DownloadUrlPolicy.usesAndroidDownloadManager("http://example.com/file.txt"))
        assertTrue(DownloadUrlPolicy.usesAndroidDownloadManager("HTTPS://example.com/file.txt"))

        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager("data:text/plain;charset=utf-8,hello"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager("blob:https://example.com/file-id"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager("file:///storage/emulated/0/file.txt"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager("content://downloads/item/1"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager(""))
    }
}
