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
- **Resolved (`DevOsServerGuard`)**: `isClientAllowed()` now validates loopback clients using `InetAddress.getByName(candidate).isLoopbackAddress()` (stripping IPv6 brackets and rejecting invalid inputs). The optional local server itself remains unwired.
- **Resolved (`CatalogVerifier.validateEntry`)**: Tightened from `downloadUrl.startsWith("https://")` to `PrivacyEngine.isPublicHttpsUrl(e.downloadUrl)` to block private/loopback/userinfo targets at metadata validation time.
- **Resolved (`test.sh` integration)**: `TrustBoundaryRegressionTest` (20 scenarios / 181 assertions) is wired into `test.sh` and runs in CI.

## Trust-Boundary Verification & Provenance Audit (HEAD `1ee9cc3`)

Verified via new pure-Java regression suite `tests/TrustBoundaryRegressionTest.java` (**20 scenarios, 181 assertions — PASSED** on JDK 17 with `java -ea`, zero Android imports, compiled into isolated `build/trust-tests`).

### Verified Deterministic Boundaries
| Boundary | Class(es) | Verified Guarantee |
| --- | --- | --- |
| Prompt-injection taint & delimiter escaping | `AgentMemory`, `AgentController` | All `read_page`, `search_web`, and `mcp_*` outputs unconditionally taint memory (`hasUntrustedData()`) even without injection markers; `<system>`, `[INST]`, `<<SYS>>`, and `<<<` breakouts are neutralized; non-local `MEDIUM`-risk tools require explicit approval (`TAINT_GUARD`). |
| Domain & tool scope containment | `PermissionGateway`, `AgentController` | Empty restricted allowlist fails closed (`DENY`) on destination & page-scoped tools; invalid-only domain lists yield empty valid sets; `hardAllowedDomains` returns `DENY` even in `ASK` mode (and empty hard-lock fails closed); one-time out-of-scope approval authorizes only the single approved action/URL without widening persistent scope. |
| Approval binding & freshness | `ApprovalRequest`, `AgentController` | Revalidates exact tool, normalized arguments, destination URL/host, active page URL, DOM `observationId` (for `click_element`/`fill_form_field`/`submit_form`), and TTL immediately prior to execution; stale/mutated/expired approvals record `APPROVAL_STALE` and never execute. |
| SSRF, URL normalization & redirect chains | `PrivacyEngine`, `PinnedHttpsClient`, `ModelDownloadVerifier` | Blocks `http://` downgrades, loopback, RFC1918, link-local, CGNAT (`100.64.0.0/10`), IPv6-mapped (`::ffff:127.0.0.1`, `::ffff:100.64.0.1`, `::ffff:169.254.169.254`), non-canonical/octal/hex IPv4, double trailing dots, invalid ports, userinfo, `nip.io`/`localtest.me`, CRLF `Location` headers, out-of-scope redirects, and redirect chains > 5 hops; normalizes single trailing dot. |
| Privacy lifecycle & memory isolation | `BotMemoryStore`, `ZeroHistoryCoordinator` | Bot memory notes are isolated per bot handle and sanitized against injection tags. Enabling Zero History via `ZeroHistoryCoordinator.SHARED` persists the flag synchronously before wiping notes/missions, and subsequent writes fail closed. |
| Ambiguous side-effect outcomes | `JsActionOutcome`, `NavigationTracker`, `AgentController` | Null/empty/malformed/duplicate-key/spoofed/contradictory/unknown JS bridge results map to non-retryable `PARSE_ERROR`; `NavigationTracker.Status.PARTIAL_UNVERIFIED` maps to non-retryable `ERROR`; `ToolResult.Status.OUTCOME_UNKNOWN` terminates immediately in `AgentTaskState.OUTCOME_UNKNOWN` with zero retries (even when `maxRetriesPerStep = 3`). |
| Secret redaction | `AgentAuditLog` | Redacts `Bearer`, `api_key=`, `token:`, `password=`, `otp=`, `cookie=`, `sk-`, `AIza`, `ghp_`, and `github_pat_` patterns across both general audit records and `OUTCOME_UNKNOWN` reports/logs. |

### Provenance & Integrity Summary
- **AI models (`ModelCatalog`, `ModelDownloadVerifier`)**:
  - `ModelDownloadVerifier` refuses missing SHA-256 metadata (`UNVERIFIED_NO_METADATA`, `promoted = false`) unless explicit opt-in is passed, and refuses malformed SHA-256 metadata (`INVALID_METADATA`) even when opt-in is true—never contacting the network in either case.
  - 6 of 7 `ModelCatalog.MODELS` entries carry commit-pinned Hugging Face LFS SHA-256 digests and exact byte sizes. **`SmolLM2 360M Instruct` (`Q4_K_M`) remains honestly unverified** (empty `expectedSha256` / `sourceUrl`) because upstream `HuggingFaceTB/SmolLM2-360M-Instruct-GGUF` only publishes `q8_0`; automatic unverified download is refused without explicit opt-in.
- **Extensions (`ExtensionManifest`, `ExtensionUpdateManager`, `CatalogVerifier`)**:
  - `ExtensionManifest.parseAndValidate()` rejects unsafe `update_url` values (e.g. loopback `https://127.0.0.1/...`) at parse time (`IllegalArgumentException`).
  - `ExtensionUpdateManager.compare()` blocks extension ID impersonation (`SecurityException`), validates update URLs via `PrivacyEngine.isPublicHttpsUrl`, and sets `requiresApproval = true` whenever an update introduces new permissions (e.g. `mcpTools`).
  - `CatalogVerifier` requires HTTPS URLs and 64-char hex SHA-256 checksums and verifies payload digests (see low-severity follow-up above regarding `isPublicHttpsUrl`).

### Explicit Platform Limitations (Preserved)
- **Android System WebView DNS-pinning limitation**: Android System WebView does not expose a socket-factory hook for Chromium's internal DNS resolution. WebView navigations enforce URL/DNS pre-checks and redirect/scope checks in `shouldOverrideUrlLoading`, **not** connection-level DNS-rebinding pinning. Direct `HttpsURLConnection` callers (`McpClient`, `Hls`, `ModelDownloadVerifier`, `CronBotScheduler`, non-loopback `AiProvider`) do use `PinnedHttpsClient`.
- **Android System WebView callback limitation**: WebView does not attach per-navigation request IDs to callbacks or `isForMainFrame()` to `onReceivedSslError`; overlapping same-URL reloads report non-retryable `PARTIAL_UNVERIFIED` rather than claiming unverified success.

## Verified Clean Areas
- `AndroidManifest.xml`: `allowBackup="false"`, `usesCleartextTraffic="false"`, `PrivateBrowser` unexported in `:private` with `excludeFromRecents="true"`, `FileProvider` unexported.
- `res/xml/network.xml`: Cleartext disabled globally except `127.0.0.1`.
- `res/xml/download_share_paths.xml`: Narrowly scoped to `video-library/`.
- `Browser.java`: Zero `addJavascriptInterface` calls, `setAllowFileAccess(false)`, `setAllowContentAccess(false)`, `MIXED_CONTENT_NEVER_ALLOW`, `handler.cancel()` on SSL errors.
