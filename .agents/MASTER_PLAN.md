# browserOS — Master Orchestrator Plan (v1.0 → v2.0)

Repository: `/Users/kalash/Downloads/uc-broswer/DevOS-Browser`  
Application ID: `in.devos.browser` (preserved)  
Starting checkpoint: `dceee45` (`1.0.0-alpha.1`, `versionCode 10`)  
Execution mode: Role-based multi-agent workflow with parallel read-only audit subagents and sequential conflict-free source integration (single-workspace repo).

## Wave & Release Plan

| Wave | Milestone | Scope |
| --- | --- | --- |
| 0 | Baseline Audit | `.agents/` state, `docs/audits/` baseline reports, security & feature audits |
| 1 | v1.0 Browser & Privacy | Reader mode, Tab hibernation/groups helpers, QR code generator (pure Java / WebView SVG), clean URL copy, Reader/No-image/Data-saver controls, Privacy Engine filter subscription & integrity/rollback manager, Security fixes from audit |
| 2 | v1.1 On-Device Intelligence | `NativeInferenceRuntime` interface + honest `LlamaServerRuntime` / `UnavailableEmbeddedRuntime`, `BenchmarkRunner`, `DocumentExtractor` (TXT/MD/CSV/JSON/HTML), `LocalRagEngine` (TF-IDF/BM25 lexical RAG over FTS/docs), `ConversationStore` (export/search/temp chats), NDK blocker documented |
| 3 | v1.2 Autonomous Browser | `WorkflowEngine` (declarative triggers/conditions/actions/variables/bounded loops/dry-run/history), `AgentInbox` (SQLite/in-memory alerts, approvals, reports, filtering), `BrowserJobScheduler` (Android `JobScheduler` wrapper respecting OS limits), `PromptInjectionGuard` hardening, `WorkflowStudioScreen` + `AgentInboxScreen` |
| 4 | v1.3 Community Ecosystem | `SkillSpec` import/export validator, `CatalogLoader` (real static JSON catalog verification + integrity SHA-256), expanded built-in extensions (JSON Viewer, Offline Archive, Media Toolbox metadata), SDK docs/validators check |
| 5 | v1.4 Connected Devices | `DropProtocol` (LocalSend-compatible discovery/pairing descriptor, explicit approval gate, SHA-256 integrity, transfer queue), `WebDavSyncPlan` (selective backup/restore manifest with conflict detection, never syncs API keys/private data), `DeviceMeshRegistry` (trusted device registry + trust revocation), `ConnectivityScreen` |
| 6 | v2.0 Platform Abstraction | `BrowserEngine` interface + `BrowserProfile` (logical profile metadata & honest WebView cookie-isolation disclosure), `WorkspaceManager` (named tab workspaces, export), updated GeckoView/Chromium feasibility evaluation |
| 7 | Release Verification | `sh test.sh`, Gradle build (`foss`, `standard`, `pro`, `dev` checks), `apksigner verify`, SBOM, SHA-256 checksums, clean git commits, honest final report |
