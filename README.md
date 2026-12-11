# Browser — Chromium Android browser

Browser embeds Chromium through Cefrium 0.21.0 (Chromium 156.0.8078.96). The project uses a native Chromium surface, readable dark app chrome without recoloring websites, popup tabs, per-site permission prompts, fullscreen media, system media controls, and Android-managed downloads.

## Rendering engine

- Embedded engine: Cefrium 0.21.0
- Chromium version: 156.0.8078.96
- Minimum Android API: 29
- Target Android API: 36
- Supported native ABI: `arm64-v8a` only

The app creates its browser with the Cefrium surface API. If Cefrium reports that a renderer terminated, the app closes the failed browser instance and creates a replacement.

The dark browser UI, concise tab labels (up to eight live tabs), address bar, Telegram app-link handoff, and Chromium page rendering remain in the app. Website colors are left to each page. Inactive tabs are blurred and paused; only the selected tab keeps active media controls.

## Ad blocking

The browser loads EasyList for ads, EasyPrivacy as a supplementary network-level tracker list, and Cefrium's best-effort YouTube ad rules. Filter lists are downloaded at runtime and cached by Cefrium; they are not bundled into the APK. The engine applies supported network rules only: cosmetic element-hiding rules and unsupported filter syntax are skipped, so this is not a full extension-style cosmetic blocker.

Tap the shield to toggle blocking globally. Long-press it to allow or restore the current website. Normal-tab exceptions are saved locally; private-tab exceptions stay in memory for the current app session.

## Downloads

All supported HTTP(S) downloads are handed directly to Android's system `DownloadManager`. Android owns the transfer, notification, retry behavior, and destination in the public Downloads folder. The browser does not maintain a download history, progress screen, custom download buttons, staging files, or a background download service.

Downloads initiated from incognito tabs are rejected rather than exported to shared storage. `blob:` and `data:` downloads are not supported because Android `DownloadManager` requires an HTTP(S) request URL.

## Telegram links

Links on `t.me`, `telegram.me`, `telegram.dog`, their subdomains, and `tg:` URIs are handed to the official Telegram Android package when it is installed. HTTPS Telegram links remain in the browser when Telegram is not installed; an unavailable `tg:` deep link shows a message instead of navigating to an unsupported scheme.

## Build variants

The project has one Android product flavor: `arm64`. GitHub Actions runs ARM64 unit tests, builds one installable ARM64 Debug APK, and verifies that its packaged native libraries contain only `arm64-v8a`. A separate manual workflow builds the persistently signed ARM64 Release APK.

Run the same local checks with:

```bash
gradle --no-daemon clean testArm64DebugUnitTest assembleArm64Debug
```

The GitHub Actions workflow verifies the APK package name, version, native ABI, and Android package signature. It does not build ARM32 or x86_64 APKs.

## Repository structure

The Android source is grouped by responsibility: `browser/` contains URL, tab-label, and local HTML helpers; `downloads/` contains only the small URL and filename policies used to submit requests to Android `DownloadManager`; `ui/` contains the `MainActivity` screen and event coordinator, including the system download adapter and Telegram link routing. `BrowserApp.kt` remains at the app package root because it owns process-wide initialization.

Unit tests mirror the production package groups under `app/src/test`. Android resources and the manifest remain in their standard locations, and CI workflows remain under `.github/workflows`.

See [docs/PROJECT_STRUCTURE.md](docs/PROJECT_STRUCTURE.md) for the package map, safe extension points, and verification commands.
