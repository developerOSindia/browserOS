#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p build/tests
javac -d build/tests \
    common/src/in/devos/browser/Policy.java \
    common/src/in/devos/browser/Hls.java \
    common/src/in/devos/browser/privacy/*.java \
    common/src/in/devos/browser/agent/AgentMode.java \
    common/src/in/devos/browser/agent/RiskLevel.java \
    common/src/in/devos/browser/agent/AgentTool.java \
    common/src/in/devos/browser/agent/ToolRegistry.java \
    common/src/in/devos/browser/agent/AgentAction.java \
    common/src/in/devos/browser/agent/AgentActionParser.java \
    common/src/in/devos/browser/agent/AgentPageGuard.java \
    common/src/in/devos/browser/agent/AgentTaskState.java \
    common/src/in/devos/browser/agent/ToolResult.java \
    common/src/in/devos/browser/agent/ApprovalRequest.java \
    common/src/in/devos/browser/agent/PageObservation.java \
    common/src/in/devos/browser/agent/PageObserverExtension.java \
    common/src/in/devos/browser/agent/AgentCancellationToken.java \
    common/src/in/devos/browser/agent/AgentMemory.java \
    common/src/in/devos/browser/agent/AgentAuditLog.java \
    common/src/in/devos/browser/agent/JsActionOutcome.java \
    common/src/in/devos/browser/agent/NavigationTracker.java \
    common/src/in/devos/browser/agent/PermissionGateway.java \
    common/src/in/devos/browser/agent/AgentController.java \
    common/src/in/devos/browser/agent/SkillRegistry.java \
    common/src/in/devos/browser/agent/AgentStudio.java \
    common/src/in/devos/browser/agent/AgentHandoff.java \
    common/src/in/devos/browser/agent/BotMemoryStore.java \
    common/src/in/devos/browser/agent/AgentInbox.java \
    common/src/in/devos/browser/agent/McpClient.java \
    common/src/in/devos/browser/ai/SmartModelRouter.java \
    common/src/in/devos/browser/ai/ResourceManager.java \
    common/src/in/devos/browser/ai/DevOsServerGuard.java \
    common/src/in/devos/browser/ai/NativeInferenceRuntime.java \
    common/src/in/devos/browser/ai/ModelDownloadVerifier.java \
    common/src/in/devos/browser/automation/*.java \
    common/src/in/devos/browser/knowledge/*.java \
    common/src/in/devos/browser/connectivity/*.java \
    common/src/in/devos/browser/engine/*.java \
    common/src/in/devos/browser/extensions/api/*.java \
    common/src/in/devos/browser/extensions/sandbox/*.java \
    common/src/in/devos/browser/extensions/permissions/*.java \
    common/src/in/devos/browser/extensions/compatibility/*.java \
    common/src/in/devos/browser/extensions/storage/*.java \
    common/src/in/devos/browser/extensions/installer/*.java \
    common/src/in/devos/browser/extensions/updater/*.java \
    common/src/in/devos/browser/extensions/registry/*.java \
    common/src/in/devos/browser/extensions/runtime/ExtensionAuditLog.java \
    common/src/in/devos/browser/extensions/runtime/ExtensionMessageBus.java \
    common/src/in/devos/browser/extensions/runtime/ExtensionRuntime.java \
    common/src/in/devos/browser/extensions/runtime/ExtensionToolbarManager.java \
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
