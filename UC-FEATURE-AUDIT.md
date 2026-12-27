# UC Browser feature audit

Compared UC Browser 14.2.0.1345 ARM64 and DevOS Browser 0.5 by reading their APK ZIP indexes. This confirms what ships inside each archive. It does not establish that every UC feature remains available or that its backing services work.

| Packed APK component | UC Browser | DevOS Browser |
| --- | ---: | ---: |
| Total package | 91.75 MB | 0.83 MB |
| Native libraries | 49.80 MB | None bundled |
| Android bytecode | 18.28 MB | 0.045 MB |
| Assets | 14.89 MB | 0.76 MB |
| Android resources | 7.27 MB | 0.009 MB |

UC's bundled WebView library alone is 23.97 MB compressed. Its FFmpeg library is 4.04 MB. DevOS uses the device's WebView and Android media APIs, which explains much of the APK size difference. Compare feature behavior and installed footprint separately from APK size.

| Feature area | DevOS status | Parity work |
| --- | --- | --- |
| Browser navigation, tabs, bookmarks and private browsing | Implemented | Add persistent tab restore, browsing history, desktop mode and page tools |
| Video playback | Dedicated player with gestures, speed and fullscreen | Fixed-quality separate-audio HLS playback and broader stream compatibility |
| Video downloads | MP4 and supported HLS, active pause and resume | Persistent queue, resume after restart, offline library and additional formats |
| Downloads, file sharing and torrents | Basic Android downloads handoff | In-app download and file management, local transfers and torrent support |
| Themes and home screen | English, Hindi and shortcut grid | Night mode, themes and customizable shortcuts |
| Sync and cloud drive | Absent | Implement with independently operated services or user-configured storage |
| Web apps and utilities | Basic web navigation | Audit installed UC behavior for web apps, widgets and other utilities |
| VPN and proxy features | Absent | Implement separately with explicit user configuration and consent |

UC entries for cloud sync, UDrive, file sharing, torrent, VPN and night themes identify packaged components or assets. Runtime behavior still requires access to a compatible device and working services. Prioritize playback and download parity first, then verify remaining features by user flow. The feature audit is provisional rather than an exhaustive certification.
