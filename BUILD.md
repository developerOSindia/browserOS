# Building browserOS

Use the canonical browserOS project root with JDK 17, Android SDK Platform 36,
and Build Tools 35.0.1. The checked-in wrapper pins Gradle 8.13.

Run the JVM suites and build a signed debug APK:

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

CI sets `BROWSEROS_CI_DEBUG=true` to use the Android Gradle Plugin's disposable
debug signing identity on the runner. CI APKs cannot update locally signed
installations. CI runs wrapper validation, JVM suites, extension validation,
credential pattern checks, Android lint, and debug assembly.

Gradle writes intermediate files and APKs under `build/`. Keep verified APKs
and their checksums in the ignored `release-artifacts/` directory. Preview
local cleanup with `scripts/clean-local --dry-run`. Run
`scripts/clean-local --apply` after builds finish to remove disposable build
and project cache directories.

## Publish the alpha preview

Sign the alpha APK with the existing browserOS certificate. Sign in to
`gh` with release access to the repository and run:

```sh
scripts/publish-alpha-preview path/to/signed-alpha.apk
```

Set `APKSIGNER` if the Android SDK signing tool is outside your PATH and
SDK directory. The script updates the APK and checksum on the fixed
`alpha-preview` prerelease and verifies GitHub's asset hashes. Run it for
each alpha you want the README to serve. Individually tagged releases
remain available separately.
