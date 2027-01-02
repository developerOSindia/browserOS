# Rachana Extension Development Guide (formerly browserOS)

browserOS supports **declarative v1 extensions** (`manifest_version: 1`) designed for security, low memory, and predictable behavior on Android WebView.

## Structure
```
my-extension/
├── manifest.json
├── content.css
├── README.md
└── LICENSE
```

## Validate & Package
```sh
./scripts/validate-extension my-extension/
./scripts/package-extension my-extension/ my-extension.zip
```

Install the resulting `.zip` via **browserOS → Menu → Extensions → + ZIP**. Every requested permission is reviewed explicitly before installation.

## Built-in extension inventory

The six directories under `extensions/built-in/` describe the extensions
registered by the Android runtime. The adjacent files document built-in
behavior and serve as validation inputs. The APK continues to register its
built-ins through `ExtensionManager`.

| Manifest | Installed behavior |
| --- | --- |
| `dark-mode/` | Applies dark-mode CSS to matching HTTPS pages. |
| `reader-focus/` | Hides common distractions and constrains article width with CSS on matching HTTPS pages. |
| `privacy-shield/` | Exposes the browser's native privacy dashboard. |
| `url-cleaner/` | Describes the native tracking-parameter cleanup. The browser's URL-cleaning setting controls the behavior. The manifest carries no redirect rules. |
| `web-clipper/` | Declares the native tool that saves active page text in the offline Knowledge Library. |
| `developer-tools/` | Exposes the browser's offline JSON, hashing, Base64 and regex tools. |
