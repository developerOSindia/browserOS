# Rachana Architecture (formerly browserOS)

**Rachana** *(formerly **browserOS**)* by **developerOS** was renamed from `browserOS` to avoid collision with `browseros.com`. Android uses `applicationId 'in.devos.rachana'` (`rootProject.name = "Rachana"`), macOS builds `desktop/build/Rachana.app`, while internal Java/Kotlin source packages (`in.devos.browser`), bookmark JSON backup `"format":"browseros-bookmarks-v1"`, and declarative built-in extension IDs (`browseros.*`) stay compatible across upgrades.

## Monorepo Layout (`common/`, `android/`, `desktop/`)

### Shared Pure-Java Core (`common/src/in/devos/browser/` & `common/assets/`)

Zero Android dependencies; compiled into the Android app via `build.gradle` and into `desktop/build/browseros-core.jar` for desktop shells:

- `(root)`: `Policy` (ad/tracker/popunder/HTTPS rules), `Hls` (DNS-pinned HLS playlist/TS fetcher), `Offline` (local keyword search)
- `privacy`: `PrivacyEngine`, `PinnedHttpsClient`, `ZeroHistoryCoordinator`, `FilterSubscriptionManager`, `LinkSafetyChecker`, `SitePermissionPolicy`
- `ai`: `SmartModelRouter`, `ResourceManager`, `DevOsServerGuard` (strict `127.0.0.1` loopback enforcement, constant-time SHA-256 bearer token validation, per-minute rate limiting), `NativeInferenceRuntime`, `ModelDownloadVerifier`
- `agent`: `AgentMode`, `AgentTaskState`, `RiskLevel`, `AgentTool`, `ToolRegistry`, `AgentAction`, `AgentActionParser`, `AgentPageGuard` (CAPTCHA/login/error gate detection and automatic pause-resume), `ToolResult`, `JsActionOutcome`, `NavigationTracker`, `ApprovalRequest`, `PageObservation`, `PageObserverExtension`, `AgentCancellationToken`, `AgentMemory`, `AgentAuditLog`, `PermissionGateway`, `AgentController`, `SkillRegistry`, `AgentStudio`, `AgentHandoff`, `BotMemoryStore`, `AgentInbox`, `McpClient`
- `automation`: `WorkflowEngine` (declarative triggers, typed conditions, retries, step-bound approvals)
- `extensions`: Declarative v1 runtime (`api`, `sandbox`, `permissions`, `compatibility`, `storage`, `installer`, `updater`, `registry`, `runtime`, excluding Android-bound `ExtensionManager`) — intentionally scoped to declarative CSS, domain blocking, and permissioned `native_tools` on native platform webviews rather than Chromium/CEF JS extension runtimes (`chrome.scripting`, background service workers, or `.crx` auto-install)
- `knowledge`, `connectivity`, `engine`: `DocumentExtractor`, `LocalRagEngine`, `DropProtocol`, `WebDavSyncPlan`, `DeviceMeshRegistry`, `BrowserEngine`, `BrowserProfile`, `WorkspaceManager`, `BookmarkStore` (bounded single-pass streaming JSON backup independent of `SimpleJson`'s 512 KB extension-manifest cap, plus Netscape HTML export/import), `AccessibilityPrefs`, `ItemComparison`, `PageActionHelper`, `PageWatchStore`, `PlaybackPrefs`, `TaskChecklist`, `DownloadQueuePolicy`
- `common/assets/`: `light.txt` (100,899-entry HaGeZi Multi LIGHT filter list) and `FILTER-LICENSE.txt`

### Android Client (`android/`)

Configured in `build.gradle` via `android/AndroidManifest.xml`, `android/src/`, `android/res/`, `android/assets/`, `android/androidTest/`, and `android/proguard-rules.pro` (`applicationId 'in.devos.rachana'`, `minSdk 29`, `targetSdk 36`):

- `(root)`: `Browser`, `PrivateBrowser`, `Player`, `MediaPlaybackService`, `PairedDownload`, `Transfer`, `DownloadLibrary`
- `storage`: `DevOsDb` (SQLite v5 with `tabs`, `history`, `bookmarks` incl. `favorite`/`sort_order`, `knowledge`, `knowledge_fts` FTS4, `site_settings`, `agent_tasks`, `agent_audit`, `agent_inbox`, `pending_approvals` including `execution_phase`, `outcome_note`, `updated_at`, and `attempt_token`), `ZeroHistoryPolicy`
- `security`: `KeyStoreVault` (AES-256-GCM backed by `AndroidKeyStore`)
- `ai`: `AiProvider`, `EmbeddedLlamaRuntime` (`llamacpp-kotlin` ARM64), `LocalModelManager`, `ModelCatalog`, `ModelDownloadService`, `DeviceCapabilityManager`
- `agent`: Android integrations (`AgentLearningStore`, `BotTeamPrefs`, `CronBotScheduler` via `JobScheduler`)
- `extensions/runtime`: `ExtensionManager`
- `monetization`: `MonetizationManager` (zero ads or billing SDKs; free-build policy metadata)
- `ui`: `Theme`, `DesignTokens`, `FeatureRegistry`, `LabFlags`, `OnboardingScreen`, `ReadAloudController`, `SpatialEffects`, `AgentScreen` (`Bridge` contract), `AgentInboxScreen` (persistent SQLite-backed inbox wrapper), plus Jetpack Compose screens under `android/src/in/devos/browser/ui/compose/` (`AgentRuntime.kt`, `AgentScreenKt.kt`, `WorkflowStudioScreenKt.kt`, `AgentInboxScreenKt.kt`, `SettingsScreenKt.kt`, etc.)

### Desktop Companions (`desktop/`)

Native desktop shells share `common/` through a headless Java subprocess communicating over `stdin`/`stdout` JSON-lines (and in Wave 6, an optional localhost-only MCP server guarded by `DevOsServerGuard`):

- `desktop/common/`: `DesktopPolicyBridge`, `DesktopCoreMain` — packaged into `desktop/build/browseros-core.jar` via `build-core.sh` / `build-core.bat` and tested via `desktop/common/test-core.sh`. Supports Wave 6 **Chromium/Chrome/Brave/Arc Bookmark JSON import (`bookmarks_import_chromium`)** and the **Desktop Local MCP Server** (`127.0.0.1` + `DevOsServerGuard` bearer token, exposing structured safe browser tools only — zero arbitrary JS execution or shell access).
- `desktop/macos/`: Native SwiftUI + AppKit `WKWebView` browser (`BrowserOSApp.swift`, `BrowserModel.swift`, `BrowserTab.swift`, `AiAgent.swift`, `CoreBridge.swift`, `Models.swift`, `Views.swift`), built and ad-hoc signed by `desktop/build-macos.sh` into `desktop/build/Rachana.app`, with Wave 6 Agent tab workspace, login/CAPTCHA pause-resume, WebView console error capture, Chromium bookmark importer, and `127.0.0.1` Local MCP Server integration.
- `desktop/windows/`: .NET 8 WinForms + Microsoft Edge WebView2 shell (`BrowserOS.Windows.csproj`, `Program.cs`, `MainForm.cs`, `CoreBridge.cs`, `build-windows-core.bat`, `build-windows.ps1`)
- `desktop/linux/`: Python 3 + PyGObject GTK 3 + WebKit2GTK (`4.1` with `4.0` fallback) shell (`browseros_linux.py`, `core_bridge.py`, `build-linux.sh`, `browseros.desktop`)

## Key Design Rules

1. **Local-first**: Works fully offline with no account, subscription, or cloud AI key. Heavyweight GGUF model weights stay outside Git and the base APK.
2. **Private isolation**: Android `PrivateBrowser` runs in `:private` with its own WebView suffix, `FLAG_SECURE`, no history/task/inbox/audit persistence, no Keystore key writes, no background audio, and no downloads. Desktop Private Spaces use non-persistent/ephemeral WebKit or isolated in-memory WebView2 contexts and session-only rules in `DesktopCoreMain`.
3. **Thin UI over reusable runtime**: `AgentScreenKt.kt` renders state produced by `AgentTaskRunner` (`AgentRuntime.kt`) and pure-Java `AgentController`, never inventing success or exposing private chain-of-thought.
4. **Deterministic security outside the model**: `PermissionGateway`, `ApprovalRequest` revalidation, `DevOsServerGuard` loopback/bearer checks, DNS checks, and universal untrusted-data handling run independently of model output. Any Desktop Local MCP Server binds strictly to `127.0.0.1` with bearer-token auth and exposes structured safe tools only (never arbitrary JS `eval` or shell execution).
5. **Honest native-engine extension boundaries**: Native platform webviews (`Android WebView`, `WKWebView`, `WebView2`, `WebKit2GTK`) keep binaries small and automatically patched by OS/system updates, in contrast to bundling Chromium/CEF. Therefore extensions run declaratively (sanitized CSS, domain block rules, native tools) rather than executing arbitrary Chrome `.crx` / MV3 JS workers.
6. **Pure-Java testable core**: `common/src/in/devos/browser/` compiles and runs directly on JDK 17 via `sh test.sh`, `sh scripts/run-evals`, and `sh desktop/common/test-core.sh`. Android runtime behavior is verified via `android/androidTest/in/devos/browser/`.

See [README.md](README.md), [SECURITY.md](SECURITY.md), [docs/release/FIRST_RELEASE_SCOPE.md](docs/release/FIRST_RELEASE_SCOPE.md), [docs/compatibility-matrix.md](docs/compatibility-matrix.md), and [GOVERNANCE.md](GOVERNANCE.md).
