"""Einstellungen, die in der Oberfläche geändert werden (data/settings.json).

Getrennt von config.toml: dort steht, was vor dem Start feststehen muss
(Port, Quellen); hier, was im Betrieb umgeschaltet wird - auch die API-Schlüssel.
"""
from __future__ import annotations

import json
import os
from pathlib import Path

DEFAULTS = {
    "history_days": 365,  # so lange bleibt der Verlauf gespeichert; 0 = unbegrenzt
    "track_days": 30,  # Flug- und Schiffsspuren (viel Platz: grob 10 MB je Tag); 0 = unbegrenzt
    "api_keys": {},  # Name -> Schlüssel, siehe API_KEYS
    "update_source": "",  # Ordner oder Web-Adresse mit latest.json (siehe updater.py); leer = keine
    "ai": {},  # KI-Lagebericht (optional): provider, url, model, key - siehe brief.PROVIDERS
    "setup_done": False,  # Einrichtungsassistent beim ersten Start abgeschlossen?
    "skip_sources": [],  # Datenquellen, die der Nutzer im Assistenten abgewählt hat
    "notify_enabled": False,  # Android: neue Warnungen (NINA, DWD) als Benachrichtigung
    "notify_min": 3,  # ab welcher Stufe (1 gering … 4 kritisch)
    "notify_name": "",  # Ort, um den herum gemeldet wird (leer = ganz Deutschland)
    "notify_lat": 0.0,
    "notify_lon": 0.0,
    "notify_radius": 0,  # Umkreis in km; 0 = überall
}
NOTIFY_RADII = (0, 25, 50, 100, 250)
# Große oder seltene Abrufe, die der Einrichtungsassistent einzeln zur Wahl stellt:
# (Schlüssel, Name, Hinweis, Sammler)
SETUP_OPTIONS = [
    ("osm_de", "Deutschland: Masten, Bunker, Leitungen, Wasserstellen", "OpenStreetMap, einige Minuten, ca. 30 MB", ["osm_de"]),
    ("radon", "Radon (Bundesamt für Strahlenschutz)", "klein, wenige Minuten", ["radon"]),
    ("places", "Ortssuche und Stadtinfos", "GeoNames und Wikidata, etwa 10–20 Minuten, ca. 150 MB", ["places", "cityinfo"]),
    ("weathermaps", "Regenradar und Satellitenwolken", "laufend, ca. 120 MB pro Tag", ["weathermaps"]),
    ("nuclear", "Kernkraftwerke weltweit", "klein", ["nuclear"]),
    ("internet", "Seekabel, Internetknoten, Rechenzentren", "klein", ["internet"]),
    ("fires", "Brände vom Satelliten (NASA)", "laufend, ca. 6 MB je Abruf", ["fires"]),
    ("frontline", "Frontverlauf Ukraine", "klein", ["frontline"]),
]
SETUP_SOURCES = {name for *_, names in SETUP_OPTIONS for name in names}
# Einmal zu erzeugende Dateien (Werkzeuge in tools/): (Schlüssel, Name, Hinweis)
SETUP_TOOLS = [
    ("pipelines", "Öl-Pipelines weltweit", "OpenStreetMap, 10–20 Minuten"),
    ("bases", "Militärbasen weltweit", "OpenStreetMap, 10–20 Minuten"),
]
SETUP_MAP_ZOOMS = (0, 5, 6, 7, 8, 9, 10)
MAP_ZOOM_MAX = 15  # höchste Stufe der Quelle (ganze Welt 138 GB); einzelne Länder sind viel kleiner
HISTORY_CHOICES = (30, 90, 180, 365, 730, 0)
TRACK_CHOICES = (2, 30, 90, 180, 365, 0)

# Dienste, die einen Schlüssel brauchen. Ein neuer Eintrag hier erscheint automatisch
# als Feld unter Einstellungen; `source` ist die Datenquelle, deren Status dort angezeigt wird.
API_KEYS = {
    "aisstream": {
        "label": "Militärschiffe (AIS)", "provider": "aisstream.io", "url": "https://aisstream.io",
        "hint": "Kostenloser Schlüssel nach Anmeldung bei aisstream.io.", "source": "ships",
    },
}


def load(data_dir: Path) -> dict:
    try:
        stored = json.loads((data_dir / "settings.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        stored = {}
    return {key: type(default)(stored.get(key, default)) for key, default in DEFAULTS.items()}


def forget_unknown(data_dir: Path) -> None:
    """Einträge entfernen, die es nicht mehr gibt (z. B. gespeicherte Zugangstoken entfernter Dienste)."""
    try:
        stored = json.loads((data_dir / "settings.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return
    if set(stored) - set(DEFAULTS):
        _write(data_dir, load(data_dir))


def save(data_dir: Path, changes: dict) -> dict:
    current = load(data_dir)
    if changes.get("history_days") in HISTORY_CHOICES:
        current["history_days"] = changes["history_days"]
    if changes.get("track_days") in TRACK_CHOICES:
        current["track_days"] = changes["track_days"]
    for name, value in (changes.get("api_keys") or {}).items():
        if name not in API_KEYS:
            continue
        if str(value or "").strip():
            current["api_keys"][name] = str(value).strip()
        else:  # leer = Schlüssel entfernen
            current["api_keys"].pop(name, None)
    if "skip_sources" in changes:
        current["skip_sources"] = sorted({n for n in changes["skip_sources"] if n in SETUP_SOURCES})
    if "notify_enabled" in changes:
        current["notify_enabled"] = bool(changes["notify_enabled"])
    if changes.get("notify_min") in (1, 2, 3, 4):
        current["notify_min"] = changes["notify_min"]
    if "notify_name" in changes:
        try:
            current["notify_name"] = str(changes["notify_name"] or "")[:80]
            current["notify_lat"] = float(changes.get("notify_lat") or 0)
            current["notify_lon"] = float(changes.get("notify_lon") or 0)
        except (TypeError, ValueError):
            current["notify_name"] = ""
    if changes.get("notify_radius") in NOTIFY_RADII:
        current["notify_radius"] = changes["notify_radius"]
    if "setup_done" in changes:
        current["setup_done"] = bool(changes["setup_done"])
    if isinstance(changes.get("ai"), dict):
        current["ai"] = _ai(current["ai"], changes["ai"])
    _write(data_dir, current)
    return current


def _ai(old: dict, new: dict) -> dict:
    """KI-Dienst übernehmen. Ändern sich Dienst oder Adresse ohne neuen Schlüssel, wird der alte verworfen -
    sonst ließe sich ein gespeicherter Schlüssel an eine fremde Adresse umleiten."""
    from .brief import PROVIDERS
    provider = str(new.get("provider") or "")
    if provider not in PROVIDERS:
        return {}
    url = str(new.get("url") or PROVIDERS[provider]["url"]).strip().rstrip("/")
    if not url.startswith(("http://", "https://")):
        url = PROVIDERS[provider]["url"]
    key = str(new.get("key") or "").strip()
    if not key and old.get("provider") == provider and old.get("url") == url:
        key = old.get("key", "")
    return {"provider": provider, "url": url, "model": str(new.get("model") or PROVIDERS[provider]["model"]).strip(),
            "key": key if PROVIDERS[provider]["key"] else ""}


def _write(data_dir: Path, current: dict) -> None:
    data_dir.mkdir(parents=True, exist_ok=True)
    path = data_dir / "settings.json"
    path.write_text(json.dumps(current, indent=2), encoding="utf-8")
    try:
        os.chmod(path, 0o600)  # enthält Schlüssel: nur für den eigenen Benutzer lesbar (wirkt unter Linux)
    except OSError:
        pass


def save_update_source(data_dir: Path, source: str) -> None:
    """Nur über die gesicherte Update-Schnittstelle änderbar: wer die Quelle bestimmt, bestimmt das Programm."""
    current = load(data_dir)
    current["update_source"] = str(source or "").strip()
    _write(data_dir, current)


def api_key(data_dir: Path, name: str, fallback: str = "") -> str:
    return load(data_dir)["api_keys"].get(name) or fallback


def public(data_dir: Path, fallbacks: dict | None = None) -> dict:
    """Einstellungen für die Oberfläche - Schlüssel und Token selbst verlassen den Server nicht."""
    current = load(data_dir)
    keys = []
    for name, meta in API_KEYS.items():
        value = current["api_keys"].get(name) or (fallbacks or {}).get(name) or ""
        keys.append({"name": name, **meta, "set": bool(value), "tail": value[-4:] if len(value) >= 12 else ""})
    from .brief import PROVIDERS
    ai = current["ai"]
    return {"setup_done": current["setup_done"], "notify_enabled": current["notify_enabled"],
            "notify_min": current["notify_min"], "notify_name": current["notify_name"],
            "notify_radius": current["notify_radius"], "history_days": current["history_days"],
            "track_days": current["track_days"], "api_keys": keys,
            "ai": {"provider": ai.get("provider", ""), "url": ai.get("url", ""), "model": ai.get("model", ""),
                   "key_set": bool(ai.get("key")), "tail": ai.get("key", "")[-4:] if len(ai.get("key", "")) >= 12 else ""},
            "ai_providers": {name: {k: v for k, v in meta.items()} for name, meta in PROVIDERS.items()}}


def map_zoom_limit(data_dir: Path) -> int:
    """Höchste Zoomstufe, die heruntergeladen werden darf - frei wählbar, keine Sperre mehr."""
    return MAP_ZOOM_MAX
