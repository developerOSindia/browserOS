<p align="center">
  <img src="branding/browseros-logo-dark.svg" alt="browserOS logo" width="460"/>
</p>

# browserOS

**browserOS** (by **developerOS**) is a free, lightweight, local-first Android 10+ autonomous AI browser built on Android System WebView and Media3 ExoPlayer.

- **100% Free** — no mandatory accounts, subscriptions, paywalls, or advertising SDKs.
- **Privacy-first** — HTTPS-only navigation, tracking parameter stripping, HaGeZi Multi LIGHT filter list, and isolated `:private` browsing.
- **Bring Your Own AI** — connect local servers (Ollama, LM Studio, llama.cpp server) or your own API keys (xAI Grok, Gemini, OpenAI, Claude, Groq, OpenRouter, Cloudflare Workers AI, Custom HTTPS), encrypted via Android Keystore.
- **Application ID preserved**: `in.devos.browser` (keeps installed upgrades & user data compatible).

[![Android CI](https://github.com/developerOSindia/browserOS/actions/workflows/android-ci.yml/badge.svg)](https://github.com/developerOSindia/browserOS/actions/workflows/android-ci.yml)

## Download for Android

[Download browserOS 1.0.0-alpha.1](https://github.com/developerOSindia/browserOS/releases/download/v1.0.0-alpha.1-build.251da1d/browserOS-1.0.0-alpha.1.apk) · [SHA-256 checksum](https://github.com/developerOSindia/browserOS/releases/download/v1.0.0-alpha.1-build.251da1d/SHA256SUMS)

This ARM64 APK requires Android 10 or later. CI artifacts use a separate debug key.

## Implemented Features (`1.0.0-alpha.1`)

- **Core Browser**: Multi-tab browsing, recently closed tabs, persistent tab saving, browsing history, bookmarks, find in page, per-tab desktop mode, print to PDF, save articles offline, Share menu (`ACTION_SEND`), document-picker file upload, configurable search engines, `FeatureRegistry`-powered searchable Main Menu, Onboarding, Help Center, English & Hindi UI.
- **Themes & Design System**: Light, Dark, and AMOLED Black themes using developerOS brand tokens (`#000000`, `#1B1B1B`, `#FF3030`, `#FF914D`, `#FFFFFF`, `#00CBE5`).
- **Privacy & Security**: HTTPS upgrade, mixed-content blocking, SSL certificate error rejection, website permission prompts, tracking-parameter stripping (`utm_*`, `fbclid`, `gclid`, etc.), HaGeZi Multi LIGHT static blocklist (`assets/light.txt`, GPLv3), UC-style popup/popunder/redirect blocker with redirect-loop burst guard, custom user block domains (`Policy`), Privacy Shield dashboard, strict JS toggle, isolated `:private` process with `FLAG_SECURE`.
- **Media3 Video Player**: Picture-in-Picture (PiP), buffering spinner, buffered progress bar, live SeekBar preview, system media volume/brightness/pinch-to-zoom/hold-to-2×/accumulating double-tap gestures, screen lock, audio/subtitle track picker, sorted quality picker, HTTP 403/404 retry overlay, resume position, HLS VOD download & AAC muxing.
- **Offline Files & Downloads**: Concurrent download library with HLS segment checkpointing, pause/resume across restarts, virtual folders, rename, search, and `FileProvider` sharing.
- **Extensions & browserOS Hub**: Declarative v1 extension runtime with permission review, isolated storage, ZIP import validation, audit log, 6 built-in extensions (`Dark Mode`, `Reader Focus`, `Privacy Shield`, `URL Cleaner`, `Web Clipper`, `Developer Tools`), `browserOS Hub`, SDK examples, and CLI validator/packager.
- **browserOS AI & Agent**: Unified AI Workspace (`browserOS AI`), guided `Qwen`/GGUF downloader (`LocalModelManager` for Termux `llama-server` / Ollama / LM Studio), Autonomous Agent (`Assistant`, `Copilot`, `Research`, `Scheduled`) with deterministic `PermissionGateway` & audit log, **browserOS Studio** (8 specialized agents), **11 Declarative Skills**, **Streamable HTTP MCP Client & `McpScreen`**, **SmartModelRouter** (6 modes), **browserOS Pulse** (live device & RAM budget inspector), **ResourceManager** (`Eco`/`Balanced`/`Turbo` with safety caps), **Knowledge Library** (SQLite FTS4), **browserOS Search**, **browserOS Spaces** (logical), **Developer Tools** (JSON, SHA-256, Base64, Regex), and **browserOS Lab** flags.

## Build & Test

Requires JDK 17, Gradle 8.13, Android SDK Platform 36, Build Tools 35.0.1.

```sh
sh test.sh
export ANDROID_HOME=/path/to/android-sdk
FLAVOR=Foss sh build.sh      # or FLAVOR=Standard sh build.sh
```

See [BUILD.md](BUILD.md), [ARCHITECTURE.md](ARCHITECTURE.md), [SECURITY.md](SECURITY.md), [AGENT_PERMISSIONS.md](AGENT_PERMISSIONS.md), [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md), [CHANGELOG.md](CHANGELOG.md), [TESTING.md](TESTING.md), [ROADMAP.md](ROADMAP.md), and [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

## Licensing

Original browserOS code is licensed under MIT (`LICENSE`). `assets/light.txt` is the unmodified HaGeZi Multi LIGHT list distributed under GPLv3 (`assets/FILTER-LICENSE.txt`). See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

The canonical project is the `browserOS/` root. The Gradle wrapper is the
default for local builds. See [BUILD.md](BUILD.md) for signing, APK storage,
and cleanup.
