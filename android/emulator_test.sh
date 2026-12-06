#!/usr/bin/env bash
# Läuft im Emulator (CI): App installieren, starten, prüfen, dass der Server im Gerät antwortet.
set -u
mkdir -p ergebnisse
APK=android/app/build/outputs/apk/debug/app-debug.apk
adb install -r "$APK" || exit 1
adb shell am start -n io.github.phillhf.openrisk/.MainActivity
adb forward tcp:8642 tcp:8642
ok=0
for i in $(seq 1 90); do
  if curl -sf http://127.0.0.1:8642/api/status > ergebnisse/status.json; then ok=1; break; fi
  sleep 2
done
sleep 5
adb exec-out screencap -p > ergebnisse/bildschirm.png
adb logcat -d > ergebnisse/logcat.txt
if [ "$ok" = 1 ]; then
  echo "Server im Gerät antwortet:"; head -c 300 ergebnisse/status.json; echo
  curl -sf http://127.0.0.1:8642/ | grep -q "OpenRisk" && echo "Oberfläche wird ausgeliefert" || { echo "Oberfläche fehlt"; exit 1; }
  curl -sf http://127.0.0.1:8642/vendor/ >/dev/null 2>&1 || true
else
  echo "Server antwortet nicht"; grep -i "openrisk\|python\|AndroidRuntime" ergebnisse/logcat.txt | tail -40; exit 1
fi
