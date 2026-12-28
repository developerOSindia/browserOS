# browserOS — Dependency & SBOM Inventory

| Artifact / Asset | Version | License | Runtime Scope | APK Impact | Notes |
| --- | --- | --- | --- | --- | --- |
| `androidx.core:core` | `1.7.0` | Apache-2.0 | `implementation` | Small | `FileProvider` for sharing offline videos |
| `androidx.media3:media3-exoplayer` | `1.11.2` | Apache-2.0 | `implementation` | Core media | Native video playback engine |
| `androidx.media3:media3-exoplayer-hls` | `1.11.2` | Apache-2.0 | `implementation` | Core media | Adaptive HLS (`.m3u8`) streaming |
| `androidx.media3:media3-ui` | `1.11.2` | Apache-2.0 | `implementation` | Core media | `PlayerView` & `SubtitleView` |
| `assets/light.txt` (HaGeZi Multi LIGHT) | `2026.1227.1509.36` | GPLv3 (`assets/FILTER-LICENSE.txt`) | Bundled asset | 2,063,496 bytes raw (~1.97 MiB) | Static ad/tracker domain blocklist (100,899 entries) |
| Original `browserOS` Java source | `1.0.0-alpha.1` | MIT (`LICENSE`) | Application | Lightweight | Pure Java; zero ad, analytics, or billing SDKs |

## Evaluated & Intentionally Excluded from Core APK
- **Android NDK / `llama.cpp` / `LiteRT-LM`**: Excluded until NDK is installed and optional module delivery is approved.
- **Brave `adblock-rust`**: Requires Rust/NDK cross-compile; HaGeZi + pure-Java `FilterSubscriptionManager` used instead.
- **`whisper.cpp` / `sherpa-onnx`**: Heavy native weights & NDK required.
- **`libtorrent` / `WireGuard`**: Optional network modules kept outside lightweight core.
- **AdMob / Play Billing**: Excluded from all flavors (100% free core).
