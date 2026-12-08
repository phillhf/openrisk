"""Kartenpakete je Bundesland (volle Detailstufe 15) für die Android-App. Große Dateien werden geteilt, <name>.parts nennt die Teile.
Grenzen: Natural Earth (gemeinfrei). Aufruf: python tools/build_state_packs.py Zielordner"""
import sys
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from openrisk import mapfetch  # noqa: E402

URL = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_10m_admin_1_states_provinces.geojson"
PART = 1_900_000_000
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
geo = httpx.get(URL, timeout=180, follow_redirects=True).raise_for_status().json()
states = {}
for f in geo["features"]:
    p, g = f["properties"], f["geometry"]
    if p.get("adm0_a3") == "DEU" and str(p.get("iso_3166_2", "")).startswith("DE-"):
        states.setdefault(p["iso_3166_2"], []).extend([g["coordinates"]] if g["type"] == "Polygon" else g["coordinates"])
assert len(states) == 16, sorted(states)
for code, polys in sorted(states.items()):
    path = out / f"{code}.pmtiles"
    mapfetch.extract_region(path, polys, maxzoom=15, threads=12)
    total, lines = path.stat().st_size, []
    with open(path, "rb") as src:
        while src.tell() < total:
            name = f"{path.name}.{len(lines) + 1}"
            size = 0
            with open(out / name, "wb") as dst:
                while size < PART:
                    block = src.read(min(8 << 20, PART - size))
                    if not block:
                        break
                    dst.write(block)
                    size += len(block)
            lines.append(f"{name} {size}")
    path.unlink()
    (out / f"{path.name}.parts").write_text("\n".join(lines) + "\n")
    print("PAKET", code, total, flush=True)
