@echo off
chcp 65001 >nul
setlocal
title AMAN FAMILY - one-click phone setup
cd /d "%~dp0"
echo.
echo  ==========================================================
echo   AMAN FAMILY - one-click setup of the child's phone
echo   امان العائلة - تجهيز جوال الطفل بضغطة واحدة
echo  ==========================================================
echo.
echo  1) AMAN must already be installed on the child's phone.
echo  2) On the phone: Settings - About phone - tap "Build number" 7 times,
echo     then Developer options - turn on "USB debugging".
echo     Xiaomi / POCO / Redmi: also turn on "USB debugging (Security settings)".
echo  3) Connect the phone to this computer with a USB cable.
echo.

if exist "platform-tools\adb.exe" goto have_adb
echo  Downloading Android's official tools from Google (once, about 7 MB)...
powershell -NoProfile -ExecutionPolicy Bypass -Command "$ProgressPreference='SilentlyContinue'; Invoke-WebRequest 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile 'pt.zip'; Expand-Archive 'pt.zip' -DestinationPath '.' -Force; Remove-Item 'pt.zip'"
:have_adb
set "ADB=platform-tools\adb.exe"
if not exist "%ADB%" (
  echo  Could not download the tools. Check the internet connection and try again.
  pause
  exit /b 1
)

echo  Waiting for the phone... on the phone tap "Allow" (always allow from this computer).
"%ADB%" wait-for-device
set "PKG="
for /f "tokens=2 delims=:" %%p in ('"%ADB%" shell pm list packages com.amanfamily.app') do set "PKG=%%p"
if "%PKG%"=="" (
  echo  AMAN is not installed on this phone. Install it first, then run this again.
  pause
  exit /b 1
)
echo  Found %PKG%. Turning everything on...

REM steps-begin  (each line is also run by the emulator test; keep them one command per line)
"%ADB%" shell pm grant %PKG% android.permission.POST_NOTIFICATIONS >nul 2>&1
"%ADB%" shell pm grant %PKG% android.permission.ACCESS_FINE_LOCATION >nul 2>&1
"%ADB%" shell pm grant %PKG% android.permission.ACCESS_COARSE_LOCATION >nul 2>&1
"%ADB%" shell pm grant %PKG% android.permission.ACCESS_BACKGROUND_LOCATION >nul 2>&1
"%ADB%" shell pm grant %PKG% android.permission.CAMERA >nul 2>&1
"%ADB%" shell pm grant %PKG% android.permission.RECORD_AUDIO >nul 2>&1
"%ADB%" shell pm grant %PKG% android.permission.WRITE_SECURE_SETTINGS >nul 2>&1
"%ADB%" shell appops set %PKG% GET_USAGE_STATS allow >nul 2>&1
"%ADB%" shell appops set %PKG% SYSTEM_ALERT_WINDOW allow >nul 2>&1
"%ADB%" shell appops set %PKG% REQUEST_INSTALL_PACKAGES allow >nul 2>&1
"%ADB%" shell appops set %PKG% RUN_IN_BACKGROUND allow >nul 2>&1
"%ADB%" shell appops set %PKG% RUN_ANY_IN_BACKGROUND allow >nul 2>&1
"%ADB%" shell appops set %PKG% AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore >nul 2>&1
"%ADB%" shell dumpsys deviceidle whitelist +%PKG% >nul 2>&1
"%ADB%" shell appops set %PKG% 10008 allow >nul 2>&1
"%ADB%" shell appops set %PKG% 10021 allow >nul 2>&1
"%ADB%" shell dpm set-active-admin %PKG%/com.amanfamily.app.guard.AdminReceiver >nul 2>&1
"%ADB%" shell "s=%PKG%/com.amanfamily.app.guard.GuardAccessibilityService; c=$(settings get secure enabled_accessibility_services); case x$c in *GuardAccessibilityService*) ;; xnull|x) settings put secure enabled_accessibility_services $s;; *) settings put secure enabled_accessibility_services $c:$s;; esac; settings put secure accessibility_enabled 1" >nul 2>&1
REM steps-end

"%ADB%" shell am start -n %PKG%/com.amanfamily.app.MainActivity >nul 2>&1
echo.
echo  Checking...
set "OK=1"
"%ADB%" shell settings get secure enabled_accessibility_services | find "GuardAccessibilityService" >nul || set "OK=0"
"%ADB%" shell dumpsys deviceidle whitelist | find "%PKG%" >nul || set "OK=0"
if "%OK%"=="1" (
  echo  ==========================================================
  echo   DONE. All protection is on. You can unplug the phone.
  echo   تم. كل الحماية تعمل. يمكنك فصل الجوال.
  echo   You may turn USB debugging off again.
  echo  ==========================================================
) else (
  echo  Some settings could not be changed. On Xiaomi / POCO turn on
  echo  "USB debugging ^(Security settings^)" in Developer options and run this again.
)
echo.
pause
