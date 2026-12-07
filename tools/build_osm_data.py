"""Erzeugt die OpenStreetMap-Dateien für Deutschland (Masten, Bunker, Leitungen, Wasser) fertig zum Veröffentlichen.

Die öffentlichen Overpass-Server sind für Handys zu langsam und oft ausgelastet. Darum läuft die Abfrage hier
(oder monatlich in GitHub Actions), und die App lädt nur die fertigen, gepackten Dateien aus dem Release "daten".
Aufruf: python tools/build_osm_data.py [Zielordner]   (Standard: dist/osmdata)
"""
import gzip
import sys
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from openrisk.collectors import osm_de  # noqa: E402

LAYERS = (
    ("bunkers", osm_de.bunkers, '(nwr["military"="bunker"](area.de);nwr["building"="bunker"](area.de););', "tags center"),
    ("masts", osm_de.masts, '(nwr["tower:type"="communication"](area.de);nwr["communication:mobile_phone"="yes"](area.de););', "tags center"),
    ("telecom", osm_de.telecom, '(way["telecom"="line"](area.de);way["communication"="line"](area.de););', "tags geom"),
    ("water", osm_de.water, '(nwr["natural"="spring"](area.de);nwr["amenity"="drinking_water"](area.de);'
     'nwr["amenity"="water_point"](area.de);nwr["man_made"="water_well"](area.de);nwr["man_made"="water_tap"](area.de););', "tags center"),
)

if __name__ == "__main__":
    out = Path(sys.argv[1] if len(sys.argv) > 1 else "dist/osmdata")
    out.mkdir(parents=True, exist_ok=True)
    with httpx.Client(headers={"User-Agent": "OpenRisk-datenbau (github.com/phillhf/openrisk)"}) as http:
        only = sys.argv[2].split(",") if len(sys.argv) > 2 else None
        for name, parse, query, kind in LAYERS:
            if only and name not in only:
                continue
            features = parse(osm_de._overpass(http, query, kind))
            tmp = out / f"{name}.geojson"
            osm_de._write(tmp, features)
            (out / f"{name}.geojson.gz").write_bytes(gzip.compress(tmp.read_bytes(), 9))
            tmp.unlink()
            print(name, len(features), (out / f"{name}.geojson.gz").stat().st_size // 1024, "KB", flush=True)
