# browserOS Extension Development Guide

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
