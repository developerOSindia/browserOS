# browserOS — Cross-Agent Handoffs

1. **Feature & Architecture Auditor → Integration Orchestrator**:
   - All 29 prior `FeatureRegistry` IDs matched `Browser.runFeature()`.
   - Added missing `Tools` chip in `HubScreen` calling `onOpenDevTools()`.
   - Next high-value backlog items identified: wire `DevOsDb.site_settings.js_override`/`desktop_mode`, migrate bookmarks from `SharedPreferences` to `DevOsDb.bookmarks`, add pin/unpin & tab hibernation UI, native Reader Mode overlay, inline Find-in-Page next/prev controls, and foreground Service for downloads/MediaSession.
2. **Wave 1–6 Core Engines → Integration Orchestrator**:
   - All new engines (`FilterSubscriptionManager`, `NativeInferenceRuntime`, `DocumentExtractor`, `LocalRagEngine`, `WorkflowEngine`, `AgentInbox`, `CatalogVerifier`, `DropProtocol`, `WebDavSyncPlan`, `DeviceMeshRegistry`, `BrowserEngine`, `BrowserProfile`, `WorkspaceManager`) compile on plain JDK and pass `PlatformSuiteTest`.
   - New UI screens (`WorkflowStudioScreen`, `AgentInboxScreen`, `ConnectivityScreen`) wired into `FeatureRegistry`, `AiHubScreen`, and `Browser.runFeature()`.
3. **Native AI Runtime → Release Owner**:
   - Embedded `llama.cpp` / `LiteRT-LM` JNI blocked by missing Android NDK (`BLK-001`). Do not fake token generation; keep `UnavailableEmbeddedRuntime` honest and direct users to Termux `llama-server` / Ollama / LM Studio.
