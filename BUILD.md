# BUILD.md

## Requirements
- JDK 17
- Gradle 8.13
- Android SDK Platform 36 & Build Tools 35.0.1

## Commands

Run pure-Java unit tests (`PolicyTest`, `MediaTest`, `AgentPrivacyTest`):
```sh
sh test.sh
```

Build debug APK (defaults to `Standard` flavor; override with `FLAVOR=Foss|Standard|Pro|Dev`):
```sh
export ANDROID_HOME=/path/to/android-sdk
sh build.sh
FLAVOR=Foss sh build.sh
```

Build Android App Bundle (FOSS):
```sh
gradle --no-daemon bundleFossDebug
```
