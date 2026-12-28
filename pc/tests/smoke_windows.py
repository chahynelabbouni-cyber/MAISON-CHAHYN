"""Vérifie les vraies fonctions Windows, puis le vrai ChahynPC.exe. Lancé par la CI."""
import base64
import faulthandler
import http.client
import io
import ssl
import subprocess
import sys
import time
from pathlib import Path

faulthandler.dump_traceback_later(100, exit=True)  # un blocage doit se voir tout de suite
sys.path.insert(0, str(Path(__file__).parents[1]))
from chahyn_pc import win  # noqa: E402
from chahyn_pc.config import default_dir  # noqa: E402
from chahyn_pc.screen import Capture, monitors  # noqa: E402

win.move_to(200, 150)
assert win.cursor() == (200, 150), win.cursor()
win.clipboard_set("Accents éà 😀")
assert win.clipboard_get() == "Accents éà 😀"
print("verrouillé", win.is_locked(), "| volume", win.volume_get(), "| luminosité", win.brightness_get())
print("écrans", monitors(), "| fenêtres", win.windows()[:5])
print("applis", len(win.apps()), "| racines", [r["name"] for r in win.roots()])
assert win.apps() and win.roots()
frame = Capture(win, width=1280).grab()
assert frame and len(frame) > 1000
t = time.time()
cap = Capture(win, width=1600)
for _ in range(20):
    cap.last = None
    cap.grab()
print(f"capture : {20 / (time.time() - t):.0f} images/s")
win.keep_awake(True)
win.keep_awake(False)
try:
    win.display_mode("extend")
except RuntimeError as e:
    print("affichage :", e)
win.power("shutdown", 600)
win.power("cancel")

import tkinter as tk  # noqa: E402
root = tk.Tk()
entry = tk.Entry(root, width=40)
entry.pack()
root.update()
entry.focus_set()
hwnd = int(root.wm_frame(), 16)
win.window_action(hwnd, "focus")
for _ in range(10):
    root.update()
    time.sleep(0.05)
assert win.user32.GetForegroundWindow() == hwnd, "fenêtre pas au premier plan"
win.text("Été 😀 ok")
win.keys(["enter"])
for _ in range(20):
    root.update()
    time.sleep(0.05)
print("saisie :", ascii(entry.get()))
assert "ok" in entry.get()
root.destroy()


def picture():
    from PIL import ImageGrab
    img = ImageGrab.grab().convert("RGB")
    img.save("fenetre-pc.png")
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=60)
    print("IMAGE", base64.b64encode(buf.getvalue()).decode())


if len(sys.argv) > 1:
    subprocess.Popen([sys.argv[1]], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    ctx = ssl._create_unverified_context()
    for _ in range(16):
        time.sleep(1)
        try:
            c = http.client.HTTPSConnection("127.0.0.1", 47810, timeout=2, context=ctx)
            c.request("GET", "/api/hello")
            print("exe :", c.getresponse().read().decode())
            break
        except OSError:
            continue
    else:
        picture()
        print("fenêtres", win.windows())
        print(subprocess.run("tasklist | findstr /i chahyn & netstat -ano | findstr 4781", shell=True, capture_output=True, text=True).stdout)
        print([(p.name, p.stat().st_size) for p in default_dir().iterdir()])
        log = default_dir() / "erreur.log"
        print(log.read_text("utf-8") if log.exists() else "aucun journal d'erreur")
        subprocess.run("taskkill /f /im ChahynPC.exe & taskkill /f /im ChahynPC-Windows.exe", shell=True, capture_output=True)
        sys.exit("ChahynPC.exe ne répond pas")
    assert (default_dir() / "ChahynPC.exe").exists() and win.autostart_get()
    time.sleep(3)
    picture()
    subprocess.run(["taskkill", "/f", "/im", "ChahynPC.exe"], capture_output=True)
print("TOUT EST OK")
