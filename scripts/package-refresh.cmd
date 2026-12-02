@echo off
rem Double-clickable entry point for the package refresh; all the work is in
rem package-refresh.ps1 next to it. Runbook: package-refresh.md (repo root).
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0package-refresh.ps1" %*
set RC=%ERRORLEVEL%
echo.
echo [package-refresh] exit code %RC%
pause
exit /b %RC%
