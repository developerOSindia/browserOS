# browserOS — Upgrade Implementation Plan

Baseline date: `2026-12-30`
Repository: `developerOSindia/browserOS` (`HEAD 8dd42c6`, preserving existing uncommitted `Browser.java` `SRC_IMAGE_ANCHOR_TYPE` long-press fix)
Package: `in.devos.browser` (`minSdk 29`, `targetSdk 36`, `versionCode 11`, `versionName 1.0.0-alpha.1`)
Signing identity: `signing/test.jks` (`CN=DevOS Local Test`, SHA-256 `a54faf25d221dd52625856d6a906cbbc4bb7473a655d03a911eb16441449ad9c`)

## Baseline Verification Results (Pre-Edit)

- `sh test.sh`: **15/15 pure-Java suites passed** (`TrustBoundaryRegressionTest`: 20 scenarios, 193 assertions; `AgentEvalSuiteTest`: 7/7).
- `sh scripts/run-evals`: **10/10 controlled research evaluation scenarios passed** (`25` steps, `514 ms` JVM elapsed).
- `scripts/validate-extension`: **6 built-in extensions + SDK example passed**.
- `python3 scripts/check-repository`: **passed**.
- Offline Gradle cache: `androidx.media3:1.11.2`, `androidx.compose:bom:2026.06.00`, `androidx.core:core:1.7.0`, `io.github.ljcamargo:llamacpp-kotlin:0.5.3` (no `zxing`, `work-runtime`, `biometric`, or `okhttp` cached; zero new external dependencies added).
- Existing release artifact: `release-artifacts/browserOS-1.0.0-alpha.1.apk` (`20,918,819` bytes, `SHA-256 195e68c201e4476f6ade1e8d93a78dd3cf85a011b52f7096d132e1fb032e57d2`).

## Prioritized Execution Plan

### P0 — Critical Bugs, Permissions, Lifecycle, Privacy & Terminology (Phase 1)
1. **Origin-specific Website Permissions**:
   - Declare `CAMERA`, `RECORD_AUDIO`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` in `AndroidManifest.xml` (requested only at runtime on demand).
   - Pure-Java `src/in/devos/browser/privacy/SitePermissionPolicy.java`: origin normalization, individual WebView resource mapping (`CAMERA`, `MICROPHONE`, `LOCATION`), unsupported resource rejection, stale/cancelled request guards, session-only private mode isolation.
   - Wire `Browser.java`: `onPermissionRequest`, `onPermissionRequestCanceled`, `onGeolocationPermissionsShowPrompt`, `onGeolocationPermissionsHidePrompt`, `onRequestPermissionsResult`, `siteInfo()` review & revoke controls, and `SettingsScreenKt` Site Permissions section / launcher.
2. **WebView Renderer Crash Recovery & Memory/Lifecycle Hardening**:
   - Add `onRenderProcessGone` with safe tab teardown + localized Reload/Close recovery dialog (returns `true` to prevent app crash).
   - Add `onTrimMemory` to trim inactive background WebView caches and transient caches under pressure.
   - Cancel pending `fileUploadCallback` and permission/geolocation requests in `onDestroy()`, remove `detect` callbacks, and dismiss `findBar` on predictive back.
3. **Private Browsing Menu Isolation**:
   - Fix `showLinkContextMenu` (preserving existing `SRC_IMAGE_ANCHOR_TYPE` fix) and `showImageContextMenu` so `guest` mode hides unavailable actions (`Save bookmark`, `Download image`).
4. **Terminology, Badge & Description Consistency**:
   - Replace `"Dark Web"` / `"Dark Web Mode"` with `"Dark Pages"` / `"डार्क पेज"` across UI and `FeatureRegistry`.
   - Fix `FeatureRegistry.java` `workflow_studio` description to match live `WorkflowLiveExecutor` approval checkpoint & resume functionality.
   - Remove inconsistent `"BETA"` tag from the everyday homepage header and unnecessary maturity pills from homepage cards.
   - Fix shortcut label clipping on narrow screens and feature description truncation.
5. **Bookmarks v2 (Folders, Editing, Multi-Select, HTML Import/Export, JSON Backup)**:
   - Pure-Java `src/in/devos/browser/engine/BookmarkStore.java`: Netscape HTML parser/generator with nested `<H3>` folders, entity decoding, safe URL filtering, duplicate detection, JSON backup/restore.
   - Upgrade `DevOsDb` schema v4 → v5 (additive migration adding `favorite INTEGER NOT NULL DEFAULT 0` and `sort_order INTEGER NOT NULL DEFAULT 0` on `bookmarks`, preserving all existing v4 tables/rows) + one-time non-destructive migration from legacy `SharedPreferences` `"saved"` set.
   - Upgrade `Browser.java` `bookmarks()` sheet with folder chips, nested folders, edit/rename/favorite, multi-select bulk delete w/ confirmation, `ACTION_OPEN_DOCUMENT` HTML import & JSON restore, and `ACTION_CREATE_DOCUMENT` HTML export & JSON backup.

### P1 — Homepage Redesign, Navigation, Tabs & History (Phase 2 & 3)
6. **Clean Homepage Redesign (`Browser.java`)**:
   - Remove the full `FeatureRegistry` card dump from the home screen (everything stays reachable & searchable in the Main Menu bottom sheet).
   - Compact header (no `BETA` clutter), unified 3-mode Omnibar with optional Voice Search trigger (`RecognizerIntent` availability-checked), clean customizable shortcut grid (add/edit/remove/reorder/pin, 3/4/5 columns, non-clipping labels), compact Privacy Shield + Data Saver strip, quick-dial bookmarks, recent downloads link (non-guest), optional AI assistant pill, and **Customize Homepage** (section toggles, minimalist mode, solid backdrop color, reset layout).
   - Upgrade Main Menu bottom sheet with quick-action icon grid (New Tab, Private Tab, History, Bookmarks, Downloads, Files, Reader, Video Tools, AI Tools, Extensions, Privacy, Settings) + live searchable feature directory without text truncation.
7. **Tab Manager & Navigation Improvements (`Browser.java`)**:
   - Grid/List view toggle, named tab groups with colors, close duplicate tabs, close all with undo, per-tab mute toggle, sleeping tabs indicator & release inactive tabs (skipping active tab), long-press Back/Forward history menus, scroll-to-top/bottom quick actions.
8. **History Enhancements (`DevOsDb.java` + `HistoryScreenKt.kt`)**:
   - Date grouping (`Today`, `Yesterday`, `This week`, `Older`), domain filter chips, delete by time range (`Last hour`, `Today`, `Last 7 days`, `All`), auto-expiration setting (`Never` / `7d` / `30d` / `90d`).

### P2 — Video Player, Download Engine, Performance & Searchable Settings (Phase 4, 5, 6, 12)
9. **Video Player & Audio Hardening (`PlaybackPrefs.java` + `Player.java`)**:
   - Pure-Java `src/in/devos/browser/engine/PlaybackPrefs.java` (seek step clamping 5/10/15/30/60s, speed 0.25×–4× clamping, SRT/VTT cue timestamp parsing & subtitle delay shifting).
   - Wire into `Player.java`: configurable seek step, extended `0.25×`–`4×` speed range with persisted default speed, subtitle styling presets/size/delay controls, pause on headphone disconnect (`ACTION_AUDIO_BECOMING_NOISY`), and keep screen awake during playback.
10. **Download Queue Policy & Manager UI (`DownloadQueuePolicy.java` + `DownloadLibrary.java` + `DownloadsScreenKt.kt`)**:
    - Pure-Java `src/in/devos/browser/engine/DownloadQueuePolicy.java` (category classification: Videos/Music/Documents/Images/APK/Other, safe filename sanitization, ETA/speed formatting, storage space pre-check helper).
    - Wire into `DownloadsScreenKt.kt` (status & category filter tabs, search, speed/ETA display, Pause All / Resume All / Retry).
    - Pre-flight storage check and optional Wi-Fi-only guard in `DownloadLibrary.java`.
11. **Searchable Settings & Real Performance Dashboard (`SettingsScreenKt.kt` + `PerformanceScreen` panel)**:
    - Live search bar filtering organized settings sections (General, Homepage, Appearance, Search, Tabs, Navigation, Privacy, Site Permissions, Downloads, Video & Audio, Data Saver, Performance, AI, Extensions, Backup & Sync, Accessibility, Language, Advanced, About).
    - Real measurable metrics (active/sleeping tabs, heap used/max, cache/download/model/app storage, available device storage, Clear Cache, Release Inactive Tabs — zero fabricated savings).

### P3 — Automated Tests, Build, Emulator QA & Docs (Phase 14 & 15)
12. **New JVM unit tests** (`sh test.sh`): `SitePermissionPolicyTest`, `BookmarkStoreTest`, `PlaybackAndDownloadTest`, `FeatureRegistryTest`.
13. **New Android instrumentation tests** (`androidTest/`): `BrowserUpgradeRegressionTest` covering `DevOsDb` v4→v5 migration + bookmark folders/bulk delete/history time-range purge, `SRC_IMAGE_ANCHOR_TYPE` linked-image long-press href+src resolution, and `onRenderProcessGone` safety.
14. **Build, Lint, Emulator Verification & Release Artifacts**:
    - `sh test.sh`, `sh scripts/run-evals`, extension validation, `python3 scripts/check-repository`.
    - `./gradlew --offline --no-daemon lintStandardDebug lintFossDebug assembleFossDebug assembleStandardDebug assembleDevDebug assembleDevDebugAndroidTest`.
    - Boot API 34 ARM64 AVD (`DevOS`), install `dev` + `androidTest`, run `am instrument`, capture before/after screenshots, inspect & fix visual issues.
    - Verify `foss` APK signing certificate matches `signing/test.jks`, update `release-artifacts/` & `SHA256SUMS`.
    - Update `FEATURE_CHECKLIST.md`, `README.md`, `IMPLEMENTATION_STATUS.md`, `CHANGELOG.md`, `ARCHITECTURE.md`.
