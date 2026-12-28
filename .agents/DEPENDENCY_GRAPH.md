# browserOS — Wave Dependency Graph

```text
Wave 0 (Audit & Orchestrator)
  ├── Independent Security Audit (subagent)
  ├── Feature & Architecture Audit (subagent)
  └── .agents/ + docs/audits/ baselines
          │
          ▼
Wave 1 (v1.0 Browser & Privacy)
  ├── FilterSubscriptionManager (atomic replace, SHA-256, rollback)
  ├── TabWorkspace & Hibernation policy
  └── Security hardening fixes from Wave 0 audit
          │
          ▼
Wave 2 (v1.1 On-Device Intelligence)
  ├── NativeInferenceRuntime + UnavailableEmbeddedRuntime + InferenceBenchmark
  ├── DocumentExtractor (TXT/MD/CSV/JSON/HTML)
  └── LocalRagEngine (BM25/TF-IDF local retrieval + citations)
          │
          ▼
Wave 3 (v1.2 Autonomous Browser)
  ├── WorkflowEngine (declarative triggers/conditions/actions/dry-run/bounds)
  ├── AgentInbox (reports, approvals, alerts, filtering)
  ├── PromptInjectionGuard hardening
  └── WorkflowStudioScreen + AgentInboxScreen
          │
          ▼
Wave 4 (v1.3 Ecosystem)
  ├── CatalogVerifier (real SHA-256 catalog manifest verification)
  └── SkillValidator (declarative skill import/export checks)
          │
          ▼
Wave 5 (v1.4 Connected Devices)
  ├── DropProtocol (pairing, approval gate, SHA-256 transfer queue)
  ├── WebDavSyncPlan (selective sync manifest, conflict detection, secret exclusion)
  ├── DeviceMeshRegistry (trusted device list + trust revocation)
  └── ConnectivityScreen
          │
          ▼
Wave 6 (v2.0 Platform Abstraction)
  ├── BrowserEngine interface
  ├── BrowserProfile (logical vs process-level isolation disclosure)
  └── WorkspaceManager (named workspaces + export)
          │
          ▼
Wave 7 (Verification & Release)
  ├── FeatureRegistry + AiHubScreen + Browser wiring
  ├── sh test.sh (all JVM suites)
  ├── Gradle build (foss, standard, pro, dev) + apksigner verify
  ├── SBOM + SHA-256 checksums + clean git commits
  └── Final honest delivery report
```
