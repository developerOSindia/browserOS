@echo off
call "%~dp0..\common\build-core.bat"
if errorlevel 1 exit /b 1
echo.
echo Run the shared core with:
echo   java -jar desktop\build\browseros-core.jar --filters common\assets\light.txt
