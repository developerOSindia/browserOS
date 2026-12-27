#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
mkdir -p build
if [ ! -f build/test.jks ]; then
    (umask 077; keytool -genkeypair -keystore build/test.jks -storepass android -keypass android -alias test -keyalg RSA -validity 3650 -dname "CN=browserOS Local Test")
fi
FLAVOR="${FLAVOR:-Standard}"
"${GRADLE:-gradle}" --no-daemon "assemble${FLAVOR}Debug"
LOWER="$(echo "$FLAVOR" | tr '[:upper:]' '[:lower:]')"
cp "build/outputs/apk/${LOWER}/debug/browserOS-${LOWER}-debug.apk" build/browserOS.apk
