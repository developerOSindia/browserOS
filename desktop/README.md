<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="../branding/browseros-logo-dark.svg?v=r2"/>
    <source media="(prefers-color-scheme: light)" srcset="../branding/browseros-logo-light.svg?v=r2"/>
    <img src="../branding/browseros-logo-dark.svg?v=r2" alt="Rachana logo" width="380"/>
  </picture>
</p>

# Rachana Desktop (macOS, Windows & Linux)

Cross-platform desktop companion to the Android **Rachana** *(formerly **browserOS**)* app (`in.devos.rachana`, by **developerOS**; renamed from `browserOS` to avoid collision with `browseros.com`).

## Architecture

- **`common/` (repo root)**: Shared pure-Java engines (zero Android imports) under [`common/src/in/devos/browser/`](../common/src/in/devos/browser/) + `common/assets/light.txt` (100,899-entry HaGeZi Multi LIGHT filter list).
- **`desktop/common/` (`desktop/build/browseros-core.jar`)**: Cross-platform pure-Java core host (`DesktopCoreMain`) communicating over `stdin`/`stdout` JSON-lines (and Wave 6 optional localhost-only MCP server):
  - `PrivacyEngine`, `Policy` + `DesktopPolicyBridge`, `BookmarkStore`, `DownloadQueuePolicy`, `AgentActionParser.stripThinkTags`, `Offline`, `SitePermissionPolicy`, `AgentStudio`, `PermissionGateway`, `PinnedHttpsClient`, `DevOsServerGuard`, `DropProtocol`, `WebDavSyncPlan`, `ExtensionManifest`/`ExtensionValidator`.
- **`desktop/macos/` (`desktop/build/Rachana.app`)**: Native SwiftUI + AppKit `WKWebView` desktop browser:
  - Arc-style vertical sidebar, persistent Spaces (`Personal`, `Work`, `Research`) + ephemeral Private Space (`WKWebsiteDataStore.nonPersistent()`), Split View, Favorites grid, Command Palette (`⌘K`)
  - HTTPS-only navigation, tracking parameter stripping, 100,899-entry ad/tracker blocking + `WKContentRuleList` subresource blocking
  - Bookmarks sidebar + HTML/JSON backup + **Wave 6 Chromium/Chrome/Brave/Arc Bookmark JSON importer (`bookmarks_import_chromium`)**
  - Extensions Hub (6 built-in declarative v1 extensions)
  - Local AI Chat sidebar connecting to `llama-server` (`127.0.0.1:8080`), Ollama (`11434`), or LM Studio (`1234`) with `<think>...</think>` stripping, plus Comet-style Agent mode
- **`desktop/windows/` (`BrowserOS.Windows.csproj`)**: .NET 8 WinForms + Microsoft Edge WebView2 shell — see [desktop/windows/README.md](windows/README.md).
- **`desktop/linux/` (`browseros_linux.py`)**: Python 3 + PyGObject GTK 3 + WebKit2GTK (`4.1` with `4.0` fallback) shell — see [desktop/linux/README.md](linux/README.md).

## Wave 6 BrowserOS-Inspired Desktop Capabilities

- **Desktop Local MCP Server (`127.0.0.1`)**: Optional localhost-only (`127.0.0.1`) MCP server guarded by `DevOsServerGuard` (cryptographically random bearer token, constant-time SHA-256 comparison, per-minute rate limiting), exposing structured safe browser tools only — zero arbitrary JavaScript `eval` and zero shell execution.
- **Chromium / Chrome / Brave / Arc Bookmark JSON Importer (`bookmarks_import_chromium`)**: Imports Chromium `Bookmarks` JSON trees directly alongside Netscape HTML and `browseros-bookmarks-v1` backups, preserving nested folders and canonical `https://` deduplication.
- **WebView Console Error Capture**: Captures webpage `console.error` / JS diagnostics in-shell for Developer Tools and Agent debugging without exposing privileged native bridges to untrusted pages.
- **Agent Tab Workspace & Login / CAPTCHA Pause-Resume**: Groups and scopes Agent-opened tabs in an Agent workspace and pauses automatically on login walls or CAPTCHAs via `AgentPageGuard` for manual **Take Over** / **Resume** (never bypassing CAPTCHAs).
- **Honest Native-Engine Extension Compatibility vs Chromium/CEF**: Desktop shells embed native webviews (`WKWebView`, Edge WebView2, WebKit2GTK) rather than bundling Chromium/CEF, keeping footprint minimal and OS-updated. Consequently, Rachana runs declarative v1 extensions (`content_styles`, domain `filter_rules`, `native_tools`) rather than Chrome `.crx` packages, `chrome.scripting`, or JS service workers. See [compatibility-matrix.md](../docs/compatibility-matrix.md) and [browser-engine-evaluation.md](../docs/browser-engine-evaluation.md).

## Build & Run

### Shared Core (`desktop/common/`)
```sh
sh desktop/common/build-core.sh
sh desktop/common/test-core.sh
```

### macOS (`desktop/macos/`)
Requires **JDK 17** and Xcode Command Line Tools (`swift`, `swiftc`, `iconutil`, `codesign`):
```sh
sh desktop/build-macos.sh
codesign --verify --deep --strict desktop/build/Rachana.app
open desktop/build/Rachana.app
```

### Windows (`desktop/windows/`)
Requires **JDK 17**, **.NET 8 SDK**, and **Edge WebView2 Runtime** (authored on macOS; wired in CI `desktop-windows`; awaiting native Windows runtime verification):
```bat
desktop\windows\build-windows-core.bat
dotnet build desktop/windows/BrowserOS.Windows.csproj -c Release
```

### Linux (`desktop/linux/`)
Requires **JDK/JRE 17+**, **Python 3**, **PyGObject (`gi`)**, **GTK 3**, and **WebKit2GTK** (authored & statically verified on macOS; wired in CI `desktop-common-and-linux`; awaiting native Linux GTK3/WebKit2GTK runtime verification):
```sh
./desktop/linux/build-linux.sh --check-only
./desktop/linux/build-linux.sh
```
