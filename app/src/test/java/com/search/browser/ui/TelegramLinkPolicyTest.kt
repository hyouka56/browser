package com.search.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramLinkPolicyTest {
    @Test
    fun recognizesTelegramDeepLinks() {
        assertTrue(TelegramLinkPolicy.isTelegramUrl("tg://resolve?domain=example"))
        assertTrue(TelegramLinkPolicy.isTelegramUrl("tg:resolve?domain=example"))
    }

    @Test
    fun recognizesTelegramHttpsAliasesAndSubdomains() {
        assertTrue(TelegramLinkPolicy.isTelegramUrl("https://t.me/example"))
        assertTrue(TelegramLinkPolicy.isTelegramUrl("http://telegram.me/example"))
        assertTrue(TelegramLinkPolicy.isTelegramUrl("https://www.telegram.dog/example"))
        assertTrue(TelegramLinkPolicy.isTelegramUrl("https://username.t.me/example"))
    }

    @Test
    fun rejectsLookalikeHostsAndNonWebSchemes() {
        assertFalse(TelegramLinkPolicy.isTelegramUrl("https://nottelegram.me/example"))
        assertFalse(TelegramLinkPolicy.isTelegramUrl("https://t.me.example.org/example"))
        assertFalse(TelegramLinkPolicy.isTelegramUrl("ftp://t.me/example"))
        assertFalse(TelegramLinkPolicy.isTelegramUrl("https://example.org/?next=https://t.me/example"))
        assertFalse(TelegramLinkPolicy.isTelegramUrl("not a url"))
    }
}
