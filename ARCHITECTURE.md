# browserOS Architecture

## Packages (`src/in/devos/browser/`)

- `(root)`: `Browser`, `PrivateBrowser`, `Player`, `MediaPlaybackService`, `Hls`, `PairedDownload`, `Transfer`, `DownloadLibrary`, `DownloadsScreen`, `Assistant`, `Offline`, `Policy`
- `storage`: `DevOsDb` (SQLite v5 with `tabs`, `history`, `bookmarks` incl. `favorite`/`sort_order`, `knowledge`, `knowledge_fts` FTS4, `site_settings`, `agent_tasks`, `agent_audit`, `agent_inbox`, `pending_approvals` including `execution_phase`, `outcome_note`, `updated_at`, and `attempt_token`), `ZeroHistoryPolicy`
- `security`: `KeyStoreVault` (AES-256-GCM backed by `AndroidKeyStore`)
- `privacy`: `PrivacyEngine`, `PinnedHttpsClient`, `ZeroHistoryCoordinator`, `FilterSubscriptionManager`, `LinkSafetyChecker`, `SitePermissionPolicy` (pure Java)
- `ai`: `AiProvider`, `EmbeddedLlamaRuntime` (`llamacpp-kotlin` ARM64), `NativeInferenceRuntime`, `LocalModelManager`, `ModelDownloadService`, `ModelDownloadVerifier`, `DeviceCapabilityManager`, `SmartModelRouter`, `ResourceManager`, `DevOsServerGuard`
- `agent`:
  - Pure-Java runtime: `AgentMode`, `AgentTaskState`, `RiskLevel`, `AgentTool`, `ToolRegistry`, `AgentAction`, `AgentActionParser`, `AgentPageGuard`, `ToolResult`, `JsActionOutcome`, `NavigationTracker`, `ApprovalRequest`, `PageObservation`, `PageObserverExtension`, `AgentCancellationToken`, `AgentMemory`, `AgentAuditLog`, `PermissionGateway`, `AgentController`, `SkillRegistry`, `AgentStudio`, `AgentHandoff`, `BotMemoryStore`, `AgentInbox`, `McpClient`
  - Android integrations: `AgentLearningStore`, `BotTeamPrefs`, `CronBotScheduler` (`JobScheduler` + `CronBotBootReceiver`)
- `automation`: `WorkflowEngine` (pure Java: declarative triggers, typed conditions, retries, step-bound approvals)
- `extensions`: Declarative v1 runtime (`api`, `sandbox`, `permissions`, `compatibility`, `storage`, `installer`, `updater`, `registry`, `runtime`)
- `knowledge`, `connectivity`, `engine`: Pure-Java `DocumentExtractor`, `LocalRagEngine`, `DropProtocol`, `WebDavSyncPlan`, `DeviceMeshRegistry`, `BrowserProfile`, `WorkspaceManager`, `BookmarkStore` (bounded single-pass streaming JSON backup independent of `SimpleJson`'s 512 KB extension-manifest cap), `PlaybackPrefs`, `DownloadQueuePolicy`
- `ui`: `Theme`, `AgentScreen` (`Bridge` contract), `AgentInboxScreen` (persistent SQLite-backed inbox wrapper), `FeatureRegistry`, plus Jetpack Compose screens under `ui/compose/` (`AgentRuntime.kt`, `AgentScreenKt.kt`, `WorkflowStudioScreenKt.kt`, `AgentInboxScreenKt.kt`, etc.)

## Key Design Rules

1. **Local-first**: Works fully offline with no account, subscription, or cloud AI key. Heavyweight GGUF model weights stay outside Git and the base APK.
2. **Private isolation**: `PrivateBrowser` runs in `:private` with its own WebView suffix, `FLAG_SECURE`, no history/task/inbox/audit persistence, no Keystore key writes, no background audio, and no downloads.
3. **Thin UI over reusable runtime**: `AgentScreenKt.kt` renders state produced by `AgentTaskRunner` (`AgentRuntime.kt`) and pure-Java `AgentController`, never inventing success or exposing private chain-of-thought.
4. **Deterministic security outside the model**: `PermissionGateway`, `ApprovalRequest` revalidation, DNS checks, and universal untrusted-data handling run independently of model output.
5. **Pure-Java testable core**: `Policy`, `Hls`, `privacy.*`, `agent.*` (excluding Android-specific `AgentLearningStore`/`BotTeamPrefs`/`CronBotScheduler`), `automation.*`, `knowledge.*`, `connectivity.*`, `engine.*`, and `extensions.*` compile and run directly on the JVM via `sh test.sh` (18 suites incl. `TrustBoundaryRegressionTest`, `AgentEvalSuiteTest`, `SitePermissionPolicyTest`, `BookmarkStoreTest`, and `PlaybackAndDownloadTest`) and `sh scripts/run-evals` (`ResearchEvaluationTest`).

See [README.md](README.md), [SECURITY.md](SECURITY.md), [docs/release/FIRST_RELEASE_SCOPE.md](docs/release/FIRST_RELEASE_SCOPE.md), [docs/compatibility-matrix.md](docs/compatibility-matrix.md), and [GOVERNANCE.md](GOVERNANCE.md).
