"""Ruft die Sammler regelmäßig im Hintergrund auf."""
from __future__ import annotations

import asyncio
import logging
import os
import threading
import time
from pathlib import Path

import httpx

from . import collectors, db, settings
from .collectors import cityinfo, internet, places, ships
from .geo import Geo

log = logging.getLogger("openrisk.scheduler")
# Seltene, große Abrufe: Ist ihr Ergebnis vorhanden und aktuell? Dann beim Neustart nicht wiederholen.
READY = {
    "radon": lambda data_dir: (data_dir / "geo" / "radon.geojson").exists(),
    "places": places.ready,
    "countries": lambda data_dir: (data_dir / "geo" / "country_info.json").exists(),
    "cityinfo": cityinfo.ready,
    "osm_de": lambda data_dir: all((data_dir / "geo" / f"{n}.geojson").exists() for n in ("bunkers", "masts", "telecom", "water")),
    "internet": internet.ready,
    "nuclear": lambda data_dir: (data_dir / "geo" / "nuclear.geojson").exists(),
}
AFTER = {"places": ["cityinfo"]}  # nach erfolgreichem Abruf gleich anstoßen (Stadtinfos brauchen das Ortsverzeichnis)
USER_AGENT = "OpenRisk/0.1 (privater Risikomonitor)"


def run_once(name: str, cfg: dict, geo: Geo, db_path: Path) -> tuple[bool, str]:
    """Einen Sammler synchron ausführen und das Ergebnis im Quellenstatus vermerken."""
    con = db.connect(db_path)
    try:
        for attempt in range(3):  # Verbindungsabbrüche (Handy-Netz) bis zu zweimal wiederholen
            try:
                with httpx.Client(timeout=30, follow_redirects=True, headers={"User-Agent": USER_AGENT}) as http:
                    ctx = collectors.Context(http=http, db=con, cfg=cfg["sources"][name], geo=geo,
                                             data_dir=db_path.parent)
                    count = collectors.PERIODIC[name](ctx)
                break
            except Exception as e:
                con.rollback()
                if attempt == 2 or not ("ConnectError" in repr(e) or "ConnectTimeout" in repr(e) or "ReadTimeout" in repr(e) or isinstance(e, (httpx.ConnectError, httpx.ConnectTimeout))):
                    raise
                time.sleep(4)
        con.commit()
        db.set_status(con, name, True, "ok", count)
        return True, f"{count} Datensätze"
    except Exception as e:
        con.rollback()
        offline = isinstance(e, (httpx.ConnectError, httpx.ConnectTimeout))
        message = (f"offline – keine Verbindung ({str(e)[:120]})" if offline else str(e) if isinstance(e, collectors.NotReady)
                   else f"{type(e).__name__}: {e}")[:300]
        db.set_status(con, name, False, message, None)
        return False, message
    finally:
        con.close()


class Scheduler:
    def __init__(self, cfg: dict, geo: Geo, db_path: Path):
        self.cfg, self.geo, self.db_path = cfg, geo, db_path
        self.tasks: list[asyncio.Task] = []
        self.wake: dict[str, asyncio.Event] = {}
        self.loop: asyncio.AbstractEventLoop | None = None
        self.ships_task: asyncio.Task | None = None
        # Betriebsart "auf Knopfdruck" (Android): kein Dauer-Takt, Aktualisieren holt den Stand von jetzt
        self.manual = bool(os.environ.get("OPENRISK_ANDROID")) or bool(cfg.get("collect", {}).get("manual"))
        self.job: dict = {"state": "idle", "items": {}, "started": None, "finished": None}
        self._job_lock = threading.Lock()

    def refresh_all(self, only: list[str] | None = None) -> dict:
        """Alle gewählten Quellen einmal abrufen (im Hintergrund); Zustand je Quelle in self.job."""
        with self._job_lock:
            if self.job["state"] == "running" or self.job.get("heavy_running"):
                return self.job
            names = [n for n in self.enabled() if not only or n in only]
            if not only:  # seltene, große Abrufe nur, wenn sie fällig sind (oder noch nie liefen)
                now, data_dir = time.time(), self.db_path.parent
                for n in list(names):
                    interval = self.cfg["sources"][n]["interval_min"] * 60
                    if interval >= 86400 and (n not in READY or READY[n](data_dir)) and self._last_ok(n) + interval > now:
                        names.remove(n)
            names.sort(key=lambda n: (n in settings.SETUP_SOURCES, n == "cityinfo"))  # leichte zuerst, Ortsverzeichnis vor Stadtinfos
            self.job = {"state": "running", "started": time.time(), "finished": None,
                        "heavy": [n for n in names if n in settings.SETUP_SOURCES], "heavy_running": False,
                        "items": {n: {"state": "waiting", "message": ""} for n in names}}
            threading.Thread(target=self._run_job, args=(names,), daemon=True).start()
            return self.job

    def _run_job(self, names: list[str]) -> None:
        from concurrent.futures import ThreadPoolExecutor

        def one(name: str) -> None:
            item = self.job["items"][name]
            item["state"] = "running"
            item["started"] = time.time()
            ok, message = run_once(name, self.cfg, self.geo, self.db_path)
            item.update(state="ok" if ok else "error", message=message)

        light = [n for n in names if n not in settings.SETUP_SOURCES]
        heavy = [n for n in names if n in settings.SETUP_SOURCES]
        with ThreadPoolExecutor(4) as pool:
            list(pool.map(one, light))
        # Die Aktualisierung gilt nach den leichten Quellen als fertig; große Downloads laufen danach weiter
        self.job.update(state="done", finished=time.time(), heavy_running=bool(heavy))
        for n in heavy:
            one(n)
        self.job["heavy_running"] = False

    def skipped(self) -> set[str]:
        """Vom Nutzer abgewählte Quellen; vor Abschluss des Einrichtungsassistenten ruhen alle großen Abrufe."""
        current = settings.load(self.db_path.parent)
        return set(settings.SETUP_SOURCES) if not current["setup_done"] else set(current["skip_sources"])

    def enabled(self) -> list[str]:
        skip = self.skipped()
        return [n for n in collectors.PERIODIC if self.cfg["sources"][n].get("enabled", True) and n not in skip]

    def sync(self) -> None:
        """Nach dem Assistenten (aus einem beliebigen Thread): neu gewählte Quellen starten."""
        if self.manual:
            self.refresh_all()
        elif self.loop:
            self.loop.call_soon_threadsafe(self._sync)

    def _sync(self) -> None:
        for i, name in enumerate(n for n in self.enabled() if n not in self.wake):
            self.wake[name] = asyncio.Event()
            self.tasks.append(asyncio.create_task(self._loop(name, start_delay=i * 2)))

    async def _loop(self, name: str, start_delay: float) -> None:
        interval = self.cfg["sources"][name]["interval_min"] * 60
        # seltene, große Abrufe (Radon, Ortsverzeichnis) nicht bei jedem Neustart wiederholen - außer das Ergebnis fehlt
        if interval >= 86400 and (name not in READY or READY[name](self.db_path.parent)):
            start_delay = max(start_delay, self._last_ok(name) + interval - time.time())
        try:  # „Aktualisieren“ oder ein vorausgehender Abruf beendet das Warten vorzeitig
            await asyncio.wait_for(self.wake[name].wait(), timeout=max(0, start_delay))
        except asyncio.TimeoutError:
            pass
        while True:
            ok, message = await asyncio.to_thread(run_once, name, self.cfg, self.geo, self.db_path)
            log.log(logging.INFO if ok else logging.WARNING, "%s: %s", name, message)
            for follower in AFTER.get(name, []) if ok else []:
                self.trigger(follower)
            self.wake[name].clear()
            try:
                # fehlgeschlagen (z. B. offline): seltene Abrufe nicht erst nach Tagen, sondern stündlich wiederholen
                await asyncio.wait_for(self.wake[name].wait(), timeout=interval if ok else min(interval, 3600))
            except asyncio.TimeoutError:
                pass

    def _last_ok(self, name: str) -> float:
        con = db.connect(self.db_path)
        try:
            row = con.execute("SELECT last_ok FROM sources WHERE name = ?", (name,)).fetchone()
            return row[0] or 0 if row else 0
        finally:
            con.close()

    async def _cleanup_loop(self) -> None:
        while True:
            await asyncio.to_thread(self._cleanup)
            await asyncio.sleep(3600)

    def _cleanup(self) -> None:
        con = db.connect(self.db_path)
        try:
            current = settings.load(self.db_path.parent)
            db.cleanup(con, current["history_days"], current["track_days"])
        finally:
            con.close()

    def start(self) -> None:
        self.loop = asyncio.get_running_loop()
        if self.manual:
            self.tasks.append(asyncio.create_task(self._cleanup_loop()))
            return
        for i, name in enumerate(self.enabled()):
            self.wake[name] = asyncio.Event()
            self.tasks.append(asyncio.create_task(self._loop(name, start_delay=i * 2)))
        self._start_ships()
        self.tasks.append(asyncio.create_task(self._cleanup_loop()))

    def fallback_keys(self) -> dict:
        """Schlüssel aus config.toml gelten, solange in den Einstellungen keiner steht."""
        return {"aisstream": self.cfg["sources"]["ships"].get("api_key", "")}

    def _start_ships(self) -> None:
        if self.ships_task:
            self.ships_task.cancel()
            self.tasks.remove(self.ships_task)
            self.ships_task = None
        cfg = self.cfg["sources"]["ships"]
        if cfg.get("enabled", True):
            key = settings.api_key(self.db_path.parent, "aisstream", self.fallback_keys()["aisstream"])
            self.ships_task = asyncio.create_task(ships.run(cfg, self.db_path, key))
            self.tasks.append(self.ships_task)

    def keys_changed(self) -> None:
        """Nach einer Änderung der API-Schlüssel (aus einem beliebigen Thread): Dauerverbindungen neu aufbauen."""
        if self.loop:
            self.loop.call_soon_threadsafe(self._start_ships)

    def trigger(self, name: str | None = None) -> list[str]:
        if self.manual:
            return list(self.refresh_all([name] if name else None)["items"])
        names = [n for n in ([name] if name else list(self.wake)) if n in self.wake]
        for n in names:  # wird aus Arbeits-Threads des Servers aufgerufen
            self.loop.call_soon_threadsafe(self.wake[n].set)
        return names

    async def stop(self) -> None:
        for task in self.tasks:
            task.cancel()
        await asyncio.gather(*self.tasks, return_exceptions=True)
