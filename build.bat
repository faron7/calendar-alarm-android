@echo off
chcp 936 >nul
rem ============================================================
rem  一次编译出两个版本：标准版 + 接口版
rem  版本号要与 app/build.gradle 里的 versionName 保持一致
rem  本机工具链路径放在 local.bat（已被 .gitignore 排除），
rem  没有 local.bat 时使用环境变量 / PATH 里的 gradle
rem ============================================================
setlocal
set VER=1.04
if exist "%~dp0local.bat" call "%~dp0local.bat"
if not defined GRADLE set "GRADLE=gradle.bat"
if not defined GHOME set "GHOME=%USERPROFILE%\.gradle"
set PROJ=%~dp0
if "%PROJ:~-1%"=="\" set PROJ=%PROJ:~0,-1%

echo [1/2] 编译中，两个变体一起出...
call "%GRADLE%" -p "%PROJ%" --gradle-user-home "%GHOME%" assembleRelease --console=plain
if errorlevel 1 goto :fail

set STD=%PROJ%\app\build\outputs\apk\standard\release\app-standard-release.apk
set API=%PROJ%\app\build\outputs\apk\api\release\app-api-release.apk
set OUT1=%PROJ%\Calendar Alarm (Standard Edition) v%VER%.apk
set OUT2=%PROJ%\Calendar Alarm (Standalone API Service) v%VER%.apk

echo [2/2] 复制成品到项目根目录...
copy /y "%STD%" "%OUT1%" >nul
copy /y "%API%" "%OUT2%" >nul
if errorlevel 1 goto :fail

echo.
echo BUILD OK  (versionCode 见 app/build.gradle)
echo   %OUT1%
echo   %OUT2%
goto :eof

:fail
echo.
echo BUILD FAILED
exit /b 1
