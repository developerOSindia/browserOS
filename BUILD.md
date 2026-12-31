# Building Rachana (formerly browserOS)

**Rachana** *(formerly **browserOS**)* by **developerOS** (renamed from `browserOS` to avoid collision with `browseros.com`) uses a monorepo layout with three top-level source trees:
- `common/` — shared pure-Java core and filter list (`common/src`, `common/assets/light.txt`), wired into both Android and Desktop builds.
- `android/` — Android 10+ client (`android/AndroidManifest.xml`, `android/src`, `android/res`, `android/assets`, `android/androidTest`, `android/proguard-rules.pro`; `applicationId` `in.devos.rachana`, Gradle `rootProject.name = "Rachana"`, internal package namespace `in.devos.browser`).
- `desktop/` — cross-platform desktop core (`desktop/common/`) and platform shells (`desktop/macos/`, `desktop/windows/`, `desktop/linux/`).

## Android Build & Release

Use the canonical repository root with **JDK 17**, **Android SDK Platform 36**, and **Build Tools 35.0.1**. The checked-in wrapper pins **Gradle 8.13** (`settings.gradle` sets `rootProject.name = "Rachana"`; `build.gradle` maps `common/` and `android/` source sets with `applicationId 'in.devos.rachana'`).

Run the JVM suites and build a signed debug APK (`build.sh` outputs `build/Rachana.apk`):

```sh
sh test.sh
export ANDROID_HOME=/path/to/android-sdk
sh build.sh
FLAVOR=Foss sh build.sh
./gradlew lintStandardDebug
```

The build uses the existing local signing identity in `signing/test.jks`.
Set `BROWSEROS_KEYSTORE` to point to that keystore elsewhere. Configure
`BROWSEROS_STORE_PASSWORD`, `BROWSEROS_KEY_ALIAS`, and `BROWSEROS_KEY_PASSWORD`
or set `storePassword`, `keyAlias`, and `keyPassword` in the ignored
`signing/local.properties` file. Keep the keystore and local properties
readable only by your account. Preserve the key to update an existing build.

CI (`.github/workflows/ci.yml` — `Rachana CI`) sets `BROWSEROS_CI_DEBUG=true` to use the Android Gradle Plugin's disposable
debug signing identity on the runner. CI APKs cannot update locally signed
installations. CI runs wrapper validation, JVM suites, extension validation,
credential pattern checks, Android lint, debug assembly, emulator instrumentation tests, and desktop core/shell builds.

Gradle writes intermediate files and APKs under `build/`. Keep verified APKs
and their checksums in the ignored `release-artifacts/` directory. Preview
local cleanup with `scripts/clean-local --dry-run`. Run
`scripts/clean-local --apply` after builds finish to remove disposable build
and project cache directories.

### Build and publish the alpha preview

Configure the Android SDK and existing release signing key as above, and
sign in to `gh` with release access to the repository. Run from the repository:

```sh
scripts/publish-alpha-preview
```

The script builds the signed FOSS release from your current working tree,
verifies the package and signing certificate, then uploads the APK and
checksum to the fixed `alpha-preview` prerelease (`scripts/publish-alpha-preview`
still checks the legacy `in.devos.browser` package name unless updated for `in.devos.rachana`).
For an APK you already built, pass its path as the only argument.
Set `APKSIGNER` if the SDK signing tool is outside your PATH and SDK
directory.

## Desktop Builds (`desktop/`)

### Shared Pure-Java Core (`desktop/common/`)

Requires **JDK 17**:

```sh
# macOS / Linux
sh desktop/common/build-core.sh
sh desktop/common/test-core.sh

# Windows (cmd)
desktop\windows\build-windows-core.bat
```

Outputs `desktop/build/browseros-core.jar` (`in.devos.browser.desktop.DesktopCoreMain`, shared across macOS, Windows, and Linux shells, including Wave 6 `bookmarks_import_chromium` and `DevOsServerGuard`-protected local MCP tooling).

### macOS App (`desktop/macos/`) — SwiftUI + WKWebView

Requires **JDK 17** and Xcode Command Line Tools (`swift`, `swiftc`, `iconutil`, `codesign`):

```sh
sh desktop/build-macos.sh
codesign --verify --deep --strict desktop/build/Rachana.app
open desktop/build/Rachana.app
```

### Windows Shell (`desktop/windows/`) — authored on macOS; built via CI or native Windows hosts

Requires **JDK 17**, **.NET 8 SDK**, and **Microsoft Edge WebView2 Runtime** (preinstalled on Windows 11):

```bat
desktop\windows\build-windows-core.bat
dotnet build desktop/windows/BrowserOS.Windows.csproj -c Release
```

Or publish a standalone `win-x64` package on Windows:

```powershell
powershell -ExecutionPolicy Bypass -File desktop\windows\build-windows.ps1
```

### Linux Shell (`desktop/linux/`) — authored & statically verified on macOS; runtime launch on native Linux hosts

Requires **JDK/JRE 17+**, **Python 3**, **PyGObject (`gi`)**, **GTK 3**, and **WebKit2GTK** (`4.1` preferred, `4.0` supported as fallback; see [desktop/linux/README.md](desktop/linux/README.md) for package names):

```sh
./desktop/linux/build-linux.sh --check-only
./desktop/linux/build-linux.sh
```
