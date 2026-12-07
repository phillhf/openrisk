"""Baut stündlich die Live-Daten, die ein Handy nicht selbst zusammensuchen soll (GDELT-Konflikte, Nachrichten,
Internet-Ausfälle), und schreibt sie als kleine gepackte GeoJSON-Dateien für das Release "daten".

Aufruf: python tools/build_live_data.py [Zielordner]   (Standard: dist/live)
Nutzt dieselben Sammler wie die PC-Version (openrisk/collectors) auf einer frischen Wegwerf-Datenbank.
"""
import gzip
import json
import sys
import tempfile
import time
from pathlib import Path

import httpx

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT / "tools"))
import os  # noqa: E402

work = Path(tempfile.mkdtemp(prefix="openrisk-live-"))
os.environ["OPENRISK_ROOT"] = str(work)
(work / "data" / "geo").mkdir(parents=True)

import fetch_assets  # noqa: E402
from openrisk import config, db  # noqa: E402
from openrisk.geo import Geo  # noqa: E402
from openrisk.scheduler import run_once  # noqa: E402

fetch_assets.GEO = work / "data" / "geo"
with httpx.Client(timeout=90, follow_redirects=True, headers={"User-Agent": "OpenRisk/0.1"}) as client:
    fetch_assets.fetch_geo(client)
    r = client.get("https://github.com/phillhf/openrisk/releases/download/daten/places.db.gz")
    if r.status_code == 200:
        (work / "data" / "geo" / "places.db").write_bytes(gzip.decompress(r.content))

cfg = config.load()
db_path = cfg["storage"]["data_dir"] / "openrisk.db"
db.init(db_path)
geo = Geo(cfg["storage"]["data_dir"] / "geo")
out = Path(sys.argv[1] if len(sys.argv) > 1 else "dist/live")
out.mkdir(parents=True, exist_ok=True)

for name in ("gdelt", "news", "outages"):
    ok, message = run_once(name, cfg, geo, db_path)
    print(f"{name:8} {'ok' if ok else 'FEHLER'} {message}", flush=True)

con = db.connect(db_path)
now = int(time.time())
EXPORT = {
    "conflicts": ("id LIKE 'gdelt:%' AND ts > ?", now - 3 * 86400, 1500),
    "news": ("category = 'news' AND lat IS NOT NULL AND ts > ?", now - 36 * 3600, 600),
    "outages": ("id LIKE 'ioda:%' AND ended IS NULL AND ts > ?", now - 3 * 86400, 300),
}
for layer, (where, since, limit) in EXPORT.items():
    rows = con.execute(f"SELECT * FROM events WHERE {where} AND lat IS NOT NULL ORDER BY severity DESC, ts DESC LIMIT {limit}", (since,)).fetchall()
    features = [{"type": "Feature", "geometry": {"type": "Point", "coordinates": [round(r["lon"], 4), round(r["lat"], 4)]},
                 "properties": {"id": r["id"], "sev": max(1, min(4, r["severity"] or 1)), "t": r["title"], "x": (r["summary"] or r["place"] or "")[:300],
                                "s": r["source"], "u": r["url"] or "", "tm": r["ts"]}} for r in rows]
    data = json.dumps({"type": "FeatureCollection", "features": features, "built": now}, ensure_ascii=False, separators=(",", ":"))
    (out / f"{layer}.geojson.gz").write_bytes(gzip.compress(data.encode("utf-8"), 9))
    print(layer, len(features), flush=True)
