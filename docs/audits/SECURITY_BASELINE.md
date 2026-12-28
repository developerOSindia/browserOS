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

## Additional Fixes in Completion & Integration Sprint
| Severity | Finding | Fix Applied |
| --- | --- | --- |
| High | `McpClient.java`: DNS-rebinding TOCTOU before `openConnection()` | Pre-resolves `InetAddress.getAllByName(host)`, validates every IP, and pins socket connection via `PinnedHostSocketFactory` (keeps TLS SNI/hostname checks) |
| High | `PrivateBrowser.java` / `Browser.java`: Stale `app_webview_guest_*` dirs persisted after process kill | Clears cookies, `WebStorage`, and erases `profile` in `PrivateBrowser.onDestroy()`, plus sweeps leftover `app_webview_guest_*` on regular `Browser` startup |
| Medium | `Browser.java`: Private mode IME personalized learning & saved text state | Added `IME_FLAG_NO_PERSONALIZED_LEARNING` and `setSaveEnabled(false)` on `address` & home `search` when `guest == true` |
| Low | `ExtensionMessageBus.java`: Exact-match secret key filter | Switched to substring checks (`apikey`, `api_key`, `x-api-key`, `access_token`, `bearer`, `token`, `password`, `cookie`, `authorization`, `secret`, `otp`) |
| Low | `Browser.java`: `confirm()` fell back to system `DownloadManager` in private mode & `open()` lacked defensive `Policy.secure()` | Disabled downloads in `guest` mode and enforced `Policy.secure(url)` at the start of `open()` |
| Low | `Browser.java`: Redirect-loop burst guard false-positive risk | Skips auth/payment paths (`/oauth`, `/login`, `/signin`, `/sso`, `/auth`, `/checkout`, `/pay`) and raised burst threshold 3 → 4 |

## Open Items Tracked for Next Pass
- **Info (`DevOsServerGuard`)**: Currently unwired; harden `InetAddress.isLoopbackAddress()` before enabling any LAN server.

## Verified Clean Areas
- `AndroidManifest.xml`: `allowBackup="false"`, `usesCleartextTraffic="false"`, `PrivateBrowser` unexported in `:private` with `excludeFromRecents="true"`, `FileProvider` unexported.
- `res/xml/network.xml`: Cleartext disabled globally except `127.0.0.1`.
- `res/xml/download_share_paths.xml`: Narrowly scoped to `video-library/`.
- `Browser.java`: Zero `addJavascriptInterface` calls, `setAllowFileAccess(false)`, `setAllowContentAccess(false)`, `MIXED_CONTENT_NEVER_ALLOW`, `handler.cancel()` on SSL errors.
