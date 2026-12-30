<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/browseros-logo-dark.svg"/>
    <source media="(prefers-color-scheme: light)" srcset="branding/browseros-logo-light.svg"/>
    <img src="branding/browseros-logo-dark.svg" alt="browserOS logo" width="460"/>
  </picture>
</p>

# browserOS

**browserOS** (by **developerOS**) is a free, lightweight, local-first Android 10+ autonomous AI browser built on Android System WebView, Media3 ExoPlayer, and prebuilt ARM64 `llama.cpp` inference (`llamacpp-kotlin`).

- **100% Free** — no mandatory accounts, subscriptions, paywalls, or advertising SDKs.
- **Privacy-first** — HTTPS-only navigation, tracking parameter stripping, HaGeZi Multi LIGHT filter list, on-device Scam Link Gate, and isolated `:private` browsing.
- **On-device or BYO AI** — download optional GGUF models (Qwen3, Qwen2.5, Llama 3.2, SmolLM2, DeepSeek-R1, Gemma 2, Phi-3.5) to run offline in-process on ARM64, OR connect localhost servers (Ollama, LM Studio, llama.cpp server) or your own API keys (xAI Grok, Gemini, OpenAI, Claude, Groq, OpenRouter, Cloudflare Workers AI, Custom HTTPS) encrypted via Android Keystore.
- **Application ID preserved**: `in.devos.browser` (keeps installed upgrades & user data compatible).

## Download for Android

[Download the browserOS alpha preview](https://github.com/developerOSindia/browserOS/releases/download/alpha-preview/browserOS-alpha-preview.apk) · [SHA-256 checksum](https://github.com/developerOSindia/browserOS/releases/download/alpha-preview/SHA256SUMS)

This ARM64 APK requires Android 10 or later (`minSdk 29`, `targetSdk 36`).

## Core Capabilities (`1.0.0-alpha.1`, `versionCode 11`)

- **Core Capabilities**: Multi-tab grid/list manager (groups with colors, `Move earlier`/`Move later`, mute, sleeping tabs, duplicate closer, close-all Undo), configurable bottom toolbar ordering & address-bar tab swipe, **Bookmarks v2** (`DevOsDb` v5 nested folders, favorites, multi-select bulk delete, SAF HTML import/export & bounded streaming pure-Java JSON backup), **History** (date grouping, domain chips, time-range delete, auto-expire), clean customizable Homepage with Voice Search, `"Dark Pages"`, origin-specific Camera/Mic/Location permissions with revoke UI, `onRenderProcessGone` renderer crash recovery, Reader Mode with **Read Aloud & live sentence highlighting**, **Contextual Page Actions**, **Collections, Compare, Goal Checklists & Consent-Gated Page Watch**, Scam Link Gate, **Accessibility & Reading Comfort** controls, live **Performance & Storage** dashboard, Data Saver, English & Hindi UI.
- **Themes & Design System**: Light, Dark, and AMOLED Black themes using developerOS brand tokens (`#000000`, `#1B1B1B`, `#FF3030`, `#FF914D`, `#FFFFFF`, `#00CBE5`) and `Plus Jakarta Sans` (SIL OFL 1.1).
- **Privacy & Security**: HTTPS upgrade, mixed-content blocking, SSL rejection, SSRF & DNS-rebinding guards, tracking-parameter stripping, HaGeZi Multi LIGHT static blocklist (`assets/light.txt`, GPLv3), per-site `STRICT`/`BALANCED`/`OFF` protection synced to `Policy`/`DevOsDb`, popup and overlay protection, custom blocked domains, isolated `:private` process with `FLAG_SECURE` and private-mode guards blocking global Zero History toggles, data wipes, History, Knowledge/Watches, Workflows, and Agent Inbox mutations.
- **Media3 Video Player & Downloads**: Picture-in-Picture (PiP), `MediaSession` background audio service, buffering/seek (`5–60s` configurable)/brightness/volume/zoom/speed (`0.25×–4×`) controls, 4 subtitle style presets, background-thread external subtitles (`.srt/.vtt/.ass/.ttml`) with `.srt/.vtt` delay shifting, multi-source Video Sniffer, concurrent download library with hop-by-hop `PinnedHttpsClient` redirect validation, strict Range/`If-Range`/validator resume checks, HLS segment checkpointing & DNS IP pinning, virtual folders, rename, search, and `FileProvider` sharing.
- **Extensions & browserOS Hub**: Declarative v1 extension runtime, permission review, isolated storage, ZIP import validation, audit log, 6 built-in extensions, `browserOS Hub`, SDK examples, and CLI validator/packager.
- **Autonomous Agent & Local AI**:
  - Reusable pure-Java `AgentController` state machine (`QUEUED`, `RUNNING`, `PAUSED`, `AWAITING_APPROVAL`, `COMPLETED`, `FAILED`, `CANCELLED`, `TIMED_OUT`, `STEP_LIMIT_REACHED`, `OUTCOME_UNKNOWN`) wired via `AgentTaskRunner` with 3-source read-only research (`AgentActionParser.chooseOfflineResearchAction`, page-scoped anti-loop counting, conflict/insufficient-evidence disclosure), live task/stop card, and a `Research (3+ sources)` quick-action chip.
  - Structured `ToolResult` outcomes, strict JSON click/fill parsing (`JsActionOutcome`, no side-effect retry on misparse/unknown status), observation-bound element references (`data-bos-obs`), tab- & generation-scoped `NavigationTracker` (pre-registered search/navigation, old finish callback filtering, partial loads never reported as success), user-configurable **Task Scope** (`allowAnyDomain` distinct from fail-closed empty restricted allowlists, validated/normalized domains, one-time exact-URL out-of-scope approval that never widens task scope, tool categories, `DENY`/`ASK`), bounded retries, prompt cancellation, approval revalidation (`APPROVAL_STALE`), secret-redacted `AgentAuditLog`, universal untrusted-data handling across all modes, and CAPTCHA/login auto-pause.
  - Persistent SQLite-backed `AgentInbox` with crash-recoverable single-use **Workflow Approval & Resume** (`DevOsDb` v4 + `WorkflowLiveExecutor` with atomic `finalizeAttemptAndSaveNext` checkpoint transitions, distinguishing `interrupted` vs `outcome_unknown; review required` without auto-retrying ambiguous side effects), race-safe `CronBotScheduler` (unique persisted Cron Bot job IDs in `43_000..44_999` + collision-free watch slots in `45_001..61_000` + `PageWatchStore.WatchCoordinator` + generation checks + `.commit()` writes + post-fetch Zero History re-checks + pinned HTTPS title checks + runtime `24/day` cap), and permissioned `WorkflowEngine` execution.
  - **Security scope note**: Direct HTTPS callers (`McpClient`, `Hls`, `DownloadLibrary`, `ModelDownloadVerifier`, `CronBotScheduler`, non-loopback `AiProvider`) use `PinnedHttpsClient` (verifying the connected peer matches the exact validated public address across all `SSLSocketFactory` paths, including layered `createSocket(Socket, host, port, autoClose)`). All **14/14** `LocalModelManager.CATALOG` and **7/7** `ModelCatalog.MODELS` Hugging Face GGUF entries (including `SmolLM2 360M Q8_0` replacing unavailable `Q4_K_M`) are commit-pinned with verified SHA-256 digests and exact byte sizes before rollback-safe replacement. Android System WebView does not expose Chromium socket DNS-rebinding pinning, so WebView navigation enforces URL/DNS pre-checks and main-frame redirect/scope checks only.
  - **Bot Team & Mission Board** (adapted local-first patterns from open-source `grok-bot-alternative` tools): 8 named coworkers (`@research`, `@study`, `@shopping`, `@coding`, `@news`, `@translator`, `@files`, `@productivity`) + validated custom bots, leading **`@mention` routing**, privacy-synchronized per-bot isolated memory (`BotTeamPrefs` + `BotMemoryStore.MemoryCoordinator`), bounded narrow-only **`Hand off ↗`** work packets preserving originating report provenance and non-overridable bot/handoff domain restrictions (max 2 hops), and Mission Board status tracking (respecting Zero History & Private Mode).

## Screenshots (Android)

| Home (Light) | Home (AMOLED) | Home (Hindi) | Menu (AMOLED) |
| --- | --- | --- | --- |
| <img src="docs/screenshots/android/home-light.png" alt="Home Light" width="180"/> | <img src="docs/screenshots/android/home-amoled.png" alt="Home AMOLED" width="180"/> | <img src="docs/screenshots/android/home-hindi.png" alt="Home Hindi" width="180"/> | <img src="docs/screenshots/android/menu-amoled.png" alt="Menu AMOLED" width="180"/> |

| Bookmarks & Folders | Tab Manager | Performance Metrics | Site Permissions |
| --- | --- | --- | --- |
| <img src="docs/screenshots/android/bookmarks-folders.png" alt="Bookmarks" width="180"/> | <img src="docs/screenshots/android/tabs-manager.png" alt="Tab Manager" width="180"/> | <img src="docs/screenshots/android/settings-performance.png" alt="Performance Settings" width="180"/> | <img src="docs/screenshots/android/settings-site-permissions.png" alt="Site Permissions" width="180"/> |

## Desktop (macOS App & Windows Core)

An experimental desktop companion lives under [`desktop/`](desktop/README.md):
- **Shared pure-Java core (`desktop/build/browseros-core.jar`)**: Reuses `PrivacyEngine`, `Policy` (100,899-entry filter list), `BookmarkStore`, `DownloadQueuePolicy`, `AgentActionParser.stripThinkTags`, `Offline`, `SitePermissionPolicy`, `AgentStudio`, `PermissionGateway`, and `PinnedHttpsClient` over `stdin`/`stdout` JSON-lines (zero open TCP ports). Build with `desktop/build-core.sh` (macOS/Linux) or `desktop/build-core.bat` (Windows).
- **Native macOS app (`desktop/build-macos.sh`)**: SwiftUI + AppKit `WKWebView` Arc-style vertical sidebar, Spaces (`Personal`, `Work`, `Research`, ephemeral `Private`), Favorites grid, Split View, Command Palette (`⌘K`), `WKContentRuleList` subresource ad/tracker blocking, Extensions Hub (6 built-in declarative extensions), History, Downloads, Ollama/local LLM auto-detection, and Comet-style multi-step Agent mode.

## Brand Assets

| Asset | Preview | Usage |
| --- | --- | --- |
| [`branding/browseros-icon.svg`](branding/browseros-icon.svg) | <img src="branding/browseros-icon.svg" alt="browserOS app icon" width="40"/> | Master app icon (mirrored in `res/drawable/browseros_icon.xml`, `browseros_fg.xml`, and `browseros_bg.xml`) |
| [`branding/browseros-logo-dark.svg`](branding/browseros-logo-dark.svg) | <img src="branding/browseros-logo-dark.svg" alt="browserOS dark logo" width="180"/> | Dark-background wordmark lockup (README dark theme & dark UI colors) |
| [`branding/browseros-logo-light.svg`](branding/browseros-logo-light.svg) | <img src="branding/browseros-logo-light.svg" alt="browserOS light logo" width="180"/> | Light-background wordmark lockup (README light theme & light UI colors) |
| [`branding/browseros-monochrome.svg`](branding/browseros-monochrome.svg) | <img src="branding/browseros-monochrome.svg" alt="browserOS monochrome mark" width="40"/> | Single-color white silhouette on transparent background (mirrored in `res/drawable/browseros_mono.xml` for Android themed icons and `res/drawable/ic_browseros_mono.xml` for badges/notifications) |

## Build & Test

Requires **JDK 17**, **Gradle 8.13** (via checked-in `./gradlew`), **Android SDK Platform 36**, and **Build Tools 35.0.1**.

```sh
sh test.sh
sh scripts/run-evals
python3 scripts/check-repository
export ANDROID_HOME=/path/to/android-sdk
BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon lintStandardDebug lintFossDebug assembleFossDebug assembleStandardDebug
```

See [BUILD.md](BUILD.md), [ACCESSIBILITY.md](ACCESSIBILITY.md), [ARCHITECTURE.md](ARCHITECTURE.md), [SECURITY.md](SECURITY.md), [AGENT_PERMISSIONS.md](AGENT_PERMISSIONS.md), [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md), [CHANGELOG.md](CHANGELOG.md), [TESTING.md](TESTING.md), [ROADMAP.md](ROADMAP.md), [GOVERNANCE.md](GOVERNANCE.md), [CONTRIBUTING.md](CONTRIBUTING.md), [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md), [docs/release/FIRST_RELEASE_SCOPE.md](docs/release/FIRST_RELEASE_SCOPE.md), [docs/release/RELEASE_PROCESS.md](docs/release/RELEASE_PROCESS.md), [docs/release/BUG_REPORT_AND_TRIAGE.md](docs/release/BUG_REPORT_AND_TRIAGE.md), [docs/compatibility-matrix.md](docs/compatibility-matrix.md), and [docs/audits/PERFORMANCE_BASELINE.md](docs/audits/PERFORMANCE_BASELINE.md).

## Component & Licensing Summary

Do not assume every bundled or optional component shares a single license:
- **Original `browserOS` source code**: MIT (`LICENSE`).
- **HaGeZi Multi LIGHT (`assets/light.txt`)**: GPLv3 (`assets/FILTER-LICENSE.txt`). Review GPLv3 obligations before distributing bundled binaries.
- **`Plus Jakarta Sans` (`res/font/plus_jakarta_sans.ttf`)**: SIL OFL 1.1 (`assets/FONT-OFL-PlusJakartaSans.txt`).
- **Prebuilt native inference (`io.github.ljcamargo:llamacpp-kotlin:0.5.3`)**: Apache-2.0 AAR bundling prebuilt ARM64 shared libraries.
- **Android System WebView**: Platform-provided system component outside this repository.
- **Optional downloadable AI models**: Stored outside Git and the base APK; each carries its own upstream license (Apache-2.0, MIT, Llama 3.2 Community, Gemma Terms).

See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) and [docs/audits/DEPENDENCY_INVENTORY.md](docs/audits/DEPENDENCY_INVENTORY.md) for the full dependency & SBOM inventory.
