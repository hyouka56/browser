package com.search.browser.downloads

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadUrlPolicyTest {
    @Test
    fun acceptsOnlyAbsoluteHttpAndHttpsUrls() {
        assertTrue(DownloadUrlPolicy.usesAndroidDownloadManager("https://example.com/file.txt"))
        assertTrue(DownloadUrlPolicy.usesAndroidDownloadManager("http://example.com/file.txt"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager("https://example.com/file.txt", "POST"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager("data:text/plain,hello"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager("blob:https://example.com/file-id"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager("https:/missing-host"))
        assertFalse(DownloadUrlPolicy.usesAndroidDownloadManager(""))
    }
}
