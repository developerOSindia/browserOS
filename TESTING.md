# Testing Guide

## Pure-Java Unit Tests
Run without an emulator or Android SDK:
```sh
sh test.sh
```
Covers:
- `PolicyTest`: domain/subdomain boundary matching, popunder/redirect networks, custom user block rules, HTTPS upgrade & URL rejection.
- `MediaTest`: HLS variant selection, TS assembly, rejection of unsupported/encrypted playlists.
- `AgentPrivacyTest`: tracking parameter stripping, SSRF guard, search templates, `PermissionGateway`, `AgentController` end-to-end research & approval denial, cancellation, `SmartModelRouter`, `SkillRegistry`, `AgentStudio`, `ResourceManager`, `DevOsServerGuard`.
- `ExtensionTest`: manifest v1 validation, match patterns, CSS sanitizer, deny-by-default permissions, private-mode block, isolated storage, message bus secret filtering, ZIP traversal/script blocking, update escalation gate, rollback, WebExtensions compatibility matrix, Agent tool bridge.

## Extension Manifest Tooling
```sh
python3 scripts/validate-extension extensions/built-in/dark-mode
python3 scripts/validate-extension sdk/examples/minimal-dark-theme
```

## Android Emulator Verification
Build with `sh build.sh` and install via `adb install -r build/browserOS.apk`.
Verify Home, Onboarding, Privacy Shield, FeatureRegistry Menu search, Extensions (`Dark Mode` live CSS on `https://example.org/`), browserOS Hub, Run AI on Phone (`Qwen`), MCP Manager, Media3 Player (+ PiP), Downloads, and My Files.
