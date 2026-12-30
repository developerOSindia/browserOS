@echo off
setlocal
set ROOT=%~dp0..
set DESK=%~dp0
set OUT=%DESK%build\core-classes
set JAR=%DESK%build\browseros-core.jar

if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%"

javac -encoding UTF-8 --release 17 -d "%OUT%" ^
  "%ROOT%\tests\stubs\org\json\JSONException.java" ^
  "%ROOT%\tests\stubs\org\json\JsonParser.java" ^
  "%ROOT%\tests\stubs\org\json\JSONObject.java" ^
  "%ROOT%\tests\stubs\org\json\JSONArray.java" ^
  "%ROOT%\src\in\devos\browser\Policy.java" ^
  "%ROOT%\src\in\devos\browser\Offline.java" ^
  "%ROOT%\src\in\devos\browser\privacy\PrivacyEngine.java" ^
  "%ROOT%\src\in\devos\browser\privacy\PinnedHttpsClient.java" ^
  "%ROOT%\src\in\devos\browser\privacy\FilterSubscriptionManager.java" ^
  "%ROOT%\src\in\devos\browser\privacy\SitePermissionPolicy.java" ^
  "%ROOT%\src\in\devos\browser\extensions\api\SimpleJson.java" ^
  "%ROOT%\src\in\devos\browser\engine\BookmarkStore.java" ^
  "%ROOT%\src\in\devos\browser\engine\DownloadQueuePolicy.java" ^
  "%ROOT%\src\in\devos\browser\agent\RiskLevel.java" ^
  "%ROOT%\src\in\devos\browser\agent\AgentMode.java" ^
  "%ROOT%\src\in\devos\browser\agent\AgentTool.java" ^
  "%ROOT%\src\in\devos\browser\agent\ToolRegistry.java" ^
  "%ROOT%\src\in\devos\browser\agent\AgentStudio.java" ^
  "%ROOT%\src\in\devos\browser\agent\AgentAction.java" ^
  "%ROOT%\src\in\devos\browser\agent\PermissionGateway.java" ^
  "%ROOT%\src\in\devos\browser\agent\AgentMemory.java" ^
  "%ROOT%\src\in\devos\browser\agent\AgentActionParser.java" ^
  "%DESK%\core\src\in\devos\browser\DesktopPolicyBridge.java" ^
  "%DESK%\core\src\in\devos\browser\desktop\DesktopCoreMain.java"

if errorlevel 1 exit /b 1
jar cfe "%JAR%" in.devos.browser.desktop.DesktopCoreMain -C "%OUT%" .
if errorlevel 1 exit /b 1
echo Built %JAR%
