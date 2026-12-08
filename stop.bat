@echo off
rem ============================================================
rem  HR-RAG Windows stop script
rem  Stops only the processes listening on 5173 / 8080 / 6333,
rem  and only when the process name matches node / java / python.
rem  Other programs on those ports are reported but NOT killed.
rem  MySQL80 (automatic service) is intentionally left running.
rem
rem  Usage:  stop.bat            stop the three services
rem          stop.bat /dryrun   only show what would be stopped
rem ============================================================
setlocal enabledelayedexpansion
cd /d "%~dp0"

set "DRY=0"
if /I "%~1"=="/dryrun" set "DRY=1"

echo === HR-RAG stop ===
call :STOP_PORT 5173 node.exe   Frontend-Vite
call :STOP_PORT 8080 java.exe   Backend-SpringBoot
call :STOP_PORT 6333 python.exe Qdrant-Lite

echo.
echo MySQL80 service was NOT stopped (automatic service, keep it running).
echo   To stop it manually as Administrator: net stop MySQL80
echo.
if "%DRY%"=="1" echo [DRYRUN] nothing was killed.
pause
exit /b 0

:STOP_PORT
set "PORT=%~1"
set "EXPECT=%~2"
set "LABEL=%~3"
set "HIT=0"
for /f "tokens=5" %%P in ('netstat -ano ^| findstr /C:":%PORT% " ^| findstr /C:"LISTENING"') do (
    if not defined DONE_%%P (
        set "DONE_%%P=1"
        set "PNAME="
        for /f "tokens=1 delims=," %%N in ('tasklist /FI "PID eq %%P" /NH /FO CSV 2^>nul') do set "PNAME=%%~N"
        if /I "!PNAME!"=="%EXPECT%" (
            set "HIT=1"
            echo   [%PORT%] !PNAME! PID %%P  --^> %LABEL%
            if "%DRY%"=="0" taskkill /PID %%P /F >nul 2>nul
        ) else (
            if defined PNAME (
                echo   [%PORT%] occupied by !PNAME! PID %%P - NOT our service, skipped.
                if "%PORT%"=="6333" echo          If it is Docker: docker stop qdrant
            )
        )
    )
)
if "%HIT%"=="0" echo   [%PORT%] nothing to stop.
goto :eof
