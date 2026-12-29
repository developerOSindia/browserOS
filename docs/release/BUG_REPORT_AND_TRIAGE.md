# Bug Report & Triage Process

`browserOS` collects **zero covert telemetry** and requires **no mandatory accounts**. Bug reports are strictly user-consented: only information a user explicitly chooses to copy or submit is shared.

See also: [SECURITY.md](../../SECURITY.md), [GOVERNANCE.md](../../GOVERNANCE.md), and [RELEASE_PROCESS.md](RELEASE_PROCESS.md).

## 1. User-Consented Bug Report Template

Before sharing any report, review and redact personal URLs, browsing content, API keys, passwords, emails, or tokens. Even though `AgentAuditLog` redacts common secret patterns, always inspect pasted excerpts manually.

```markdown
### Summary
<One-sentence description of the problem>

### Environment (share only what you are comfortable sharing)
- App version / versionCode: (e.g., `1.0.0-alpha.1` / `11`)
- Flavor: (`foss` | `standard` | `pro` | `dev`)
- Android version & ABI: (e.g., Android 15, `arm64-v8a`)
- Android System WebView version: (optional)
- Mode: (Regular | Private | Zero History ON/OFF)
- AI provider / model: (Offline Tools | local GGUF model ID | BYO provider name — DO NOT include API keys)

### Steps to Reproduce
1.
2.
3.

### Expected Behavior
<What should have happened>

### Actual Behavior
<What actually happened>

### Optional Redacted Audit Excerpt
<Paste only the minimum lines needed from AgentAuditLog, manually redacted>
```

## 2. Maintainer Triage Workflow

Route incoming reports into one of four tracks:

| Track | Examples | Triage Steps |
| --- | --- | --- |
| **Agent failures** | Wrong tool call, false `SUCCESS` on navigation, approval-gate bypass or stuck prompt, bad handoff provenance | Classify severity; check `NavigationTracker`, `PermissionGateway`, `WorkflowEngine`, or `AgentController`; add a pure-Java regression test under `tests/` if reproducible without Android. |
| **Security reports** | SSRF, DNS-rebinding bypass, private-mode leakage, Zero History resurrection, secret leakage, download integrity flaw | **Handle privately per [SECURITY.md](../../SECURITY.md).** Never request public PoCs for unpatched vulnerabilities. Reproduce minimally, confirm affected scope, ship fix + regression test, document honest limits. |
| **Accessibility reports** | Missing TalkBack labels, insufficient contrast, undersized touch targets, font-scaling clipping, focus traps | Record device/TalkBack/font-scale settings; reproduce on affected Compose/XML screen; verify touch targets and semantics before closing. |
| **Model / provider regressions** | GGUF download failure, SHA-256/size mismatch, native `librnllama*.so` crash, BYO cloud API error, loopback server failure | Confirm exact model ID or provider name (never request keys); verify upstream LFS metadata in `LocalModelManager`/`ModelCatalog`; check `ModelDownloadVerifier` and `PinnedHttpsClient` behavior. |

## 3. Evaluation Trigger Matrix

Run the corresponding checks whenever changes touch these areas:

| Change Area | Required Checks |
| --- | --- |
| Models (`LocalModelManager`, `ModelCatalog`, `ModelDownloadVerifier`, `llamacpp-kotlin`) | `sh test.sh`, `sh scripts/run-evals`, `assembleFossDebug` |
| Agent tools, permissions, approvals, or handoffs | `sh test.sh`, `sh scripts/run-evals`, `lintStandardDebug lintFossDebug` |
| WebView integration, `NavigationTracker`, SSL, or cookies | `sh test.sh`, `sh scripts/run-evals`, `lintStandardDebug lintFossDebug`, instrumentation tests if UI/WebView callbacks changed |
| AI / MCP provider adapters (`AiProvider`, `McpClient`, `PinnedHttpsClient`) | `sh test.sh`, `sh scripts/run-evals`, `python3 scripts/check-repository` |
| Built-in extensions or SDK examples | `python3 scripts/validate-extension <dir>`, `sh test.sh` |
| Dependencies, assets, or signing/build config | `python3 scripts/check-repository`, update [DEPENDENCY_INVENTORY.md](../audits/DEPENDENCY_INVENTORY.md) & [THIRD_PARTY_LICENSES.md](../../THIRD_PARTY_LICENSES.md), full release verification per [RELEASE_PROCESS.md](RELEASE_PROCESS.md) |

## 4. Honest Unresolved-Issues Tracking Checklist

Track these known open items explicitly in release notes and triage until resolved:

- [ ] **WebView DNS-rebinding pinning**: Android System WebView does not expose a socket-factory hook; only URL/DNS pre-checks and redirect/scope checks are enforced.
- [ ] **`smollm2-360m` download verification**: `SmolLM2 360M Q4_K_M` remains unverified opt-in because upstream only publishes `q8_0`.
- [ ] **GPLv3 `assets/light.txt` legal review**: Confirm distribution obligations for bundling the static HaGeZi Multi LIGHT snapshot.
- [ ] **Prebuilt `librnllama*.so` provenance**: Prebuilt ARM64 native binaries from `llamacpp-kotlin:0.5.3` are not built from source in CI.
- [x] **Evaluation harness script**: `scripts/run-evals` runs the deterministic pure-Java `ResearchEvaluationTest` suite (`10/10` local fixture scenarios); human-rubric claim-support grading and physical-device metrics remain open.
- [x] **`CatalogVerifier` & `DevOsServerGuard` tightening**: `CatalogVerifier.validateEntry` now enforces `PrivacyEngine.isPublicHttpsUrl`, `DevOsServerGuard.isClientAllowed` uses `InetAddress.isLoopbackAddress()`, and both are covered in `TrustBoundaryRegressionTest`.
- [ ] **GitHub Actions SHA-pinning**: Pin third-party actions in `.github/workflows/ci.yml` to immutable commit SHAs.
