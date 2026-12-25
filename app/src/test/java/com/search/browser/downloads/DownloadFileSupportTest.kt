package com.search.browser.downloads

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadFileSupportTest {
    @Test
    fun prefersSuggestedNameAndAddsMimeExtension() {
        assertEquals("report.pdf", DownloadFileSupport.normalizedName("report.pdf", "fallback.txt", "application/pdf"))
        assertEquals("installer.apk", DownloadFileSupport.normalizedName("installer", null, "application/vnd.android.package-archive"))
    }

    @Test
    fun removesPathComponentsAndUnsafeFilenameCharacters() {
        assertEquals("report_.pdf", DownloadFileSupport.normalizedName("../../report?.pdf", null, "application/pdf"))
    }

    @Test
    fun infersMimeTypeFromExtension() {
        assertEquals("application/pdf", DownloadFileSupport.mimeTypeFor("report.pdf", "application/octet-stream"))
        assertEquals("text/plain", DownloadFileSupport.mimeTypeFor("notes.txt", "application/octet-stream"))
    }

    @Test
    fun versionDotIsNotAnExtension() {
        org.junit.Assert.assertEquals(
            "game-v1.9-mod.apk",
            DownloadFileSupport.normalizedName("game-v1.9-mod", "download", "application/vnd.android.package-archive")
        )
    }
}
