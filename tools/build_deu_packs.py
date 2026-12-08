"""Deutschland-Pakete der Android-App: bis Stufe 13 und 15. Dateien über 1,9 GB werden geteilt
(GitHub erlaubt höchstens 2 GB je Datei); <name>.parts nennt die Teile mit ihrer Größe.
Aufruf: python tools/build_deu_packs.py Zielordner"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from openrisk import mapfetch  # noqa: E402

PART = 1_900_000_000
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
geo = json.loads(Path("data/geo/countries.geojson").read_text(encoding="utf-8"))
g = next(f for f in geo["features"] if f["properties"]["iso"] == "DEU")["geometry"]
polys = [g["coordinates"]] if g["type"] == "Polygon" else g["coordinates"]
for z in (13, 15):
    path = out / f"DEU-z{z}.pmtiles"
    mapfetch.extract_region(path, polys, maxzoom=z, threads=12)
    lines = []
    with open(path, "rb") as src:
        while True:
            name = f"{path.name}.{len(lines) + 1}"
            size = 0
            with open(out / name, "wb") as dst:
                while size < PART:
                    block = src.read(min(8 << 20, PART - size))
                    if not block:
                        break
                    dst.write(block)
                    size += len(block)
            if not size:
                (out / name).unlink()
                break
            lines.append(f"{name} {size}")
    path.unlink()
    (out / f"{path.name}.parts").write_text("\n".join(lines) + "\n")
    print(path.name, lines, flush=True)
