"""Baut die großen Kartenpakete für die Android-App (Release "daten"): Welt Stufe 8 und 9, Deutschland bis Stufe 11.
Aufruf: python tools/build_map_packs.py [Zielordner]"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from openrisk import mapfetch  # noqa: E402

out = Path(sys.argv[1] if len(sys.argv) > 1 else "dist/maps")
out.mkdir(parents=True, exist_ok=True)
show = lambda d, t: print(f"\r  {d / 1e6:9.1f} / {t / 1e6:.1f} MB", end="", flush=True)
for z in (8, 9):
    if not (out / f"world-z{z}.pmtiles").exists():
        mapfetch.extract(out / f"world-z{z}.pmtiles", z, threads=8, progress=show)
        print(f"\nworld-z{z} fertig", flush=True)
geo = json.loads(Path("data/geo/countries.geojson").read_text(encoding="utf-8"))
feat = next(f for f in geo["features"] if f["properties"]["iso"] == "DEU")
g = feat["geometry"]
polys = [g["coordinates"]] if g["type"] == "Polygon" else g["coordinates"]
mapfetch.extract_region(out / "DEU-z11.pmtiles", polys, maxzoom=11, threads=8, progress=show)
print("\nDEU fertig", flush=True)
