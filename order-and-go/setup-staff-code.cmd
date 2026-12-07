@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\setup-staff-code.ps1"
exit /b %errorlevel%
