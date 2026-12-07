@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\setup-toss-test.ps1"
exit /b %errorlevel%
