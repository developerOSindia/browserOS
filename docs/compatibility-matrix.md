# Compatibility & Support Matrix

Honest support status for browserOS `1.0.0-alpha.1` (versionCode `11`, package `in.devos.browser`, Android System WebView).

> **Note:** Build targets and verified runtime environments are explicitly separated below. Where physical-device verification has not yet been performed, status is marked **UNVERIFIED** rather than assumed supported.

## 1. Android Versions

| Android Version (API) | Build Status | Runtime Verification | Notes |
| --- | --- | --- | --- |
| Android 10 (API 29) | Compiled (`minSdk 29`) | **UNVERIFIED** | Minimum supported SDK in `build.gradle`; not yet tested on physical API 29 device or emulator |
| Android 11–13 (API 30–33) | Compiled | **UNVERIFIED** | Target API compatible; no automated test coverage in current workspace/CI |
| Android 14 (API 34) | Compiled | **VERIFIED (emulator)** | Local ARM64 emulator `emulator-5554` (`emu64a`, `arm64-v8a`) |
| Android 15 (API 35) | Compiled | **CI TARGET** | Configured in `.github/workflows/ci.yml` (`ubuntu-24.04-arm`, `google_apis;arm64-v8a`, `pixel_6`) |
| Android 16 (API 36) | Compiled (`compileSdk 36`, `targetSdk 36`) | **UNVERIFIED** | Build tools `35.0.1`; not yet verified on an API 36 device or emulator image |

## 2. System WebView Versions

| WebView Package / Version | Status | Notes |
| --- | --- | --- |
| `com.android.webview` `113.0.5672.136` (versionCode `567263603`, `targetSdkVersion: 34`) | **VERIFIED (emulator)** | Multiprocess enabled on `emulator-5554` (Android 14 / API 34) |
| Older WebView versions (< `113.x`) | **UNVERIFIED** | Behavior of modern CSS, media playback, and WebView hardening flags is untested |
| Newer WebView / Android System WebView (Google Play updates, API 35–36) | **UNVERIFIED** | Expected to work as standard Android WebView, but not yet regression-tested on physical devices |

## 3. Device Hardware, Memory, Storage & CPU ABI

| Dimension | Specification / Target | Status | Notes |
| --- | --- | --- | --- |
| CPU ABI | `arm64-v8a` only | **SUPPORTED** | Configured via `ndk { abiFilters 'arm64-v8a' }` in `build.gradle` |
| `armeabi-v7a` / `x86` / `x86_64` | Not included in build | **UNSUPPORTED** | Native libraries (including `llamacpp-kotlin`) are filtered out for non-`arm64-v8a` ABIs |
| RAM (emulator baseline) | ~2.5 GB total (`2,538,144 kB` MemTotal) | **VERIFIED (emulator)** | Adequate for basic browsing; insufficient for large local GGUF models |
| RAM (physical low-RAM / 3–4 GB devices) | Not yet benchmarked | **UNVERIFIED** | Local GGUF inference requires significantly more free RAM than standard browsing |
| Storage (`/data` emulator baseline) | `5.8G` total, `3.6G` free on `emulator-5554` | **VERIFIED (emulator)** | Sufficient for app & cache; local GGUF weights require multi-GB free storage |

## 4. Screen Sizes, Form Factors & Accessibility

| Area | Status | Notes |
| --- | --- | --- |
| Standard phones (portrait) | **PARTIAL** | Primary design target; CI emulator profile is `pixel_6` |
| Tablets / foldables / landscape / split-screen | **UNVERIFIED** | Compose layouts (`compose-bom:2026.06.00`) have not been audited across multi-window or large-screen breakpoints |
| TalkBack screen reader | **UNVERIFIED** | Manual TalkBack pass on physical device required |
| Hardware / Bluetooth keyboard navigation | **UNVERIFIED** | Focus order and shortcut handling need dedicated verification |
| Large font scale (`fontScale >= 1.3`) | **UNVERIFIED** | Requires visual overflow check across browser chrome and Compose dialogs |
| High contrast & dark theme | **UNVERIFIED** | Contrast ratios not yet formally audited |
| Reduce motion / animations disabled | **PARTIAL** | CI runs with `disable-animations: true`, but app-level reduced-motion adherence is unaudited |

## 5. AI Model Configurations

| Mode | Dependency / Backend | Status | Constraints & Notes |
| --- | --- | --- | --- |
| Local on-device GGUF | `io.github.ljcamargo:llamacpp-kotlin:0.5.3` | **PARTIAL / EXPERIMENTAL** | `arm64-v8a` only; requires user-supplied GGUF file, substantial free RAM and storage; physical-device thermal/battery impact **UNVERIFIED** |
| Cloud BYO API key / endpoint | User-configured HTTPS provider | **SUPPORTED (BYO)** | Requires active network and user-provided credentials; subject to provider rate limits, latency, and outage handling |

## 6. Operational Resilience Checks

| Scenario | Status | Current Coverage & Remaining Gap |
| --- | --- | --- |
| Low-memory & low-storage | **UNVERIFIED** | No automated memory-pressure (`onTrimMemory`) or disk-full tests yet; see [PERFORMANCE_BASELINE.md](audits/PERFORMANCE_BASELINE.md) |
| Battery, thermal & background execution limits (Doze, App Standby, OEM killers) | **UNVERIFIED** | Emulator reports simulated battery/thermal HAL only; physical-device profiling required |
| App restart & process death recovery | **UNVERIFIED** | Tab/state restoration after OS process kill requires manual/instrumentation verification |
| Slow / offline networks & AI provider failures | **PARTIAL** | Pure-Java eval/trust checks exist in repo; real-world captive portal, high-latency, and flaky-cellular testing on device is pending |

## 7. Background & Scheduled Work Boundaries

| Capability | Status | Policy / Limits |
| --- | --- | --- |
| **Scheduled read-only work** (`CronBotScheduler` / `PageWatchStore` via `PinnedHttpsClient`) | **SUPPORTED** | Read-only HTTPS fetches subject to `>= 60m` minimum interval and `24/day` execution cap |
| **Unattended interactive WebView automation** | **UNSUPPORTED** | Background clicking, form submission, authenticated session driving, or arbitrary WebView scripting without user presence is intentionally not supported |

## 8. WebExtensions Compatibility Matrix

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
