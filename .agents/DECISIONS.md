# browserOS — Architecture Decision Records

- **ADR-001 (Preserve `applicationId`)**: Keep `in.devos.browser` across all milestones to preserve upgrades and user data.
- **ADR-002 (Pure-Java testable core engines)**: Core logic (privacy, workflows, inbox, RAG, Drop protocol, WebDAV sync planner, device mesh, browser profiles, `NativeInferenceRuntime` contracts) uses zero-dependency Java so `sh test.sh` runs fast on plain JDK without requiring Android instrumentation.
- **ADR-003 (Zero ad/billing SDKs & 100% free core)**: All flavors (`foss`, `standard`, `pro`, `dev`) remain free with no mandatory accounts, subscriptions, or live ad SDKs.
- **ADR-004 (Native runtime boundary)**: Without Android NDK installed, embedded `llama.cpp` JNI is cleanly isolated behind `NativeInferenceRuntime` with zero fake token stubs.
- **ADR-005 (Android `JobScheduler` over uncached WorkManager)**: Use Android platform `JobScheduler` + SQLite persistence for background tasks so the build remains offline-reproducible and adds zero APK dependency weight.
- **ADR-006 (Honest WebView profile isolation)**: Android WebView shares a process cookie jar unless separated into isolated processes (like `:private`). `BrowserProfile` explicitly discloses logical vs process-level isolation.
- **ADR-007 (Mitigate MIT + GPLv3 licensing)**: Original source is MIT (`LICENSE`); `assets/light.txt` is HaGeZi Multi LIGHT (GPLv3). Tracked transparently in `THIRD_PARTY_LICENSES.md`.
