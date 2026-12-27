#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p build/tests
javac -d build/tests \
    src/in/devos/browser/Policy.java \
    src/in/devos/browser/Hls.java \
    src/in/devos/browser/privacy/*.java \
    src/in/devos/browser/agent/*.java \
    tests/*.java
java -ea -cp build/tests in.devos.browser.PolicyTest
java -ea -cp build/tests in.devos.browser.MediaTest
java -ea -cp build/tests in.devos.browser.AgentPrivacyTest
