@echo off
rem ============================================================
rem  HR-RAG release-package launcher (V2.9.2)
rem  For the ZIP that already contains:
rem    backend\target\hr-rag-backend.jar
rem    frontend\dist
rem    backend\data\qdrant_lite.json
rem
rem  Only JDK + Python + MySQL are required (no Node / no Maven).
rem  scripts\serve_dist.py serves frontend\dist and proxies /api -> 8080.
rem
rem  Before first run: copy backend\application-local.yml.example
rem  to backend\application-local.yml and fill in your own API keys.
rem ============================================================
setlocal
cd /d "%~dp0"

echo === HR-RAG release startup (V2.9.2) ===

where java >nul 2>nul
if errorlevel 1 (echo [ERROR] java not found in PATH. & pause & exit /b 1)

set "PYCMD=python"
where python >nul 2>nul
if errorlevel 1 (
    where py >nul 2>nul
    if errorlevel 1 (echo [ERROR] python not found in PATH. & pause & exit /b 1)
    set "PYCMD=py -3"
)

netstat -ano | findstr /C:":3306 " | findstr /C:"LISTENING" >nul
if errorlevel 1 (
    echo [WARN] MySQL 3306 is not listening. Start MySQL80 first.
) else (
    echo [0/4] MySQL 3306 is listening, OK.
)

if not exist "backend\application-local.yml" (
    echo [WARN] backend\application-local.yml not found.
    echo        Copy application-local.yml.example to application-local.yml
    echo        and fill DeepSeek / SiliconFlow keys. Q/A needs them.
    echo.
)

if not exist "backend\target\hr-rag-backend.jar" (
    echo [ERROR] backend\target\hr-rag-backend.jar missing.
    echo        If you cloned the source repo instead of the release ZIP,
    echo        run: cd backend ^&^& mvn -DskipTests package
    pause
    exit /b 1
)

if not exist "frontend\dist\index.html" (
    echo [ERROR] frontend\dist missing.
    echo        Run: cd frontend ^&^& npm ci ^&^& npm run build
    pause
    exit /b 1
)

netstat -ano | findstr /C:":6333 " | findstr /C:"LISTENING" >nul
if errorlevel 1 (
    echo [1/4] starting Qdrant Lite on 6333 ...
    start "HR-RAG qdrant-lite" cmd /k "cd /d "%~dp0" && %PYCMD% scripts\qdrant_lite.py 6333"
) else (
    echo [1/4] port 6333 already in use, skipped.
)

netstat -ano | findstr /C:":8080 " | findstr /C:"LISTENING" >nul
if errorlevel 1 (
    echo [2/4] starting backend on 8080 ...
    start "HR-RAG backend" cmd /k "cd /d "%~dp0backend" && java -jar target\hr-rag-backend.jar --spring.profiles.active=local --server.port=8080"
) else (
    echo [2/4] port 8080 already in use, skipped.
)

netstat -ano | findstr /C:":5173 " | findstr /C:"LISTENING" >nul
if errorlevel 1 (
    echo [3/4] serving frontend dist on 5173 ^(proxy /api -^> 8080^) ...
    start "HR-RAG static" cmd /k "cd /d "%~dp0" && %PYCMD% scripts\serve_dist.py 5173 8080"
) else (
    echo [3/4] port 5173 already in use, skipped.
)

echo [4/4] waiting for backend health ...
set /a TRIES=0
:WAIT
curl -s -o nul --max-time 2 http://127.0.0.1:8080/api/health
if not errorlevel 1 goto READY
set /a TRIES+=1
if %TRIES% GEQ 30 goto READY
timeout /t 2 >nul
goto WAIT
:READY

echo.
echo === Done ===
echo   Frontend : http://localhost:5173/#/login
echo   Backend  : http://localhost:8080/api/health
echo   Qdrant   : http://localhost:6333/collections
echo.
echo Demo accounts: owner / kbadmin / admin / merchant  (password 123456)
echo To stop: close the "HR-RAG qdrant-lite / backend / static" console windows.
echo.
if /I "%~1"=="/nobrowser" goto NOBROWSER
start "" "http://localhost:5173/#/login"
:NOBROWSER
pause
