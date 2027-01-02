# Rachana Roadmap (formerly browserOS)

- **1.0.0-alpha.1 (Current, `versionCode 11`)**:
  - Plug-and-play ARM64 in-process `llama.cpp` inference (`llamacpp-kotlin:0.5.3`) with 14 cataloged GGUF models.
  - Reusable pure-Java agent runtime (`AgentTaskState`, `ToolResult`, `ApprovalRequest` revalidation, `PageObservation` ref binding, universal untrusted-data policy, secret-redacted `AgentAuditLog`, prompt cancellation).
  - Event-driven WebView navigation waits with agent redirect blocking and DNS checks.
  - Persistent SQLite-backed `AgentInbox` & `pending_approvals`, `CronBotScheduler` safe read-only HTTPS checks, and permissioned live `WorkflowEngine` execution.
  - Scam Link Gate, Family / Simple Mode, `MediaSession` background audio, PiP, Video Sniffer, declarative v1 extensions + 6 built-ins + `browserOS Hub`, Light/Dark/AMOLED themes, English/Hindi UI.
  - Accessible browsing suite: `ReadAloudController` (TTS with sentence highlighting), contextual Page Actions with external provider consent gate, Form Field Guide, caption-gated Video Summary, Accessibility & Comfort settings, Collections/Compare/Checklists, and consent-gated Page Watch.
- **Next**:
  - Add Android `androidTest` instrumentation fixtures running against local HTTPS mock servers.
  - Expand `PageObserverExtension` with opt-in accessibility/visual observation for canvas/PDF/iframe pages.
  - Signed remote GitHub extension & filter catalog updates with verified signatures.
  - Live `browserOS Drop` LAN sockets and optional encrypted WebDAV sync (excluding secrets/private history).
  - Optional offline voice AI (`whisper.cpp` / `sherpa-onnx`) and `libzim` / Kiwix archives.
