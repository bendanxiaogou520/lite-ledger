@echo off
setlocal

cd /d "%~dp0"

if "%JAVA_HOME%"=="" (
  echo [WARN] JAVA_HOME is not set. Falling back to java on PATH.
) else (
  set "PATH=%JAVA_HOME%\bin;%PATH%"
)

if "%ANDROID_HOME%"=="" (
  if not "%ANDROID_SDK_ROOT%"=="" (
    set "ANDROID_HOME=%ANDROID_SDK_ROOT%"
  ) else (
    echo [FAIL] ANDROID_HOME / ANDROID_SDK_ROOT is not set.
    exit /b 1
  )
)

where gradle >nul 2>nul
if errorlevel 1 (
  echo [FAIL] gradle command not found in PATH. Please install Gradle 8.7+.
  exit /b 1
)

echo === Building LiteLedger Release APK ===
call gradle assembleRelease --no-daemon

if errorlevel 1 (
  echo [FAIL] Build failed.
  exit /b 1
)

echo [OK] Build succeeded: app\build\outputs\apk\release\app-release.apk
endlocal
