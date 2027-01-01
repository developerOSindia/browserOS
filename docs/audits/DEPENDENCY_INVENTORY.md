# browserOS — Dependency & SBOM Inventory (`fossReleaseRuntimeClasspath`)

> **Engineering Finding — Not Legal Advice.** This inventory is a documented engineering record generated from Gradle resolution and repository inspection, not a legal opinion. Do not describe the entire browserOS distribution as a single license or unconditionally "fully open source": the distributed artifact and optional runtime ecosystem combine MIT-licensed project source, Apache-2.0 Maven/native binaries, a GPLv3 static filter list snapshot, a SIL OFL 1.1 typeface, a vendor-supplied Android System WebView, and optional external GGUF models with distinct (including non-OSI custom) licenses.

Generated: `2026-12-28` from `./gradlew --no-daemon dependencies --configuration fossReleaseRuntimeClasspath` and reconciled against `build.gradle` and `gradle/wrapper/gradle-wrapper.properties`.
Total unique resolved Maven coordinates (`fossReleaseRuntimeClasspath`): **135** (zero advertising, analytics, or billing SDKs).

## 1. Build Toolchain & Gradle Plugins (`build.gradle`, `gradle-wrapper.properties`)

| Component | Pinned Version | Notes |
| --- | --- | --- |
| Gradle wrapper | `8.13` | `distributionSha256Sum=20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78` |
| JDK / JVM target | `17` | `sourceCompatibility`, `targetCompatibility`, `kotlin.jvmToolchain(17)` |
| Android SDK | `compileSdk 36`, `targetSdk 36`, `minSdk 29` | `buildToolsVersion '35.0.1'`, `abiFilters 'arm64-v8a'` |
| `com.android.application` | `8.13.2` | Android Gradle Plugin |
| `org.jetbrains.kotlin.android` | `2.3.20` | Kotlin Android plugin |
| `org.jetbrains.kotlin.plugin.compose` | `2.3.20` | Jetpack Compose compiler plugin |

## 2. Direct Runtime Dependencies (`build.gradle`)

| Coordinate | Declared | Resolved (`fossReleaseRuntimeClasspath`) | License | Role |
| --- | --- | --- | --- | --- |
| `androidx.core:core` | `1.7.0` | `1.18.0` (upgraded transitively) | Apache-2.0 | `FileProvider` & AndroidX core utilities |
| `androidx.media3:media3-exoplayer` | `1.11.2` | `1.11.2` | Apache-2.0 | Native video playback engine |
| `androidx.media3:media3-exoplayer-hls` | `1.11.2` | `1.11.2` | Apache-2.0 | HLS `.m3u8` adaptive streaming |
| `androidx.media3:media3-ui` | `1.11.2` | `1.11.2` | Apache-2.0 | `PlayerView` & `SubtitleView` |
| `io.github.ljcamargo:llamacpp-kotlin` | `0.5.3` | `0.5.3` | Apache-2.0 | Prebuilt ARM64 `llama.cpp` JNI AAR |
| `androidx.compose:compose-bom` | `2026.06.00` | `2026.06.00` | Apache-2.0 | Jetpack Compose version alignment (`ui`, `foundation`, `animation`, `material3`) |
| `androidx.activity:activity-compose` | `1.12.4` | `1.12.4` | Apache-2.0 | Compose Activity host |

## 3. Direct Instrumentation Test Dependencies (`androidTestImplementation`, not in runtime APK)

| Coordinate | Declared Version | Scope |
| --- | --- | --- |
| `androidx.test:core` | `1.6.1` | `androidTest` only |
| `androidx.test:runner` | `1.6.2` | `androidTest` only |
| `androidx.test.ext:junit` | `1.2.1` | `androidTest` only |
| `androidx.test.espresso:espresso-core` | `3.6.1` | `androidTest` only |

## 4. Native Shared Libraries (`lib/arm64-v8a/`)

- `libandroidx.graphics.path.so` — from `androidx.graphics:graphics-path:1.0.1` (Apache-2.0; transitive Compose vector path helper).
- `librnllama.so`, `librnllama_v8.so`, `librnllama_v8_2.so`, `librnllama_v8_2_dotprod.so`, `librnllama_v8_2_dotprod_i8mm.so`, `librnllama_v8_2_i8mm.so` — prebuilt ARM64 `.so` binaries packaged inside `io.github.ljcamargo:llamacpp-kotlin:0.5.3` (Apache-2.0; no local NDK build in this repository).

## 5. Bundled Assets & Original Project Source

- `src/`, `extensions/`, `sdk/`, `scripts/` — original `browserOS` source (**MIT**, `LICENSE`).
- `assets/light.txt` — HaGeZi Multi LIGHT `2026.1227.1509.36` (**GPLv3**, `assets/FILTER-LICENSE.txt`, 2,063,496 bytes raw, 100,899 entries).
- `res/font/plus_jakarta_sans.ttf` — Plus Jakarta Sans variable font (**SIL OFL 1.1**, `assets/FONT-OFL-PlusJakartaSans.txt`).
- Rachana calligraphic र + bindu logo assets — `branding/browseros-icon.svg`, `branding/browseros-logo-light.svg`, `branding/browseros-logo-dark.svg`, `branding/browseros-monochrome.svg`, `android/res/drawable/browseros_bg.xml`, `android/res/drawable/browseros_fg.xml`, `android/res/drawable/browseros_icon.xml`, `android/res/drawable/browseros_mono.xml`, `android/res/drawable/ic_browseros_mono.xml` (original project artwork under `LICENSE`).

## 6. Optional External Model Weights (Not in Git or APK)

- Cataloged GGUF models are downloaded only on explicit user action into app-private storage (`local-models/`).
- **Integrity verification**: 13 of 14 `LocalModelManager.CATALOG` entries and 6 of 7 `ModelCatalog.MODELS` entries are commit-pinned to upstream Hugging Face LFS SHA-256 digests and exact byte sizes via `ModelDownloadVerifier`. `smollm2-360m` (`SmolLM2 360M Q4_K_M`) remains unverified and requires explicit opt-in because upstream only publishes `q8_0`.
- **Distinct licenses**: Apache-2.0 (`qwen3-*`, `qwen2.5-*`, `smollm2-*`), MIT (`deepseek-r1-1.5b`, `phi-3.5-mini`), Llama 3.2 Community License (`llama-3.2-1b`, `llama-3.2-3b`), and Gemma Terms of Use (`gemma-2-2b`).

## 7. Optional External Services & Platform Runtime

- **Android System WebView / Chromium**: OS-supplied external runtime outside this repository; vendor-distributed and updated independently.
- **Optional BYO cloud AI providers**: OpenAI, Gemini, Anthropic, xAI Grok, Groq, OpenRouter, Cloudflare Workers AI, and custom HTTPS endpoints (disabled unless configured with user-supplied credentials).
- **Optional MCP HTTPS servers**: Disabled unless explicitly added by the user; subject to `PinnedHttpsClient` and `PermissionGateway`.
- **Optional local loopback servers**: Ollama, LM Studio, or `llama-server` on `127.0.0.1` / `localhost` / `[::1]`.

## 8. Open Distribution Questions (Require Human Maintainer / Legal Review)

1. **GPLv3 snapshot obligations (`assets/light.txt`)**: Confirm whether bundling the static GPLv3 HaGeZi Multi LIGHT snapshot inside an APK alongside MIT source and Apache-2.0 binaries creates distribution or relicensing obligations, or whether runtime opt-in fetching is preferred for store/F-Droid distribution.
2. **Prebuilt native binary provenance (`llamacpp-kotlin:0.5.3`)**: Prebuilt ARM64 `librnllama*.so` binaries are consumed from Maven Central without building `llama.cpp` from source in CI. Evaluate whether reproducible source builds or upstream attestation verification are required before non-alpha releases.
3. **Optional model licenses**: Review in-app license display and acknowledgment for non-OSI custom model terms (Llama 3.2 Community License, Gemma Terms of Use) and any downstream redistribution expectations.
4. **Android System WebView external component**: Document clearly in release notes and store listings that rendering and security patches depend on the device's externally supplied Android System WebView.

## 9. Resolved Runtime Maven Coordinates (135 unique: direct + transitive)

The list below is the exact output of `./gradlew --no-daemon dependencies --configuration fossReleaseRuntimeClasspath` (combining the direct dependencies in Section 2 with all transitive dependencies).

```text
androidx.activity:activity-compose:1.12.4
androidx.activity:activity-ktx:1.12.4
androidx.activity:activity:1.12.4
androidx.annotation:annotation-experimental:1.4.1
androidx.annotation:annotation-jvm:1.9.1
androidx.annotation:annotation:1.9.1
androidx.appcompat:appcompat-resources:1.8.0
androidx.appcompat:appcompat:1.8.0
androidx.arch.core:core-common:2.2.0
androidx.arch.core:core-runtime:2.2.0
androidx.autofill:autofill:1.0.0
androidx.cardview:cardview:1.0.0
androidx.collection:collection-jvm:1.5.0
androidx.collection:collection-ktx:1.5.0
androidx.collection:collection:1.5.0
androidx.compose.animation:animation-android:1.11.3
androidx.compose.animation:animation-core-android:1.11.3
androidx.compose.animation:animation-core:1.11.3
androidx.compose.animation:animation:1.11.3
androidx.compose.foundation:foundation-android:1.11.3
androidx.compose.foundation:foundation-layout-android:1.11.3
androidx.compose.foundation:foundation-layout:1.11.3
androidx.compose.foundation:foundation:1.11.3
androidx.compose.material3:material3-android:1.4.0
androidx.compose.material:material-ripple-android:1.11.3
androidx.compose.material:material-ripple:1.11.3
androidx.compose.runtime:runtime-android:1.11.3
androidx.compose.runtime:runtime-annotation-android:1.11.3
androidx.compose.runtime:runtime-annotation:1.11.3
androidx.compose.runtime:runtime-retain-android:1.11.3
androidx.compose.runtime:runtime-retain:1.11.3
androidx.compose.runtime:runtime-saveable-android:1.11.3
androidx.compose.runtime:runtime-saveable:1.11.3
androidx.compose.runtime:runtime:1.11.3
androidx.compose.ui:ui-android:1.11.3
androidx.compose.ui:ui-geometry-android:1.11.3
androidx.compose.ui:ui-geometry:1.11.3
androidx.compose.ui:ui-graphics-android:1.11.3
androidx.compose.ui:ui-graphics:1.11.3
androidx.compose.ui:ui-text-android:1.11.3
androidx.compose.ui:ui-text:1.11.3
androidx.compose.ui:ui-unit-android:1.11.3
androidx.compose.ui:ui-unit:1.11.3
androidx.compose.ui:ui-util-android:1.11.3
androidx.compose.ui:ui-util:1.11.3
androidx.compose.ui:ui:1.11.3
androidx.compose:compose-bom:2026.06.00
androidx.concurrent:concurrent-futures:1.2.0
androidx.constraintlayout:constraintlayout-core:1.1.1
androidx.constraintlayout:constraintlayout:2.2.1
androidx.coordinatorlayout:coordinatorlayout:1.1.0
androidx.core:core-ktx:1.18.0
androidx.core:core-viewtree:1.0.0
androidx.core:core:1.18.0
androidx.cursoradapter:cursoradapter:1.0.0
androidx.customview:customview-poolingcontainer:1.0.0
androidx.customview:customview:1.2.0
androidx.drawerlayout:drawerlayout:1.1.1
androidx.dynamicanimation:dynamicanimation:1.1.0
androidx.emoji2:emoji2-views-helper:1.4.0
androidx.emoji2:emoji2:1.4.0
androidx.exifinterface:exifinterface:1.3.6
androidx.fragment:fragment:1.5.4
androidx.graphics:graphics-path:1.0.1
androidx.graphics:graphics-shapes-android:1.0.1
androidx.graphics:graphics-shapes:1.0.1
androidx.interpolator:interpolator:1.0.0
androidx.lifecycle:lifecycle-common-java8:2.9.4
androidx.lifecycle:lifecycle-common-jvm:2.9.4
androidx.lifecycle:lifecycle-common:2.9.4
androidx.lifecycle:lifecycle-livedata-core-ktx:2.9.4
androidx.lifecycle:lifecycle-livedata-core:2.9.4
androidx.lifecycle:lifecycle-livedata:2.9.4
androidx.lifecycle:lifecycle-process:2.9.4
androidx.lifecycle:lifecycle-runtime-android:2.9.4
androidx.lifecycle:lifecycle-runtime-compose-android:2.9.4
androidx.lifecycle:lifecycle-runtime-compose:2.9.4
androidx.lifecycle:lifecycle-runtime-ktx-android:2.9.4
androidx.lifecycle:lifecycle-runtime-ktx:2.9.4
androidx.lifecycle:lifecycle-runtime:2.9.4
androidx.lifecycle:lifecycle-viewmodel-android:2.9.4
androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4
androidx.lifecycle:lifecycle-viewmodel-savedstate-android:2.9.4
androidx.lifecycle:lifecycle-viewmodel-savedstate:2.9.4
androidx.lifecycle:lifecycle-viewmodel:2.9.4
androidx.loader:loader:1.0.0
androidx.media3:media3-common:1.11.2
androidx.media3:media3-container:1.11.2
androidx.media3:media3-database:1.11.2
androidx.media3:media3-datasource:1.11.2
androidx.media3:media3-decoder:1.11.2
androidx.media3:media3-exoplayer-hls:1.11.2
androidx.media3:media3-exoplayer:1.11.2
androidx.media3:media3-extractor:1.11.2
androidx.media3:media3-ui:1.11.2
androidx.navigationevent:navigationevent-android:1.0.2
androidx.navigationevent:navigationevent-compose-android:1.0.2
androidx.navigationevent:navigationevent-compose:1.0.2
androidx.navigationevent:navigationevent:1.0.2
androidx.profileinstaller:profileinstaller:1.4.0
androidx.recyclerview:recyclerview:1.3.0
androidx.resourceinspection:resourceinspection-annotation:1.0.1
androidx.savedstate:savedstate-android:1.3.2
androidx.savedstate:savedstate-compose-android:1.3.2
androidx.savedstate:savedstate-compose:1.3.2
androidx.savedstate:savedstate-ktx:1.3.2
androidx.savedstate:savedstate:1.3.2
androidx.startup:startup-runtime:1.1.1
androidx.tracing:tracing:1.2.0
androidx.transition:transition:1.6.0
androidx.vectordrawable:vectordrawable-animated:1.1.0
androidx.vectordrawable:vectordrawable:1.1.0
androidx.versionedparcelable:versionedparcelable:1.1.1
androidx.viewpager2:viewpager2:1.0.0
androidx.viewpager:viewpager:1.0.0
androidx.window:window-core-android:1.5.0
androidx.window:window-core:1.5.0
androidx.window:window:1.5.0
com.google.android.material:material:1.14.0
com.google.errorprone:error_prone_annotations:2.15.0
com.google.guava:failureaccess:1.0.2
com.google.guava:guava:33.3.1-android
com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava
io.github.ljcamargo:llamacpp-kotlin:0.5.3
org.jetbrains.kotlin:kotlin-bom:1.8.22
org.jetbrains.kotlin:kotlin-stdlib:2.3.20
org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0
org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.9.0
org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.9.0
org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0
org.jetbrains.kotlinx:kotlinx-serialization-bom:1.7.3
org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.7.3
org.jetbrains.kotlinx:kotlinx-serialization-core:1.7.3
org.jetbrains:annotations:23.0.0
org.jspecify:jspecify:1.0.0
```
