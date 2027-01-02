# Contributing to Rachana (formerly browserOS)

1. Fork the repository and create a branch.
2. Keep pure-Java modules (`Policy`, `Hls`, `privacy/*`, `agent/*` runtime classes, `automation/*`, `knowledge/*`, `connectivity/*`, `engine/*`, `extensions/*`) free of Android imports so `sh test.sh` runs without an Android SDK.
3. Never commit API keys, signing keys, APKs, AABs, or model weights.
4. Run `sh test.sh`, `python3 scripts/check-repository`, and `BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon lintStandardDebug assembleFossDebug assembleStandardDebug`.
5. Validate any modified extension manifests with `python3 scripts/validate-extension <dir>`.
6. Update `IMPLEMENTATION_STATUS.md` and `THIRD_PARTY_LICENSES.md` accurately for changed features or dependencies.

## Governance, Release & Triage References

- [GOVERNANCE.md](GOVERNANCE.md) — roles, PR review & sign-off expectations, decision process, and truthful-claims policy.
- [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) — community standards.
- [SECURITY.md](SECURITY.md) — security model, supported versions, and private vulnerability reporting.
- [docs/release/RELEASE_PROCESS.md](docs/release/RELEASE_PROCESS.md) — clean-checkout toolchain, release checklist, signing, and dependency updates.
- [docs/release/BUG_REPORT_AND_TRIAGE.md](docs/release/BUG_REPORT_AND_TRIAGE.md) — user-consented bug reporting, triage tracks, and evaluation trigger matrix.
- [docs/audits/DEPENDENCY_INVENTORY.md](docs/audits/DEPENDENCY_INVENTORY.md) — resolved Maven coordinates, native artifacts, bundled assets, and open distribution questions.
