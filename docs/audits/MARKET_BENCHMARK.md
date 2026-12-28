# browserOS vs Market Browsers — Honest Benchmark (Dec 2026)

This benchmark honestly compares **browserOS** (`in.devos.browser`, `1.0.0-alpha.1`) against major Android browsers so we prioritize real engineering gaps rather than marketing claims.

| Capability | Chrome | Brave | Firefox | Opera | UC Browser | Comet / Arc | **browserOS (Now)** |
| --- | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| Core Engine | Blink (Chromium) | Blink (Chromium) | Gecko | Blink | Blink | Blink | Android System WebView |
| Free / Zero Ads / No Account | Partial (Google acct) | Yes | Yes | Partial (ads) | No (heavy ads) | Partial | **Yes (100% free, zero ads)** |
| Built-in Ad & Popup Blocker | Basic | **Best-in-class** | Via uBlock | Built-in | Built-in | Built-in | **HaGeZi + custom rules + popup/redirect guard** |
| **Offline In-App LLM (`llama.cpp`)** | No | Cloud (Leo) | No | Cloud (Aria) | No | Cloud | **Yes (plug-and-play Qwen2.5 verified)** |
| AI Omnibar (`Search` / `Ask AI` / `Agent`) | Basic | Partial | No | Partial | No | **Yes** | **Yes (`BETA`)** |
| Native HLS Video Player + PiP + Auto-Rotate | Basic | Basic | Basic | Good | **Strong** | Basic | **Strong (Media3 + HLS + tracks + PiP + auto-rotate)** |
| Video / HLS Offline Downloads | No | No | No | Basic | **Strong** | No | **Strong (resumable + muxed HLS)** |
| Reader Mode (`A-`/`A+`) | Partial | Yes | **Yes** | Yes | Yes | Yes | **Yes (added)** |
| Tab Pinning / Duplicate / Reopen / Close Unpinned | Yes | Yes | Yes | Yes | Yes | Yes | **Yes (added)** |
| Long-Press Link / Image Context Menu | Yes | Yes | Yes | Yes | Yes | Yes | **Yes (added)** |
| Data Saver (No Images) | Removed | No | No | **Yes** | **Yes** | No | **Yes** |
| Dark Web Mode (1-Tap CSS) | Basic | Partial | Via ext. | Yes | **Yes** | No | **Yes** |
| Extension Ecosystem | Desktop-only | No | **Full WebExt** | No | No | No | **Declarative v1 (6 built-in, ZIP import)** |
| Bookmark Folders / Cross-Device Sync | **Best** | Yes | Yes | Yes | Yes | Yes | **Local only (sync `ALPHA`)** |
| Background Audio (Screen Off) | Yes | Yes | Yes | Yes | Yes | Yes | **Pending (`MediaSessionService`)** |
| APK / Engine Control | Full | Full | Full | Full | Full | Full | **54 MB (`llamacpp` bundles 6 ARM64 `.so` variants)** |

---

## Can browserOS Compete Today?

- **Where browserOS ALREADY wins:**
  1. **Zero-setup offline on-device AI (`Qwen2.5` / `SmolLM2` in-process via `llama.cpp`)** — none of the mainstream Android browsers ship plug-and-play GGUF downloads running inside the app with zero account/cloud cost.
  2. **All-in-one Media3 HLS player + offline HLS muxed downloader** with UC-style Data Saver and zero ad SDKs.
  3. **Everything discoverable right on the Home screen** (all non-page features visible in one scroll with honest `LIVE`/`BETA`/`ALPHA` badges).
- **Where browserOS genuinely lags (next high-leverage optimizations):**
  1. **APK size optimization:** `llamacpp-kotlin:0.5.3` bundles 6 ARM64 CPU-feature `.so` variants (~34 MB uncompressed). Evaluating ABI/feature split or optional dynamic delivery would drop the base APK back under ~20 MB.
  2. **Media3 `MediaSessionService`:** real screen-off background audio playback with lock-screen and Bluetooth controls.
  3. **Engine parity:** Android System WebView cannot match full Gecko/Chromium extension APIs or YouTube server-side ad blocking.
  4. **Sync & Bookmark Folders:** folder organization, HTML import/export, and real LAN/WebDAV sync (currently `ALPHA`).
  5. **Live Filter-List Auto-Updates:** background refresh of HaGeZi / EasyList with SHA-256 verification and atomic rollback.
