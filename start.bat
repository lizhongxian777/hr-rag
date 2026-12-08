@echo off
rem ============================================================
rem  HR-RAG Windows one-click launcher (V2.9.2 / local profile)
rem  Starts 4 services in order:
rem    MySQL80 service -> Qdrant Lite 6333 -> Backend 8080 -> Frontend 5173
rem  IMPORTANT: the backend MUST start from the backend\ directory
rem  (that is where application-local.yml lives) and MUST use
rem  --spring.profiles.active=local, otherwise the AI models are
rem  not configured and the Q/A chain degrades or fails.
rem ============================================================
setlocal
cd /d "%~dp0"

echo === HR-RAG startup (V2.9.2) ===

where java >nul 2>nul
if errorlevel 1 (echo [ERROR] java not found in PATH. & pause & exit /b 1)
where node >nul 2>nul
if errorlevel 1 (echo [ERROR] node not found in PATH. & pause & exit /b 1)

rem -- Python for Qdrant Lite (standard library only, no pip install needed)
set "PYCMD=python"
where python >nul 2>nul
if errorlevel 1 (
    where py >nul 2>nul
    if errorlevel 1 (echo [ERROR] python not found in PATH. & pause & exit /b 1)
    set "PYCMD=py -3"
)

rem -- [0/4] MySQL: check the port only (service MySQL80 is Automatic on this machine)
netstat -ano | findstr /C:":3306 " | findstr /C:"LISTENING" >nul
if errorlevel 1 (
    echo [WARN] port 3306 is not listening - start MySQL first:
    echo        Win+R ^> services.msc ^> MySQL80 ^> Start   OR run: net start MySQL80 as Administrator
    echo        The backend will fail to start until MySQL is up.
) else (
    echo [0/4] MySQL 3306 is listening, OK.
)

rem -- external config is required: without it the AI models are not configured
if not exist "backend\application-local.yml" (
    echo [WARN] backend\application-local.yml not found.
    echo        First run: copy application-local.yml.example to application-local.yml
    echo        and fill in the DeepSeek / SiliconFlow keys. Q/A will fail without it.
    echo.
)

rem -- build backend jar only when missing; existing data is never touched
if not exist "backend\target\hr-rag-backend.jar" (
    echo [INFO] jar missing, building backend ...
    pushd backend
    call mvn -q -DskipTests package
    popd
)
if not exist "backend\target\hr-rag-backend.jar" (
    echo [ERROR] build failed. Run manually: cd backend ^&^& mvn -DskipTests package
    pause
    exit /b 1
)

rem -- install frontend dependencies only on first run
if not exist "frontend\node_modules" (
    echo [INFO] installing frontend dependencies, please wait ...
    pushd frontend
    call npm install --no-audit --no-fund
    popd
)

rem -- [1/4] Qdrant Lite on 6333 (skip if the port is already serving)
netstat -ano | findstr /C:":6333 " | findstr /C:"LISTENING" >nul
if errorlevel 1 (
    echo [1/4] starting Qdrant Lite on 6333 ...
    start "HR-RAG qdrant-lite" cmd /k "cd /d "%~dp0" && %PYCMD% scripts\qdrant_lite.py 6333"
) else (
    echo [1/4] port 6333 already in use, checking data ...
    curl -s --max-time 3 http://127.0.0.1:6333/collections | findstr /C:"hr_rag_chunks" >nul
    if errorlevel 1 (
        echo [WARN] port 6333 is serving but has NO hr_rag_chunks collection.
        echo        Usually a Docker Qdrant container took the port with an empty DB.
        echo        Fix: docker stop qdrant   then run this script again.
    ) else (
        echo [1/4] existing Qdrant data found, skipped.
    )
)

rem -- [2/4] Backend on 8080: working dir = backend, profile = local
netstat -ano | findstr /C:":8080 " | findstr /C:"LISTENING" >nul
if errorlevel 1 (
    echo [2/4] starting backend on 8080 ...
    start "HR-RAG backend" cmd /k "cd /d "%~dp0backend" && java -jar target\hr-rag-backend.jar --spring.profiles.active=local --server.port=8080"
) else (
    echo [2/4] port 8080 already in use, skipped.
)

rem -- [3/4] Frontend on 5173
netstat -ano | findstr /C:":5173 " | findstr /C:"LISTENING" >nul
if errorlevel 1 (
    echo [3/4] starting frontend on 5173 ...
    start "HR-RAG frontend" cmd /k "cd /d "%~dp0frontend" && npm run dev"
) else (
    echo [3/4] port 5173 already in use, skipped.
)

rem -- wait until the backend answers (max ~60s), then open the browser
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
echo Demo accounts (password shown on the login page):
echo   owner / kbadmin / admin / merchant
echo Click the tag to auto-fill, or the blue merchant button for one-click entry.
echo.
echo To stop: close the "HR-RAG qdrant-lite / backend / frontend" console windows.
echo Full guide: see docs\12-*.md (Windows local startup guide).
echo.
if /I "%~1"=="/nobrowser" goto NOBROWSER
start "" "http://localhost:5173/#/login"
:NOBROWSER
pause
