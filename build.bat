@echo off
chcp 936 >nul
rem ============================================================
rem  一次编译出两个成品：本地版 + 接口版（一个仓库三个模块）
rem    :core      日历/闹钟核心（两个版本共用）
rem    :app-local 本地版 → BellCalendar-Local-v<VER>.apk
rem    :app-ai    接口版 → BellCalendar-AI-v<VER>.apk
rem  版本号在 build.gradle 的 ext 里改，这里的 VER 只用于给产物起名
rem  本机工具链路径放在 local.bat（已被 .gitignore 排除）
rem ============================================================
setlocal
set VER=1.12
if exist "%~dp0local.bat" call "%~dp0local.bat"
if not defined GRADLE set "GRADLE=gradle.bat"
if not defined GHOME set "GHOME=%USERPROFILE%\.gradle"
set PROJ=%~dp0
if "%PROJ:~-1%"=="\" set PROJ=%PROJ:~0,-1%

echo [1/2] 编译中：core + app-local + app-ai ...
call "%GRADLE%" -p "%PROJ%" --gradle-user-home "%GHOME%" assembleRelease --console=plain
if errorlevel 1 goto :fail

set LOCAL=%PROJ%\app-local\build\outputs\apk\release\app-local-release.apk
set AI=%PROJ%\app-ai\build\outputs\apk\release\app-ai-release.apk
if not exist "%PROJ%\dist" mkdir "%PROJ%\dist" >nul
set OUT1=%PROJ%\dist\BellCalendar-Local-v%VER%.apk
set OUT2=%PROJ%\dist\BellCalendar-AI-v%VER%.apk

echo [2/2] 复制成品到 dist 目录...
copy /y "%LOCAL%" "%OUT1%" >nul
copy /y "%AI%" "%OUT2%" >nul
if errorlevel 1 goto :fail

echo.
echo BUILD OK  (versionCode / versionName 见 build.gradle 的 ext)
echo   本地版：%OUT1%
echo   接口版：%OUT2%
goto :eof

:fail
echo.
echo BUILD FAILED
exit /b 1