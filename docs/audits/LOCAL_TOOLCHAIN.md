# Local toolchain

The release checks use JDK 17, Gradle 8.13, Android Platform 36,
Build Tools 35.0.1, and an Android 14 ARM64 emulator. CMake is available.
Android NDK, sdkmanager, Rust and Cargo were not found in the checked SDK
and command paths. Hosted CI uses the runner's sdkmanager. Native inference,
native speech and the Rust ad blocker remain separate implementation work.
