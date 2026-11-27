@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul
title WRCG Wireless Dashboard - Source Edition

where node >nul 2>nul
if errorlevel 1 (
    echo.
    echo Node.js 20 or newer is required.
    echo Install it from:
    echo https://nodejs.org/
    echo.
    pause
    exit /b 1
)

node -e "process.exit(Number(process.versions.node.split('.')[0]) >= 20 ? 0 : 1)"
if errorlevel 1 (
    echo.
    echo The installed Node.js version is too old.
    node --version
    echo.
    pause
    exit /b 1
)

if not exist "node_modules\qrcode\package.json" (
    echo Installing local runtime dependencies...
    call npm install
    if errorlevel 1 (
        echo.
        echo Dependency installation failed.
        pause
        exit /b 1
    )
)

echo Starting WRCG Wireless Dashboard...
echo.
node src\desktop-entry.js
set "EXIT_CODE=%ERRORLEVEL%"

if not "%EXIT_CODE%"=="0" (
    echo.
    echo Application exited with code: %EXIT_CODE%
    pause
)
exit /b %EXIT_CODE%
