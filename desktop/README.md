# browserOS Desktop (macOS & Windows Core)

Cross-platform desktop companion to the Android `browserOS` app (`in.devos.browser`).

## Architecture

- **`core/` (`browseros-core.jar`)**: Compiles the **shared pure-Java engines** directly from `../src/` with zero Android dependencies and zero open TCP ports (communicates over `stdin`/`stdout` JSON-lines):
  - `PrivacyEngine` (public HTTPS validation, tracker parameter stripping)
  - `Policy` + `DesktopPolicyBridge` (loads the 100,899-entry `assets/light.txt` blocklist)
  - `BookmarkStore` (nested folders, canonical keys, JSON persistence, Netscape HTML export)
  - `DownloadQueuePolicy` (safe filename sanitization, categories, ETA)
  - `AgentActionParser` (`stripThinkTags` for Qwen3 `<think>...</think>` reasoning output)
  - `Offline`, `SitePermissionPolicy`, `AgentStudio`, `PermissionGateway`, `PinnedHttpsClient`
- **`macos/` (`browserOS.app`)**: Native SwiftUI + AppKit `WKWebView` desktop browser:
  - Multi-tab browsing + Private tabs (`WKWebsiteDataStore.nonPersistent()`)
  - HTTPS-only navigation, tracking parameter stripping, 100,899-entry ad/tracker blocking
  - Bookmarks sidebar persisted to `~/Library/Application Support/browserOS/bookmarks.json` + HTML export
  - Local AI Chat sidebar (`⇧⌘A`) connecting to `llama-server` (`127.0.0.1:8080`), Ollama (`11434`), or LM Studio (`1234`), with `<think>...</think>` tags stripped by the shared Java core
  - Approved orange ribbon logo rendered into `AppIcon.icns`

## Build & Run on macOS

Requires **JDK 17** and Xcode Command Line Tools (`swiftc`, `iconutil`, `codesign`).

```sh
sh desktop/build-macos.sh
open desktop/build/browserOS.app
```

## Windows Core

On Windows (JDK 17+):

```bat
desktop\build-core.bat
java -jar desktop\build\browseros-core.jar --filters assets\light.txt
```

This builds and runs the exact same `browseros-core.jar` (`%APPDATA%\browserOS\bookmarks.json`) for pairing with a Windows WebView2 (WinUI/Tauri) or Compose Multiplatform + JCEF UI shell.

## Current Limitations

- **macOS `WKWebView` subresource blocking**: Main-frame navigations are checked against the full 100,899-entry `Policy` blocklist; converting the list to `WKContentRuleList` for subresource blocking is a planned next step.
- **Signing & notarization**: `desktop/build/browserOS.app` is ad-hoc signed for local testing (not Apple Developer ID notarized).
- **Windows UI shell**: `build-core.bat` builds the shared JVM core; a native WebView2 `.exe`/`.msi` shell is not yet included.
- **Embedded `llama.cpp`**: Connects to a local `llama-server` / Ollama / LM Studio instance rather than bundling native `libllama` weights inside the app.
