"""Capture d'écran : JPEG réduit, envoyé seulement quand l'image change."""
import io
import struct
from concurrent.futures import ThreadPoolExecutor

import mss
from PIL import Image

HEADER = struct.Struct(">HHHHB")  # largeur, hauteur, curseur x, curseur y (0-65534 ; 65535 = absent), image ?
NONE = 0xFFFF


def monitors():
    with mss.mss() as s:
        return [dict(m) for m in s.monitors[1:]]


class Capture:
    def __init__(self, backend, monitor=0, width=1600, quality=60):
        self.backend = backend
        self.monitor, self.width, self.quality = monitor, width, quality
        self.pool = ThreadPoolExecutor(1)  # mss doit rester sur un seul fil
        self.sct = None
        self.last = self.last_cursor = None

    def grab(self):
        """Trame binaire, ou None si rien n'a changé."""
        if self.sct is None:
            self.sct = mss.mss()
        mons = self.sct.monitors[1:]
        mon = mons[self.monitor if self.monitor < len(mons) else 0]
        shot = self.sct.grab(mon)
        raw = bytes(shot.raw)
        pos = self.backend.cursor()
        cx = cy = NONE
        if pos:
            x, y = (pos[0] - mon["left"]) / mon["width"], (pos[1] - mon["top"]) / mon["height"]
            if 0 <= x < 1 and 0 <= y < 1:
                cx, cy = int(x * 65534), int(y * 65534)
        changed = raw != self.last
        if not changed and (cx, cy) == self.last_cursor:
            return None
        self.last_cursor = (cx, cy)
        if not changed:
            return HEADER.pack(*shot.size, cx, cy, 0)
        self.last = raw
        img = Image.frombytes("RGB", shot.size, raw, "raw", "BGRX")
        if self.width < img.width:
            img = img.resize((self.width, round(img.height * self.width / img.width)), Image.BILINEAR)
        buf = io.BytesIO()
        img.save(buf, "JPEG", quality=self.quality)
        return HEADER.pack(*shot.size, cx, cy, 1) + buf.getvalue()

    def reset(self):
        """Après une erreur ou un changement d'écran : repartir de zéro."""
        if self.sct:
            self.sct.close()
        self.sct = self.last = self.last_cursor = None

    def close(self):
        self.pool.submit(self.reset)
        self.pool.shutdown(wait=False)
