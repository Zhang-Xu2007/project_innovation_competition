@echo off
cd /d "%~dp0"
set "ADB=adb.exe"
if exist "%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe" set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if exist "%~dp0platform-tools\adb.exe" set "ADB=%~dp0platform-tools\adb.exe"
"%ADB%" devices
if errorlevel 1 goto end
for /f "skip=1 tokens=1,2" %%a in ('call "%ADB%" devices') do if "%%b"=="device" (
 "%ADB%" -s %%a reverse tcp:8765 tcp:8765
)
:end
pause
