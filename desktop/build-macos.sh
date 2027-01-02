#!/bin/sh
set -eu
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DESK="$ROOT/desktop"
BUILD="$DESK/build"
APP="$BUILD/Rachana.app"
CONTENTS="$APP/Contents"
MACOS="$CONTENTS/MacOS"
RESOURCES="$CONTENTS/Resources"

if [ -z "${JAVA_HOME:-}" ]; then
  if [ -x "/opt/homebrew/opt/openjdk@17/bin/javac" ]; then
    JAVA_HOME="/opt/homebrew/opt/openjdk@17"
    export JAVA_HOME
  elif [ -x "/usr/local/opt/openjdk@17/bin/javac" ]; then
    JAVA_HOME="/usr/local/opt/openjdk@17"
    export JAVA_HOME
  fi
fi

sh "$DESK/common/build-core.sh"

rm -rf "$APP"
mkdir -p "$MACOS" "$RESOURCES"

# Render Rachana calligraphic र + bindu SVG into AppIcon.icns using native macOS AppKit.
ICONSET="$BUILD/AppIcon.iconset"
rm -rf "$ICONSET"
mkdir -p "$ICONSET"
swift - "$ROOT/branding/browseros-icon.svg" "$ICONSET" <<'SWIFT'
import AppKit
let args = CommandLine.arguments
let svgURL = URL(fileURLWithPath: args[1])
let outDir = URL(fileURLWithPath: args[2])
guard let img = NSImage(contentsOf: svgURL) else {
    fputs("Failed to load SVG icon\n", stderr)
    exit(1)
}
let sizes: [(String, Int)] = [
    ("icon_16x16.png", 16), ("icon_16x16@2x.png", 32),
    ("icon_32x32.png", 32), ("icon_32x32@2x.png", 64),
    ("icon_128x128.png", 128), ("icon_128x128@2x.png", 256),
    ("icon_256x256.png", 256), ("icon_256x256@2x.png", 512),
    ("icon_512x512.png", 512), ("icon_512x512@2x.png", 1024)
]
for (name, px) in sizes {
    let rep = NSBitmapImageRep(
        bitmapDataPlanes: nil, pixelsWide: px, pixelsHigh: px,
        bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
        colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0
    )!
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
    img.draw(in: NSRect(x: 0, y: 0, width: px, height: px), from: .zero, operation: .copy, fraction: 1.0)
    NSGraphicsContext.restoreGraphicsState()
    let data = rep.representation(using: .png, properties: [:])!
    try data.write(to: outDir.appendingPathComponent(name))
}
SWIFT
iconutil -c icns "$ICONSET" -o "$RESOURCES/AppIcon.icns"

# Compile modular native SwiftUI + WKWebView macOS shell.
swiftc -O -parse-as-library \
  -framework SwiftUI -framework AppKit -framework WebKit -framework UniformTypeIdentifiers \
  -o "$MACOS/Rachana" \
  "$DESK"/macos/*.swift

cp "$BUILD/browseros-core.jar" "$RESOURCES/browseros-core.jar"
cp "$ROOT/common/assets/light.txt" "$RESOURCES/light.txt"
mkdir -p "$RESOURCES/extensions"
cp -R "$ROOT/extensions/built-in/"* "$RESOURCES/extensions/"

cat > "$CONTENTS/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key>
  <string>Rachana</string>
  <key>CFBundleDisplayName</key>
  <string>Rachana</string>
  <key>CFBundleIdentifier</key>
  <string>in.devos.rachana.desktop</string>
  <key>CFBundleVersion</key>
  <string>11</string>
  <key>CFBundleShortVersionString</key>
  <string>1.0.0-alpha.1</string>
  <key>CFBundleExecutable</key>
  <string>Rachana</string>
  <key>CFBundleIconFile</key>
  <string>AppIcon</string>
  <key>CFBundlePackageType</key>
  <string>APPL</string>
  <key>LSMinimumSystemVersion</key>
  <string>13.0</string>
  <key>NSHighResolutionCapable</key>
  <true/>
  <key>NSAppTransportSecurity</key>
  <dict>
    <key>NSAllowsLocalNetworking</key>
    <true/>
  </dict>
</dict>
</plist>
PLIST

codesign --force --deep --sign - "$APP"
echo "Built macOS app: $APP"
