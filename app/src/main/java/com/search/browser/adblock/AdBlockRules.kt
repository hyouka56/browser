package com.search.browser.adblock

import java.util.Locale

/** Extra ad, pop-under and tracker rules that run on top of Cefrium's EasyList blocker. */
internal object AdBlockRules {
    private val blockedDomains = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "googletagservices.com", "google-analytics.com", "amazon-adsystem.com", "adnxs.com",
        "popads.net", "popcash.net", "popunder.net", "propellerads.com", "propu.sh",
        "onclickads.net", "onclkds.com", "adsterra.com", "adsterratools.com", "exoclick.com",
        "exosrv.com", "exdynsrv.com", "juicyads.com", "trafficjunky.net", "trafficstars.com",
        "tsyndicate.com", "hilltopads.net", "clickadu.com", "adcash.com", "admaven.com",
        "mgid.com", "taboola.com", "outbrain.com", "revcontent.com", "criteo.com", "criteo.net",
        "pubmatic.com", "rubiconproject.com", "openx.net", "smartadserver.com", "adform.net",
        "scorecardresearch.com", "monetag.com", "highperformanceformat.com",
        "profitablecpmrate.com", "effectivegatecpm.com", "galaksion.com", "richads.com"
    )

    fun host(url: String?): String? {
        val value = url?.trim().orEmpty()
        val scheme = value.substringBefore("://", "").lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        return value.substringAfter("://")
            .takeWhile { it != '/' && it != '?' && it != '#' }
            .substringAfterLast('@')
            .substringBefore(':')
            .trimEnd('.')
            .lowercase(Locale.ROOT)
            .removePrefix("www.")
            .takeIf { it.isNotEmpty() }
    }

    fun isAdUrl(url: String?): Boolean {
        var candidate = host(url) ?: return false
        while (candidate.contains('.')) {
            if (candidate in blockedDomains) return true
            candidate = candidate.substringAfter('.')
        }
        return false
    }

    /** Hides common ad containers. Selectors are deliberately narrow to avoid breaking pages. */
    val COSMETIC_SCRIPT = """
        (() => {
            const css = 'ins.adsbygoogle,[id^="google_ads_"],[id^="div-gpt-ad"],' +
                'iframe[src*="doubleclick.net"],iframe[src*="googlesyndication.com"],' +
                '.ad-banner,.ad-container,.adsbox,[id^="taboola-"],.OUTBRAIN,[data-ad-slot]' +
                '{display:none !important}';
            const install = () => {
                const root = document.head || document.documentElement;
                if (!root) return;
                const style = document.createElement('style');
                style.textContent = css;
                root.appendChild(style);
            };
            if (document.documentElement) install();
            else document.addEventListener('DOMContentLoaded', install, { once: true });
        })();
    """.trimIndent()
}
