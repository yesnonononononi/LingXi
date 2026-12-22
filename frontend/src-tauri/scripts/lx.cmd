@echo off
setlocal

rem lx CLI launcher (copied to the install root by the NSIS POSTINSTALL hook).
rem Interpreter resolution order:
rem   1. Node runtime downloaded on demand by the app (data dir node-runtime\node\node.exe)
rem   2. host node on PATH whose major version is at least 20
rem Neither available -> print the settings entry and exit 1.
rem The data dir default mirrors lingxi.data.dir in src/main/resources/application.yaml.

set "LX_CLI=%~dp0resources\lx-cli\index.js"
set "LX_DATA_DIR=%LINGXI_DATA_DIR%"
if not defined LX_DATA_DIR set "LX_DATA_DIR=%USERPROFILE%\.lingxi\data"
set "LX_RUNTIME=%LX_DATA_DIR%\node-runtime\node\node.exe"

set "LX_NODE="
if exist "%LX_RUNTIME%" set "LX_NODE=%LX_RUNTIME%"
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
