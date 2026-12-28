# browserOS — Feature Matrix (v1.0 → v2.0 Audit)

Status key: **Verified (JVM / Emulator)** · **Implemented (unverified live)** · **Foundation / Partial** · **Blocked (toolchain / approval)**

| Release | Feature | Code / Evidence | Status |
| --- | --- | --- | --- |
| v1.0 | Core WebView browsing, tabs, HTTPS-only, bookmarks | `Browser.java`, `Policy.java`, `PolicyTest.java` | Verified |
| v1.0 | HaGeZi LIGHT + UC-style popup/popunder/redirect loop guard | `Browser.java`, `Policy.java`, `assets/light.txt` | Verified (JVM & emulator) |
| v1.0 | Filter subscription validation, SHA-256, atomic replace & rollback | `FilterSubscriptionManager.java`, `PlatformSuiteTest.java` | Verified (JVM) |
| v1.0 | Media3 ExoPlayer 1.11.2 (HLS, MP4, gestures, tracks, quality, retry) | `Player.java`, `Hls.java`, `PairedDownload.java` | Verified (emulator playback) |
| v1.0 | Picture-in-Picture (PiP) | `Player.java`, `Browser.java`, `AndroidManifest.xml` | Implemented (PiP transition unverified) |
| v1.0 | Centralized `FeatureRegistry` & searchable Main Menu | `FeatureRegistry.java`, `Browser.java` | Verified (emulator) |
| v1.0 | Onboarding, Privacy Shield, Help Center, Light/Dark/AMOLED | `OnboardingScreen.java`, `PrivacyShieldScreen.java`, `Theme.java` | Verified (emulator) |
| v1.0 | My Files (search, folders, rename, `FileProvider` share) | `DownloadsScreen.java`, `DownloadLibrary.java` | Implemented (full matrix pending) |
| v1.0 | Reader Mode (native overlay), QR scanner, per-site JS UI, tab hibernation | — | Not implemented (CSS `Reader Focus` ext exists) |
| v1.1 | `NativeInferenceRuntime` contract + `UnavailableEmbeddedRuntime` | `NativeInferenceRuntime.java`, `PlatformSuiteTest.java` | Verified (JVM) |
| v1.1 | Guided Qwen/Llama GGUF downloader + Termux `llama-server` setup | `LocalModelManager.java`, `LocalModelsScreen.java` | Verified (emulator UI) |
| v1.1 | Embedded in-process `llama.cpp` / `LiteRT-LM` JNI | Blocked: no Android NDK installed | Blocked (`BLK-001`) |
| v1.1 | `DocumentExtractor` (HTML/TXT/MD/CSV/JSON) & `LocalRagEngine` (BM25) | `knowledge/*.java`, `PlatformSuiteTest.java` | Verified (JVM) |
| v1.1 | Offline voice AI (`whisper.cpp` / `sherpa-onnx`) | Blocked: NDK + acoustic models | Blocked (`BLK-002`) |
| v1.1 | Unified BYOK AI providers + Keystore vault | `AiProvider.java`, `KeyStoreVault.java` | Implemented (unverified live keys) |
| v1.2 | Autonomous `AgentController`, `PermissionGateway`, `AgentStudio` | `agent/*.java`, `AgentPrivacyTest.java` | Verified (JVM) |
| v1.2 | Declarative `WorkflowEngine` + `WorkflowStudioScreen` | `WorkflowEngine.java`, `WorkflowStudioScreen.java` | Verified (JVM) & compiled UI |
| v1.2 | Centralized `AgentInbox` + `AgentInboxScreen` | `AgentInbox.java`, `AgentInboxScreen.java` | Verified (JVM) & compiled UI |
| v1.2 | Background `WorkManager` / `JobScheduler` daemon execution | Platform limits; no WorkManager cached | Not implemented |
| v1.3 | Declarative v1 Extensions + 6 built-ins + `browserOS Hub` | `extensions/**`, `HubScreen.java`, `ExtensionTest.java` | Verified (JVM & emulator) |
| v1.3 | `CatalogVerifier` (HTTPS + SHA-256 static catalog verification) | `CatalogVerifier.java`, `PlatformSuiteTest.java` | Verified (JVM) |
| v1.3 | Streamable HTTP MCP client + `McpScreen` (Keystore tokens, SSRF guard) | `McpClient.java`, `McpScreen.java` | Implemented (unverified live server) |
| v1.4 | `DropProtocol` (approval gate, traversal-safe names, SHA-256, PIN) | `DropProtocol.java`, `PlatformSuiteTest.java` | Verified (JVM) |
| v1.4 | `WebDavSyncPlan` (conflict detection, excludes secrets) | `WebDavSyncPlan.java`, `PlatformSuiteTest.java` | Verified (JVM) |
| v1.4 | `DeviceMeshRegistry` (pair/trust revocation) & `ConnectivityScreen` | `DeviceMeshRegistry.java`, `ConnectivityScreen.java` | Verified (JVM) & compiled UI |
| v1.4 | Optional `libtorrent` / `WireGuard` native modules | Kept out of lightweight core APK | Blocked (`BLK-004`) |
| v2.0 | `BrowserEngine` interface & `BrowserProfile` (honest WebView disclosure) | `engine/BrowserEngine.java`, `BrowserProfile.java` | Verified (JVM) |
| v2.0 | `WorkspaceManager` (named tab workspaces + Markdown export) | `engine/WorkspaceManager.java`, `PlatformSuiteTest.java` | Verified (JVM) |
| v2.0 | GeckoView / Chromium production engine migration | Requires owner approval & size review | Blocked (`BLK-005`) |
