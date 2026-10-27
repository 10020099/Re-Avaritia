@echo off
setlocal enabledelayedexpansion
rem ---------------------------------------------------------------
rem Self-contained build for Re-Avaritia.
rem Everything stays INSIDE this project folder:
rem   .gradle  -> GRADLE_USER_HOME (deps, caches, gradle dist)
rem   .tmp     -> TEMP / TMP (javac, decompile scratch)
rem Deleting this folder removes the whole environment.
rem Keep this file pure ASCII: cmd.exe parses it with the OEM codepage.
rem ---------------------------------------------------------------

set "JAVA_HOME=C:\Program Files\Java\jdk-17.0.5"
set "GRADLE_USER_HOME=%~dp0.gradle"
set "TMP=%~dp0.tmp"
set "TEMP=%~dp0.tmp"

if not exist "%~dp0.gradle" mkdir "%~dp0.gradle"
if not exist "%~dp0.tmp"    mkdir "%~dp0.tmp"

if "%~1"=="" (
    set "ARGS=compileJava"
) else (
    set "ARGS=%*"
)

echo [local] JAVA_HOME=%JAVA_HOME%
echo [local] GRADLE_USER_HOME=%GRADLE_USER_HOME%
echo [local] TEMP=%TEMP%
echo [local] task: %ARGS%

call "%~dp0gradlew.bat" %ARGS% --console=plain -g "%~dp0.gradle" -Djava.io.tmpdir="%~dp0.tmp" -Dorg.gradle.daemon=false
set "RC=%ERRORLEVEL%"
echo [local] exit=%RC%
endlocal & exit /b %RC%
