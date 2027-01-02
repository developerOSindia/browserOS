# Rachana Release Process (formerly browserOS)

This document defines the clean-checkout build, verification, signing, publishing, supported-version policy, and dependency-update workflow for `browserOS`.

See also: [BUILD.md](../../BUILD.md), [GOVERNANCE.md](../../GOVERNANCE.md), [THIRD_PARTY_LICENSES.md](../../THIRD_PARTY_LICENSES.md), and [DEPENDENCY_INVENTORY.md](../audits/DEPENDENCY_INVENTORY.md).

## 1. Clean-Checkout Build & Pinned Toolchain Verification

Start from a clean checkout of the canonical repository root and confirm the pinned toolchain before building release artifacts:

| Component | Expected Version | Source of Truth |
| --- | --- | --- |
| JDK | `17` (Temurin or equivalent) | `build.gradle` (`sourceCompatibility`, `targetCompatibility`, `jvmToolchain(17)`) |
| Gradle wrapper | `8.13` | `gradle/wrapper/gradle-wrapper.properties` (`distributionSha256Sum=20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78`) |
| Android SDK Platform | `36` (`compileSdk 36`, `targetSdk 36`) | `build.gradle` |
| Android Build Tools | `35.0.1` | `build.gradle` |
| Target ABI | `arm64-v8a` | `build.gradle` (`ndk.abiFilters`) |
| Min Android version | Android 10 (`minSdk 29`) | `build.gradle` |

Verify locally:

```sh
java -version
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon --version
```

Never disable `validateDistributionUrl=true` or remove `distributionSha256Sum` from `gradle/wrapper/gradle-wrapper.properties`.

## 2. Source-to-Binary Release Procedure

Run every step below from the repository root on the exact commit being released:

1. **Run pure-Java unit & security regression suites:**
   ```sh
   sh test.sh
   ```
2. **Run evaluation harness (when present in the checkout):**
   ```sh
   sh scripts/run-evals
   ```
3. **Validate all built-in extensions and SDK examples:**
   ```sh
   for d in extensions/built-in/* sdk/examples/*; do
     if [ -f "$d/manifest.json" ]; then
       python3 scripts/validate-extension "$d"
     fi
   done
   ```
4. **Run repository artifact and credential pattern checks:**
   ```sh
   python3 scripts/check-repository
   ```
5. **Run Android lint and debug assembly checks:**
   ```sh
   ./gradlew --no-daemon lintStandardDebug lintFossDebug
   ./gradlew --no-daemon assembleFossDebug assembleStandardDebug
   ```
6. **Build release APK(s) with the release signing identity:**
   Configure the ignored keystore under `signing/test.jks` (or set `BROWSEROS_KEYSTORE`) and provide credentials via `signing/local.properties` or environment variables (`BROWSEROS_STORE_PASSWORD`, `BROWSEROS_KEY_ALIAS`, `BROWSEROS_KEY_PASSWORD`).
   ```sh
   BROWSEROS_CI_DEBUG=false ./gradlew --no-daemon assembleFossRelease
   ```
   - Never commit keystores, passwords, APKs, or AABs.
   - CI sets `BROWSEROS_CI_DEBUG=true` to use a disposable runner-generated debug key; CI APKs cannot update locally signed installs.
7. **Verify signature, package metadata, and generate `SHA256SUMS`:**
   ```sh
   apksigner verify --print-certs build/outputs/apk/foss/release/browserOS-foss-release.apk
   aapt dump badging build/outputs/apk/foss/release/browserOS-foss-release.apk | grep '^package:'
   shasum -a 256 build/outputs/apk/foss/release/browserOS-foss-release.apk > SHA256SUMS
   ```
   For the fixed `alpha-preview` prerelease, `scripts/publish-alpha-preview` automates building `assembleFossRelease`, verifying the expected release certificate SHA-256 digest (`a54faf25d221dd52625856d6a906cbbc4bb7473a655d03a911eb16441449ad9c`), confirming package name/alpha version, generating `SHA256SUMS`, uploading both assets with `gh`, and checking uploaded digests.
8. **Write honest release notes:**
   Include:
   - Exact version (`versionName`, `versionCode`), flavor (`foss` / `standard`), and git commit SHA.
   - `SHA256SUMS` values and signing certificate note.
   - Verification results (JVM tests, lint, emulator/device tests run, eval status).
   - Known limitations (e.g., WebView DNS-pinning limitation, `smollm2-360m` unverified opt-in, OS-supplied WebView dependency).
   - License & third-party summary referencing [THIRD_PARTY_LICENSES.md](../../THIRD_PARTY_LICENSES.md) (engineering finding, not legal advice).

## 3. Supported Versions Policy

| Release Line | Status | Support Scope |
| --- | --- | --- |
| Current alpha prerelease (`1.0.0-alpha.x`, `arm64-v8a`, Android 10+) | Active | Security fixes, bug triage, and preview updates |
| Older alpha snapshots / arbitrary feature branches | Unsupported | Upgrade to the latest published alpha preview |

No long-term support (LTS) branch exists while `browserOS` is in alpha.

## 4. Dependency Update Workflow

When updating Gradle plugins, Maven dependencies, bundled assets, or model catalog entries:

1. Update the pinned coordinate/version in `build.gradle` (or `gradle/wrapper/gradle-wrapper.properties` with its updated `distributionSha256Sum`).
2. Regenerate the resolved runtime inventory:
   ```sh
   ./gradlew --no-daemon :dependencies --configuration fossReleaseRuntimeClasspath > build/foss-deps.txt
   ```
3. Reconcile [docs/audits/DEPENDENCY_INVENTORY.md](../audits/DEPENDENCY_INVENTORY.md) and [THIRD_PARTY_LICENSES.md](../../THIRD_PARTY_LICENSES.md) (marking license findings as engineering findings, not legal advice).
4. Run `sh test.sh`, `sh scripts/run-evals`, `python3 scripts/check-repository`, lint, and debug/release builds.
5. **CI supply-chain recommendation:** `.github/workflows/ci.yml` currently references third-party GitHub Actions by floating major version tags (`@v4`, `@v3`, `@v2`). Maintainers should pin every action to a full commit SHA and update them via reviewed dependency PRs.
