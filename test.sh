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
    src/in/devos/browser/agent/AgentCancellationToken.java \
    src/in/devos/browser/agent/AgentMemory.java \
    src/in/devos/browser/agent/AgentAuditLog.java \
    src/in/devos/browser/agent/PermissionGateway.java \
    src/in/devos/browser/agent/AgentController.java \
    src/in/devos/browser/agent/SkillRegistry.java \
    src/in/devos/browser/agent/AgentStudio.java \
    src/in/devos/browser/ai/SmartModelRouter.java \
    src/in/devos/browser/ai/ResourceManager.java \
    src/in/devos/browser/ai/DevOsServerGuard.java \
    tests/*.java
java -ea -cp build/tests in.devos.browser.PolicyTest
java -ea -cp build/tests in.devos.browser.MediaTest
java -ea -cp build/tests in.devos.browser.AgentPrivacyTest
