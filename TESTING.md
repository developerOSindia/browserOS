# Testing Guide

## Pure-Java Unit & Regression Tests
Run without an emulator or Android SDK (requires JDK 17):
```sh
sh test.sh
```
Covers **13 suites**:
- `PolicyTest`: domain/subdomain boundary matching, popunder/redirect networks, custom user block rules, HTTPS upgrade & URL rejection.
- `MediaTest`: HLS variant selection, TS assembly, rejection of unsupported/encrypted playlists.
- `AgentPrivacyTest`: tracking parameter stripping, SSRF guard, search templates, `PermissionGateway`, `AgentController` end-to-end research & approval denial, cancellation, `SmartModelRouter`, `SkillRegistry`, `AgentStudio`, `ResourceManager`, `DevOsServerGuard`, `AgentActionParser`.
- `ExtensionTest`: manifest v1 validation, match patterns, CSS sanitizer, deny-by-default permissions, private-mode block, isolated storage, message bus secret filtering, ZIP traversal/script blocking, update escalation gate, rollback, WebExtensions compatibility matrix, Agent tool bridge.
- `PlatformSuiteTest`: filter subscriptions & rollback, `NativeInferenceRuntime`, `DocumentExtractor` + `LocalRagEngine`, `WorkflowEngine`, `AgentInbox`, `CatalogVerifier`, `DropProtocol`, `WebDavSyncPlan`, `DeviceMeshRegistry`, `BrowserProfile`, `WorkspaceManager`, SSRF/CSS security regressions.
- `SecurityAuditRegressionTest`: `AgentMemory` delimiter hardening, `RESEARCH` taint guard, `Hls` DNS IP pinning & streaming buffer, `McpClient` CR/LF bearer check & host pinning, `FilterSubscriptionManager` + `Policy` integration.
- `LinkSafetyTest`: on-device Green/Amber/Red scam link checker and message extraction.
- `AgentPageGuardTest`: CAPTCHA, login, and error page detection plus page fingerprinting.
- `AgentRuntimeTest`: explicit `AgentTaskState` transitions (`TIMED_OUT`, `STEP_LIMIT_REACHED`, `CANCELLED`, `FAILED`, `COMPLETED`), structured `ToolResult` & `UNSUPPORTED` handling, bounded retries, observation-bound stale approval rejection (`APPROVAL_STALE`), prompt cancellation wakeup, task-scoped `allowedTools` & DNS safety checks, universal untrusted-data taint across modes, `AgentAuditLog` secret redaction, multi-site cited research report & insufficient-evidence disclosure, offline `search_web` → `read_page` flow, mock external-provider JSON contract, and `WorkflowEngine` typed conditions/retries/bound approvals.
- `EverydayAccessibilityTest`: contextual page-action availability & caption-gated video summaries, key-detail/uncertainty extraction, EN/HI sentence splitting, sensitive-excluded form guides, external provider consent notices, goal checklist suggestion vs completion & serialization, item comparison missing-field flags, `AccessibilityPrefs` clamping & shared-cookie disclosure, and `PageWatchStore` consent/`>=60m` interval/honest `NOT SCHEDULED` limits.
- `ReviewFixesTest`:
  1. Strict RFC-8259 `JsActionOutcome` JSON parser (raw objects, double-encoded unicode strings, anti-spoof `"ok":true` inside `msg`, duplicate keys, trailing garbage, unknown status strings, contradictory `ok=false`+`executed`), and zero retries on side-effect click misparse.
  2. `PageWatchStore` collision-free `jobSlot` allocation, `SCHEDULE_FAILED` / `UNSCHEDULED_ZERO_HISTORY` honesty, runtime `24/day` cap enforcement, `INITIAL_BASELINE` → `UNCHANGED` → `CHANGED` → `FAILED` → `UNSUPPORTED`, 13-field legacy & 14-field generation serialization, and `WatchCoordinator` concurrency tests (delete-vs-check, disable-vs-check, consent withdrawal, generation bump, Zero History toggled mid-fetch via `applyPrivacyToggle`, atomic `commitAndPublish`/`publishWatchNoticeIfCurrent`/`runIfBackgroundAllowed`, concurrent watch add, concurrent daily-cap race).
  3. `PinnedHttpsClient` public/private/CGNAT/mixed-DNS checks, single-resolution DNS-rebinding immunity, layered `createSocket(Socket, host, port, autoClose)` peer-IP mismatch rejection via deterministic accepting loopback server (also covering `Hls$PinnedHlsSocketFactory` & `McpClient$PinnedHostSocketFactory`), zero-arg/unconnected fail-closed checks, strict `HostnameVerifier`, and hop-by-hop redirect/scope/downgrade/CR-LF blocking.
  4. `NavigationTracker` pre-registered fast search load, pre-dispatch stale callback gating (`awaitDispatch`/`markDispatchInitiated`), redirect ordering (stale original-URL finish/error ignored after redirect starts), `onUrlNormalized`, old finish callback races (pre-start same-URL reload & post-start stale prior URL), unrelated-tab & stale-generation ignoring, same-document update ignoring, one-time `exactApprovedUrl` enforcement, empty restricted fail-closed, `PAUSED_SAFETY_GATE`, error+finish staying `FAILED`, `REDIRECTED_OK`, `BLOCKED_SCOPE`, `BLOCKED_UNSAFE`, `PARTIAL_UNVERIFIED`, and prompt cancellation.
  5. `WorkflowEngine` approve/reject/expired/stale-context/consumed rejection, single-use step approval isolation, fail-closed `ExecutionPhaseListener` (`false`/exception before step stops with `FAILED`; mid-sequence/post-step/final phase failure returns `OUTCOME_UNKNOWN` without retry), `ApprovalCoordinator` claim-vs-recovery latch race test, duplicate claim rejection, token-guarded `updatePhase`/`finalizeAttempt`/`recoverRunning`, `ApprovalRecovery` crash-phase classification (`claimed` → `interrupted`, `executing`/`step_completed` → `outcome_unknown; review required`, `all_steps_completed` → `completed`), and zero auto-retry on ambiguous side-effect failures.
  6. `PermissionGateway` unrestricted (`null`) vs empty restricted fail-closed (`emptySet()`), non-overridable `hardAllowedDomains` blocking one-time `ASK` approvals, explicitly empty tool sets failing closed, A → B → C multi-hop handoff narrowing & disjoint failure, `BotMemoryStore.MemoryCoordinator` privacy-toggle/no-lost-update tests, domain validation & normalization (trailing dots, case, subdomains, malformed/spoofed/insecure/IP entries), `PAGE_SCOPED_TOOLS` (incl. `scroll_page`), combined high-risk+out-of-scope approval, one-time out-of-scope approval without expanding persistent scope, `ActionUrlResolver` search scoping, and empty-restricted `AgentHandoff`.
- `BotTeamTest`: `@handle` mention routing, custom bot validation (rejecting unknown/shell tools, built-in collisions, and bypass instructions), `effectiveAllowedTools`/`effectiveAllowedDomains` privilege-narrowing intersections (disjoint scopes never widen), `AgentHandoff` work-packet self-loop/max-hop-depth blocking & untrusted delimiter sanitization, `BotMemoryStore` cross-bot isolation/bounds, and Mission Board serialization round-trips.
- `ModelDownloadVerifierTest`: SHA-256 validation & digest computation, valid pinned downloads & sidecars, honest `UNVERIFIED_NO_METADATA` refusal/opt-in (never overwriting verified targets), `USER_IMPORTED` labeling, mismatched SHA-256 & invalid metadata target preservation, hop-by-hop pinned redirects (disconnecting intermediates, blocking `http://`/private/CGNAT/CR-LF/>5 hops/DNS rebinding/mixed IPs), strict `Content-Range` / strong `ETag` / `Last-Modified` / `200`-on-Range / `412` / `416` resume checks, truncation/oversize rejection, and interrupt/resume completion.

## Extension Manifest & Repository Checks
```sh
for d in extensions/built-in/* sdk/examples/*; do
  [ -f "$d/manifest.json" ] && python3 scripts/validate-extension "$d"
done
python3 scripts/check-repository
```

## Android Build, Lint & Instrumentation Tests (`androidTest`)
```sh
export ANDROID_HOME=/path/to/android-sdk
BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon lintStandardDebug assembleFossDebug assembleStandardDebug assembleStandardDebugAndroidTest
# On an ARM64 Android 10+ device or emulator (matching ndk.abiFilters 'arm64-v8a'):
BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon connectedStandardDebugAndroidTest
```
Configured instrumentation suites in `androidTest/in/devos/browser/`:
- `PinnedHttpsIntegrationTest` (Android Conscrypt/SSLSocketFactory layered-socket peer check, private/unpinned fail-closed, strict `HostnameVerifier`)
- `DownloadLibrarySecurityTest` (`DownloadLibrary` single-resolution DNS pinning, private/CGNAT/IPv6-mapped/mixed-DNS rejection, redirect validation & disconnects, loopback peer mismatch, Range/If-Range/ETag/Last-Modified/200/206 handling, pause/resume & failed TLS safety)
- `ai.ModelDownloadIntegrityTest` (`LocalModelManager` & `ModelCatalog` pinned HF SHA-256 consistency, honest `smollm2-360m` unverified state, verified download promotion, corrupt local import rejection over verified targets, `USER_IMPORTED` labeling, `ModelDownloadService` honest status mapping)
- `PrivateModeSettingsTest` (`SettingsScreenKt`, `PrivacyShieldScreenKt`, `ComposeHostActivity`, `PrivateBrowser`, and `FeatureRegistry` isolation preventing guest actions from changing global Zero History, wiping regular data, or opening regular-only Inbox/Workflows/Knowledge/History routes)
- `ZeroHistoryPrivacyTest` (paused-writer-vs-toggle SQLite race, manual `wipeAllHistoryNow` & rapid ON→OFF `AgentInbox` persistence race, deadlock freedom, and simulated restart)
- `WebViewNavigationAndClickTest` (real `WebView.evaluateJavascript` double-encoded JSON & stale observation rejection + `NavigationTracker` race ordering)
- `PageWatchJobSchedulerTest` (`JobScheduler` isolated watch/cron ranges, 6-thread `"Aa"`/`"BB"` hash-collision test, `clearAllWatches` vs concurrent add/enable/disable/Zero History, slot-reuse cancellation guard, cron Zero History pause race)
- `WorkflowApprovalDbTest` (`DevOsDb` v4 atomic claim, duplicate rejection, atomic `finalizeAttemptAndSaveNext`, and interrupted/`outcome_unknown` recovery)
- `AccessibilityAndActionsTest` (clamped `WebView` text zoom, `ReadAloudController` init honesty, `PageActionHelper` sentence splitting)

**Verified locally on Corretto JDK 17 + Android SDK (`/private/tmp/devos-platform`) + ARM64 Emulator (`DevOS`, API 34, WebView `113.0.5672.136`)**:
- `sh test.sh`: **13/13 pure-Java suites passed** (including `ModelDownloadVerifierTest` and `ReviewFixesTest` manual-wipe/rapid-toggle `AgentInbox` race & stress tests).
- Extension validation (`scripts/validate-extension`): **6 built-in extensions + SDK example passed**.
- `python3 scripts/check-repository`: **passed**.
- `./gradlew --offline --no-daemon lintStandardDebug lintFossDebug assembleFossDebug assembleStandardDebug assembleDevDebug assembleStandardDebugAndroidTest assembleDevDebugAndroidTest` (signed with `signing/test.jks`): **BUILD SUCCESSFUL**
  - `lintStandardDebug`: **0 errors**, **102 warnings**, **1 hint** (103 total)
  - `lintFossDebug`: **0 errors**, **91 warnings**, **0 hints** (91 total)
  - Key warnings retained intentionally / noted: `ApplySharedPref` (12 — synchronous `.commit()` ordering required for Zero History, watch, and cron durability), `DataExtractionRules` (1 — `allowBackup="false"` is set; explicit Android 12+ XML rules recommended), `MutableCollectionMutableState` (1 — `AgentScreenKt.kt:1261`), `ClickableViewAccessibility` (3), `DiscouragedApi` (2), `UseKtx` (27), `SetTextI18n` (24), `ObsoleteSdkInt` (11), `GradleDependency` (8/1).
- Isolated `dev` flavor instrumentation (`in.devos.browser.dev.test` on `emulator-5554`, Android 34 ARM64, WebView `113.0.5672.136`, via `adb install -r -t` + `am instrument`): **`OK (43 tests)` in 26.18s**:
  - `AccessibilityAndActionsTest` (3 tests)
  - `DownloadLibrarySecurityTest` (10 tests)
  - `PageWatchJobSchedulerTest` (8 tests)
  - `PinnedHttpsIntegrationTest` (3 tests)
  - `PrivateModeSettingsTest` (5 tests)
  - `WebViewNavigationAndClickTest` (7 tests; WebView `113.0.5672.136` deterministically emits `[progress:10, start:<url>, progress:100, progress:100, finish:<url>]` on `wv.reload()`, truthfully yielding `PARTIAL_UNVERIFIED` with `ambiguous` / `retryable = false`)
  - `WorkflowApprovalDbTest` (1 test)
  - `ZeroHistoryPrivacyTest` (4 tests)
  - `ai.ModelDownloadIntegrityTest` (2 tests)
- `connectedStandardDebugAndroidTest` / `connectedDevDebugAndroidTest` Gradle UTP tasks: **blocked offline** (`com.android.tools.utp:android-test-plugin-host-additional-test-output:31.13.2` not cached); equivalent runner executed directly via `am instrument`.
- Note: Android `DevOS` AVD is API 34 (`default`), whereas `.github/workflows/ci.yml` targets API 35 (`google_apis`, animations disabled). `build/reports/androidTests/connected/debug/flavors/dev/index.html` is a stale pre-fix UTP report (`20/21`) and was not regenerated offline. See [BUILD.md](BUILD.md) for signing details.
