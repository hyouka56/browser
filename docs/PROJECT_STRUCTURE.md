# Project structure and extension guide

## Current layout

```text
.
├── .github/workflows/                 # ARM64 Android build/tests and signed release
├── app/
│   ├── build.gradle.kts               # Android plugin, ARM64-only flavor, SDK and dependencies
│   ├── proguard-rules.pro             # Release shrinker rules
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml    # Android entry points, permissions and intent filters
│       │   ├── java/com/search/browser/
│       │   │   ├── BrowserApp.kt      # Process-wide application initialization
│       │   │   ├── browser/           # Address resolution, tab labels and HTML documents
│       │   │   ├── downloads/         # HTTP(S) URL policy and safe filename/MIME helpers
│       │   │   └── ui/                 # Activity lifecycle and feature operations
│       │   │       ├── MainActivity.kt
│       │   │       ├── BrowserEngineOperations.kt
│       │   │       ├── BrowserRendererOperations.kt
│       │   │       ├── BrowserLayoutOperations.kt
│       │   │       ├── BrowserDesktopSiteOperations.kt
│       │   │       ├── DesktopViewportPolicy.kt
│       │   │       ├── BrowserPermissionOperations.kt
│       │   │       ├── BrowserWindowOperations.kt
│       │   │       ├── AndroidSystemDownloadOperations.kt
│       │   │       ├── TelegramLinkOperations.kt
│       │   │       ├── BrowserViewHelpers.kt
│       │   │       └── BrowserConstants.kt
│       │   └── res/                   # Android drawables and values
│       └── test/java/com/search/browser/
│           ├── BrowserAppProcessTest.kt
│           ├── browser/               # Tests for browser helpers
│           ├── downloads/             # Tests for system-download request helpers
│           └── ui/                    # Telegram link and desktop viewport policy tests
├── docs/                              # Maintainer and architecture notes
├── build.gradle.kts                  # Root Gradle plugin declarations
├── gradle.properties                 # Gradle runtime settings
└── settings.gradle.kts               # Included Gradle projects
```

## Desktop-site viewport

Desktop mode uses Chromium's native page zoom to fit a 1280-CSS-pixel desktop layout into the measured Android browser surface. Before applying zoom, it clears any stale DevTools device-metrics override and lets Chromium use the real display density. The zoom is recalculated after desktop navigation, when a desktop tab is restored or switched into view, and when the browser surface changes size.

## Package responsibilities

- `com.search.browser`: Android application bootstrap. Keep process-wide startup here; do not place feature logic in `BrowserApp`.
- `com.search.browser.browser`: small, reusable browser-domain helpers such as address normalization, tab labels, and local HTML document checks.
- `com.search.browser.downloads`: small policies for validating HTTP(S) download URLs and preparing safe names/MIME types. The actual transfer, notification and file destination belong to Android `DownloadManager`; the app does not mirror its state.
- `com.search.browser.ui`: `MainActivity` owns the Android lifecycle and Activity state. Feature-specific operations are grouped into same-package `MainActivity` extension files for Chromium setup/renderer recovery, layout, desktop mode, permissions, windows, system downloads and Telegram app links. The extensions deliberately keep the existing Activity as the lifecycle owner; their `internal` visibility is module-scoped, not a public app API.

## Adding or upgrading a feature

1. Put reusable logic in the package that owns the behavior (`browser`, `downloads`, or `ui`). Give new feature areas their own package rather than adding unrelated helpers to `MainActivity`.
2. Add a focused unit test in the matching `app/src/test/java/com/search/browser/<feature>/` directory for new non-trivial parsing or policy logic.
3. If an Android component is moved, update its fully qualified name in `app/src/main/AndroidManifest.xml`.
4. Keep release-signing material out of source control. CI creates `app/release-key.jks` from repository secrets and removes it after the release build; the local path is ignored by Git.

## Verification

Run unit tests and build the only installable debug flavor:

```bash
gradle --no-daemon clean testArm64DebugUnitTest assembleArm64Debug
```

GitHub Actions runs the same unit-test/build checks on pushes and pull requests targeting `main`. It verifies the native library ABI is exactly `arm64-v8a`. The manual ARM64 release workflow additionally restores the signing key from repository secrets, builds the release APK, and verifies its signature and package version.
