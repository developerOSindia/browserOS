# Testing Guide — Rachana (formerly browserOS)

**Rachana** *(formerly **browserOS**)* by **developerOS** (Android `applicationId 'in.devos.rachana'`, macOS `desktop/build/Rachana.app`, internal Java/Kotlin source package `in.devos.browser`).

## Pure-Java Unit & Regression Tests (`common/` + `tests/`)
Run without an emulator or Android SDK (requires JDK 17):
```sh
sh test.sh
```
Covers **18 suites** compiled directly from `common/src/in/devos/browser/` and `tests/`:
- `PolicyTest`: domain/subdomain boundary matching, popunder/redirect networks, custom user block rules, HTTPS upgrade & URL rejection.
- `MediaTest`: HLS variant selection, TS assembly, rejection of unsupported/encrypted playlists.
- `AgentPrivacyTest`: tracking parameter stripping, SSRF guard, search templates, `PermissionGateway`, `AgentController` end-to-end research & approval denial, cancellation, `SmartModelRouter`, `SkillRegistry`, `AgentStudio`, `ResourceManager`, `DevOsServerGuard`, `AgentActionParser`.
- `ExtensionTest`: manifest v1 validation, match patterns, CSS sanitizer, deny-by-default permissions, private-mode block, isolated storage, message bus secret filtering, ZIP traversal/script blocking, update escalation gate, rollback, WebExtensions compatibility matrix, Agent tool bridge.
- `PlatformSuiteTest`: filter subscriptions & rollback, `NativeInferenceRuntime`, `DocumentExtractor` + `LocalRagEngine`, `WorkflowEngine`, `AgentInbox`, `CatalogVerifier`, `DropProtocol`, `WebDavSyncPlan`, `DeviceMeshRegistry`, `BrowserProfile`, `WorkspaceManager`, SSRF/CSS security regressions.
- `SecurityAuditRegressionTest`: `AgentMemory` delimiter hardening, `RESEARCH` taint guard, `Hls` DNS IP pinning & streaming buffer, `McpClient` CR/LF bearer check & host pinning, `FilterSubscriptionManager` + `Policy` integration.
- `LinkSafetyTest`: on-device Green/Amber/Red scam link checker and message extraction.
- `AgentPageGuardTest`: CAPTCHA, login, and error page detection plus page fingerprinting (used for login/CAPTCHA pause-resume).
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
- `ModelDownloadVerifierTest`: SHA-256 validation & digest computation, **14/14** `LocalModelManager.CATALOG` + **7/7** `ModelCatalog.MODELS` source pin checks (incl. `SmolLM2 360M Q8_0`), HTTP 404 unavailable artifact preservation, rollback safety when sidecar writes fail, honest `UNVERIFIED_NO_METADATA` refusal/opt-in (never overwriting verified targets), `USER_IMPORTED` labeling, mismatched SHA-256 & invalid metadata target preservation, hop-by-hop pinned redirects (disconnecting intermediates, blocking `http://`/private/CGNAT/CR-LF/>5 hops/DNS rebinding/mixed IPs), strict `Content-Range` / strong `ETag` / `Last-Modified` / `200`-on-Range / `412` / `416` resume checks, truncation/oversize rejection, and interrupt/resume completion.
- `TrustBoundaryRegressionTest`: 20 adversarial scenarios (181 assertions) covering prompt injection (page/search/MCP), empty/invalid/hard domain locks, stale approvals, SSRF/redirects, bot memory/Zero History isolation, `OUTCOME_UNKNOWN`, model/extension provenance, and secret redaction.
- `AgentEvalSuiteTest`: 7 controlled evaluation scenarios covering 3-source read-only research (`COMPLETED`, 3 distinct hosts, 8 steps), insufficient (<3) & conflicting evidence disclosure, prompt-injection taint gating, A → B → C multi-hop handoffs + `DISJOINT_DOMAIN_SENTINEL` + stale approval + rejected-action anti-loop cap (`rejectLoopCap=2`), ambiguous click `OUTCOME_UNKNOWN` (zero retries), step-limit/cancellation/timeout, and `PageObserverExtension` binding preservation.
- `SitePermissionPolicyTest`: origin normalization/scheme rejection, WebView resource-to-permission mapping, private-mode rule isolation, persistence/revocation round-trip, and stale-request guards.
- `BookmarkStoreTest`: nested folder normalization & depth caps, Netscape HTML entity/import safety & round-trip export, >512 KB JSON backup round-trip, symmetric `MAX_BOOKMARKS` / `MAX_JSON_CHARS` / 3-byte Devanagari UTF-8 `MAX_FILE_BYTES` cap enforcement, `\uXXXX` validation, and overflow-safe JSON integer parsing.
- `PlaybackAndDownloadTest`: `PlaybackPrefs` seek-step/speed clamping, SRT/VTT parsing & timestamp delay shifting, and `DownloadQueuePolicy` category classification, safe filenames, duplicate detection, ETA formatting, and storage headroom policy.

## Extension Manifest & Repository Checks
```sh
for d in extensions/built-in/* sdk/examples/*; do
  [ -f "$d/manifest.json" ] && python3 scripts/validate-extension "$d"
done
python3 scripts/check-repository
```

## Desktop Core IPC & Shell Checks (`desktop/`)
```sh
# Pure-Java desktop core IPC & persistence suite
sh desktop/common/test-core.sh

# macOS app bundle build + code signature verification
sh desktop/build-macos.sh
codesign --verify --deep --strict desktop/build/Rachana.app

# Linux shell static checks (CI job: desktop-common-and-linux; native GTK3/WebKit2GTK runtime awaits Linux host)
python3 -m py_compile desktop/linux/core_bridge.py desktop/linux/browseros_linux.py
bash -n desktop/linux/build-linux.sh
```
On Windows (CI job `desktop-windows` or native Windows hosts; authored on macOS, not yet compiled or runtime-tested on a native Windows host):
```bat
desktop\windows\build-windows-core.bat
dotnet build desktop/windows/BrowserOS.Windows.csproj -c Release
```
- `desktop/common/test-core.sh` exercises `stdin`/`stdout` JSON-lines IPC and disk-persistence flows against `desktop/build/browseros-core.jar` (`ping`, `check_url`, `strip_think`, `bookmarks_add/export_bookmarks_html/bookmarks_import_html/bookmarks_remove`, `bookmarks_toggle_favorite`, `bookmarks_export_json/bookmarks_import_json`, `history_add/history_list`, `history_clear`, `download_info`, `download_progress`, `search_offline`, `site_perm_set/list/revoke`, `site_perm_reset_all`, `extension_validate_manifest`, `drop_pairing_pin/drop_sanitize_file`, `sync_plan_bookmarks`, `research_brief`, and `persistence_reload`).
- **Wave 6 integration targets (pending integrated matrix verification after all Wave 6 tracks finish)**: Desktop Local MCP Server (`127.0.0.1` + `DevOsServerGuard` bearer-token auth, structured safe tools only), Chromium/Chrome/Brave/Arc Bookmark JSON importer (`bookmarks_import_chromium`), WebView Console Error capture, and Agent tab workspace & login/CAPTCHA pause-resume flows.

## Android Build, Lint & Instrumentation Tests (`android/androidTest/`)
```sh
export ANDROID_HOME=/path/to/android-sdk
BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon lintStandardDebug lintFossDebug assembleFossDebug assembleStandardDebug assembleStandardDebugAndroidTest
# On an ARM64 Android 10+ device or emulator (matching ndk.abiFilters 'arm64-v8a'):
BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon connectedStandardDebugAndroidTest
```
Configured instrumentation suites in `android/androidTest/in/devos/browser/` (**14 suites / 69 `@Test` cases**):
- `AccessibilityAndActionsTest` (3 tests: clamped `WebView` text zoom, `ReadAloudController` init honesty, `PageActionHelper` sentence splitting)
- `AgentResearchEvalTest` (3 tests: WebView observation extraction for tables/limitations, 3-source research workflow & Zero History respect, blocker & observation binding pause enforcement)
- `BrowserRuntimeAndUiRegressionTest` (6 tests: `SRC_IMAGE_ANCHOR_TYPE` link resolution & guest menu isolation, WebView permission cancel/stale/concurrency, `onRenderProcessGone` recovery & `onTrimMemory`, `DevOsDb` large JSON/HTML bookmark round-trip, `Player` speed & async external SRT delay, address-bar swipe & toolbar order toggles)
- `BrowserSpacesAndCookiesTest` (6 tests: localized EN/HI `spaceLabel`, deterministic `spaceColorFor` & case-insensitive `tabGroupColor` matching, WCAG adaptive text contrast in Light/Dark modes, origin-scoped `expireVisibleCookiesForOrigin` guards, guest-mode Spaces isolation across `Browser.select`, and recently-closed tab eligibility/guest/Zero-History exclusion)
- `BrowserUpgradeRegressionTest` (4 tests: `DevOsDb` v4-to-v5 migration & bookmark ops, history time-range delete & prune, `FeatureRegistry` terminology & live workflow honesty, `SitePermissionPolicy` round-trip & isolation)
- `DownloadLibrarySecurityTest` (11 tests: `DownloadLibrary` single-resolution DNS pinning, private/CGNAT/IPv6-mapped/mixed-DNS rejection, redirect validation & disconnects, loopback peer mismatch, Range/`If-Range`/ETag/`Last-Modified`/200/206 handling, pause/resume & failed TLS safety)
- `HistoryGroupingTest` (2 tests: deterministic `historyBucketAt` across year-end `2026-12-31` → `2027-01-01` and leap-year `2024-02-29` → `2024-03-01` boundaries)
- `PageWatchJobSchedulerTest` (11 tests: `JobScheduler` isolated watch/cron ranges, 6-thread `"Aa"`/`"BB"` hash-collision test, `clearAllWatches` vs concurrent add/enable/disable/Zero History, slot-reuse cancellation guard, cron Zero History pause race)
- `PinnedHttpsIntegrationTest` (3 tests: Android Conscrypt/`SSLSocketFactory` layered-socket peer check, private/unpinned fail-closed, strict `HostnameVerifier`)
- `PrivateModeSettingsTest` (5 tests: `SettingsScreenKt`, `PrivacyShieldScreenKt`, `ComposeHostActivity`, `PrivateBrowser`, and `FeatureRegistry` isolation preventing guest actions from changing global Zero History, wiping regular data, or opening regular-only Inbox/Workflows/Knowledge/History routes)
- `WebViewNavigationAndClickTest` (7 tests: real `WebView.evaluateJavascript` double-encoded JSON & stale observation rejection + `NavigationTracker` race ordering)
- `WorkflowApprovalDbTest` (1 test: `DevOsDb` v4 atomic claim, duplicate rejection, atomic `finalizeAttemptAndSaveNext`, and interrupted/`outcome_unknown` recovery)
- `ZeroHistoryPrivacyTest` (4 tests: paused-writer-vs-toggle SQLite race, manual `wipeAllHistoryNow` & rapid ON→OFF `AgentInbox` persistence race, deadlock freedom, and simulated restart)
- `ai.ModelDownloadIntegrityTest` (3 tests: `LocalModelManager` & `ModelCatalog` pinned HF SHA-256 consistency, honest unverified state, verified download promotion, corrupt local import rejection over verified targets, `USER_IMPORTED` labeling, `ModelDownloadService` honest status mapping)

## Verified Baseline Snapshot (Pre-Wave-6 Integration)

**Android & Shared Core (`common/` + `android/`, verified prior to Wave 6 on Corretto JDK 17 + Android SDK + ARM64 Emulator `DevOS`, API 34, WebView `113.0.5672.136`)**:
- `sh test.sh`: **18/18 pure-Java suites passed**.
- `sh scripts/run-evals`: **10/10 controlled research evaluation scenarios passed** (`25` steps, `27` simulated deterministic stub planner calls, structural citation check `3/3`, wrote `build/reports/research-eval-report.json`). Thresholds are **proposed project targets**, not proven product performance; claim-support human rubric (`docs/evals/RESEARCH_EVAL_RUBRIC.md`) and physical-device metrics remain unmeasured.
- Extension validation (`scripts/validate-extension`): **7/7 manifests passed** (6 built-in extensions + SDK example).
- `python3 scripts/check-repository`: **passed**.
- Gradle offline build & lint (`--offline --no-daemon`, signed with `signing/test.jks`): `lintStandardDebug` (**0 errors, 98 warnings**), `lintFossDebug` (**0 errors, 95 warnings**), `assembleFossDebug`, `assembleStandardDebug`, `assembleDevDebug`, `assembleDevDebugAndroidTest`, `assembleFossRelease`, `assembleStandardRelease` (**BUILD SUCCESSFUL**).
  - Key lint warnings retained intentionally / noted: `ApplySharedPref` (synchronous `.commit()` ordering required for Zero History, watch, and cron durability), `DataExtractionRules`, `ClickableViewAccessibility`, `DiscouragedApi`, `UseKtx`, `SetTextI18n`, `ObsoleteSdkInt`, `GradleDependency`.
- Isolated `dev` flavor instrumentation (under pre-rename `in.devos.browser.dev.test` on `emulator-5554`, API 34 ARM64 via `adb install -r -t` + `am instrument`): **69/69** passed in a single combined run (`41.075s`) across all **14 suites** (incl. `BrowserSpacesAndCookiesTest` 6/6 and 3/3 repeats on `BrowserRuntimeAndUiRegressionTest` 6/6). Post-rebrand instrumentation under `in.devos.rachana.dev.test` awaits the integrated Wave 6 test run.
- `connectedStandardDebugAndroidTest` / `connectedDevDebugAndroidTest` Gradle UTP tasks: **not executed offline** (`com.android.tools.utp` plugin artifact not cached); equivalent runner executed directly via `am instrument`.
- Note: Local `DevOS` AVD is API 34 (`default`), whereas `.github/workflows/ci.yml` targets API 35 (`google_apis`, animations disabled). See [BUILD.md](BUILD.md) and [docs/audits/PERFORMANCE_BASELINE.md](docs/audits/PERFORMANCE_BASELINE.md) for signing and measurement details.

**Desktop (`desktop/`, pre-Wave-6 baseline)**:
- `sh desktop/common/test-core.sh`: **18/18** core JSON-lines IPC & persistence tests verified prior to Wave 6.
- `desktop/macos/`: Built & ad-hoc `codesign`-verified on macOS (`sh desktop/build-macos.sh`) prior to the `Rachana.app` rename; full Wave 6 `desktop/build/Rachana.app` build & codesign check awaits integrated verification.
- `desktop/windows/` & `desktop/linux/`: Authored and statically verified (`py_compile`, `bash -n`, core-IPC tested on macOS); ready to build/check in CI (`desktop-windows`, `desktop-common-and-linux`) or on native Windows and Linux hosts.
