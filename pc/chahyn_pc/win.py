"""Toutes les commandes propres à Windows (API Win32 via ctypes)."""
import ctypes
import os
import subprocess
import sys
import time
from ctypes import wintypes as w
from pathlib import Path

user32 = ctypes.WinDLL("user32", use_last_error=True)
kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
NO_WINDOW = 0x08000000

try:  # coordonnées réelles même avec une mise à l'échelle de 125 / 150 %
    user32.SetProcessDpiAwarenessContext.argtypes = [ctypes.c_void_p]
    user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
except (AttributeError, OSError):
    pass


def run(*args):
    r = subprocess.run(args, capture_output=True, text=True, errors="replace",
                       creationflags=NO_WINDOW, timeout=20)
    if r.returncode:
        raise RuntimeError((r.stderr or r.stdout).strip() or f"Échec de {args[0]}")
    return r.stdout


# ---------------------------------------------------------------- alimentation
def power(action: str, delay: int = 0):
    if action == "shutdown":
        run("shutdown", "/s", "/t", str(delay))
    elif action == "restart":
        run("shutdown", "/r", "/t", str(delay))
    elif action == "cancel":
        run("shutdown", "/a")
    elif action == "logoff":
        run("shutdown", "/l")
    elif action == "hibernate":
        run("shutdown", "/h")
    elif action == "lock":
        user32.LockWorkStation()
    elif action == "sleep":
        ctypes.WinDLL("powrprof").SetSuspendState(0, 0, 0)
    elif action == "screen_off":
        user32.PostMessageW(w.HWND(0xFFFF), 0x0112, w.WPARAM(0xF170), w.LPARAM(2))


def keep_awake(on: bool):
    """À appeler depuis un fil qui reste vivant."""
    kernel32.SetThreadExecutionState(ctypes.c_uint(0x80000000 | (0x1 if on else 0)))


user32.OpenInputDesktop.restype = w.HANDLE
user32.OpenInputDesktop.argtypes = [w.DWORD, w.BOOL, w.DWORD]
user32.CloseDesktop.argtypes = [w.HANDLE]


def is_locked() -> bool:
    h = user32.OpenInputDesktop(0, False, 0x0100)
    if not h:
        return True
    user32.CloseDesktop(h)
    return False


# ---------------------------------------------------------------- souris / clavier
class MOUSEINPUT(ctypes.Structure):
    _fields_ = [("dx", w.LONG), ("dy", w.LONG), ("mouseData", w.DWORD), ("dwFlags", w.DWORD),
                ("time", w.DWORD), ("dwExtraInfo", ctypes.c_size_t)]


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", w.WORD), ("wScan", w.WORD), ("dwFlags", w.DWORD), ("time", w.DWORD),
                ("dwExtraInfo", ctypes.c_size_t)]


class _U(ctypes.Union):
    _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT)]


class INPUT(ctypes.Structure):
    _anonymous_ = ("u",)
    _fields_ = [("type", w.DWORD), ("u", _U)]


user32.SendInput.argtypes = [w.UINT, ctypes.POINTER(INPUT), ctypes.c_int]


def _send(items):
    if items:
        user32.SendInput(len(items), (INPUT * len(items))(*items), ctypes.sizeof(INPUT))


def _mouse(flags, data=0):
    return INPUT(type=0, mi=MOUSEINPUT(0, 0, data & 0xFFFFFFFF, flags, 0, 0))


BUTTONS = {"left": (0x2, 0x4), "right": (0x8, 0x10), "middle": (0x20, 0x40)}


def cursor():
    p = w.POINT()
    return (p.x, p.y) if user32.GetCursorPos(ctypes.byref(p)) else None


def move_to(x, y):
    user32.SetCursorPos(int(x), int(y))


def button(name, action):
    down, up = BUTTONS[name]
    _send({"down": [_mouse(down)], "up": [_mouse(up)],
           "click": [_mouse(down), _mouse(up)],
           "double": [_mouse(down), _mouse(up)] * 2}[action])


def scroll(dx, dy):
    if dy:
        _send([_mouse(0x0800, int(dy))])
    if dx:
        _send([_mouse(0x1000, int(dx))])


VK = {"ctrl": 0x11, "alt": 0x12, "shift": 0x10, "win": 0x5B, "enter": 0x0D, "esc": 0x1B, "tab": 0x09,
      "back": 0x08, "delete": 0x2E, "insert": 0x2D, "home": 0x24, "end": 0x23, "pageup": 0x21,
      "pagedown": 0x22, "left": 0x25, "up": 0x26, "right": 0x27, "down": 0x28, "space": 0x20,
      "caps": 0x14, "print": 0x2C, "mute": 0xAD, "voldown": 0xAE, "volup": 0xAF, "next": 0xB0,
      "prev": 0xB1, "stop": 0xB2, "play": 0xB3, **{f"f{i}": 0x6F + i for i in range(1, 13)}}
EXTENDED = {0x5B, 0x2E, 0x2D, 0x24, 0x23, 0x21, 0x22, 0x25, 0x26, 0x27, 0x28, 0x2C,
            0xAD, 0xAE, 0xAF, 0xB0, 0xB1, 0xB2, 0xB3}
user32.VkKeyScanW.argtypes = [w.WCHAR]
user32.VkKeyScanW.restype = ctypes.c_short


def _key(vk, up):
    flags = (0x1 if vk in EXTENDED else 0) | (0x2 if up else 0)
    return INPUT(type=1, ki=KEYBDINPUT(vk, user32.MapVirtualKeyW(vk, 0), flags, 0, 0))


def keys(names):
    codes = []
    for n in names:
        if n in VK:
            codes.append(VK[n])
        elif len(n) == 1:
            scan = user32.VkKeyScanW(n)
            if scan == -1:
                continue
            if scan & 0x100 and 0x10 not in codes:
                codes.append(0x10)
            codes.append(scan & 0xFF)
    _send([_key(c, False) for c in codes] + [_key(c, True) for c in reversed(codes)])


def text(value):
    items = []
    for ch in value.replace("\r", ""):
        if ch in "\n\t":
            vk = 0x0D if ch == "\n" else 0x09
            items += [_key(vk, False), _key(vk, True)]
            continue
        raw = ch.encode("utf-16-le")
        for i in range(0, len(raw), 2):
            unit = int.from_bytes(raw[i:i + 2], "little")
            items += [INPUT(type=1, ki=KEYBDINPUT(0, unit, 0x4, 0, 0)),
                      INPUT(type=1, ki=KEYBDINPUT(0, unit, 0x4 | 0x2, 0, 0))]
    _send(items)


# ---------------------------------------------------------------- presse-papiers
user32.OpenClipboard.argtypes = [w.HWND]
user32.GetClipboardData.argtypes = [w.UINT]
user32.GetClipboardData.restype = w.HANDLE
user32.SetClipboardData.argtypes = [w.UINT, w.HANDLE]
user32.SetClipboardData.restype = w.HANDLE
kernel32.GlobalAlloc.argtypes = [w.UINT, ctypes.c_size_t]
kernel32.GlobalAlloc.restype = w.HANDLE
kernel32.GlobalLock.argtypes = [w.HANDLE]
kernel32.GlobalLock.restype = ctypes.c_void_p
kernel32.GlobalUnlock.argtypes = [w.HANDLE]


def _open_clipboard():
    for _ in range(20):
        if user32.OpenClipboard(None):
            return
        time.sleep(0.02)
    raise RuntimeError("Presse-papiers occupé, réessaie")


def clipboard_get() -> str:
    _open_clipboard()
    try:
        h = user32.GetClipboardData(13)
        p = kernel32.GlobalLock(h) if h else None
        if not p:
            return ""
        try:
            return ctypes.wstring_at(p)
        finally:
            kernel32.GlobalUnlock(h)
    finally:
        user32.CloseClipboard()


def clipboard_set(value: str):
    raw = value.encode("utf-16-le") + b"\0\0"
    _open_clipboard()
    try:
        user32.EmptyClipboard()
        h = kernel32.GlobalAlloc(0x2, len(raw))
        ctypes.memmove(kernel32.GlobalLock(h), raw, len(raw))
        kernel32.GlobalUnlock(h)
        user32.SetClipboardData(13, h)
    finally:
        user32.CloseClipboard()


# ---------------------------------------------------------------- son / luminosité / affichage
def _volume(action):
    import comtypes
    from comtypes import CLSCTX_ALL
    from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume

    comtypes.CoInitialize()
    try:
        dev = AudioUtilities.GetSpeakers()
        ep = dev.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None).QueryInterface(IAudioEndpointVolume)
        result = action(ep)
        del ep, dev
        return result
    finally:
        comtypes.CoUninitialize()


def volume_get():
    try:
        return _volume(lambda e: {"level": round(e.GetMasterVolumeLevelScalar() * 100),
                                  "mute": bool(e.GetMute())})
    except Exception:  # pas de sortie audio
        return None


def volume_set(level=None, mute=None):
    def act(e):
        if level is not None:
            e.SetMasterVolumeLevelScalar(max(0, min(100, level)) / 100, None)
        if mute is not None:
            e.SetMute(int(mute), None)
    _volume(act)


def _powershell(script):
    return run("powershell", "-NoProfile", "-NonInteractive", "-Command", script)


def brightness_get():
    try:
        return int(_powershell("(Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorBrightness "
                               "-ErrorAction Stop | Select-Object -First 1).CurrentBrightness"))
    except Exception:  # écran de bureau sans réglage logiciel
        return None


def brightness_set(level: int):
    level = max(0, min(100, int(level)))
    _powershell("Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorBrightnessMethods -ErrorAction Stop"
                f" | Invoke-CimMethod -MethodName WmiSetBrightness -Arguments @{{Timeout=1;Brightness={level}}}")


def display_mode(mode: str):
    topology = {"internal": 1, "clone": 2, "extend": 4, "external": 8}[mode]
    code = user32.SetDisplayConfig(0, None, 0, None, 0x80 | topology)
    if code:
        raise RuntimeError("Aucun second écran détecté pour ce mode" if code in (31, 87, 1610)
                           else f"Affichage refusé par Windows (code {code})")


# ---------------------------------------------------------------- fenêtres / applis
user32.GetWindowTextW.argtypes = [w.HWND, w.LPWSTR, ctypes.c_int]
user32.GetWindowThreadProcessId.argtypes = [w.HWND, ctypes.POINTER(w.DWORD)]
_ENUM = ctypes.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)
user32.EnumWindows.argtypes = [_ENUM, w.LPARAM]
for _f in ("IsWindowVisible", "IsWindow", "IsIconic", "SetForegroundWindow", "GetWindowTextLengthW"):
    getattr(user32, _f).argtypes = [w.HWND]
user32.ShowWindow.argtypes = [w.HWND, ctypes.c_int]
user32.PostMessageW.argtypes = [w.HWND, w.UINT, w.WPARAM, w.LPARAM]
user32.GetWindow.argtypes = [w.HWND, w.UINT]
user32.GetWindow.restype = w.HWND


def _cloaked(hwnd):
    v = w.DWORD()
    ctypes.windll.dwmapi.DwmGetWindowAttribute(w.HWND(hwnd), 14, ctypes.byref(v), 4)
    return bool(v.value)


def windows():
    import psutil
    out = []

    def visit(hwnd, _):
        n = user32.GetWindowTextLengthW(hwnd)
        if n and user32.IsWindowVisible(hwnd) and not user32.GetWindow(hwnd, 4) and not _cloaked(hwnd):
            buf = ctypes.create_unicode_buffer(n + 1)
            user32.GetWindowTextW(hwnd, buf, n + 1)
            pid = w.DWORD()
            user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
            try:
                name = psutil.Process(pid.value).name()
            except psutil.Error:
                name = ""
            if buf.value != "Program Manager":
                out.append({"id": int(hwnd), "title": buf.value, "app": name})
        return True

    user32.EnumWindows(_ENUM(visit), 0)
    return out


def window_action(hwnd: int, action: str):
    if not user32.IsWindow(hwnd):
        raise RuntimeError("Cette fenêtre n'existe plus")
    if action == "close":
        user32.PostMessageW(hwnd, 0x0010, 0, 0)
    elif action == "minimize":
        user32.ShowWindow(hwnd, 6)
    else:
        if user32.IsIconic(hwnd):
            user32.ShowWindow(hwnd, 9)
        _send([_key(0x12, False), _key(0x12, True)])  # Windows n'accorde le premier plan qu'après une saisie
        user32.SetForegroundWindow(hwnd)


def apps():
    found = {}
    for var in ("APPDATA", "PROGRAMDATA"):
        root = Path(os.environ.get(var, "")) / "Microsoft/Windows/Start Menu/Programs"
        for f in root.rglob("*.lnk"):
            if not any(x in f.stem.lower() for x in ("uninstall", "désinstaller", "readme")):
                found.setdefault(f.stem, str(f))
    return [{"name": k, "path": found[k]} for k in sorted(found, key=str.lower)]


def open_path(target: str):
    os.startfile(target)


def roots():
    import string
    home = Path.home()
    out = [{"name": label, "path": str(home / d), "dir": True} for label, d in
           (("Bureau", "Desktop"), ("Documents", "Documents"), ("Téléchargements", "Downloads"),
            ("Images", "Pictures"), ("Vidéos", "Videos")) if (home / d).is_dir()]
    mask = kernel32.GetLogicalDrives()
    out += [{"name": f"Disque {c}:", "path": f"{c}:\\", "dir": True}
            for i, c in enumerate(string.ascii_uppercase) if mask >> i & 1]
    return out


# ---------------------------------------------------------------- démarrage automatique
RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"


def autostart_get() -> bool:
    import winreg
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY) as k:
            winreg.QueryValueEx(k, "ChahynPC")
        return True
    except OSError:
        return False


def autostart_set(on: bool):
    import winreg
    with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY, 0, winreg.KEY_SET_VALUE) as k:
        if on:
            winreg.SetValueEx(k, "ChahynPC", 0, winreg.REG_SZ, f'"{sys.executable}" --hidden')
        else:
            try:
                winreg.DeleteValue(k, "ChahynPC")
            except FileNotFoundError:
                pass
