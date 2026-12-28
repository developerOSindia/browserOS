# browserOS — Task Board (v1.0 → v2.0)

| ID | Agent | Milestone | Owned Files | Status | Evidence |
| --- | --- | --- | --- | --- | --- |
| T-001 | Agent 13 (Security) | Wave 0 | Read-only audit | In progress | `invoke_subagent` `3af8e830` |
| T-002 | Agent 01/18 (Audit) | Wave 0 | Read-only audit | Verified | Findings integrated into `docs/audits/FEATURE_MATRIX.md` |
| T-003 | Agent 03 (Privacy) | v1.0 | `privacy/FilterSubscriptionManager.java` | Verified | `PlatformSuiteTest` passed |
| T-004 | Agent 02 (UI) | v1.0 | `ui/HubScreen.java` (`Tools` chip) | Implemented | Wired to `DevToolsScreen` |
| T-005 | Agent 04 (Native AI) | v1.1 | `ai/NativeInferenceRuntime.java` | Verified | Honest NDK boundary (`BLK-001`) |
| T-006 | Agent 10 (Knowledge) | v1.1 | `knowledge/DocumentExtractor.java`, `LocalRagEngine.java` | Verified | `PlatformSuiteTest` passed |
| T-007 | Agent 06 (Automation) | v1.2 | `automation/WorkflowEngine.java`, `ui/WorkflowStudioScreen.java` | Verified (JVM) / Compiled | Dry-run + approval gates |
| T-008 | Agent 05 (Agent) | v1.2 | `agent/AgentInbox.java`, `ui/AgentInboxScreen.java` | Verified (JVM) / Compiled | Search, unread, archive |
| T-009 | Agent 07 (Extensions) | v1.3 | `extensions/updater/CatalogVerifier.java` | Verified | HTTPS + SHA-256 enforced |
| T-010 | Agent 11 (Connectivity) | v1.4 | `connectivity/*.java`, `ui/ConnectivityScreen.java` | Verified (JVM) / Compiled | Drop/WebDAV/Mesh |
| T-011 | Agent 01 (Browser) | v2.0 | `engine/*.java` | Verified (JVM) | Honest WebView disclosure |
| T-012 | Agent 18 (Integration) | v1.0–v2.0 | `FeatureRegistry.java`, `AiHubScreen.java`, `Browser.java` | Testing | `task-636` build running |
| T-013 | Agent 15 (Release) | Release | `build/*.apk`, `build/*.aab`, git commit | Pending | After `task-636` completes |
