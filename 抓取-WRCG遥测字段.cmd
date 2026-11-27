@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul
title WRCG Telemetry Field Survey

where node >nul 2>nul
if errorlevel 1 (
    echo.
    echo Node.js 20 or newer is required.
    pause
    exit /b 1
)

node -e "process.exit(Number(process.versions.node.split('.')[0]) >= 20 ? 0 : 1)"
if errorlevel 1 (
    echo.
    echo The installed Node.js version is too old.
    node --version
    pause
    exit /b 1
)

node tools\wrcg-field-survey.js %*
set "RESULT=%ERRORLEVEL%"
echo.
pause
exit /b %RESULT%
