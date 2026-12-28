# Changelog

## 1.0.0-alpha.1
- Integrated **plug-and-play in-process `llama.cpp`** (`io.github.ljcamargo:llamacpp-kotlin:0.5.3`, Apache-2.0, ARM64) via `EmbeddedLlamaRuntime.java` — download a `.gguf` in background and tap **`▶ Use Model`** to chat offline immediately (zero Termux, zero server, zero shell commands). Verified live with `Qwen2.5 0.5B Instruct (Q4_K_M)` replying `"Hello! It's nice to meet you!"` on the ARM64 emulator in `0.76s`.
- Redesigned Home, Main Menu, Local AI Models, and AI Chat with **spatial 3D glass UI** (`SpatialEffects.java`: deep obsidian ambient radial glow orbs, translucent specular glass cards, GPU-accelerated 3D touch-tilt micro-interactions).
- Added **Comet-style 3-mode Omnibar** (`Search` | `✦ Ask AI` | `Agent • BETA`), **`Summarize / Ask AI`**, and **`Chat With Open Tabs`**.
- Added **Brave/UC-style browser features**: **`Data Saver (No Images)`** (with 1-tap Home toggle), **`Dark Web Mode`** 1-tap CSS toggle, **`Text Size / Zoom`** (`85%–150%`), **`Share Clean Link`**, and inline **3dp page-load progress bar**.
- Added honest **`LIVE` / `BETA` / `ALPHA`** pill badges in `FeatureRegistry` and the Main Menu.
- Consolidated the working tree under browserOS, pinned Gradle 8.13 with the wrapper, and moved local signing and APK storage outside disposable build output.
- Fixed lint errors for the loopback network configuration and the existing Media3 API opt-in.
- Added `McpClient` DNS-rebinding TOCTOU pinning (`PinnedHostSocketFactory`), `PrivateBrowser` cookie/storage/profile wipe + startup sweep, private-mode `IME_FLAG_NO_PERSONALIZED_LEARNING` & `DownloadManager` block, defensive `Policy.secure()` in `Browser.open()`, and substring secret filtering in `ExtensionMessageBus`.
- Added persisted Custom Blocked Domains manager inside `PrivacyShieldScreen` (synced with `Policy`).
- Wired `WorkflowStudioScreen` `Run Now` to post live traced results into `AgentInboxScreen`.
- Tuned redirect-loop guard to exclude common auth/payment paths (`/oauth`, `/login`, `/signin`, `/sso`, `/auth`, `/checkout`, `/pay`).
- Resolved version consistency (`versionCode 10`, `versionName '1.0.0-alpha.1'`, `CURRENT_BROWSER_VERSION = "1.0.0"`).
- Added `.agents/` multi-agent orchestrator state (`MASTER_PLAN.md`, `TASK_BOARD.md`, `DEPENDENCY_GRAPH.md`, `DECISIONS.md`, `BLOCKERS.md`, `HANDOFFS.md`, `EXECUTION_STATE.json`) and `docs/audits/` (`FEATURE_MATRIX.md`, `DEPENDENCY_INVENTORY.md`).
- Added v1.0–v2.0 pure-Java engines tested by `tests/PlatformSuiteTest.java`:
  - `FilterSubscriptionManager` (validation, SHA-256 integrity, atomic replace, rollback, per-site protection profiles)
  - `NativeInferenceRuntime` + honest `UnavailableEmbeddedRuntime` + `InferenceBenchmark` (NDK boundary)
  - `DocumentExtractor` (HTML/TXT/MD/CSV/JSON) + `LocalRagEngine` (BM25 lexical retrieval with citations)
  - `WorkflowEngine` (declarative triggers, bounded retries, dry-run, approval gates, script rejection) + `WorkflowStudioScreen`
  - `AgentInbox` + `AgentInboxScreen` (search, unread count, mark read, archive)
  - `CatalogVerifier` (HTTPS + SHA-256 Hub catalog verification)
  - `DropProtocol` (approval gate, traversal-safe filenames, SHA-256, pairing PIN), `WebDavSyncPlan` (conflict detection, secret exclusion), `DeviceMeshRegistry` (trust revocation) + `ConnectivityScreen`
  - `BrowserEngine`, `BrowserProfile` (honest WebView cookie-isolation disclosure), `WorkspaceManager` (Markdown export)
- Wired `Automation Studio`, `Agent Inbox`, and `Devices, Sync & Profiles` into `FeatureRegistry`, `AiHubScreen`, and `Browser.runFeature()`.
- Added `Tools` chip (`Developer Tools`) to `HubScreen`.
- Added centralized `FeatureRegistry` driving the searchable Main Menu (only working features listed).
- Added `McpScreen` (remote HTTPS MCP server manager with Keystore-encrypted tokens and live `tools/list` discovery).
- Added Picture-in-Picture (PiP) mode to Media3 `Player` + `Browser.onPictureInPictureModeChanged` + `onPause` guard.
- Added redirect-loop burst protection in `Browser.java` and custom user block rules (`addUserBlockDomain`/`removeUserBlockDomain`) in `Policy.java`.
- Rebranded remaining user-facing `DevOS` strings (`Ask browserOS`, `browserOS Agent Studio`, `browserOS-` PDF export).
- Added `THIRD_PARTY_LICENSES.md`, `TESTING.md`, and `ROADMAP.md`.

## 1.0.0-alpha (Extensions & browserOS Hub)
- Added complete declarative v1 Extensions subsystem (`api`, `sandbox`, `permissions`, `compatibility`, `storage`, `installer`, `updater`, `registry`, `runtime`) with pure-Java `SimpleJson` parser and comprehensive JVM security tests (`tests/ExtensionTest.java`).
- Added 6 working built-in extensions (`Dark Mode`, `Reader Focus`, `Privacy Shield`, `URL Cleaner`, `Web Clipper`, `Developer Tools`) plus manifest files under `extensions/built-in/`.
- Added `ExtensionsScreen` (search, toggles, permission review, ZIP import with approval gate, audit log, API compatibility matrix) and `HubScreen` (`browserOS Hub`).
- Added `marketplace/catalog/catalog.json`, `marketplace/schemas/extension-manifest.schema.json`, `sdk/examples/minimal-dark-theme/`, `scripts/validate-extension`, `scripts/package-extension`, and `docs/extension-*.md`, `docs/compatibility-matrix.md`, `docs/browser-engine-evaluation.md`.
- Added UC-style popup/popunder/redirect blocker, `OnboardingScreen`, `PrivacyShieldScreen`, `HelpCenterScreen`, `LocalModelManager`, and `LocalModelsScreen`.

## 0.9.0 (browserOS rebrand)
- Rebranded **DevOS Browser** → **browserOS** (by developerOS), preserving `applicationId 'in.devos.browser'`.
- Added SVG master branding assets under `branding/` and Android adaptive icons (`@mipmap/ic_launcher`).
- Updated Design System tokens (`#000000`, `#1B1B1B`, `#FF3030`, `#FF914D`, `#FFFFFF`, `#00CBE5`).
- Added **browserOS Search**, **browserOS Spaces** (logical), **browserOS Pulse**, **browserOS Lab**, **Agent Studio**, **Resource Manager**, **DevOsServerGuard**, **Developer Tools**, **ModelCatalog**, **SkillRegistry** (11 skills), **McpClient** (Streamable HTTP), **SmartModelRouter**, **DeviceCapabilityManager**, **KeyStoreVault**, and **SQLite FTS4 Knowledge Library**.
- Added `foss`, `standard`, `pro`, and `dev` Gradle flavors (100% free, zero ad SDKs).
- Added `.github/workflows/android-ci.yml`, `.editorconfig`, `.gitattributes`, and updated `.gitignore`.
- Upgraded Media3 video player with buffering spinner, buffered progress, live seek, system volume, pinch-to-zoom, hold-to-2×, accumulating double-tap, lock, CC/audio track picker, sorted quality picker, retry overlay, and resume position.

## 0.7.0
- Persistent download library with concurrent transfers, HLS segment checkpointing, and offline playback.
