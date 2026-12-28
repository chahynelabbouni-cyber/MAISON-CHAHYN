"""Faux PC pour les tests et la démo : mêmes fonctions que win.py, sans aucun effet réel."""
import os
from pathlib import Path

calls = []
state = {"cursor": (300, 200), "clip": "Bonjour depuis le PC", "volume": 42, "mute": False, "bright": 70}


def _log(name):
    def record(*a, **k):
        calls.append((name, *a, *k.values()))
        if os.environ.get("CHAHYN_DEMO_LOG"):
            print("ACTION", name, *a, *k.values(), flush=True)
    return record


power, keep_awake, button, scroll, keys, text = map(
    _log, ("power", "keep_awake", "button", "scroll", "keys", "text"))
display_mode, window_action, open_path, autostart_set = map(
    _log, ("display_mode", "window_action", "open_path", "autostart_set"))


def is_locked(): return False
def autostart_get(): return True
def cursor(): return state["cursor"]
def move_to(x, y): state["cursor"] = (int(x), int(y))
def clipboard_get(): return state["clip"]
def clipboard_set(value): state["clip"] = value
def volume_get(): return {"level": state["volume"], "mute": state["mute"]}
def brightness_get(): return state["bright"]
def brightness_set(level): state["bright"] = int(level)


def volume_set(level=None, mute=None):
    if level is not None:
        state["volume"] = level
    if mute is not None:
        state["mute"] = mute


def windows():
    return [{"id": 1, "title": "Budget 2027 - Excel", "app": "EXCEL.EXE"},
            {"id": 2, "title": "YouTube - Google Chrome", "app": "chrome.exe"}]


def apps():
    return [{"name": n, "path": f"/demo/{n}.lnk"} for n in
            ("Bloc-notes", "Calculatrice", "Excel", "Google Chrome", "Spotify", "Word")]


def roots():
    base = os.environ.get("CHAHYN_DEMO_ROOT", str(Path.home()))
    return [{"name": "Documents", "path": base, "dir": True}]
