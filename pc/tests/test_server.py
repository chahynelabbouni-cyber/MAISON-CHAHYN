import asyncio
import hashlib
import io
import os
import socket
import ssl
import sys
import tempfile
import unittest
from pathlib import Path

import aiohttp
from PIL import Image

sys.path.insert(0, str(Path(__file__).parents[1]))
from chahyn_pc import demo  # noqa: E402
from chahyn_pc.config import Config, sign  # noqa: E402
from chahyn_pc.screen import HEADER  # noqa: E402
from chahyn_pc.server import Server  # noqa: E402


class T(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        self.config = Config(self.dir / "cfg")
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            port = s.getsockname()[1]
        self.server = Server(self.config, demo, port=port)
        self.stop, ready = asyncio.Event(), asyncio.Event()
        self.task = asyncio.create_task(self.server.run(self.stop, ready.set))
        await asyncio.wait_for(ready.wait(), 5)
        self.base = f"https://127.0.0.1:{port}"
        self.pin = aiohttp.Fingerprint(bytes.fromhex(self.config.fingerprint))
        self.http = aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=self.pin))
        demo.calls.clear()
        r = await self.pair(self.config.new_code())
        body = await r.json()
        self.auth = {"Authorization": "Bearer " + body["token"]}
        self.pair_body = body

    async def asyncTearDown(self):
        await self.http.close()
        self.stop.set()
        await self.task
        self.tmp.cleanup()

    def pair(self, code):
        return self.http.post(self.base + "/api/pair", json={
            "proof": sign(code, "phone|" + self.config.fingerprint), "device": "Galaxy"})

    async def call(self, method, path, **k):
        async with self.http.request(method, self.base + path, headers=self.auth, **k) as r:
            return r.status, await r.json()

    async def test_auth_and_pairing(self):
        for m, p in (("GET", "/api/status"), ("POST", "/api/power"), ("GET", "/ws"), ("GET", "/api/files"),
                     ("GET", "/api/file"), ("POST", "/api/upload"), ("POST", "/api/kill")):
            async with self.http.request(m, self.base + p) as r:
                self.assertEqual(r.status, 401, p)
        async with self.http.post(self.base + "/api/local/quit") as r:
            self.assertEqual(r.status, 403)
        code = self.config.new_code()
        for _ in range(5):
            self.assertEqual((await self.pair("MAUVAISCODE")).status, 403)
        self.assertEqual((await self.pair(code)).status, 403)  # bloqué après 5 essais
        code = self.config.new_code()
        self.assertEqual((await self.pair(code)).status, 200)
        self.assertEqual((await self.pair(code)).status, 403)  # usage unique
        code = self.config.new_code()
        self.config.code_until = 0
        self.assertEqual((await self.pair(code)).status, 403)  # expiré
        self.assertNotIn(self.pair_body["token"], self.config.file.read_text())

    async def test_revoke_closes_socket(self):
        ws = await self.http.ws_connect(self.base + "/ws", headers=self.auth)
        await ws.receive_json()
        digest = hashlib.sha256(self.pair_body["token"].encode()).hexdigest()
        self.config.revoke(digest)
        await asyncio.gather(self.server.disconnect(digest), ws.receive())
        self.assertTrue(ws.closed)
        self.assertEqual((await self.call("GET", "/api/status"))[0], 401)

    async def test_status_power_settings(self):
        code, s = await self.call("GET", "/api/status")
        self.assertEqual(code, 200)
        self.assertGreater(s["ram"]["total"], 0)
        self.assertEqual((await self.call("POST", "/api/power", json={"action": "shutdown", "delay": 60}))[0], 200)
        self.assertIn(("power", "shutdown", 60), demo.calls)
        self.assertEqual((await self.call("POST", "/api/power", json={"action": "format"}))[0], 400)
        await self.call("POST", "/api/set", json={"volume": 10, "brightness": 30, "keep_awake": True})
        _, s = await self.call("GET", "/api/status")
        self.assertEqual((s["volume"]["level"], s["brightness"], s["keep_awake"]), (10, 30, True))
        await self.call("POST", "/api/clipboard", json={"text": "é😀"})
        self.assertEqual((await self.call("GET", "/api/clipboard"))[1]["text"], "é😀")
        self.assertEqual((await self.call("POST", "/api/open", json={"url": "file:///x"}))[0], 400)
        self.assertEqual((await self.call("POST", "/api/kill", json={"pid": os.getpid()}))[0], 400)
        for p in ("apps", "windows", "processes"):
            self.assertTrue((await self.call("GET", "/api/" + p))[1]["items"])

    async def test_files(self):
        d = str(self.dir)
        data = os.urandom(700_000)
        for expected in ("a.bin", "a (1).bin"):
            _, r = await self.call("POST", "/api/upload", params={"dir": d, "name": "../../a.bin"}, data=data)
            self.assertEqual(r["name"], expected)
        async with self.http.get(self.base + "/api/file", params={"path": str(self.dir / "a.bin")},
                                 headers=self.auth) as r:
            self.assertEqual(await r.read(), data)
        _, r = await self.call("GET", "/api/files", params={"path": d})
        self.assertEqual([i["name"] for i in r["items"]], ["cfg", "a (1).bin", "a.bin"])
        self.assertEqual((await self.call("GET", "/api/files", params={"path": d + "/non"}))[0], 404)

    @unittest.skipUnless(os.name == "nt" or os.environ.get("DISPLAY"), "pas d'écran")
    async def test_screen_and_input(self):
        async with self.http.ws_connect(self.base + "/ws", headers=self.auth, max_msg_size=0) as ws:
            self.assertGreaterEqual((await ws.receive_json())["n"], 1)
            await ws.send_json({"t": "screen", "on": True, "w": 640, "q": 60})
            frame = await asyncio.wait_for(ws.receive_bytes(), 10)
            w, h, cx, cy, has = HEADER.unpack(frame[:HEADER.size])
            self.assertEqual(has, 1)
            img = Image.open(io.BytesIO(frame[HEADER.size:]))
            self.assertEqual(img.width, min(640, w))
            await ws.send_json({"t": "ack"})
            await ws.send_json({"t": "pos", "x": 0.5, "y": 0.5})
            await ws.send_json({"t": "move", "dx": 10, "dy": 0})
            await ws.send_json({"t": "inconnu"})
            await ws.send_json({"t": "btn", "b": "left", "a": "down"})
            await ws.send_json({"t": "text", "s": "é"})
            await asyncio.sleep(0.4)
            self.assertEqual(demo.state["cursor"], (w // 2 + 10, h // 2))
            self.assertIn(("text", "é"), demo.calls)
        await asyncio.sleep(0.3)
        self.assertIn(("button", "left", "up"), demo.calls)  # relâché à la déconnexion


if __name__ == "__main__":
    unittest.main()
