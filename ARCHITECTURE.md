# DevOS Architecture

## Packages (`src/in/devos/browser/`)

- `(root)`: `Browser`, `PrivateBrowser`, `Player`, `Hls`, `PairedDownload`, `Transfer`, `DownloadLibrary`, `DownloadsScreen`, `Assistant`, `Offline`, `Policy`
- `storage`: `DevOsDb` (`SQLiteOpenHelper` with `tabs`, `history`, `bookmarks`, `knowledge`, `knowledge_fts` FTS4, `site_settings`, `agent_tasks`, `agent_audit`)
- `security`: `KeyStoreVault` (AES-256-GCM backed by `AndroidKeyStore`)
- `privacy`: `PrivacyEngine` (pure Java: tracking parameter stripping, SSRF guard, search engine presets)
- `ai`: `AiProvider` (unified client for Offline, Local, Ollama, OpenAI, Gemini, Anthropic, OpenRouter, Groq, Cloudflare, Custom HTTPS)
- `agent`: Pure-Java autonomous browser agent (`AgentMode`, `RiskLevel`, `AgentTool`, `ToolRegistry`, `AgentAction`, `AgentCancellationToken`, `AgentMemory`, `AgentAuditLog`, `PermissionGateway`, `AgentController`)
- `monetization`: `MonetizationManager` (flavor-aware entitlement & consent boundary; zero ad SDKs bundled)
- `ui`: `Theme`, `HistoryScreen`, `KnowledgeScreen`, `SettingsScreen`, `AgentScreen`

## Key Design Rules

1. **Local-first**: Works fully offline with no account, subscription, or cloud AI key.
2. **Private isolation**: `PrivateBrowser` runs in `:private` with its own WebView suffix, `FLAG_SECURE`, no history logging, no tab persistence, no Keystore key writes, and no ads/sponsorships.
3. **Deterministic security outside the LLM**: `PermissionGateway` enforces risk levels, step/time/loop budgets, SSRF checks, and explicit approval callbacks independently of model output.
4. **Pure-Java testable core**: `Policy`, `Hls`, `privacy.*`, and `agent.*` compile and run directly on the JVM via `test.sh`.

The canonical root contains the Android app, resources and assets, extension
SDK, and JVM tests. The pinned Gradle wrapper builds directly from that root.
Local signing and verified artifacts live outside disposable build output.
