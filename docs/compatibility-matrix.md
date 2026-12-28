# WebExtensions Compatibility Matrix

Honest support status in browserOS `1.0.0-alpha.1` (Android System WebView).

| Feature / API | Status | Notes |
| --- | --- | --- |
| `manifest_version: 1` (browserOS declarative) | **SUPPORTED** | CSS styles, filter rules, permissions, native tool declarations |
| `content_styles` (sanitized CSS) | **SUPPORTED** | Applied to matching public HTTPS pages |
| `manifest_version: 2` (WebExtensions) | **PARTIAL** | Manifest parsing & compatibility report only |
| `manifest_version: 3` (WebExtensions) | **PARTIAL** | Manifest parsing & compatibility report only |
| `declarativeNetRequest` | **PARTIAL** | Domain-level blocking rules; regex/redirect rules unsupported |
| `chrome.storage.local` | **PARTIAL** | Isolated per-extension JSON store (`ExtensionStorage`) |
| `chrome.runtime` | **PARTIAL** | Scoped internal message bus; no JS background runtime |
| `chrome.tabs` | **PARTIAL** | Active tab metadata when `activeTab` is granted |
| `chrome.action` | **PARTIAL** | Shortcut metadata in Extensions menu |
| `chrome.bookmarks` / `downloads` / `notifications` | **PARTIAL** | Native permission-gated bridges |
| `chrome.scripting` / `content_scripts` / service workers | **UNSUPPORTED** | Arbitrary third-party JS execution disabled in WebView |
| `chrome.contextMenus` / `chrome.alarms` | **UNSUPPORTED** | Pending future integration |
| Chrome Web Store `.crx` auto-install | **UNSUPPORTED** | Not verified; do not expect arbitrary Chrome extensions to run |
