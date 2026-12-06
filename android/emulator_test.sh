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
  # Aktualisieren auf Knopfdruck: alle Quellen einmal abrufen
  curl -sf -X POST -H "X-OpenRisk: 1" http://127.0.0.1:8642/api/refresh > /dev/null || { echo "Aktualisieren startet nicht"; exit 1; }
  done_state=0
  for i in $(seq 1 90); do
    curl -sf http://127.0.0.1:8642/api/refresh > ergebnisse/refresh.json
    grep -q '"state":"done"' ergebnisse/refresh.json && { done_state=1; break; }
    sleep 2
  done
  python3 - <<'PY'
import json
j = json.load(open("ergebnisse/refresh.json"))
items = j["items"]
ok = sum(1 for i in items.values() if i["state"] == "ok")
print(f"Aktualisieren: {ok} von {len(items)} Quellen ok;", {k: v["message"] for k, v in items.items() if v["state"] != "ok"})
raise SystemExit(0 if ok >= 3 else 1)
PY
  [ $? = 0 ] && [ "$done_state" = 1 ] || { echo "Aktualisieren unvollständig"; exit 1; }
else
  echo "Server antwortet nicht"; grep -i "openrisk\|python\|AndroidRuntime" ergebnisse/logcat.txt | tail -40; exit 1
fi
