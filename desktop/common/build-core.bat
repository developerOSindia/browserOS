@echo off
setlocal
set ROOT=%~dp0..\..
set DESK=%ROOT%\desktop
set OUT=%DESK%\build\core-classes
set JAR=%DESK%\build\browseros-core.jar

if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%"

javac -encoding UTF-8 --release 17 -d "%OUT%" ^
  "%ROOT%\tests\stubs\org\json\JSONException.java" ^
  "%ROOT%\tests\stubs\org\json\JsonParser.java" ^
  "%ROOT%\tests\stubs\org\json\JSONObject.java" ^
  "%ROOT%\tests\stubs\org\json\JSONArray.java" ^
  "%ROOT%\common\src\in\devos\browser\Policy.java" ^
  "%ROOT%\common\src\in\devos\browser\Offline.java" ^
  "%ROOT%\common\src\in\devos\browser\privacy\PrivacyEngine.java" ^
  "%ROOT%\common\src\in\devos\browser\privacy\PinnedHttpsClient.java" ^
  "%ROOT%\common\src\in\devos\browser\privacy\FilterSubscriptionManager.java" ^
  "%ROOT%\common\src\in\devos\browser\privacy\SitePermissionPolicy.java" ^
  "%ROOT%\common\src\in\devos\browser\connectivity\DropProtocol.java" ^
  "%ROOT%\common\src\in\devos\browser\connectivity\WebDavSyncPlan.java" ^
  "%ROOT%\common\src\in\devos\browser\extensions\api\SimpleJson.java" ^
  "%ROOT%\common\src\in\devos\browser\extensions\api\ExtensionPermission.java" ^
  "%ROOT%\common\src\in\devos\browser\extensions\sandbox\ExtensionSandbox.java" ^
  "%ROOT%\common\src\in\devos\browser\extensions\api\ExtensionManifest.java" ^
  "%ROOT%\common\src\in\devos\browser\extensions\installer\ExtensionValidator.java" ^
  "%ROOT%\common\src\in\devos\browser\engine\BookmarkStore.java" ^
  "%ROOT%\common\src\in\devos\browser\engine\DownloadQueuePolicy.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\RiskLevel.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\AgentMode.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\AgentTool.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\ToolRegistry.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\AgentStudio.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\AgentAction.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\PermissionGateway.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\AgentMemory.java" ^
  "%ROOT%\common\src\in\devos\browser\agent\AgentActionParser.java" ^
  "%ROOT%\common\src\in\devos\browser\ai\DevOsServerGuard.java" ^
  "%DESK%\common\src\in\devos\browser\DesktopPolicyBridge.java" ^
  "%DESK%\common\src\in\devos\browser\desktop\DesktopMcpServer.java" ^
  "%DESK%\common\src\in\devos\browser\desktop\DesktopCoreMain.java"

if errorlevel 1 exit /b 1
jar cfe "%JAR%" in.devos.browser.desktop.DesktopCoreMain -C "%OUT%" .
if errorlevel 1 exit /b 1
echo Built %JAR%
