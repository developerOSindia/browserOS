#!/bin/sh
set -eu
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DESK="$ROOT/desktop"
OUT="$DESK/build/core-classes"
JAR="$DESK/build/browseros-core.jar"

if [ -z "${JAVA_HOME:-}" ]; then
  if [ -f "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home/lib/jvm.cfg" ]; then
    JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
  elif [ -f "/usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home/lib/jvm.cfg" ]; then
    JAVA_HOME="/usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
  elif [ -f "/private/tmp/amazon-corretto-17.jdk/Contents/Home/lib/jvm.cfg" ]; then
    JAVA_HOME="/private/tmp/amazon-corretto-17.jdk/Contents/Home"
  fi
fi
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAR_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}jar"

rm -rf "$OUT"
mkdir -p "$OUT"

"$JAVAC" -encoding UTF-8 --release 17 -d "$OUT" \
  "$ROOT/tests/stubs/org/json/JSONException.java" \
  "$ROOT/tests/stubs/org/json/JsonParser.java" \
  "$ROOT/tests/stubs/org/json/JSONObject.java" \
  "$ROOT/tests/stubs/org/json/JSONArray.java" \
  "$ROOT/common/src/in/devos/browser/Policy.java" \
  "$ROOT/common/src/in/devos/browser/Offline.java" \
  "$ROOT/common/src/in/devos/browser/privacy/PrivacyEngine.java" \
  "$ROOT/common/src/in/devos/browser/privacy/PinnedHttpsClient.java" \
  "$ROOT/common/src/in/devos/browser/privacy/FilterSubscriptionManager.java" \
  "$ROOT/common/src/in/devos/browser/privacy/SitePermissionPolicy.java" \
  "$ROOT/common/src/in/devos/browser/connectivity/DropProtocol.java" \
  "$ROOT/common/src/in/devos/browser/connectivity/WebDavSyncPlan.java" \
  "$ROOT/common/src/in/devos/browser/extensions/api/SimpleJson.java" \
  "$ROOT/common/src/in/devos/browser/extensions/api/ExtensionPermission.java" \
  "$ROOT/common/src/in/devos/browser/extensions/sandbox/ExtensionSandbox.java" \
  "$ROOT/common/src/in/devos/browser/extensions/api/ExtensionManifest.java" \
  "$ROOT/common/src/in/devos/browser/extensions/installer/ExtensionValidator.java" \
  "$ROOT/common/src/in/devos/browser/engine/BookmarkStore.java" \
  "$ROOT/common/src/in/devos/browser/engine/DownloadQueuePolicy.java" \
  "$ROOT/common/src/in/devos/browser/agent/RiskLevel.java" \
  "$ROOT/common/src/in/devos/browser/agent/AgentMode.java" \
  "$ROOT/common/src/in/devos/browser/agent/AgentTool.java" \
  "$ROOT/common/src/in/devos/browser/agent/ToolRegistry.java" \
  "$ROOT/common/src/in/devos/browser/agent/AgentStudio.java" \
  "$ROOT/common/src/in/devos/browser/agent/AgentAction.java" \
  "$ROOT/common/src/in/devos/browser/agent/PermissionGateway.java" \
  "$ROOT/common/src/in/devos/browser/agent/AgentMemory.java" \
  "$ROOT/common/src/in/devos/browser/agent/AgentActionParser.java" \
  "$ROOT/common/src/in/devos/browser/ai/DevOsServerGuard.java" \
  "$DESK/common/src/in/devos/browser/DesktopPolicyBridge.java" \
  "$DESK/common/src/in/devos/browser/desktop/DesktopMcpServer.java" \
  "$DESK/common/src/in/devos/browser/desktop/DesktopCoreMain.java"

"$JAR_BIN" cfe "$JAR" in.devos.browser.desktop.DesktopCoreMain -C "$OUT" .
echo "Built $JAR"
