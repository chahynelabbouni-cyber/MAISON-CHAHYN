"""Fenêtre Windows + icône près de l'horloge."""
import queue
import time
import tkinter as tk
from tkinter import messagebox, ttk
from urllib.parse import quote

import qrcode
from PIL import Image, ImageDraw, ImageTk

from .config import network, pc_name

BG, CARD, FG, SUB, BLUE = "#F2F2F7", "#FFFFFF", "#1C1C1E", "#6E6E73", "#0A84FF"


def icon(size=64):
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d, u = ImageDraw.Draw(img), size / 64
    d.rounded_rectangle((2 * u, 2 * u, 62 * u, 62 * u), 15 * u, fill=BLUE)
    d.rounded_rectangle((13 * u, 17 * u, 51 * u, 42 * u), 4 * u, fill="white")
    d.rectangle((28 * u, 42 * u, 36 * u, 48 * u), fill="white")
    d.rounded_rectangle((21 * u, 47 * u, 43 * u, 51 * u), 2 * u, fill="white")
    return img


class Window:
    """Les autres fils ne touchent jamais Tk : ils déposent des évènements dans self.events."""

    def __init__(self, config, server_port, backend, revoke, hidden):
        self.config, self.port, self.backend, self.revoke = config, server_port, backend, revoke
        self.events = queue.Queue()
        self.root = r = tk.Tk()
        r.title("Chahyn PC")
        r.configure(bg=BG, padx=24, pady=18)
        r.resizable(False, False)
        self.photo_icon = ImageTk.PhotoImage(icon())
        r.iconphoto(True, self.photo_icon)
        r.protocol("WM_DELETE_WINDOW", r.withdraw)
        self._label("Chahyn PC", 20, bold=True).pack(anchor="w")
        self.state = self._label(f"{pc_name()} est prêt", 10, SUB)
        self.state.pack(anchor="w", pady=(0, 12))

        card = tk.Frame(r, bg=CARD, padx=18, pady=16)
        card.pack(fill="x")
        self.qr = tk.Label(card, bg=CARD)
        self.qr.pack()
        self.code = tk.Label(card, bg=CARD, fg=FG, font=("Consolas", 18, "bold"))
        self.code.pack(pady=(8, 0))
        self.help = tk.Label(card, bg=CARD, fg=SUB, font=("Segoe UI", 9), justify="center")
        self.help.pack(pady=4)
        ttk.Button(card, text="Associer un téléphone", command=self.pairing).pack(pady=(4, 0))

        self._label("Téléphones autorisés", 11, bold=True).pack(anchor="w", pady=(16, 4))
        self.devices = tk.Frame(r, bg=CARD, padx=14, pady=8)
        self.devices.pack(fill="x")

        self.auto = tk.BooleanVar(value=backend.autostart_get())
        tk.Checkbutton(r, text="Démarrer avec Windows", variable=self.auto, bg=BG, activebackground=BG,
                       font=("Segoe UI", 10), command=lambda: backend.autostart_set(self.auto.get())
                       ).pack(anchor="w", pady=(12, 0))
        self._label("Fermer cette fenêtre laisse Chahyn PC actif, près de l'horloge.", 9, SUB).pack(anchor="w")
        self.refresh()
        if not config.data["devices"]:
            self.pairing()
        elif hidden:
            r.withdraw()
        self.tray = self._tray()
        r.after(200, self._poll)

    def _label(self, text, size, color=FG, bold=False):
        return tk.Label(self.root, text=text, bg=BG, fg=color,
                        font=("Segoe UI", size, "bold" if bold else "normal"))

    def _tray(self):
        try:
            import pystray
        except Exception:
            return None
        menu = pystray.Menu(
            pystray.MenuItem("Ouvrir Chahyn PC", lambda: self.events.put(("show", None)), default=True),
            pystray.MenuItem("Quitter", lambda: self.events.put(("quit", None))))
        tray = pystray.Icon("ChahynPC", icon(), "Chahyn PC", menu)
        tray.run_detached()
        return tray

    def pairing(self):
        code = self.config.new_code()
        hosts, _ = network()
        link = (f"chahynpc://pair?c={code}&f={self.config.fingerprint}&p={self.port}"
                f"&n={quote(pc_name())}&h={','.join(hosts[:4])}")
        qr = qrcode.QRCode(box_size=max(4, round(self.root.winfo_fpixels("1i") / 96 * 5)), border=2)
        qr.add_data(link)
        self.photo = ImageTk.PhotoImage(qr.make_image().get_image().convert("RGB"))
        self.qr.configure(image=self.photo)
        self.code.configure(text=f"{code[:5]}-{code[5:]}")
        self.show()

    def _pairing_state(self):
        if self.config.code_valid():
            left = int(self.config.code_until - time.monotonic())
            self.help.configure(text="Scanne ce code avec l'appli Chahyn PC du téléphone.\n"
                                     f"Valable encore {left // 60}:{left % 60:02d}")
        elif self.code.cget("text") or not self.help.cget("text"):
            self.qr.configure(image="")
            self.code.configure(text="")
            self.help.configure(text="Clique pour afficher un code d'association.")

    def refresh(self):
        for c in self.devices.winfo_children():
            c.destroy()
        items = list(self.config.data["devices"].items())
        if not items:
            tk.Label(self.devices, text="Aucun pour l'instant", bg=CARD, fg=SUB,
                     font=("Segoe UI", 10)).pack(anchor="w")
        for digest, d in items:
            row = tk.Frame(self.devices, bg=CARD)
            row.pack(fill="x", pady=2)
            tk.Label(row, text=d["name"], bg=CARD, fg=FG, font=("Segoe UI", 10)).pack(side="left")
            ttk.Button(row, text="Retirer", command=lambda x=digest, n=d["name"]: self._remove(x, n)
                       ).pack(side="right")

    def _remove(self, digest, name):
        if messagebox.askyesno("Chahyn PC", f"Retirer l'accès de « {name} » ?"):
            self.revoke(digest)
            self.refresh()

    def show(self):
        self.root.deiconify()
        self.root.lift()

    def _poll(self):
        try:
            while True:
                kind, value = self.events.get_nowait()
                if kind == "show":
                    self.show()
                elif kind == "paired":
                    self.refresh()
                elif kind == "connected":
                    self.state.configure(text=f"{value} s'est connecté à {time.strftime('%H:%M')}")
                    if self.tray:
                        self.tray.notify(f"{value} contrôle ce PC", "Chahyn PC")
                elif kind == "error":
                    messagebox.showerror("Chahyn PC", value)
                    self.root.quit()
                    return
                elif kind == "quit":
                    self.root.quit()
                    return
        except queue.Empty:
            pass
        self._pairing_state()
        self.root.after(200, self._poll)

    def run(self):
        self.root.mainloop()
        if self.tray:
            self.tray.stop()
