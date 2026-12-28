"""Point d'entrée : installation, instance unique, serveur + fenêtre."""
import argparse
import asyncio
import http.client
import os
import shutil
import ssl
import subprocess
import sys
import threading
import time
import traceback
from pathlib import Path

from .config import Config, default_dir
from .server import PORT, Server


def local_call(config, action, port=PORT) -> bool:
    """Parle à une instance déjà ouverte sur ce PC."""
    ctx = ssl.create_default_context(cafile=str(config.cert))
    ctx.check_hostname = False
    try:
        c = http.client.HTTPSConnection("127.0.0.1", port, timeout=2, context=ctx)
        c.request("POST", f"/api/local/{action}", headers={"X-Local": config.data["local_secret"]})
        return c.getresponse().status == 200
    except (OSError, http.client.HTTPException):
        return False


def install(config, backend) -> bool:
    """Se copie dans un dossier fixe puis se relance : le fichier téléchargé peut être supprimé."""
    me, target = Path(sys.executable), default_dir() / "ChahynPC.exe"
    if me.resolve() == target.resolve():
        return False
    first = not target.exists()
    local_call(config, "quit")
    for attempt in range(30):
        try:
            shutil.copyfile(me, target)
            break
        except PermissionError:
            if attempt == 29:
                raise
            time.sleep(0.5)
    env = {**os.environ, "PYINSTALLER_RESET_ENVIRONMENT": "1"}
    subprocess.Popen([str(target)] + (["--first"] if first else []), env=env, cwd=str(target.parent))
    return True


def headless(config, backend, port):
    code = config.new_code()
    print(f"CODE {code} EMPREINTE {config.fingerprint}", flush=True)
    asyncio.run(Server(config, backend, port=port).run(asyncio.Event()))


def main():
    try:
        start()
    except Exception:
        text = traceback.format_exc()
        folder = default_dir()
        folder.mkdir(parents=True, exist_ok=True)
        (folder / "erreur.log").write_text(text, "utf-8")
        if os.name == "nt" and getattr(sys, "frozen", False):
            import ctypes
            ctypes.windll.user32.MessageBoxW(None, text[-900:], "Chahyn PC n'a pas pu démarrer", 0x10)
        raise


def start():
    p = argparse.ArgumentParser()
    p.add_argument("--hidden", action="store_true", help="démarrer sans fenêtre")
    p.add_argument("--first", action="store_true", help=argparse.SUPPRESS)
    p.add_argument("--demo", action="store_true", help="faux PC, aucune action réelle")
    p.add_argument("--headless", action="store_true", help="sans fenêtre ni icône (tests)")
    p.add_argument("--data", type=Path, help="dossier de réglages")
    p.add_argument("--port", type=int, default=PORT)
    a = p.parse_args()

    if a.demo:
        from . import demo as backend
    elif os.name == "nt":
        from . import win as backend
    else:
        sys.exit("Chahyn PC fonctionne sous Windows (ou avec --demo).")

    config = Config(a.data)
    if a.headless:
        return headless(config, backend, a.port)
    if getattr(sys, "frozen", False) and install(config, backend):
        return
    if a.first:
        backend.autostart_set(True)
    if local_call(config, "show", a.port):
        return

    from .ui import Window
    loop, stop, ui = asyncio.new_event_loop(), asyncio.Event(), None

    def revoke(digest):
        config.revoke(digest)
        asyncio.run_coroutine_threadsafe(server.disconnect(digest), loop)

    ui = Window(config, a.port, backend, revoke, a.hidden)
    server = Server(config, backend, lambda k, v=None: ui.events.put((k, v)), a.port)

    def serve():
        asyncio.set_event_loop(loop)
        try:
            loop.run_until_complete(server.run(stop))
        except OSError as e:
            ui.events.put(("error", f"Impossible d'ouvrir le port {a.port} :\n{e}"))

    t = threading.Thread(target=serve, daemon=True)
    t.start()
    ui.run()
    loop.call_soon_threadsafe(stop.set)
    t.join(5)
