"""Fertig gebaute Datenbanken aus dem GitHub-Release "daten" (schnell, besonders auf dem Handy)."""
from __future__ import annotations

import gzip
import shutil
import sqlite3
from pathlib import Path

URL = "https://github.com/phillhf/openrisk/releases/download/daten/{name}.db.gz"


def fetch_db(http, name: str, dest: Path, version: int) -> bool:
    """Lädt <name>.db.gz, prüft die Schema-Version und setzt die Datei an ihren Platz; False bei jedem Problem."""
    tmp = dest.with_suffix(".dl")
    try:
        with http.stream("GET", URL.format(name=name), timeout=300) as r:
            if r.status_code != 200:
                return False
            with tmp.open("wb") as f:
                for chunk in r.iter_bytes():
                    f.write(chunk)
        raw = dest.with_suffix(".raw")
        with gzip.open(tmp, "rb") as src, raw.open("wb") as out:
            shutil.copyfileobj(src, out)
        con = sqlite3.connect(raw)
        try:
            ok = con.execute("PRAGMA user_version").fetchone()[0] == version
        finally:
            con.close()
        if not ok:
            raw.unlink(missing_ok=True)
            return False
        raw.replace(dest)
        return True
    except Exception:
        return False
    finally:
        tmp.unlink(missing_ok=True)
        dest.with_suffix(".raw").unlink(missing_ok=True)
