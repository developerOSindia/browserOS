# Changelog

## 1.0.0-alpha.1
- Resolved version consistency (`versionCode 10`, `versionName '1.0.0-alpha.1'`, `CURRENT_BROWSER_VERSION = "1.0.0"`).
- Added centralized `FeatureRegistry` driving the searchable Main Menu (only working features listed).
- Added `McpScreen` (remote HTTPS MCP server manager with Keystore-encrypted tokens and live `tools/list` discovery).
- Added Picture-in-Picture (PiP) mode to Media3 `Player` + `Browser.onPictureInPictureModeChanged` + `onPause` guard.
- Added redirect-loop burst protection in `Browser.java` and custom user block rules (`addUserBlockDomain`/`removeUserBlockDomain`) in `Policy.java`.
- Rebranded remaining user-facing `DevOS` strings (`Ask browserOS`, `browserOS Agent Studio`, `browserOS-` PDF export).
- Added `THIRD_PARTY_LICENSES.md`, `TESTING.md`, and `ROADMAP.md`.

## 1.0.0-alpha (Extensions & browserOS Hub)
- Added complete declarative v1 Extensions subsystem (`api`, `sandbox`, `permissions`, `compatibility`, `storage`, `installer`, `updater`, `registry`, `runtime`) with pure-Java `SimpleJson` parser and comprehensive JVM security tests (`tests/ExtensionTest.java`).
- Added 6 working built-in extensions (`Dark Mode`, `Reader Focus`, `Privacy Shield`, `URL Cleaner`, `Web Clipper`, `Developer Tools`) plus manifest files under `extensions/built-in/`.
- Added `ExtensionsScreen` (search, toggles, permission review, ZIP import with approval gate, audit log, API compatibility matrix) and `HubScreen` (`browserOS Hub`).
- Added `marketplace/catalog/catalog.json`, `marketplace/schemas/extension-manifest.schema.json`, `sdk/examples/minimal-dark-theme/`, `scripts/validate-extension`, `scripts/package-extension`, and `docs/extension-*.md`, `docs/compatibility-matrix.md`, `docs/browser-engine-evaluation.md`.
- Added UC-style popup/popunder/redirect blocker, `OnboardingScreen`, `PrivacyShieldScreen`, `HelpCenterScreen`, `LocalModelManager`, and `LocalModelsScreen`.

## 0.9.0 (browserOS rebrand)
- Rebranded **DevOS Browser** → **browserOS** (by developerOS), preserving `applicationId 'in.devos.browser'`.
- Added SVG master branding assets under `branding/` and Android adaptive icons (`@mipmap/ic_launcher`).
- Updated Design System tokens (`#000000`, `#1B1B1B`, `#FF3030`, `#FF914D`, `#FFFFFF`, `#00CBE5`).
- Added **browserOS Search**, **browserOS Spaces** (logical), **browserOS Pulse**, **browserOS Lab**, **Agent Studio**, **Resource Manager**, **DevOsServerGuard**, **Developer Tools**, **ModelCatalog**, **SkillRegistry** (11 skills), **McpClient** (Streamable HTTP), **SmartModelRouter**, **DeviceCapabilityManager**, **KeyStoreVault**, and **SQLite FTS4 Knowledge Library**.
- Added `foss`, `standard`, `pro`, and `dev` Gradle flavors (100% free, zero ad SDKs).
- Added `.github/workflows/android-ci.yml`, `.editorconfig`, `.gitattributes`, and updated `.gitignore`.
- Upgraded Media3 video player with buffering spinner, buffered progress, live seek, system volume, pinch-to-zoom, hold-to-2×, accumulating double-tap, lock, CC/audio track picker, sorted quality picker, retry overlay, and resume position.

## 0.7.0
- Persistent download library with concurrent transfers, HLS segment checkpointing, and offline playback.
