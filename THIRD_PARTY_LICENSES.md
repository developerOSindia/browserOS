# Third-Party Licenses Inventory

| Component | Source / Coordinate | License | Role |
| --- | --- | --- | --- |
| AndroidX Core | `androidx.core:core:1.7.0` | Apache-2.0 | `FileProvider` for sharing saved offline videos |
| AndroidX Media3 ExoPlayer | `androidx.media3:media3-exoplayer:1.11.2` | Apache-2.0 | Native video playback engine |
| AndroidX Media3 HLS | `androidx.media3:media3-exoplayer-hls:1.11.2` | Apache-2.0 | HLS `.m3u8` adaptive streaming |
| AndroidX Media3 UI | `androidx.media3:media3-ui:1.11.2` | Apache-2.0 | `PlayerView` & `SubtitleView` |
| KotlinLlamaCpp (`llama.cpp` AAR) | `io.github.ljcamargo:llamacpp-kotlin:0.5.3` | Apache-2.0 | Prebuilt ARM64 in-process GGUF inference (zero NDK) |
| HaGeZi Multi LIGHT | `assets/light.txt` (snapshot `2026.1227.1509.36`) | GPLv3 (`assets/FILTER-LICENSE.txt`) | Static ad/tracker domain blocklist (100,899 entries) |
| Original browserOS code | This repository | MIT (`LICENSE`) | Browser, AI, extensions, downloads, UI |

> Note: Original source code is MIT-licensed, while the bundled static filter list `assets/light.txt` is GPLv3. Review combined license obligations before publishing binaries.

## Bundled filter provenance

`assets/light.txt` is HaGeZi's Multi LIGHT domain list. The bundled header
identifies snapshot `2026.1227.1509.36`, dated December 27, 2026 at 15:09 UTC,
with 100,899 entries. The raw file is 2,063,496 bytes. The header links to the
[upstream project](https://github.com/hagezi/dns-blocklists) and its
[GPLv3 license](https://github.com/hagezi/dns-blocklists/blob/main/LICENSE).

Keep the filter's attribution header, the plain-text list, and its GPLv3
license (`assets/FILTER-LICENSE.txt`) with source and APK distributions.
If the list is changed, retain the notices and document the changes. Review
any additional applicable GPLv3 distribution obligations before publishing
the bundled APK. The MIT license applies to the original browserOS code.
