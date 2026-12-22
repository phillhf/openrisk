#!/usr/bin/env bash
# Läuft im Emulator (CI): App installieren, starten, prüfen, dass sie läuft und keine Absturzmeldung kommt.
set -u
mkdir -p ergebnisse
APK=android/app/build/outputs/apk/release/app-release.apk
adb install -r "$APK" || exit 1
adb logcat -c
adb shell am start -n io.github.phillhf.openrisk/.MainActivity --es land LIE
sleep 60
adb shell am force-stop io.github.phillhf.openrisk
adb shell am start -n io.github.phillhf.openrisk/.MainActivity --ef zoom 15 --ef lat 47.141 --ef lon 9.521
sleep 90
adb exec-out screencap -p > ergebnisse/bildschirm.png
adb shell am force-stop io.github.phillhf.openrisk
adb shell am start -n io.github.phillhf.openrisk/.MainActivity --ez all true --ef zoom 3.6 --ef lat 48 --ef lon 12
sleep 150
adb exec-out screencap -p > ergebnisse/alle-ebenen.png
adb shell am force-stop io.github.phillhf.openrisk
adb shell am start -n io.github.phillhf.openrisk/.MainActivity --ez all true --ef zoom 11 --ef lat 47.55 --ef lon 12.0
sleep 120
adb exec-out screencap -p > ergebnisse/gelaende.png
# Neue Oberfläche: Startansicht, Ebenenliste, Einstellungen
adb shell am force-stop io.github.phillhf.openrisk
adb shell am start -n io.github.phillhf.openrisk/.MainActivity --ef zoom 4.5 --ef lat 50 --ef lon 10
sleep 90
adb exec-out screencap -p > ergebnisse/start.png
adb shell input tap 976 1855
sleep 15
adb exec-out screencap -p > ergebnisse/ebenen.png
adb shell input keyevent 4
sleep 5
adb shell input tap 975 221
sleep 15
adb exec-out screencap -p > ergebnisse/einstellungen.png
adb logcat -d > ergebnisse/logcat.txt
if adb shell pidof io.github.phillhf.openrisk > /dev/null && ! grep -q "FATAL EXCEPTION" ergebnisse/logcat.txt; then
  echo "App läuft ohne Absturz"
else
  echo "App abgestürzt:"; grep -A15 "FATAL EXCEPTION" ergebnisse/logcat.txt | head -40; exit 1
fi
