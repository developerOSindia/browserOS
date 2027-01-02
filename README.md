<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/browseros-logo-dark.svg?v=r2"/>
    <source media="(prefers-color-scheme: light)" srcset="branding/browseros-logo-light.svg?v=r2"/>
    <img src="branding/browseros-logo-dark.svg?v=r2" alt="Rachana logo" width="460"/>
  </picture>
</p>

# Rachana

<p align="center"><strong>Everything you loved about classic UC Browser — rebuilt fast, ad-free, private, and AI-native.</strong></p>

**Rachana** *(formerly **browserOS**)* by **developerOS** is a free, lightweight, local-first autonomous AI browser for Android 10+ and desktop (macOS, Windows, Linux), built on native platform webviews (Android System WebView, macOS `WKWebView`, Windows Edge WebView2, Linux WebKit2GTK), Media3 ExoPlayer, and prebuilt ARM64 `llama.cpp` inference (`llamacpp-kotlin`).

> **Why the rename?** We renamed **browserOS** to **Rachana** (by **developerOS**) to avoid naming collision with `browseros.com`. Android's `applicationId` is now **`in.devos.rachana`** and the macOS bundle builds as **`desktop/build/Rachana.app`**. Internal Java/Kotlin source packages (`in.devos.browser`), bookmark backup JSON schema (`"format":"browseros-bookmarks-v1"`), and built-in declarative extension IDs (`browseros.*`) remain preserved for compatibility.

- **100% Free** — no mandatory accounts, subscriptions, paywalls, or advertising SDKs.
- **Privacy-first** — HTTPS-only navigation, tracking parameter stripping, HaGeZi Multi LIGHT filter list, on-device Scam Link Gate, and isolated `:private` browsing.
- **On-device or BYO AI** — download optional GGUF models (Qwen3, Qwen2.5, Llama 3.2, SmolLM2, DeepSeek-R1, Gemma 2, Phi-3.5) to run offline in-process on ARM64, OR connect localhost servers (Ollama, LM Studio, llama.cpp server) or your own API keys (xAI Grok, Gemini, OpenAI, Claude, Groq, OpenRouter, Cloudflare Workers AI, Custom HTTPS) encrypted via Android Keystore.
- **Application ID**: `in.devos.rachana` (renamed from `in.devos.browser`).

## Why Switch from Classic UC Browser?

Classic UC Browser won fans with fast downloads, built-in video playback, lightweight browsing, and Data Saver. **Rachana** brings back that convenience — **without ads, bloat, trackers, or shady redirects** — and adds modern privacy and on-device AI:

| What matters | Classic UC-style experience | **Rachana** |
| --- | --- | --- |
| **Ads & bloat** | Ad-heavy feed & notifications | **100% ad-free**, zero subscriptions, HaGeZi Multi LIGHT (`100,899` rules) built in |
| **Video playback** | Basic in-app player | **Native Media3 ExoPlayer** — PiP, background audio, `0.25×–4×` speed, external subtitles (`.srt/.vtt/.ass/.ttml`), multi-source Video Sniffer |
| **Downloads** | Fast resume manager | **Concurrent native downloads** with Range/`If-Range` pause/resume, virtual folders, rename/search, HLS segment checkpointing & `PinnedHttpsClient` redirect checks |
| **Speed & size** | Lightweight mobile focus | **~20 MB ARM64 APK** on native OS WebView (no 100+ MB Chromium fork), Data Saver, Dark Pages & Reader Mode |
| **Privacy & security** | Cloud-heavy / unclear | **HTTPS-only**, tracking-param stripping, isolated `:private` process (`FLAG_SECURE`), Scam Link Gate, per-site permissions & Zero History mode |
| **AI & productivity** | None | **On-device offline GGUF models** (`llama.cpp`), BYO API keys (Keystore-encrypted), **3-source cited Research Agent**, Spaces, and sandboxed Extensions Hub |

<sub>*Independent open-source project by developerOS; not affiliated with or endorsed by UC Browser / UCWeb.*</sub>

## Download

- **Android (FOSS, ARM64)**: [Rachana-1.0.0-alpha.1.apk](https://github.com/developerOSindia/rachana/releases/download/alpha-preview/Rachana-1.0.0-alpha.1.apk)
- **Android (Standard, ARM64)**: [Rachana-1.0.0-alpha.1-standard.apk](https://github.com/developerOSindia/rachana/releases/download/alpha-preview/Rachana-1.0.0-alpha.1-standard.apk)
- **macOS (`Rachana.app`, Apple Silicon)**: [Rachana-1.0.0-alpha.1-macos.zip](https://github.com/developerOSindia/rachana/releases/download/alpha-preview/Rachana-1.0.0-alpha.1-macos.zip)
- **Checksums**: [SHA256SUMS](https://github.com/developerOSindia/rachana/releases/download/alpha-preview/SHA256SUMS)

All artifacts above are built with the **Rachana** (`in.devos.rachana`) branding and **R2 calligraphic र + bindu** logo. Android APKs require Android 10+ (`minSdk 29`, `targetSdk 36`).

## Core Capabilities (`1.0.0-alpha.1`, `versionCode 11`)

- **Core Capabilities**: Multi-tab grid/list manager (groups with colors, `Move earlier`/`Move later`, mute, sleeping tabs, duplicate closer, close-all Undo), configurable bottom toolbar ordering & address-bar tab swipe, **Bookmarks v2** (`DevOsDb` v5 nested folders, favorites, multi-select bulk delete, SAF HTML import/export, bounded streaming pure-Java JSON backup, and **Wave 6 Chromium/Chrome/Brave/Arc Bookmark JSON importer** `bookmarks_import_chromium`), **History** (date grouping, domain chips, time-range delete, auto-expire), clean customizable Homepage with Voice Search, `"Dark Pages"`, origin-specific Camera/Mic/Location permissions with revoke UI, `onRenderProcessGone` renderer crash recovery, **WebView Console Error capture** for in-shell diagnostics, Reader Mode with **Read Aloud & live sentence highlighting**, **Contextual Page Actions**, **Collections, Compare, Goal Checklists & Consent-Gated Page Watch**, Scam Link Gate, **Accessibility & Reading Comfort** controls, live **Performance & Storage** dashboard, Data Saver, English & Hindi UI.
- **Themes & Design System**: Light, Dark, and AMOLED Black themes using developerOS brand tokens (`#000000`, `#1B1B1B`, `#FF3030`, `#FF914D`, `#FFFFFF`, `#00CBE5`) and `Plus Jakarta Sans` (SIL OFL 1.1).
- **Privacy & Security**: HTTPS upgrade, mixed-content blocking, SSL rejection, SSRF & DNS-rebinding guards, tracking-parameter stripping, HaGeZi Multi LIGHT static blocklist (`common/assets/light.txt`, GPLv3), per-site `STRICT`/`BALANCED`/`OFF` protection synced to `Policy`/`DevOsDb`, popup and overlay protection, custom blocked domains, isolated `:private` process with `FLAG_SECURE` and private-mode guards blocking global Zero History toggles, data wipes, History, Knowledge/Watches, Workflows, and Agent Inbox mutations.
- **Media3 Video Player & Downloads**: Picture-in-Picture (PiP), `MediaSession` background audio service, buffering/seek (`5–60s` configurable)/brightness/volume/zoom/speed (`0.25×–4×`) controls, 4 subtitle style presets, background-thread external subtitles (`.srt/.vtt/.ass/.ttml`) with `.srt/.vtt` delay shifting, multi-source Video Sniffer, concurrent download library with hop-by-hop `PinnedHttpsClient` redirect validation, strict Range/`If-Range`/validator resume checks, HLS segment checkpointing & DNS IP pinning, virtual folders, rename, search, and `FileProvider` sharing.
- **Extensions & Rachana Hub (Honest Native-Engine Compatibility vs Chromium/CEF)**:
  - Declarative v1 extension runtime (`content_styles` sanitized CSS, domain-level `filter_rules`, `native_tools`, deny-by-default permissions, isolated storage, ZIP import validation, audit log, 6 built-in extensions, `Rachana Hub`, SDK examples, and CLI validator/packager).
  - **Honest compatibility note**: Unlike Chromium/CEF-based browsers, Rachana intentionally embeds **native platform webviews** (Android System WebView, macOS `WKWebView`, Windows Edge WebView2, Linux WebKit2GTK) to keep the Android APK lightweight (~12 MB vs +90–140 MB per ABI for custom Chromium) and receive OS-managed security updates. Consequently, full Chrome/Firefox JavaScript WebExtensions (`chrome.scripting`, persistent background service workers, `webRequestBlocking`, and Chrome Web Store `.crx` auto-install) are **not** supported; MV2/MV3 manifests are parsed for honest compatibility inspection only. See [docs/compatibility-matrix.md](docs/compatibility-matrix.md) and [docs/browser-engine-evaluation.md](docs/browser-engine-evaluation.md).
- **Autonomous Agent, Local AI & Wave 6 BrowserOS-Inspired Capabilities**:
  - Reusable pure-Java `AgentController` state machine (`QUEUED`, `RUNNING`, `PAUSED`, `AWAITING_APPROVAL`, `COMPLETED`, `FAILED`, `CANCELLED`, `TIMED_OUT`, `STEP_LIMIT_REACHED`, `OUTCOME_UNKNOWN`) wired via `AgentTaskRunner` with 3-source read-only research (`AgentActionParser.chooseOfflineResearchAction`, page-scoped anti-loop counting, conflict/insufficient-evidence disclosure), live task/stop card, and a `Research (3+ sources)` quick-action chip.
  - **Agent Tab Workspace & Login / CAPTCHA Pause-Resume (Wave 6)**: Dedicated Agent tab workspace keeping automated tabs visibly grouped and scoped, paired with `AgentPageGuard` automatic pause on login walls and CAPTCHAs with manual **Take Over** / **Resume** controls (Rachana never bypasses CAPTCHAs or anti-bot gates).
  - **Desktop Local MCP Server (Wave 6)**: Localhost-only (`127.0.0.1`) MCP server guarded by `DevOsServerGuard` (cryptographically random bearer token with constant-time SHA-256 verification and per-minute rate limiting), exposing structured, allowlisted browser tools only — zero arbitrary JavaScript `eval` and zero shell execution.
  - **WebView Console Error Capture (Wave 6)**: Captures webpage `console.error` and uncaught JS error diagnostics across WebView/desktop shells cleanly for Developer Tools and Agent troubleshooting without exposing native bridges to webpages.
  - Structured `ToolResult` outcomes, strict JSON click/fill parsing (`JsActionOutcome`, no side-effect retry on misparse/unknown status), observation-bound element references (`data-bos-obs`), tab- & generation-scoped `NavigationTracker` (pre-registered search/navigation, old finish callback filtering, partial loads never reported as success), user-configurable **Task Scope** (`allowAnyDomain` distinct from fail-closed empty restricted allowlists, validated/normalized domains, one-time exact-URL out-of-scope approval that never widens task scope, tool categories, `DENY`/`ASK`), bounded retries, prompt cancellation, approval revalidation (`APPROVAL_STALE`), secret-redacted `AgentAuditLog`, and universal untrusted-data handling across all modes.
  - Persistent SQLite-backed `AgentInbox` with crash-recoverable single-use **Workflow Approval & Resume** (`DevOsDb` v4 + `WorkflowLiveExecutor` with atomic `finalizeAttemptAndSaveNext` checkpoint transitions, distinguishing `interrupted` vs `outcome_unknown; review required` without auto-retrying ambiguous side effects), race-safe `CronBotScheduler` (unique persisted Cron Bot job IDs in `43_000..44_999` + collision-free watch slots in `45_001..61_000` + `PageWatchStore.WatchCoordinator` + generation checks + `.commit()` writes + post-fetch Zero History re-checks + pinned HTTPS title checks + runtime `24/day` cap), and permissioned `WorkflowEngine` execution.
  - **Security scope note**: Direct HTTPS callers (`McpClient`, `Hls`, `DownloadLibrary`, `ModelDownloadVerifier`, `CronBotScheduler`, non-loopback `AiProvider`) use `PinnedHttpsClient` (verifying the connected peer matches the exact validated public address across all `SSLSocketFactory` paths, including layered `createSocket(Socket, host, port, autoClose)`). All **14/14** `LocalModelManager.CATALOG` and **7/7** `ModelCatalog.MODELS` Hugging Face GGUF entries (including `SmolLM2 360M Q8_0` replacing unavailable `Q4_K_M`) are commit-pinned with verified SHA-256 digests and exact byte sizes before rollback-safe replacement. Android System WebView does not expose Chromium socket DNS-rebinding pinning, so WebView navigation enforces URL/DNS pre-checks and main-frame redirect/scope checks only.
  - **Bot Team & Mission Board** (adapted local-first patterns from open-source `grok-bot-alternative` tools): 8 named coworkers (`@research`, `@study`, `@shopping`, `@coding`, `@news`, `@translator`, `@files`, `@productivity`) + validated custom bots, leading **`@mention` routing**, privacy-synchronized per-bot isolated memory (`BotTeamPrefs` + `BotMemoryStore.MemoryCoordinator`), bounded narrow-only **`Hand off ↗`** work packets preserving originating report provenance and non-overridable bot/handoff domain restrictions (max 2 hops), and Mission Board status tracking (respecting Zero History & Private Mode).

## Screenshots (Android)

Fresh captures from the live **Rachana** (`in.devos.rachana.dev`) app on an API 34 ARM64 emulator with the **R2 calligraphic र + bindu** logo:

| Home (Light) | Home (AMOLED) | Home (Hindi) | Menu (AMOLED) |
| --- | --- | --- | --- |
| <img src="docs/screenshots/android/home-light.png" alt="Home Light" width="180"/> | <img src="docs/screenshots/android/home-amoled.png" alt="Home AMOLED" width="180"/> | <img src="docs/screenshots/android/home-hindi.png" alt="Home Hindi" width="180"/> | <img src="docs/screenshots/android/menu-amoled.png" alt="Menu AMOLED" width="180"/> |

| Bookmarks & Folders | Tab Manager | Performance Metrics | Site Permissions |
| --- | --- | --- | --- |
| <img src="docs/screenshots/android/bookmarks-folders.png" alt="Bookmarks" width="180"/> | <img src="docs/screenshots/android/tabs-manager.png" alt="Tab Manager" width="180"/> | <img src="docs/screenshots/android/settings-performance.png" alt="Performance Settings" width="180"/> | <img src="docs/screenshots/android/settings-site-permissions.png" alt="Site Permissions" width="180"/> |

<p align="center"><img src="docs/screenshots/android/app-drawer-icon.png" alt="Rachana launcher icon in Android app drawer" width="180"/><br/><sub>Adaptive launcher icon (scaled to safe zone after this capture)</sub></p>

## Desktop Companions (macOS, Windows & Linux)

A cross-platform desktop companion lives under [`desktop/`](desktop/README.md), sharing [`common/`](common/src/in/devos/browser/) with the Android app:
- **Shared pure-Java core (`desktop/build/browseros-core.jar`)**: Reuses `PrivacyEngine`, `Policy` (`100,899`-entry `common/assets/light.txt`), `BookmarkStore`, `DownloadQueuePolicy`, `AgentActionParser.stripThinkTags`, `Offline`, `SitePermissionPolicy`, `DropProtocol`, `WebDavSyncPlan`, `ExtensionManifest`/`ExtensionValidator`, and `PinnedHttpsClient` over `stdin`/`stdout` JSON-lines (plus Wave 6 `bookmarks_import_chromium` and `DevOsServerGuard`-protected local MCP tooling). Build with `sh desktop/common/build-core.sh` (macOS/Linux) or `desktop\windows\build-windows-core.bat` (`desktop\common\build-core.bat` on Windows), and run `sh desktop/common/test-core.sh`.
- **Native macOS app (`desktop/build-macos.sh` → `desktop/build/Rachana.app`)**: SwiftUI + AppKit `WKWebView` Arc-style vertical sidebar, Spaces (`Personal`, `Work`, `Research`, ephemeral `Private`), Favorites grid, Split View, Command Palette (`⌘K`), `WKContentRuleList` subresource ad/tracker blocking, Extensions Hub (6 built-in declarative extensions), History, Downloads, Ollama/local LLM auto-detection, Agent mode (with Wave 6 Agent tab workspace, login/CAPTCHA pause-resume, console error capture, Chromium bookmark import, and `127.0.0.1` Local MCP Server).
- **Windows shell scaffold ([`desktop/windows/`](desktop/windows/README.md))**: .NET 8 WinForms + Microsoft Edge WebView2 (`BrowserOS.Windows.csproj`) consuming `browseros-core.jar` via `CoreBridge.cs` (`desktop\windows\build-windows-core.bat` + `dotnet build desktop/windows/BrowserOS.Windows.csproj -c Release` or `desktop\windows\build-windows.ps1`). *Authored on macOS and configured in CI (`desktop-windows`); not yet compiled or runtime-tested on a native Windows host.*
- **Linux shell ([`desktop/linux/`](desktop/linux/README.md))**: Python 3 + PyGObject GTK 3 + WebKit2GTK (`4.1` with `4.0` fallback) (`browseros_linux.py`, `core_bridge.py`, `build-linux.sh`, `browseros.desktop`). *Authored, statically checked (`py_compile`, `bash -n`), and core-IPC tested on macOS and configured in CI (`desktop-common-and-linux`); not yet runtime-tested on a native GTK 3 / WebKit2GTK Linux host.*

## Brand Assets

| Asset | Preview | Usage |
| --- | --- | --- |
| [`branding/browseros-icon.svg`](branding/browseros-icon.svg) | <img src="branding/browseros-icon.svg?v=r2" alt="Rachana app icon" width="40"/> | Master app icon (mirrored in `android/res/drawable/browseros_icon.xml`, `browseros_fg.xml`, and `browseros_bg.xml`) |
| [`branding/browseros-logo-dark.svg`](branding/browseros-logo-dark.svg) | <img src="branding/browseros-logo-dark.svg?v=r2" alt="Rachana dark logo" width="180"/> | Dark-background wordmark lockup (README dark theme & dark UI colors) |
| [`branding/browseros-logo-light.svg`](branding/browseros-logo-light.svg) | <img src="branding/browseros-logo-light.svg?v=r2" alt="Rachana light logo" width="180"/> | Light-background wordmark lockup (README light theme & light UI colors) |
| [`branding/browseros-monochrome.svg`](branding/browseros-monochrome.svg) | <img src="branding/browseros-monochrome.svg?v=r2" alt="Rachana monochrome mark" width="40"/> | Single-color white silhouette on transparent background (mirrored in `android/res/drawable/browseros_mono.xml` for Android themed icons and `android/res/drawable/ic_browseros_mono.xml` for badges/notifications) |

## Build & Test

Monorepo source layout: `common/` (shared pure-Java core & `common/assets/light.txt`), `android/` (Android app, resources & `androidTest`), and `desktop/{common,macos,windows,linux}`. Requires **JDK 17**, **Gradle 8.13** (via checked-in `./gradlew`), **Android SDK Platform 36**, and **Build Tools 35.0.1**.

```sh
sh test.sh
sh scripts/run-evals
sh desktop/common/test-core.sh
python3 scripts/check-repository
export ANDROID_HOME=/path/to/android-sdk
BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon lintStandardDebug lintFossDebug assembleFossDebug assembleStandardDebug
```

See [BUILD.md](BUILD.md), [ACCESSIBILITY.md](ACCESSIBILITY.md), [ARCHITECTURE.md](ARCHITECTURE.md), [SECURITY.md](SECURITY.md), [AGENT_PERMISSIONS.md](AGENT_PERMISSIONS.md), [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md), [CHANGELOG.md](CHANGELOG.md), [TESTING.md](TESTING.md), [ROADMAP.md](ROADMAP.md), [GOVERNANCE.md](GOVERNANCE.md), [CONTRIBUTING.md](CONTRIBUTING.md), [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md), [docs/release/FIRST_RELEASE_SCOPE.md](docs/release/FIRST_RELEASE_SCOPE.md), [docs/release/RELEASE_PROCESS.md](docs/release/RELEASE_PROCESS.md), [docs/release/BUG_REPORT_AND_TRIAGE.md](docs/release/BUG_REPORT_AND_TRIAGE.md), [docs/compatibility-matrix.md](docs/compatibility-matrix.md), and [docs/audits/PERFORMANCE_BASELINE.md](docs/audits/PERFORMANCE_BASELINE.md).

## Component & Licensing Summary

Do not assume every bundled or optional component shares a single license:
- **Original `Rachana` (formerly `browserOS`) source code**: MIT (`LICENSE`).
- **HaGeZi Multi LIGHT (`common/assets/light.txt`)**: GPLv3 (`common/assets/FILTER-LICENSE.txt`). Review GPLv3 obligations before distributing bundled binaries.
- **`Plus Jakarta Sans` (`android/res/font/plus_jakarta_sans.ttf`)**: SIL OFL 1.1 (`android/assets/FONT-OFL-PlusJakartaSans.txt`).
- **Prebuilt native inference (`io.github.ljcamargo:llamacpp-kotlin:0.5.3`)**: Apache-2.0 AAR bundling prebuilt ARM64 shared libraries.
- **Android System WebView**: Platform-provided system component outside this repository.
- **Optional downloadable AI models**: Stored outside Git and the base APK; each carries its own upstream license (Apache-2.0, MIT, Llama 3.2 Community, Gemma Terms).

See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) and [docs/audits/DEPENDENCY_INVENTORY.md](docs/audits/DEPENDENCY_INVENTORY.md) for the full dependency & SBOM inventory.
