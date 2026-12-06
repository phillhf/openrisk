"""Einstieg für die Android-App: der Server läuft im Handy, die Oberfläche zeigt eine WebView.

Die App ruft start() in einem eigenen Thread auf. Dauerhaft laufende Sammler gibt es hier nicht;
Daten holt der Aktualisieren-Knopf, Warnungen ein kleiner Hintergrundjob (siehe android/).
"""
from __future__ import annotations

import os
from pathlib import Path


def _dns_fallback() -> None:
    """Manche Handy-Netze liefern für einzelne Hosts keine Adresse (Errno 7). Dann fragt die App
    ersatzweise über DNS-over-HTTPS (Cloudflare, direkt per IP) nach, damit alle Quellen erreichbar bleiben."""
    import json
    import socket
    import urllib.request

    original = socket.getaddrinfo
    cache: dict[str, list[str]] = {}

    def resolve(host: str) -> list[str]:
        if host in cache:
            return cache[host]
        found: list[str] = []
        for server in ("https://1.1.1.1/dns-query", "https://8.8.8.8/resolve"):
            try:
                req = urllib.request.Request(f"{server}?name={host}&type=A", headers={"accept": "application/dns-json"})
                with urllib.request.urlopen(req, timeout=8) as r:
                    found = [a["data"] for a in json.load(r).get("Answer", []) if a.get("type") == 1]
                if found:
                    break
            except Exception:
                continue
        cache[host] = found
        return found

    def patched(host, port, *args, **kwargs):
        try:
            return original(host, port, *args, **kwargs)
        except socket.gaierror:
            if not isinstance(host, str) or host[:1].isdigit() or host in ("localhost",):
                raise
            addresses = resolve(host)
            if not addresses:
                raise
            out = []
            for a in addresses:
                out += original(a, port, *args, **kwargs)
            return out

    socket.getaddrinfo = patched


def start(app_dir: str, port: int) -> None:
    # vor dem Import der Konfiguration setzen: ROOT zeigt auf den App-Ordner (web/, tools/, data/)
    os.environ["OPENRISK_ROOT"] = str(Path(app_dir))
    os.environ["OPENRISK_ANDROID"] = "1"

    import uvicorn

    _dns_fallback()
    from . import config
    from .server import create_app

    cfg = config.load()
    cfg["server"]["port"] = port
    (cfg["storage"]["data_dir"] / "map").mkdir(parents=True, exist_ok=True)
    app = create_app(cfg, collect=True)  # Betriebsart "auf Knopfdruck": kein Dauer-Takt
    uvicorn.Server(uvicorn.Config(app, host="127.0.0.1", port=port, log_level="warning")).run()


def check_warnings(app_dir: str) -> str:
    """Hintergrundjob (ca. alle 15 Minuten): NINA und DWD einmal abrufen und neue Warnungen melden.

    Gibt eine JSON-Liste [{"id", "title", "text"}] zurück, die die App als Benachrichtigungen zeigt.
    Beim allerersten Lauf wird der aktuelle Bestand nur gemerkt, nicht gemeldet.
    """
    import json
    import time

    os.environ["OPENRISK_ROOT"] = str(Path(app_dir))
    os.environ["OPENRISK_ANDROID"] = "1"
    _dns_fallback()
    from . import config, db, settings
    from .geo import Geo
    from .scheduler import run_once

    cfg = config.load()
    data_dir = cfg["storage"]["data_dir"]
    current = settings.load(data_dir)
    if not current["notify_enabled"]:
        return "[]"
    db_path = data_dir / "openrisk.db"
    (data_dir / "geo").mkdir(parents=True, exist_ok=True)
    db.init(db_path)
    geo = Geo(data_dir / "geo")
    for name in ("nina", "dwd_warnings"):
        run_once(name, cfg, geo, db_path)

    seen_path = data_dir / "benachrichtigt.json"
    first = not seen_path.exists()
    try:
        seen = json.loads(seen_path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        seen = {}
    now = time.time()
    con = db.connect(db_path)
    try:
        rows = con.execute(
            "SELECT id, title, summary, place, severity, lat, lon FROM events WHERE (id LIKE 'nina:%' OR id LIKE 'dwd:%') "
            "AND severity >= ? AND COALESCE(ended, 0) = 0 AND ts >= ? ORDER BY severity DESC",
            (current["notify_min"], now - 86400)).fetchall()
    finally:
        con.close()
    if current["notify_radius"] and current["notify_name"]:  # nur Warnungen im Umkreis (ohne Ortsangabe: immer)
        from .server import distance_km
        rows = [r for r in rows if r["lat"] is None or r["lon"] is None or distance_km(
            current["notify_lat"], current["notify_lon"], r["lat"], r["lon"]) <= current["notify_radius"]]
    new = [r for r in rows if r["id"] not in seen]
    for r in new:
        seen[r["id"]] = now
    seen = {k: v for k, v in seen.items() if v > now - 7 * 86400}
    seen_path.write_text(json.dumps(seen), encoding="utf-8")
    if first:
        return "[]"
    out, grouped = [], {}
    for r in new:
        if r["id"].startswith("dwd:"):  # eine Wetterwarnung gilt für viele Gebiete: zusammenfassen
            grouped.setdefault(r["title"], []).append(r)
        else:
            out.append({"id": r["id"], "title": r["title"], "text": r["place"] or (r["summary"] or "")[:160]})
    for title, items in grouped.items():
        places = [i["place"] for i in items if i["place"]]
        out.append({"id": items[0]["id"], "title": title,
                    "text": ", ".join(places[:3]) + (f" und {len(places) - 3} weitere Gebiete" if len(places) > 3 else "")})
    return json.dumps(out[:10], ensure_ascii=False)
