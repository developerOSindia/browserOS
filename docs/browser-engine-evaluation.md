# Browser Engine Evaluation

Comparison for browserOS on Android 10+:

| Criterion | A. Android WebView (Current) | B. GeckoView | C. Custom Chromium |
| --- | --- | --- | --- |
| APK Size Impact | **0 MB** (system-provided, ~12 MB total) | +50–80 MB per ABI | +90–140 MB per ABI |
| RAM Usage | Lowest | Medium–High | High |
| WebExtensions Support | Declarative CSS/rules (partial) | Strong MV2/MV3 subset | Broadest (high maintenance) |
| Security Maintenance | Automatic via Play System / WebView updates | App must ship timely GeckoView updates | Very heavy (rebuild & ship CVE patches) |
| Media3 & Download Library | Already integrated & verified | Requires re-integration | Requires re-integration |
| Private Mode Isolation | `:private` process + `WebView.setDataDirectorySuffix` | First-class containers | Profiles/incognito |
| Recommendation | **Keep for v1.x** | Re-evaluate only for full JS WebExtensions | Out of scope for small independent team |

**Decision**: Retain Android System WebView for lightweight footprint, automatic security patching, and full compatibility with existing Media3, Downloads, AI, and declarative extension features. Any engine migration requires explicit owner approval.
