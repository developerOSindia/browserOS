# browserOS — Multi-Agent Operating Guide

This directory holds the persistent multi-agent orchestration state for `browserOS` (`in.devos.browser`, Android 10+).

## Roles
- **Orchestrator**: Coordinates waves, file ownership, integration, builds, and release gates.
- **Agent 01 — Browser**: Core WebView, tabs, profiles, workspaces, reader mode, engine abstraction.
- **Agent 02 — UI/UX & Branding**: developerOS design system, themes, Home, Menu, Onboarding, visual QA.
- **Agent 03 — Privacy & Ad Blocking**: HaGeZi, filter subscriptions, rollback, popup/redirect protection.
- **Agent 04 — Native AI Runtime**: `NativeInferenceRuntime`, benchmarks, GGUF lifecycle, NDK boundary.
- **Agent 05 — Autonomous AI Agent**: `AgentController`, planning, prompt-injection defense, `AgentInbox`.
- **Agent 06 — Automation**: Declarative `WorkflowEngine`, Android `JobScheduler`, templates.
- **Agent 07 — Extensions**: Declarative v1 runtime, built-ins, `browserOS Hub`, SDK.
- **Agent 08 — MCP & Integration**: Streamable HTTP MCP, SSRF guard, tool registry, skills.
- **Agent 09 — Media & Downloads**: Media3 player, PiP, HLS/DASH, resumable downloads.
- **Agent 10 — Files & Knowledge**: My Files, `DocumentExtractor`, `LocalRagEngine`, SQLite FTS4.
- **Agent 11 — Connectivity**: `DropProtocol` (LocalSend-style), `WebDavSyncPlan`, `DeviceMeshRegistry`.
- **Agent 12 — Performance**: APK size, RAM budgets, tab hibernation, Eco/Balanced/Turbo.
- **Agent 13 — Independent Security**: Read-only security audit & sign-off before integration.
- **Agent 14 — QA & Testing**: JVM suite (`sh test.sh`), emulator checks, regression verification.
- **Agent 15 — DevOps & Release**: Gradle flavors, versioning, CI, checksums, SBOM, git hygiene.
- **Agent 16 — Documentation & SDK**: User/dev docs, changelog, roadmap, compatibility matrices.
- **Agent 17 — Monetization & Product**: Free-first policy, voluntary Support screen, zero ad SDKs.
- **Agent 18 — Integration & Review**: Merge order, conflict resolution, final verification.

## Rules
- Never fabricate parallel execution, live API calls, native benchmarks, or unexecuted tests.
- Never push to GitHub, modify signing keys, or migrate the production WebView engine without owner approval.
- Keep `applicationId 'in.devos.browser'` intact.
