"""Serveur HTTPS + WebSocket auquel l'appli Android se connecte."""
import asyncio
import hmac
import json
import os
import platform
import ssl
import time
from pathlib import Path

import psutil
from aiohttp import WSCloseCode, WSMsgType, web

from . import VERSION
from .config import Config, network, pc_name
from .screen import Capture, monitors

PORT, UDP_PORT = 47810, 47811
POWER = {"shutdown", "restart", "cancel", "logoff", "hibernate", "lock", "sleep", "screen_off"}
OPEN = {"/api/hello", "/api/pair"}
LOCAL = {"/api/local/quit", "/api/local/show"}


def fail(message, status=400):
    return web.json_response({"error": message}, status=status)


class Discovery(asyncio.DatagramProtocol):
    def __init__(self, reply):
        self.reply = reply

    def connection_made(self, transport):
        self.transport = transport

    def datagram_received(self, data, addr):
        if data == b"CHAHYN-PC?":
            self.transport.sendto(self.reply, addr)


class Server:
    def __init__(self, config: Config, backend, on_event=lambda kind, value=None: None, port=PORT):
        self.config, self.backend, self.on_event, self.port = config, backend, on_event, port
        self.sockets = {}      # websocket -> téléphone
        self.last_seen = {}    # téléphone -> dernière requête
        self.net = (time.monotonic(), psutil.net_io_counters())
        self.bright = (0.0, None)
        self.app = web.Application(middlewares=[self.guard])
        self.app.add_routes([
            web.get("/api/hello", self.hello), web.post("/api/pair", self.pair),
            web.get("/api/status", self.status), web.post("/api/power", self.power),
            web.post("/api/set", self.set), web.get("/api/clipboard", self.clip_get),
            web.post("/api/clipboard", self.clip_set), web.get("/api/apps", self.apps),
            web.get("/api/windows", self.windows), web.post("/api/window", self.window),
            web.get("/api/processes", self.processes), web.post("/api/kill", self.kill),
            web.post("/api/open", self.open), web.get("/api/files", self.files),
            web.get("/api/file", self.file), web.post("/api/upload", self.upload),
            web.get("/ws", self.ws),
            web.post("/api/local/quit", self.local), web.post("/api/local/show", self.local),
        ])

    # ------------------------------------------------------------ sécurité
    @web.middleware
    async def guard(self, request, handler):
        path = request.path
        try:
            if path in LOCAL:
                secret = request.headers.get("X-Local", "")
                if not hmac.compare_digest(secret.encode(), self.config.data["local_secret"].encode()):
                    return fail("Interdit", 403)
            elif path not in OPEN:
                token = request.headers.get("Authorization", "").removeprefix("Bearer ")
                device = self.config.device_for(token)
                if not device:
                    return fail("Téléphone non autorisé : refais l'association", 401)
                now = time.monotonic()
                if now - self.last_seen.get(device, -1e9) > 600:
                    self.on_event("connected", self.config.data["devices"][device]["name"])
                self.last_seen[device] = now
                request["device"] = device
            return await handler(request)
        except (web.HTTPException, asyncio.CancelledError, ConnectionError):
            raise
        except PermissionError:
            return fail("Windows refuse l'accès", 403)
        except FileNotFoundError:
            return fail("Introuvable", 404)
        except (KeyError, ValueError, TypeError):
            return fail("Demande invalide")
        except Exception as e:
            return fail(str(e) or type(e).__name__, 500)

    async def local(self, request):
        self.on_event(request.path.rsplit("/", 1)[1])
        return web.json_response({"ok": True})

    async def hello(self, _):
        return web.json_response({"app": "chahyn-pc", "id": self.config.data["id"],
                                  "name": pc_name(), "version": VERSION})

    async def pair(self, request):
        body = await request.json()
        result = self.config.pair(str(body["proof"]), str(body.get("device", "")))
        if not result:
            return fail("Code incorrect ou expiré. Affiche un nouveau code sur le PC.", 403)
        self.on_event("paired")
        hosts, mac = network()
        return web.json_response({"token": result[0], "proof": result[1], "id": self.config.data["id"],
                                  "name": pc_name(), "hosts": hosts, "mac": mac})

    async def disconnect(self, device):
        for ws, owner in list(self.sockets.items()):
            if owner == device:
                await ws.close(code=WSCloseCode.POLICY_VIOLATION)

    # ------------------------------------------------------------ état
    def _status(self):
        now, io = time.monotonic(), psutil.net_io_counters()
        (t0, io0), self.net = self.net, (now, io)
        dt = max(now - t0, 0.1)
        if now - self.bright[0] > 60 or not self.bright[0]:
            self.bright = (now, self.backend.brightness_get())
        disks = []
        for p in psutil.disk_partitions():
            if "cdrom" in p.opts or not p.fstype or len(disks) >= 8:
                continue
            try:
                u = psutil.disk_usage(p.mountpoint)
            except OSError:
                continue
            disks.append({"name": p.device.rstrip("\\"), "used": u.used, "total": u.total})
        b, mem = psutil.sensors_battery(), psutil.virtual_memory()
        hosts, mac = network()
        return {
            "name": pc_name(), "os": f"{platform.system()} {platform.release()}", "version": VERSION,
            "uptime": int(time.time() - psutil.boot_time()), "cpu": psutil.cpu_percent(),
            "cores": psutil.cpu_count(), "ram": {"used": mem.total - mem.available, "total": mem.total},
            "disks": disks,
            "battery": b and {"percent": round(b.percent), "plugged": bool(b.power_plugged),
                              "left": b.secsleft if b.secsleft and b.secsleft > 0 else None},
            "net": {"up": max(0, int((io.bytes_sent - io0.bytes_sent) / dt)),
                    "down": max(0, int((io.bytes_recv - io0.bytes_recv) / dt))},
            "volume": self.backend.volume_get(), "brightness": self.bright[1],
            "locked": self.backend.is_locked(), "keep_awake": self.config.data["keep_awake"],
            "hosts": hosts, "mac": mac,
        }

    async def status(self, _):
        return web.json_response(await asyncio.to_thread(self._status))

    async def power(self, request):
        body = await request.json()
        action, delay = body["action"], max(0, min(86400, int(body.get("delay", 0))))
        if action not in POWER:
            raise ValueError
        if action in ("sleep", "hibernate", "logoff"):  # laisser partir la réponse avant la coupure
            asyncio.get_running_loop().call_later(
                1, lambda: asyncio.ensure_future(asyncio.to_thread(self.backend.power, action)))
        else:
            await asyncio.to_thread(self.backend.power, action, delay)
        return web.json_response({"ok": True})

    async def set(self, request):
        body = await request.json()
        if "volume" in body or "mute" in body:
            await asyncio.to_thread(self.backend.volume_set, body.get("volume"), body.get("mute"))
        if "brightness" in body:
            await asyncio.to_thread(self.backend.brightness_set, body["brightness"])
            self.bright = (time.monotonic(), int(body["brightness"]))
        if "display" in body:
            await asyncio.to_thread(self.backend.display_mode, body["display"])
        if "keep_awake" in body:
            self.config.data["keep_awake"] = bool(body["keep_awake"])
            self.config.save()
            self.backend.keep_awake(bool(body["keep_awake"]))  # sur le fil du serveur, qui reste vivant
        return web.json_response({"ok": True})

    async def clip_get(self, _):
        return web.json_response({"text": await asyncio.to_thread(self.backend.clipboard_get)})

    async def clip_set(self, request):
        await asyncio.to_thread(self.backend.clipboard_set, str((await request.json())["text"]))
        return web.json_response({"ok": True})

    # ------------------------------------------------------------ applis, fenêtres, processus
    async def apps(self, _):
        return web.json_response({"items": await asyncio.to_thread(self.backend.apps)})

    async def windows(self, _):
        return web.json_response({"items": await asyncio.to_thread(self.backend.windows)})

    async def window(self, request):
        body = await request.json()
        if body["action"] not in ("focus", "close", "minimize"):
            raise ValueError
        await asyncio.to_thread(self.backend.window_action, int(body["id"]), body["action"])
        return web.json_response({"ok": True})

    def _processes(self):
        out = []
        for p in psutil.process_iter(["pid", "name", "memory_info"]):
            if p.info["memory_info"] and p.info["pid"]:
                out.append({"pid": p.info["pid"], "name": p.info["name"], "mem": p.info["memory_info"].rss})
        return sorted(out, key=lambda x: -x["mem"])[:60]

    async def processes(self, _):
        return web.json_response({"items": await asyncio.to_thread(self._processes)})

    async def kill(self, request):
        pid = int((await request.json())["pid"])
        if pid == os.getpid():
            return fail("C'est Chahyn PC lui-même : tu perdrais la connexion")
        try:
            psutil.Process(pid).terminate()
        except psutil.NoSuchProcess:
            return fail("Ce processus est déjà arrêté", 404)
        except psutil.AccessDenied:
            return fail("Windows protège ce processus", 403)
        return web.json_response({"ok": True})

    async def open(self, request):
        body = await request.json()
        target = body.get("url") or body["path"]
        if "url" in body and not target.startswith(("http://", "https://")):
            raise ValueError
        await asyncio.to_thread(self.backend.open_path, target)
        return web.json_response({"ok": True})

    # ------------------------------------------------------------ fichiers
    def _files(self, path):
        if not path:
            return {"path": "", "parent": "", "items": self.backend.roots()}
        p, items = Path(path), []
        with os.scandir(p) as entries:
            for e in entries:
                try:
                    if e.name.startswith("$") or e.name.lower() == "desktop.ini":
                        continue
                    is_dir = e.is_dir()
                    st = e.stat()
                    items.append({"name": e.name, "path": e.path, "dir": is_dir,
                                  "size": 0 if is_dir else st.st_size, "time": int(st.st_mtime)})
                except OSError:
                    continue
        items.sort(key=lambda i: (not i["dir"], i["name"].lower()))
        return {"path": str(p), "parent": "" if p.parent == p else str(p.parent), "items": items[:2000]}

    async def files(self, request):
        return web.json_response(await asyncio.to_thread(self._files, request.query.get("path", "")))

    async def file(self, request):
        p = Path(request.query["path"])
        if not p.is_file():
            raise FileNotFoundError
        return web.FileResponse(p)

    async def upload(self, request):
        folder = Path(request.query.get("dir") or Path.home() / "Downloads")
        name = request.query["name"].replace("\\", "/").rsplit("/", 1)[-1]
        name = "".join("_" if c in '<>:"|?*' or ord(c) < 32 else c for c in name).strip(" .")
        if not name:
            raise ValueError
        if not folder.is_dir():
            raise FileNotFoundError
        base, n = Path(name), 1
        target = folder / name
        while True:
            try:
                f = open(target, "xb")  # jamais d'écrasement
                break
            except FileExistsError:
                target = folder / f"{base.stem} ({n}){base.suffix}"
                n += 1
        done = False
        try:
            with f:
                async for chunk in request.content.iter_chunked(1 << 18):
                    await asyncio.to_thread(f.write, chunk)
            done = True
        finally:
            if not done:
                target.unlink(missing_ok=True)
        return web.json_response({"ok": True, "name": target.name})

    # ------------------------------------------------------------ écran en direct + souris / clavier
    async def ws(self, request):
        ws = web.WebSocketResponse(heartbeat=15, max_msg_size=1 << 20)
        await ws.prepare(request)
        self.sockets[ws] = request["device"]
        held, stream = set(), None
        credit = asyncio.Semaphore(2)  # au plus 2 images en vol : l'image reste « en direct »
        mons = await asyncio.to_thread(monitors)
        await ws.send_json({"t": "monitors", "n": len(mons)})
        try:
            async for msg in ws:
                if msg.type != WSMsgType.TEXT:
                    continue
                try:
                    m = json.loads(msg.data)
                    kind = m["t"]
                    if kind == "ack":
                        if credit._value < 2:
                            credit.release()
                    elif kind == "screen":
                        if stream:
                            stream.cancel()
                            stream = None
                        if m["on"]:
                            credit = asyncio.Semaphore(2)
                            mons = await asyncio.to_thread(monitors)
                            cap = Capture(self.backend, max(0, int(m.get("mon", 0))),
                                          max(320, min(3840, int(m.get("w", 1600)))),
                                          max(20, min(95, int(m.get("q", 60)))))
                            stream = asyncio.create_task(self._stream(ws, cap, credit))
                    else:
                        self._input(m, held, mons)
                except (KeyError, ValueError, TypeError, AttributeError):
                    continue
        finally:
            if stream:
                stream.cancel()
            for b in held:  # ne jamais laisser un bouton enfoncé
                self.backend.button(b, "up")
            self.sockets.pop(ws, None)
        return ws

    def _input(self, m, held, mons):
        b, kind = self.backend, m["t"]
        if kind == "pos":
            i = int(m.get("mon", 0))
            mon = mons[i if 0 <= i < len(mons) else 0]
            x, y = (max(0.0, min(0.9999, float(m[k]))) for k in "xy")
            b.move_to(mon["left"] + x * mon["width"], mon["top"] + y * mon["height"])
        elif kind == "move":
            c = b.cursor()
            if c:
                b.move_to(c[0] + float(m["dx"]), c[1] + float(m["dy"]))
        elif kind == "btn":
            if m["b"] not in ("left", "right", "middle") or m["a"] not in ("down", "up", "click", "double"):
                raise ValueError
            b.button(m["b"], m["a"])
            (held.add if m["a"] == "down" else held.discard)(m["b"])
        elif kind == "scroll":
            b.scroll(int(m.get("dx", 0)), int(m.get("dy", 0)))
        elif kind == "keys":
            b.keys([str(k) for k in m["k"]][:6])
        elif kind == "text":
            b.text(str(m["s"])[:5000])

    async def _stream(self, ws, cap, credit):
        loop, blocked = asyncio.get_running_loop(), False
        try:
            while not ws.closed:
                await credit.acquire()
                while True:
                    start = loop.time()
                    try:
                        if self.backend.is_locked():
                            raise RuntimeError("verrouillé")
                        frame = await loop.run_in_executor(cap.pool, cap.grab)
                    except asyncio.CancelledError:
                        raise
                    except Exception:
                        if not blocked:
                            blocked = True
                            await ws.send_json({"t": "blocked"})
                        await loop.run_in_executor(cap.pool, cap.reset)
                        await asyncio.sleep(1)
                        continue
                    blocked = False
                    if frame:
                        break
                    await asyncio.sleep(0.03)
                await ws.send_bytes(frame)
                await asyncio.sleep(max(0, 1 / 30 - (loop.time() - start)))
        except (ConnectionError, RuntimeError):
            pass
        finally:
            cap.close()

    # ------------------------------------------------------------ cycle de vie
    async def run(self, stop: asyncio.Event, ready=lambda: None):
        ctx = ssl.create_default_context(ssl.Purpose.CLIENT_AUTH)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(self.config.cert, self.config.key)
        runner = web.AppRunner(self.app, access_log=None)
        await runner.setup()
        await web.TCPSite(runner, "0.0.0.0", self.port, ssl_context=ctx).start()
        udp = None
        try:
            reply = json.dumps({"id": self.config.data["id"], "name": pc_name(), "port": self.port}).encode()
            udp, _ = await asyncio.get_running_loop().create_datagram_endpoint(
                lambda: Discovery(reply), local_addr=("0.0.0.0", UDP_PORT))
        except OSError:
            pass  # la découverte est un confort, pas une nécessité
        if self.config.data["keep_awake"]:
            self.backend.keep_awake(True)
        ready()
        await stop.wait()
        for ws in list(self.sockets):
            await ws.close()
        if udp:
            udp.close()
        await runner.cleanup()
