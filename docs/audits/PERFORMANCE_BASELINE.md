# Performance Baseline & Measurement Procedure

This document records the verified local test environment for `browserOS` (`1.0.0-alpha.1`) and defines exact, reproducible commands for collecting performance, memory, battery, thermal, and evaluation baselines.

> **Policy:** No performance, battery, thermal, or memory numbers are fabricated or estimated. Metrics not yet captured in this environment are explicitly marked **Not yet measured**.

## 1. Build Configuration Context

From `build.gradle`:

- **Application ID:** `in.devos.browser` (`pro`: `.pro`, `dev`: `.dev`)
- **Version:** `1.0.0-alpha.1` (`versionCode 11`)
- **SDK:** `minSdk 29` (Android 10), `compileSdk 36`, `targetSdk 36`, `buildToolsVersion '35.0.1'`
- **ABI Filter:** `arm64-v8a` only
- **Toolchain:** AGP `8.13.2`, Kotlin `2.3.20`, Java `17`
- **Key Dependencies:**
  - `androidx.compose:compose-bom:2026.06.00`
  - `androidx.media3:media3-exoplayer:1.11.2`, `media3-exoplayer-hls:1.11.2`, `media3-ui:1.11.2`
  - `io.github.ljcamargo:llamacpp-kotlin:0.5.3`
  - `androidx.activity:activity-compose:1.12.4`

## 2. Verified Environment Specs (Read-Only Snapshot)

Collected via read-only `adb -s emulator-5554 shell` commands on the local ARM64 emulator:

| Property | Measured Value |
| --- | --- |
| Device Serial | `emulator-5554` |
| Android Version (`ro.build.version.release`) | `14` |
| SDK Level (`ro.build.version.sdk`) | `34` |
| CPU ABI (`ro.product.cpu.abi`) | `arm64-v8a` |
| Model (`ro.product.model`) | `Android SDK built for arm64` |
| Device Name (`ro.product.device`) | `emu64a` |
| System WebView Package | `com.android.webview` |
| System WebView Version | `113.0.5672.136` (`versionCode: 567263603`, `targetSdkVersion: 34`) |
| WebView Multiprocess Enabled | `true` |
| `MemTotal` (`/proc/meminfo`) | `2538144 kB` (~2.42 GiB) |
| `MemFree` (`/proc/meminfo`) | `221496 kB` (~216 MiB) |
| `MemAvailable` (`/proc/meminfo`) | `1464776 kB` (~1.40 GiB) |
| `/data` Storage (`df -h /data`) | `5.8G` size, `2.0G` used, `3.6G` available (`36%`) |
| Thermal Status (`dumpsys thermalservice`) | `0` (`test temperature sensor`: `30.8°C`, `ThermalHAL 2.0 connected: yes`) |
| Battery State (`dumpsys battery`) | AC powered (`true`), level `100%`, `25.0°C` (simulated emulator state) |

## 3. Baseline Status Summary

| Metric | Current Value | Status |
| --- | --- | --- |
| Debug APK size (`fossDebug`) | `58M` (`build/outputs/apk/foss/debug/browserOS-foss-debug.apk`) | **Measured (local build artifact)** |
| Debug APK size (`standardDebug`) | `58M` (`build/outputs/apk/standard/debug/browserOS-standard-debug.apk`) | **Measured (local build artifact)** |
| Debug APK size (`devDebug` / `proDebug`) | `60M` each (`browserOS-dev-debug.apk`, `browserOS-pro-debug.apk`) | **Measured (local build artifact)** |
| Release APK size (`fossRelease`, minified + shrunk) | `20M` (`build/outputs/apk/foss/release/browserOS-foss-release.apk`) | **Measured (local build artifact)** |
| Instrumentation test APKs (`androidTest` debug) | `1.4M` each (`standard`, `dev`, `pro`) | **Measured (local build artifact)** |
| Release APK size (`standardRelease`) | — | **Not yet measured** (not present in `build/outputs/apk/`) |
| Cold startup time (`am start -W`, single sample) | `2617 ms` (`WaitTime: 2623 ms`, `in.devos.browser.dev` debug build on API 34 ARM64 emulator; redirected into `ComposeHostActivity`) | **Measured (emulator debug, single sample)** — physical device required for representative numbers |
| Warm/hot resume time (`am start -W`, after `KEYCODE_HOME`, single sample) | `106 ms` (`WaitTime: 108 ms`, `LaunchState: HOT`, `in.devos.browser.dev` debug build on API 34 ARM64 emulator) | **Measured (emulator debug, single sample)** — physical device required |
| Idle PSS memory (`dumpsys meminfo`, ~2s post-cold-start) | `100580 kB` PSS (`~98.2 MB`), `213988 kB` RSS, `Native Heap: 22116 kB`, `Dalvik Heap: 16228 kB` (`in.devos.browser.dev` debug build) | **Measured (emulator debug, single sample)** — physical device required |
| Active browsing PSS memory (single & multi-tab) | — | **Not yet measured** |
| Local GGUF inference PSS memory & tokens/sec | — | **Not yet measured / physical device required** |
| Battery drain (1-hour browsing & scheduled read-only checks) | — | **Not yet measured / physical device required** |
| Thermal throttling under sustained WebView / GGUF load | — | **Not yet measured / physical device required** |
| Pure-Java eval latency & step count (`sh scripts/run-evals`) | `10/10` scenarios, `25` steps, `527 ms` total JVM elapsed, `27` stub planner calls (`build/reports/research-eval-report.json`) | **Measured (JVM deterministic)** |

## 4. Reproducible Measurement Commands

### 4.1 APK Size

Build the debug APKs (requires JDK 17 and Android SDK configured), then inspect sizes:

```sh
BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon assembleFossDebug assembleStandardDebug
ls -lh build/outputs/apk/foss/debug/*.apk build/outputs/apk/standard/debug/*.apk
```

For release APKs (with `minifyEnabled true` and `shrinkResources true`):

```sh
BROWSEROS_CI_DEBUG=true ./gradlew --no-daemon assembleFossRelease assembleStandardRelease
ls -lh build/outputs/apk/foss/release/*.apk build/outputs/apk/standard/release/*.apk
```

### 4.2 Startup Time (`am start -W`)

Resolve the launcher activity name first if changed, then measure cold and warm start:

```sh
ADB=/private/tmp/devos-platform/platform-tools/adb
PKG=in.devos.browser
ACTIVITY="$($ADB shell cmd package resolve-activity --brief "$PKG" | tail -n 1)"

# Cold start (repeat 5x and record median TotalTime)
$ADB shell am force-stop "$PKG"
$ADB shell am start -W -n "$ACTIVITY"

# Warm start (press Home, then relaunch)
$ADB shell input keyevent KEYCODE_HOME
$ADB shell am start -W -n "$ACTIVITY"
```

### 4.3 Memory / PSS (`dumpsys meminfo`)

Capture total PSS and per-category breakdown (including WebView sandbox processes where relevant):

```sh
ADB=/private/tmp/devos-platform/platform-tools/adb
PKG=in.devos.browser

$ADB shell dumpsys meminfo "$PKG"
```

For low-memory behavior on a device or emulator, capture `dumpsys meminfo` both at idle launch and after loading multiple HTTPS tabs.

### 4.4 Battery Usage (`dumpsys batterystats`)

Must be executed on a **physical device unplugged from charging** to be meaningful (emulator battery stats are simulated):

```sh
adb shell dumpsys batterystats --reset
# Perform defined browsing or scheduled read-only PageWatch/CronBot workload
adb shell dumpsys batterystats --charged in.devos.browser > batterystats.txt
```

### 4.5 Thermal State (`dumpsys thermalservice`)

Record before, during, and after sustained media playback or local GGUF inference on a **physical device**:

```sh
adb shell dumpsys thermalservice
```

### 4.6 Pure-Java Eval Latency & Step Count

Run the repository eval harness (outputs JSON report to `build/reports/research-eval-report.json`):

```sh
sh scripts/run-evals
```
