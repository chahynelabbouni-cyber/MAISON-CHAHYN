"""Pilote l'APK final dans un émulateur, relié au faux PC (--demo). Lancé par la CI."""
import base64
import io
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image

OUT = Path("captures")
OUT.mkdir(exist_ok=True)
PKG = "com.maisonchahyn.pc"


def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=60)
    return r.stdout if binary else r.stdout.decode(errors="replace")


def shot(name):
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/u.xml")
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("exec-out", "cat", "/sdcard/u.xml")
        if x.startswith("<?xml"):
            return list(ET.fromstring(x).iter("node"))
        time.sleep(1)
    return []


def find(text):
    for n in nodes():
        if text in (n.get("text"), n.get("content-desc")):
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            return (x1 + x2) // 2, (y1 + y2) // 2


def tap(text, tries=8):
    for _ in range(tries):
        p = find(text)
        if p:
            adb("shell", "input", "tap", *map(str, p))
            time.sleep(1.5)
            return p
        time.sleep(1)
    shot("echec")
    print([n.get("text") for n in nodes() if n.get("text")])
    print(adb("logcat", "-d", "-t", "150", "*:E"))
    sys.exit(f"Introuvable à l'écran : {text}")


def sheet():
    """Planche de toutes les captures, dans le journal de la CI."""
    pics = [Image.open(p).convert("RGB") for p in sorted(OUT.glob("*.png"), key=lambda p: p.stat().st_mtime)]
    for i in range(0, len(pics), 5):
        row = [p.resize((round(p.width * 800 / p.height), 800)) for p in pics[i:i + 5]]
        page = Image.new("RGB", (sum(p.width + 8 for p in row), 800), "gray")
        x = 0
        for p in row:
            page.paste(p, (x, 0))
            x += p.width + 8
        buf = io.BytesIO()
        page.save(buf, "JPEG", quality=70)
        print("IMAGE", base64.b64encode(buf.getvalue()).decode(), flush=True)


def log():
    return Path("pc.log").read_text()


def expect(text):
    for _ in range(20):
        if text in log():
            print("OK", text)
            return
        time.sleep(0.5)
    shot("echec")
    print(log()[-3000:])
    sys.exit(f"Le PC n'a pas reçu : {text}")


docs = Path("docs-demo")
for d in ("Factures", "Photos"):
    (docs / d).mkdir(parents=True, exist_ok=True)
(docs / "Budget 2027.xlsx").write_bytes(b"x" * 48000)
(docs / "Contrat.pdf").write_bytes(b"x" * 480000)
env = {**os.environ, "CHAHYN_DEMO_LOG": "1", "CHAHYN_DEMO_ROOT": str(docs.resolve())}
pc = subprocess.Popen([sys.executable, "pc/run.py", "--demo", "--headless", "--data", "cfg-demo"],
                      stdout=open("pc.log", "w"), stderr=subprocess.STDOUT, env=env)
try:
    expect("EMPREINTE")
    code, fp = re.search(r"CODE (\S+) EMPREINTE (\S+)", log()).groups()
    adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
    adb("install", "-r", "ChahynPC.apk")
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
    time.sleep(4)
    shot("1-association")
    adb("shell", f"am start -W -a android.intent.action.VIEW -d 'chahynpc://pair?c={code}&f={fp}&p=47810&n=PC-Demo&h=10.0.2.2'")
    tap("Associer")
    time.sleep(6)
    shot("2-accueil")
    tap("Éteindre")
    shot("3-confirmation")
    p = [n for n in nodes() if n.get("text") == "Éteindre"][-1]
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", p.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    expect("ACTION power shutdown 15")
    tap("Écran")
    time.sleep(4)
    shot("4-ecran")
    size = re.findall(r"\d+", adb("shell", "wm", "size"))
    w, h = int(size[0]), int(size[1])
    adb("shell", "input", "tap", str(w // 2), str(int(h * .2)))
    expect("ACTION button left click")
    tap("Plein écran")
    time.sleep(3)
    shot("5-plein-ecran")
    adb("shell", "input", "keyevent", "4")
    time.sleep(2)
    tap("Clavier")
    time.sleep(2)
    adb("shell", "input", "text", "bonjour")
    expect("ACTION text")
    shot("6-clavier")
    adb("shell", "input", "keyevent", "4")
    time.sleep(2)
    if not find("Contrôle"):
        tap("Clavier")
    # Retour d'arrière-plan : l'image doit revenir
    adb("shell", "input", "keyevent", "3")
    time.sleep(2)
    adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity")
    time.sleep(4)
    shot("7-retour")
    tap("Contrôle")
    shot("8-controle")
    tap("Copier")
    expect("ACTION keys ['ctrl', 'c']")
    tap("Applis")
    time.sleep(2)
    shot("9-applis")
    tap("Spotify")
    expect("ACTION open_path /demo/Spotify.lnk")
    tap("Fichiers")
    tap("Documents")
    shot("10-fichiers")
    tap("Contrat.pdf")
    tap("Télécharger sur le téléphone")
    time.sleep(3)
    listing = adb("shell", "ls", "-l", "/sdcard/Download")
    print(listing)
    assert "480000" in listing, "téléchargement manquant"
    tap("Mon PC")
    tap("Réglages")
    shot("11-reglages")
    adb("shell", "cmd", "uimode", "night", "yes")
    adb("shell", "input", "keyevent", "4")
    time.sleep(3)
    shot("12-sombre")
    pc.kill()
    time.sleep(12)
    shot("13-injoignable")
    assert find("Réveiller le PC"), "écran « injoignable » absent"
    crash = adb("logcat", "-d", "-b", "crash")
    assert PKG not in crash, crash
    print("TOUT EST OK")
finally:
    pc.kill()
    sheet()
