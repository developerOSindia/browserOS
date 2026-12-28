# AGENTS.md

Instructions for AI coding agents working in `browserOS`:

- **Build & test**: Run `sh test.sh` and `sh build.sh` after changes. Keep pure-Java modules (`Policy`, `Hls`, `privacy/*`, `agent/*`) free of Android imports so JVM tests stay fast.
- **Security**: Never bypass SSL errors, weaken `PrivacyEngine.isPublicHttpsUrl`, add arbitrary JS/shell tools to `ToolRegistry`, or persist private-mode data/keys.
- **Monetization**: Never add ad or billing SDKs to the `foss` flavor or show ads in private mode.
- **Truthfulness**: Update `IMPLEMENTATION_STATUS.md` honestly; never mark untested features as tested.

Keep signing credentials under ignored `signing/` or configure
`BROWSEROS_KEYSTORE`. Use the Gradle wrapper. Store verified APKs in ignored
`release-artifacts/`. See [BUILD.md](BUILD.md) for the cleanup procedure.
