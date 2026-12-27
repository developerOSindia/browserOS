#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
mkdir -p build
if [ ! -f build/test.jks ]; then
    (umask 077; keytool -genkeypair -keystore build/test.jks -storepass android -keypass android -alias test -keyalg RSA -validity 3650 -dname "CN=DevOS Local Test")
fi
"${GRADLE:-gradle}" --no-daemon assembleDebug
cp build/outputs/apk/debug/DevOSBrowser-debug.apk build/DevOS.apk
