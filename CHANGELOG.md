# Changelog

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
