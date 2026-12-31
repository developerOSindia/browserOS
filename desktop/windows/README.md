# Rachana for Windows (WebView2 + .NET 8 WinForms)

This directory contains the **Rachana** Windows desktop shell built with **.NET 8 WinForms** and **Microsoft Edge WebView2**, consuming the shared pure-Java core (`desktop/build/browseros-core.jar`) over `stdin`/`stdout` JSON-lines (with optional loopback-only `127.0.0.1` MCP server mode when explicitly started by the user).

> **Honest verification status:** Compilation and execution on a Windows host (`.NET 8 SDK` + `WebView2 Runtime`) have **NOT been run** from this macOS authoring environment (`dotnet` and Windows WinForms/WebView2 runtime are not present here). Static verification (valid `.csproj` XML, balanced `{}`/`()`/`[]` across `.cs` files, balanced PowerShell braces, RPC parity alignment against `DesktopCoreMain.java`, and zero hardcoded user home paths or secrets) has been run on macOS. Treat these files as a build candidate until compiled and smoke-tested on Windows.

## Prerequisites (Windows)

- **.NET 8 SDK** (required to build/publish `BrowserOS.Windows.csproj`)
- **JDK 17+** (required to compile `browseros-core.jar` and launch `java.exe` at runtime; ensure `JAVA_HOME` or `PATH` includes `java.exe`)
- **Microsoft Edge WebView2 Runtime** (preinstalled on Windows 11; install the Evergreen Runtime on Windows 10 if absent)

## Build & Run

Build the full Windows package (core JAR + Release `win-x64` `Rachana.exe` executable):

```powershell
powershell -ExecutionPolicy Bypass -File desktop\windows\build-windows.ps1
```

Or build only the shared pure-Java core:

```bat
desktop\windows\build-windows-core.bat
java -jar desktop\build\browseros-core.jar --filters common\assets\light.txt
```

Output is published to `desktop\build\windows-win-x64\Rachana.exe` alongside `browseros-core.jar`, `light.txt`, and `extensions\built-in\` (when present at build time).

## What Is Included

- `BrowserOS.Windows.csproj` — `net8.0-windows` WinForms project (`<AssemblyName>Rachana</AssemblyName>`, `<Product>Rachana</Product>`, `Nullable` enabled, `Microsoft.Web.WebView2` pinned to `1.0.3065.39`), copying `..\build\browseros-core.jar`, `..\..\common\assets\light.txt`, and `..\..\extensions\built-in\**\*` to the output directory if present.
- `Program.cs` — `[STAThread]` entry point with `PerMonitorV2` DPI awareness.
- `CoreBridge.cs` — Thread-safe `stdin`/`stdout` JSON-lines IPC client with **31-command RPC parity** against `DesktopCoreMain.java` (preserving backward-compatible `browseros-core.jar` lookup):
  - Core & Privacy: `ping`, `check_url`, `strip_think`, `search_offline`
  - Bookmarks: `bookmarks_list`, `bookmarks_add`, `bookmarks_remove`, `bookmarks_toggle_favorite`, `bookmarks_export_json`, `bookmarks_import_json`, `bookmarks_import_chromium`, `export_bookmarks_html`, `bookmarks_import_html`
  - History: `history_list`, `history_add`, `history_clear`
  - Downloads: `download_info`, `download_progress`
  - Site Permissions: `site_perm_list`, `site_perm_set`, `site_perm_revoke`, `site_perm_reset_all`
  - Extensions & Research: `extension_validate_manifest`, `research_brief`
  - Local MCP Server (`127.0.0.1`): `mcp_start`, `mcp_stop`, `mcp_status`, `mcp_update_snapshot`
  - Drop & Sync: `drop_pairing_pin`, `drop_sanitize_file`, `sync_plan_bookmarks`
- `MainForm.cs` — Dark Arc-inspired **Rachana** WinForms shell:
  - **Vertical Space Sidebar**: `Personal`, `Work`, `Research`, and `Private` Spaces with per-Space `CoreWebView2Environment` user-data folders under `%LOCALAPPDATA%\rachana\WebView2\<spaceId>`.
  - **Private Space**: uses `CoreWebView2ControllerOptions.IsInPrivateModeEnabled = true` with a dedicated temp folder deleted on exit, disables profile persistence for permission prompts, blocks bookmarking, excludes Private tabs from MCP snapshots, and never records history.
  - **Address Bar, Find in Page & Page Zoom**: HTTPS-only enforcement (upgrades `http://`, blocks unsafe schemes), tracking-parameter stripping, `check_url` policy checks, **Rachana Shield** third-party ad/tracker blocking using `light.txt` + built-in domains, **Find in Page (`Ctrl+F`)** bar using `window.find(...)` with Prev/Next/`Esc`, and **Page Zoom (`Ctrl+Plus`, `Ctrl+Minus`, `Ctrl+0`)** adjusting `WebView2.ZoomFactor` with live status indicator.
  - **Bookmarks Panel**: favorite star toggle (`☆`/`★`) per bookmark (`bookmarks_toggle_favorite`), add/remove, Netscape HTML Import/Export (`rachana-bookmarks.html`), JSON Backup/Restore (`rachana-bookmarks-backup.json`), and **Import Chrome/Edge/Brave Bookmarks...** (`bookmarks_import_chromium` with auto-discovery under `%LOCALAPPDATA%` plus manual file picker).
  - **History Panel**: searchable and clearable, disabled in Private Space.
  - **Shield & Site Permissions Panel**: Rachana Shield toggle and rule stats, per-origin Camera/Microphone/Location controls (`ASK` / `ALLOW` / `BLOCK`), saved origin rules list with Revoke, and a **Reset All** button (with confirmation prompt) calling `site_perm_reset_all`.
  - **Extensions Hub Panel**: discovers declarative v1 manifests from `extensions/built-in/` (bundled output or repo root fallback), injects declared `content.css` / `reader.css` styles cleanly on `NavigationCompleted` for enabled extensions (never arbitrary remote JS), provides actions for Web Clipper / Developer Tools / URL Cleaner, includes a **Validate Extension Manifest** file picker calling `extension_validate_manifest`, and clearly notes that Chrome `.crx` / MV3 extensions still require Chromium/CEF vs WebView2.
  - **Rachana AI, Comet Agent & Local MCP Server (`127.0.0.1`)**: strictly loopback-only (`127.0.0.1`) probing for Ollama (`11434`), llama-server (`8080`), and LM Studio (`1234`), **SSE streaming chat** (`stream: true` with non-streaming fallback) + **Stop** button (`CancellationTokenSource`) + `<think>` stripping via `strip_think`, a compact **MCP Server (`127.0.0.1`)** Start/Stop toggle + Sync Tabs + Copy URL bar (`mcp_start`, `mcp_stop`, `mcp_status`, `mcp_update_snapshot`), and a **Comet Agent** tab supporting both **Comet Steps** and **Browse for Me (3+ sources)** via `research_brief`.
  - **Keyboard Shortcuts**: `Ctrl+T` (new tab), `Ctrl+Shift+N` (new Private tab), `Ctrl+W` (close tab), `Ctrl+L` (focus address bar), `Ctrl+R` (reload), `Ctrl+F` (find in page, `F3`/`Shift+F3` next/prev, `Esc` close), `Ctrl+Plus`/`Ctrl+Minus`/`Ctrl+0` (zoom in/out/reset), and `Ctrl+1`–`Ctrl+4` (switch Spaces).
- `build-windows.ps1` — Runs `build-windows-core.bat`, checks `.NET 8+ SDK`, `java`, `light.txt`, and `extensions\built-in`, publishes the Release `win-x64` build (`Rachana.exe`), and verifies bundled `extensions\built-in`.

## Data Locations

- Bookmarks, history, site permissions, and extension toggle preferences: `%APPDATA%\rachana\` (with fallback lookup for existing `%APPDATA%\browserOS\extensions_state.json`)
- Per-Space WebView2 profiles: `%LOCALAPPDATA%\rachana\WebView2\<spaceId>`
- Private Space temp profile: `%TEMP%\rachana-private-<guid>` (deleted on exit after disposing WebView2 controls)
