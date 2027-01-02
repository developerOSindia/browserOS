# Rachana Governance (formerly browserOS)

This document describes how `browserOS` decisions are made, how pull requests are reviewed, and our standard for truthful engineering claims.

See also: [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), [SECURITY.md](SECURITY.md), [docs/release/RELEASE_PROCESS.md](docs/release/RELEASE_PROCESS.md), and [docs/release/BUG_REPORT_AND_TRIAGE.md](docs/release/BUG_REPORT_AND_TRIAGE.md).

## 1. Roles

- **Contributors**: Anyone submitting issues, bug reports, docs, tests, or pull requests under the [Code of Conduct](CODE_OF_CONDUCT.md).
- **Maintainers**: Repository stewards responsible for reviewing PRs, maintaining CI and release signing, triaging security/accessibility/agent reports, and publishing releases.
- **Security Reviewers**: Maintainers (or designated reviewers) who handle private vulnerability disclosures and changes to security boundaries (`PermissionGateway`, `PinnedHttpsClient`, `ZeroHistoryCoordinator`, `ModelDownloadVerifier`, `KeyStoreVault`, WebView hardening).

## 2. PR Review & Sign-Off Expectations

Every PR targeting `main` should meet the following before merge:

1. **Green CI checks**: `sh test.sh`, extension validation, `python3 scripts/check-repository`, Android lint (`lintStandardDebug`, `lintFossDebug`), and debug builds (`assembleFossDebug`, `assembleStandardDebug`).
2. **Pure-Java boundary preserved**: Modules tested by `sh test.sh` remain free of Android imports.
3. **Security & privacy review**: Required for changes touching permissions, approvals, WebView navigation/SSL, `PinnedHttpsClient`, `ZeroHistoryPolicy` / private-mode isolation, `ModelDownloadVerifier`, or provider adapters.
4. **Docs kept accurate**: Update `IMPLEMENTATION_STATUS.md`, `THIRD_PARTY_LICENSES.md`, `docs/audits/DEPENDENCY_INVENTORY.md`, or `SECURITY.md` whenever behavior, limitations, or dependencies change.
5. **No secrets or build artifacts**: Never commit keystores, API keys, APKs, AABs, or model weights.

## 3. Decision Process

- **Routine fixes, docs, and tests**: Lazy consensus after review and green CI.
- **Architecture, security-boundary, dependency/licensing, and release decisions**: Require explicit maintainer sign-off and written rationale in the PR or release notes.
- **Legal / licensing questions**: Escalate to qualified legal counsel before non-alpha or store distribution; maintainers document engineering facts only.

## 4. Truthful-Claims Policy

All documentation, release notes, UI copy, and PR descriptions must be backed by concrete repository evidence:

- Do **not** claim `browserOS` is **"fully autonomous"**, **"release-ready"**, or **"100% secure"** without verifiable backing evidence and explicit limits.
- Do **not** claim the entire distribution is **"fully open source"** or covered by a single license; state component licenses accurately (`MIT` project source, `Apache-2.0` Maven/native deps, `GPLv3` `assets/light.txt`, `SIL OFL 1.1` font, vendor-supplied Android System WebView, and optional external GGUF models with distinct terms).
- Treat all license inventories and analyses as **documented engineering findings, not legal advice**.
- State known limitations honestly (e.g., WebView DNS-pinning limitation, `smollm2-360m` unverified opt-in, human-rubric and physical-device eval gaps).
