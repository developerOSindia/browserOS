# Rachana Accessibility & Everyday Usability Guide (formerly browserOS)

## Built-In Reading & Comfort Controls
Open **Menu → Settings & Themes → Accessibility & Reading Comfort**:
- **Webpage Text Size (`85%–180%`)**: Applied to browser tabs and Reader Mode (clamped via `AccessibilityPrefs`).
- **High Contrast Borders & Text**: Switches Reader Mode to pure black/white ink and stronger borders. States across browserOS use text labels and icons alongside color, never color alone.
- **Extra Line & Word Spacing**: Increases line height and letter spacing inside Reader Mode.
- **Reduce Motion & Animations**: App toggle (`reduced_motion`) combined with Android's system `ANIMATOR_DURATION_SCALE == 0` check inside `AppleMotion.kt`.
- **Simple / Family Mode**: Optional, reversible calm 4-tile Home screen with larger controls and **Check a Link**. It simplifies navigation — it does **not** implement device-level parental website blocking.
- **Data Saver (No Images)**: Blocks webpage image downloads for faster, lower-bandwidth browsing.

## Read Aloud (`ReadAloudController`)
Available inside both **Reader Mode (`Listen`)** and **Page Actions (`Read Aloud`)**:
- Uses Android's on-device `TextToSpeech` engine (no audio leaves your phone).
- Supports **Play**, **Pause / Resume** (sentence-accurate), **Stop**, adjustable **speed (`0.75×–2.0×`)**, and **installed offline voice/language selection**.
- **Sentence highlighting**: Highlights the active sentence inside Reader Mode using a warm highlight span. WebView-level word-by-word highlighting is not implemented; Reader Mode is recommended for visual tracking.
- **Setup**: If your device lacks English, Hindi, or another language voice, install speech data under **Android Settings → System → Languages → Text-to-speech output**.

## Contextual Page Actions & Translation
Tap `✦` on the top bar or **Menu → Page Actions & AI Helper**:
- **Summarize / Explain Simply / Explain Term / Study & Quiz**: Offers **Concise**, **Detailed**, and **Simple** modes; strips private `<think>` reasoning tags; preserves source URLs and flags uncertainty/missing evidence.
- **External Provider Consent**: When a configured cloud BYO API provider will be called, browserOS displays the provider name, page host, and character count and asks **Send Once** before transmitting page text. Local GGUF models and offline extractors send zero network data.
- **Key Details**: On-device extraction of dates, fees/amounts, emails, phones, requirements, and hedging phrases — always accompanied by a reminder to verify on the original page.
- **Explain Form**: Plain-language description of visible non-sensitive form fields; skips passwords, OTPs, payment fields, hidden inputs, and Aadhaar/PAN fields.
- **Video Summary**: Runs **only** when the HTML5 `<video>` element exposes readable captions/transcript cues; otherwise states the limitation honestly.
- **Translation**: Available when a local GGUF model or configured BYO AI provider is active (requests an original excerpt alongside the translation). Offline translation without a model/key is reported as unavailable.

## Profiles, Collections, Checklists & Page Watches
- **Profiles**: `Personal`, `Work`, `Research`, `Study`, and `Family` separate preferences, bookmarks, and workspace notes logically. **Important limit**: Android System WebView shares cookies across non-private profiles — use **Private Browsing (`:private`)** for isolated sessions.
- **Collections, Compare & Checklists** (`Knowledge` screen): Organize items by `#collection` tags, export Markdown, delete with **Undo** snackbar, compare 2+ items side by side with missing-field warnings, and turn goals into checklists (`SUGGESTED` steps stay distinct from user-confirmed `DONE` items).
- **Page Watch**: Requires public HTTPS URLs and explicit user consent; uses `JobScheduler` with collision-free job slots, generation-checked atomic storage (`PageWatchStore.WatchCoordinator` with synchronous `.commit()` writes), post-fetch privacy re-checks, and pinned HTTPS title checks (min **60m** interval, capped at **24 checks/day** enforced at runtime). The first check saves a baseline (`INITIAL_BASELINE`) before reporting changes (`CHANGED`/`UNCHANGED`/`FAILED`/`UNSUPPORTED`). Disabling or removing a watch cancels only its job slot without resurrecting deleted/disabled watches, and schedule failures report `SCHEDULE_FAILED`. While **Zero History Tracking** is enabled, watches are **not scheduled** (`UNSCHEDULED_ZERO_HISTORY` — no background checks or reminders run).

## Agent Screen Accessibility & Recovery UX (`AgentScreenKt`)
- **Touch targets & labels**: Top bar controls, provider disclosure pill, `Pause`/`Resume`, `Take Over`, `Stop`, recovery `Review Tab`, composer Send/Stop buttons, and dialog actions use `48dp` minimum touch targets with explicit `contentDescription` / `semantics` labels.
- **Reduced motion & typography**: Step cards and live-status transitions respect `rememberReduceMotion()` (combining app setting + system `ANIMATOR_DURATION_SCALE`); UI copy uses scalable `sp` units.
- **Honest status & color independence**: `OUTCOME_UNKNOWN` displays `"Outcome unknown; review required"` alongside a `?` icon badge and recovery card distinguishing known completed steps from uncertain state (never auto-retrying ambiguous side effects).
- **Pending manual checks**: TalkBack focus traversal order, 1.5x–2.0x font-scale wrapping, and Android Accessibility Scanner contrast verification remain pending on a physical device.
