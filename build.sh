#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
if [ ! -f "${BROWSEROS_KEYSTORE:-signing/test.jks}" ]; then
    echo "The existing browserOS debug signing key is required. Set BROWSEROS_KEYSTORE or restore signing/test.jks." >&2
    exit 1
fi
FLAVOR="${FLAVOR:-Standard}"
"${GRADLE:-./gradlew}" --no-daemon "assemble${FLAVOR}Debug"
LOWER="$(echo "$FLAVOR" | tr '[:upper:]' '[:lower:]')"
cp "build/outputs/apk/${LOWER}/debug/browserOS-${LOWER}-debug.apk" build/browserOS.apk
