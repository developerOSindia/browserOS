# browserOS — Security Baseline & Audit Remediation

Independent read-only audit executed against `dceee45` (`Agent 13 — Independent Security Auditor`).

## Fixed in Security Hardening Pass
| Severity | Finding | Fix Applied |
| --- | --- | --- |
| High | `ExtensionSandbox.java`: CSS backslash escapes & `image-set()` bypassed `UNSAFE_CSS` | Rejects `\` and `(-webkit-)?image-set(`; tested in `PlatformSuiteTest` |
| High | `PrivacyEngine.java`: Missing `0.0.0.0/8`, `100.64.0.0/10`, non-canonical numeric/hex/octal IPv4 & `nip.io`/`sslip.io`/`localtest.me` | Added checks; tested in `PlatformSuiteTest` |
| Medium | `Browser.java` / `AiHubScreen.java`: Private mode opened `McpScreen` with hardcoded `guest = false` | Passed `guest` from `Browser.openAiHub()` → `AiHubScreen` → `McpScreen` |
| Medium | `McpScreen.java`: Overwriting server name with empty token kept old Keystore secret | Calls `vault.remove("mcp_" + n)` when token blank; disabled IME/autofill save |
| Medium | `Browser.java`: `onPermissionRequest` / `onShowFileChooser` lacked `view == current`, HTTPS scheme, & cancel deny | Added origin/scheme/tab checks & `.setOnCancelListener(d -> request.deny())` |
| Medium | `ExtensionInstaller.java`: Missing canonical containment check & regex check in `findPreviousVersion()` | Added `isSafeRelativePath`, canonical prefix check, and ID regex guard |
| Low | `KeyStoreVault.java`: Unsynchronized key init / secret operations | Marked methods `synchronized` |
| Low | `Policy.java`: Multi-dot trailing suffix in `blocked()` | Changed to `replaceFirst("\\.+$", "")` |

## Open Items Tracked for Next Pass
- **High (DNS Rebinding TOCTOU)**: `McpClient.java` should pin the resolved `InetAddress` in a custom `SSLSocketFactory` instead of validating before `openConnection()`.
- **High (Private Storage Cleanup)**: `PrivateBrowser.onDestroy()` / `Browser` startup should explicitly erase `app_webview_guest_*` directories left on disk after process kill.
- **Medium (IME Learning)**: Add `IME_FLAG_NO_PERSONALIZED_LEARNING` and `setSaveEnabled(false)` on `Browser.address` / home `search` when `guest == true`.
- **Low (`ExtensionMessageBus`)**: Require non-empty `sourceOrigin`, check `isAllowedOnUrl`, and pattern-match secret keys (`access_token`, `bearer`, `x-api-key`).
- **Low (`Browser.confirm()`)**: Warn/block `DownloadManager` fallback in private mode.
- **Info (`DevOsServerGuard`)**: Currently unwired; harden `InetAddress.isLoopbackAddress()` before enabling any LAN server.

## Verified Clean Areas
- `AndroidManifest.xml`: `allowBackup="false"`, `usesCleartextTraffic="false"`, `PrivateBrowser` unexported in `:private` with `excludeFromRecents="true"`, `FileProvider` unexported.
- `res/xml/network.xml`: Cleartext disabled globally except `127.0.0.1`.
- `res/xml/download_share_paths.xml`: Narrowly scoped to `video-library/`.
- `Browser.java`: Zero `addJavascriptInterface` calls, `setAllowFileAccess(false)`, `setAllowContentAccess(false)`, `MIXED_CONTENT_NEVER_ALLOW`, `handler.cancel()` on SSL errors.
