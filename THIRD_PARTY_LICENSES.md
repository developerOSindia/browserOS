# Third-Party Licenses & Distribution Inventory

> Generated from resolved `fossReleaseRuntimeClasspath` (135 unique Maven coordinates) plus bundled assets, native binaries, platform dependencies, and optional downloadable models. Verify combined obligations (especially GPLv3 for `assets/light.txt` and upstream model terms) before publishing binaries; this document is an engineering inventory, not legal advice.

## 1. Original Code & Bundled Assets

| Component | Source / Path | Version | License | Role |
| --- | --- | --- | --- | --- |
| Original `browserOS` source | This repository (`src/`, `extensions/`, `sdk/`, `scripts/`) | `1.0.0-alpha.1` (`versionCode 11`) | MIT (`LICENSE`) | Browser, agent runtime, privacy, downloads, UI |
| HaGeZi Multi LIGHT filter list | `assets/light.txt` | `2026.1227.1509.36` | GPLv3 (`assets/FILTER-LICENSE.txt`) | Bundled static ad/tracker blocklist (100,899 entries; 2,063,496 bytes raw) |
| Plus Jakarta Sans variable font | `res/font/plus_jakarta_sans.ttf` | Upstream snapshot | SIL OFL 1.1 (`assets/FONT-OFL-PlusJakartaSans.txt`) | Primary UI typeface |

### Bundled Filter List Provenance & Distribution Notes
`assets/light.txt` is HaGeZi's Multi LIGHT domain list (`2026.1227.1509.36`, December 27, 2026 at 15:09 UTC, 100,899 entries, 2,063,496 bytes raw) from [hagezi/dns-blocklists](https://github.com/hagezi/dns-blocklists) under GPLv3 (`assets/FILTER-LICENSE.txt`). Keep the attribution header, plain-text list, and GPLv3 license notice with source and APK distributions. Because GPLv3 is a copyleft license, maintainers should review whether bundling this static list alongside MIT-licensed code and Apache-2.0 binaries creates any additional distribution obligations (or whether fetching the list dynamically at runtime is preferable) before store publication.

## 2. Direct Runtime Dependencies (`build.gradle`)

| Coordinate | Declared | Resolved (`fossReleaseRuntimeClasspath`) | License | Role |
| --- | --- | --- | --- | --- |
| `androidx.core:core` | `1.7.0` | `1.18.0` (upgraded transitively) | Apache-2.0 | `FileProvider` & AndroidX core utilities |
| `androidx.media3:media3-exoplayer` | `1.11.2` | `1.11.2` | Apache-2.0 | Native video playback engine |
| `androidx.media3:media3-exoplayer-hls` | `1.11.2` | `1.11.2` | Apache-2.0 | HLS `.m3u8` adaptive streaming |
| `androidx.media3:media3-ui` | `1.11.2` | `1.11.2` | Apache-2.0 | `PlayerView` & `SubtitleView` |
| `io.github.ljcamargo:llamacpp-kotlin` | `0.5.3` | `0.5.3` | Apache-2.0 | Prebuilt ARM64 `llama.cpp` JNI AAR (no local NDK required) |
| `androidx.compose:compose-bom` | `2026.06.00` | `2026.06.00` | Apache-2.0 | Jetpack Compose version alignment (`ui`, `foundation`, `animation`, `material3`) |
| `androidx.activity:activity-compose` | `1.12.4` | `1.12.4` | Apache-2.0 | Compose Activity host |

## 3. Native Shared Libraries Packaged in ARM64 APK (`lib/arm64-v8a/`)

| Library | Bytes (uncompressed) | Source Package | Notes |
| --- | --- | --- | --- |
| `libandroidx.graphics.path.so` | 10,096 | `androidx.graphics:graphics-path:1.0.1` | Apache-2.0; Compose vector path helper |
| `librnllama.so` | 5,561,224 | `io.github.ljcamargo:llamacpp-kotlin:0.5.3` | Prebuilt `llama.cpp` baseline ARM64 binary |
| `librnllama_v8.so` | 5,562,856 | `io.github.ljcamargo:llamacpp-kotlin:0.5.3` | Prebuilt ARMv8 variant |
| `librnllama_v8_2.so` | 5,570,824 | `io.github.ljcamargo:llamacpp-kotlin:0.5.3` | Prebuilt ARMv8.2 variant |
| `librnllama_v8_2_dotprod.so` | 5,643,448 | `io.github.ljcamargo:llamacpp-kotlin:0.5.3` | Prebuilt ARMv8.2 dotprod variant |
| `librnllama_v8_2_dotprod_i8mm.so` | 5,651,192 | `io.github.ljcamargo:llamacpp-kotlin:0.5.3` | Prebuilt ARMv8.2 dotprod+i8mm variant |
| `librnllama_v8_2_i8mm.so` | 5,636,792 | `io.github.ljcamargo:llamacpp-kotlin:0.5.3` | Prebuilt ARMv8.2 i8mm variant |

## 4. Platform & External Runtime Dependencies

- **Android System WebView / Chromium**: Provided by the Android OS outside this repository (proprietary/vendor-distributed on many devices). Browser rendering, JS execution, and WebView limitations depend on the installed system WebView version.
- **Optional External AI Services**: OpenAI, Gemini, Anthropic, xAI Grok, Groq, OpenRouter, Cloudflare Workers AI, and custom HTTPS endpoints are disabled unless the user provides their own API key and selects the provider.
- **Optional Local Servers**: Ollama, LM Studio, or `llama-server` on loopback (`127.0.0.1` / `localhost`).

## 5. Optional Downloadable AI Model Weights (Outside Git & APK)

All 14 cataloged GGUF models in `LocalModelManager.CATALOG` are downloaded only upon explicit user action into app-private storage (`local-models/`). Upstream licenses vary — notably **Llama 3.2** and **Gemma 2** carry non-OSI custom terms:

| Model Family / Catalog ID | Upstream License |
| --- | --- |
| `qwen3-0.6b`, `qwen3-1.7b`, `qwen3-4b`, `qwen2.5-0.5b`, `qwen2.5-1.5b`, `qwen2.5-coder-1.5b`, `qwen2.5-3b`, `smollm2-360m`, `smollm2-1.7b` | Apache-2.0 |
| `deepseek-r1-1.5b`, `phi-3.5-mini` | MIT |
| `llama-3.2-1b`, `llama-3.2-3b` | Llama 3.2 Community License (custom terms) |
| `gemma-2-2b` | Gemma Terms of Use (custom terms) |

For the complete list of all 135 resolved Maven coordinates (`fossReleaseRuntimeClasspath`), see [docs/audits/DEPENDENCY_INVENTORY.md](docs/audits/DEPENDENCY_INVENTORY.md).

## 6. Practical Local / Offline Configuration

1. Keep AI mode on **Offline Tools** or download an **Apache-2.0 / MIT** GGUF model (e.g., `Qwen3 0.6B` or `Qwen2.5 0.5B`) for embedded ARM64 inference with zero cloud accounts.
2. Leave **Zero History Tracking** enabled (`no_history_tracking = true`) to prevent saving browsing history, agent task logs, inbox items, and pending approvals.
3. No ad, analytics, crash-reporting, or billing SDKs are compiled into any flavor (`foss`, `standard`, `pro`, `dev`).
