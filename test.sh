#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p build/tests
javac -d build/tests \
    src/in/devos/browser/Policy.java \
    src/in/devos/browser/Hls.java \
    src/in/devos/browser/privacy/*.java \
    src/in/devos/browser/agent/AgentMode.java \
    src/in/devos/browser/agent/RiskLevel.java \
    src/in/devos/browser/agent/AgentTool.java \
    src/in/devos/browser/agent/ToolRegistry.java \
    src/in/devos/browser/agent/AgentAction.java \
    src/in/devos/browser/agent/AgentActionParser.java \
    src/in/devos/browser/agent/AgentPageGuard.java \
    src/in/devos/browser/agent/AgentTaskState.java \
    src/in/devos/browser/agent/ToolResult.java \
    src/in/devos/browser/agent/ApprovalRequest.java \
    src/in/devos/browser/agent/PageObservation.java \
    src/in/devos/browser/agent/PageObserverExtension.java \
    src/in/devos/browser/agent/AgentCancellationToken.java \
    src/in/devos/browser/agent/AgentMemory.java \
    src/in/devos/browser/agent/AgentAuditLog.java \
    src/in/devos/browser/agent/JsActionOutcome.java \
    src/in/devos/browser/agent/NavigationTracker.java \
    src/in/devos/browser/agent/PermissionGateway.java \
    src/in/devos/browser/agent/AgentController.java \
    src/in/devos/browser/agent/SkillRegistry.java \
    src/in/devos/browser/agent/AgentStudio.java \
    src/in/devos/browser/agent/AgentHandoff.java \
    src/in/devos/browser/agent/BotMemoryStore.java \
    src/in/devos/browser/agent/AgentInbox.java \
    src/in/devos/browser/agent/McpClient.java \
    src/in/devos/browser/ai/SmartModelRouter.java \
    src/in/devos/browser/ai/ResourceManager.java \
    src/in/devos/browser/ai/DevOsServerGuard.java \
    src/in/devos/browser/ai/NativeInferenceRuntime.java \
    src/in/devos/browser/ai/ModelDownloadVerifier.java \
    src/in/devos/browser/automation/*.java \
    src/in/devos/browser/knowledge/*.java \
    src/in/devos/browser/connectivity/*.java \
    src/in/devos/browser/engine/*.java \
    src/in/devos/browser/extensions/api/*.java \
    src/in/devos/browser/extensions/sandbox/*.java \
    src/in/devos/browser/extensions/permissions/*.java \
    src/in/devos/browser/extensions/compatibility/*.java \
    src/in/devos/browser/extensions/storage/*.java \
    src/in/devos/browser/extensions/installer/*.java \
    src/in/devos/browser/extensions/updater/*.java \
    src/in/devos/browser/extensions/registry/*.java \
    src/in/devos/browser/extensions/runtime/ExtensionAuditLog.java \
    src/in/devos/browser/extensions/runtime/ExtensionMessageBus.java \
    src/in/devos/browser/extensions/runtime/ExtensionRuntime.java \
    src/in/devos/browser/extensions/runtime/ExtensionToolbarManager.java \
    tests/stubs/org/json/*.java \
    tests/*.java
java -ea -cp build/tests in.devos.browser.PolicyTest
java -ea -cp build/tests in.devos.browser.MediaTest
java -ea -cp build/tests in.devos.browser.AgentPrivacyTest
java -ea -cp build/tests in.devos.browser.ExtensionTest
java -ea -cp build/tests in.devos.browser.PlatformSuiteTest
java -ea -cp build/tests in.devos.browser.SecurityAuditRegressionTest
java -ea -cp build/tests in.devos.browser.LinkSafetyTest
java -ea -cp build/tests in.devos.browser.AgentPageGuardTest
java -ea -cp build/tests in.devos.browser.AgentRuntimeTest
java -ea -cp build/tests in.devos.browser.EverydayAccessibilityTest
java -ea -cp build/tests in.devos.browser.ReviewFixesTest
java -ea -cp build/tests in.devos.browser.BotTeamTest
java -ea -cp build/tests in.devos.browser.ModelDownloadVerifierTest
java -ea -cp build/tests in.devos.browser.TrustBoundaryRegressionTest
java -ea -cp build/tests in.devos.browser.AgentEvalSuiteTest
java -ea -cp build/tests in.devos.browser.SitePermissionPolicyTest
java -ea -cp build/tests in.devos.browser.BookmarkStoreTest
java -ea -cp build/tests in.devos.browser.PlaybackAndDownloadTest
