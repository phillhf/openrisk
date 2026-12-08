#!/usr/bin/env bash
# Läuft im Emulator (CI): App installieren, starten, prüfen, dass sie läuft und keine Absturzmeldung kommt.
set -u
mkdir -p ergebnisse
APK=android/app/build/outputs/apk/debug/app-debug.apk
adb install -r "$APK" || exit 1
adb logcat -c
adb shell am start -n io.github.phillhf.openrisk/.MainActivity --ei map 6
sleep 60
adb shell am force-stop io.github.phillhf.openrisk
adb shell am start -n io.github.phillhf.openrisk/.MainActivity --es land DE-NW --ef zoom 14 --ef lat 52.17 --ef lon 8.62
sleep 240
adb exec-out screencap -p > ergebnisse/bildschirm.png
adb logcat -d > ergebnisse/logcat.txt
if adb shell pidof io.github.phillhf.openrisk > /dev/null && ! grep -q "FATAL EXCEPTION" ergebnisse/logcat.txt; then
  echo "App läuft ohne Absturz"
else
  echo "App abgestürzt:"; grep -A15 "FATAL EXCEPTION" ergebnisse/logcat.txt | head -40; exit 1
fi
