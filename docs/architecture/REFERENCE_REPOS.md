# Reference Repositories & Technology Evaluation

This document evaluates the 50 curated mobile, UI, animation, icon, and architecture repositories suggested for **browserOS** (`in.devos.browser`), a **native Java Android** browser using **WebView**, **Media3**, **SQLite**, and in-process **`llamacpp-kotlin`**.

> **Engineering Principle:** Never blindly bundle incompatible cross-platform or iOS-only frameworks into a native Java Android browser. Each repository below is categorized honestly by actual fit, APK size impact, and licensing.

---

## 1. Adopted Now (Zero Dependency Bloat)

| Repository | How browserOS Uses It |
| --- | --- |
| [lucide-icons/lucide](https://github.com/lucide-icons/lucide) | Core 24dp monochrome vector icons in `res/drawable/` refreshed to consistent `1.75dp` stroke, rounded caps/joins, and optical balance (MIT). |
| [feathericons/feather](https://github.com/feathericons/feather) | Minimalist navigation icon geometry aligned with Lucide across `back`, `forward`, `home`, `search`, `menu`, `plus`, `close`, `reload`, `download`, `bookmark`, `shield`, `globe`, `lock`, `unlock`, `play`, `assistant`. |
| [tabler/tabler-icons](https://github.com/tabler/tabler-icons) | Icon style reference for future specialized tools & browserOS Hub category icons. |
| [material-components/material-components-android](https://github.com/material-components/material-components-android) | Material 3 spacing (`4/8/12/16/24dp`), `48dp` minimum touch targets, tonal surfaces, and ripple feedback codified in `src/in/devos/browser/ui/DesignTokens.java`. |
| [shadcn-ui/ui](https://github.com/shadcn-ui/ui) & [radix-ui/primitives](https://github.com/radix-ui/primitives) | Surface hierarchy, subtle `1dp` border tokens, pill badges (`LIVE`/`BETA`/`ALPHA`), and accessible interaction primitives mirrored in `DesignTokens.java` & `Theme.java`. |
| [tailwindlabs/tailwindcss](https://github.com/tailwindlabs/tailwindcss) | Utility spacing/radius scale (`SPACE_XS..2XL`, `RADIUS_SM..PILL`) adapted into Android Java tokens. |
| [nextlevelbuilder/ui-ux-pro-max-skill](https://github.com/nextlevelbuilder/ui-ux-pro-max-skill) | Visual hierarchy, contrast, glassmorphism, and mobile-first UX patterns applied to Home, Main Menu, Local Models, and AI Chat. |
| [alexpate/awesome-design-systems](https://github.com/alexpate/awesome-design-systems) | Reference for consistent brand token naming across `Theme.java` and `SpatialEffects.java`. |

---

## 2. Recommended Next Android Evaluations

| Repository | Purpose | Impact / Notes |
| --- | --- | --- |
| [airbnb/lottie-android](https://github.com/airbnb/lottie-android) | Smooth vector animations (AI thinking orb, onboarding, Privacy Shield pulse). | Adds ~300 KB AAR; evaluate when adding animated onboarding assets. Currently covered by GPU-accelerated `SpatialEffects.java`. |
| [square/retrofit](https://github.com/square/retrofit) | Typed HTTP client for AI providers, browserOS Hub catalog fetch, and filter-list updates. | Good candidate if replacing manual `HttpURLConnection` clients across providers. |
| [coil-kt/coil](https://github.com/coil-kt/coil) | Fast async image loading for favicons, media thumbnails, and Hub cards. | Kotlin-first; evaluate lightweight Java-friendly alternative or keep custom cache if staying pure Java. |
| [fastlane/fastlane](https://github.com/fastlane/fastlane) | Automated emulator screenshot capture, changelog generation, and Play Store/GitHub releases. | Ideal for CI release automation once release signing is configured. |

---

## 3. Architecture & Learning References (Study Only)

| Repository | Relevance to browserOS |
| --- | --- |
| [android/nowinandroid](https://github.com/android/nowinandroid) | Modularization, offline-first repository pattern, and test organization. |
| [android/architecture-samples](https://github.com/android/architecture-samples) | Clean separation between data, domain, and UI layers. |
| [android/compose-samples](https://github.com/android/compose-samples) | UI pattern reference if browserOS ever adopts Jetpack Compose incrementally. |
| [ankidroid/Anki-Android](https://github.com/ankidroid/Anki-Android) | Large open-source Android app governance, localization, and contributor docs. |
| [JStumpp/awesome-android](https://github.com/JStumpp/awesome-android) | Curated directory for evaluating future Android libraries. |
| [pcqpcq/open-source-android-apps](https://github.com/pcqpcq/open-source-android-apps) | Real-world open-source Android browser/media/privacy reference apps. |
| [kamranahmedse/developer-roadmap](https://github.com/kamranahmedse/developer-roadmap) | Long-term Android & UX engineering reference. |

---

## 4. Not Applicable to Current Native Java Android App

These are excellent projects, **not** compatible dependencies for a native Java Android WebView/Media3/llama.cpp browser without rewriting the app from scratch:

- **Cross-Platform Frameworks (would replace Android Java/WebView core):** `flutter/flutter`, `facebook/react-native`, `expo/expo`, `ionic-team/ionic-framework`, `ionic-team/capacitor`, `dotnet/maui`, `JetBrains/compose-multiplatform`, `NativeScript/NativeScript`, `react-navigation/react-navigation`, `invertase/react-native-firebase` (also contradicts browserOS's no-mandatory-cloud/analytics privacy principle).
- **React Native / Expo UI & Animation Kits:** `react-native-elements`, `react-native-paper`, `tamagui/tamagui`, `gluestack/gluestack-ui`, `lottie-react-native`, `react-native-reanimated`, `react-native-skia`, `Appllama/appllama-skills`, `ExpoKit/ExpoKit`.
- **iOS / Swift Only:** `airbnb/lottie-ios`, `Alamofire/Alamofire`, `onevcat/Kingfisher`, `SnapKit/SnapKit`, `pointfreeco/swift-composable-architecture`, `vsouza/awesome-ios`, `vlondon/awesome-swiftui`, `dkhamsing/open-source-ios-apps`, `kickstarter/ios-oss`.
- **Other-Ecosystem Awesome Lists:** `Solido/awesome-flutter`, `jondot/awesome-react-native`.
