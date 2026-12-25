@echo off
setlocal

rem lx CLI launcher (copied to the install root by the NSIS POSTINSTALL hook).
rem Interpreter resolution order:
rem   1. Node runtime downloaded on demand by the app (LINGXI_DATA_DIR / LINGXI_HOME / %APPDATA%\LingXi\data / %USERPROFILE%\.lingxi\data)
rem   2. host node on PATH whose major version is at least 20
rem Neither available -> print the settings entry and exit 1.

set "LX_CLI=%~dp0resources\lx-cli\index.js"
set "LX_NODE="

if defined LINGXI_DATA_DIR if exist "%LINGXI_DATA_DIR%\node-runtime\node\node.exe" set "LX_NODE=%LINGXI_DATA_DIR%\node-runtime\node\node.exe"
if not defined LX_NODE if defined LINGXI_HOME if exist "%LINGXI_HOME%\data\node-runtime\node\node.exe" set "LX_NODE=%LINGXI_HOME%\data\node-runtime\node\node.exe"
if not defined LX_NODE if defined APPDATA if exist "%APPDATA%\LingXi\data\node-runtime\node\node.exe" set "LX_NODE=%APPDATA%\LingXi\data\node-runtime\node\node.exe"
if not defined LX_NODE if exist "%USERPROFILE%\.lingxi\data\node-runtime\node\node.exe" set "LX_NODE=%USERPROFILE%\.lingxi\data\node-runtime\node\node.exe"
if defined LX_NODE goto lx_run

set "LX_HOST_MAJOR="
for /f "tokens=1 delims=." %%V in ('node --version 2^>nul') do set "LX_HOST_MAJOR=%%V"
if defined LX_HOST_MAJOR set "LX_HOST_MAJOR=%LX_HOST_MAJOR:v=%"
if 1%LX_HOST_MAJOR% LSS 120 goto lx_missing
set "LX_NODE=node"

:lx_run
"%LX_NODE%" "%LX_CLI%" %*
exit /b %ERRORLEVEL%

:lx_missing
>&2 echo lx requires Node.js v20 or newer.
>&2 echo Open Settings, External Connections in LingXi and download the lx CLI prerequisite.
>&2 echo Alternatively install Node.js v20+ and make sure it is on PATH.
>&2 echo Guide: "%~dp0resources\docs\lx-cli-guide.md"
exit /b 1
