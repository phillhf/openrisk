"""Einstieg für die Android-App: der Server läuft im Handy, die Oberfläche zeigt eine WebView.

Die App ruft start() in einem eigenen Thread auf. Dauerhaft laufende Sammler gibt es hier nicht;
Daten holt der Aktualisieren-Knopf, Warnungen ein kleiner Hintergrundjob (siehe android/).
"""
from __future__ import annotations

import os
from pathlib import Path


def start(app_dir: str, port: int) -> None:
    # vor dem Import der Konfiguration setzen: ROOT zeigt auf den App-Ordner (web/, tools/, data/)
    os.environ["OPENRISK_ROOT"] = str(Path(app_dir))
    os.environ["OPENRISK_ANDROID"] = "1"

    import uvicorn

    from . import config
    from .server import create_app

    cfg = config.load()
    cfg["server"]["port"] = port
    (cfg["storage"]["data_dir"] / "map").mkdir(parents=True, exist_ok=True)
    app = create_app(cfg, collect=False)
    uvicorn.Server(uvicorn.Config(app, host="127.0.0.1", port=port, log_level="warning")).run()
