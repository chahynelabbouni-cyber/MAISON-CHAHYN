"""Réglages persistants, certificat TLS et téléphones autorisés."""
import datetime
import hashlib
import hmac
import json
import os
import secrets
import socket
import threading
import time
from pathlib import Path

ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"  # 32 signes, sans I/O/0/1
CODE_SECONDS = 300
MAX_TRIES = 5


def default_dir() -> Path:
    base = os.environ.get("LOCALAPPDATA") or str(Path.home() / ".local" / "share")
    return Path(base) / "ChahynPC"


def sign(code: str, text: str) -> str:
    return hmac.new(code.encode(), text.encode(), hashlib.sha256).hexdigest()


class Config:
    def __init__(self, folder: Path | None = None):
        self.dir = Path(folder or default_dir())
        self.dir.mkdir(parents=True, exist_ok=True)
        self.file = self.dir / "config.json"
        self.lock = threading.RLock()
        self.data = {}
        if self.file.exists():
            try:
                self.data = json.loads(self.file.read_text("utf-8"))
            except ValueError:
                self.file.replace(self.dir / "config.abime.json")
        self.data.setdefault("id", secrets.token_hex(8))
        self.data.setdefault("local_secret", secrets.token_hex(32))
        self.data.setdefault("devices", {})
        self.data.setdefault("keep_awake", False)
        self.save()
        self.cert, self.key = self.dir / "cert.pem", self.dir / "key.pem"
        self.fingerprint = self._certificate()
        self.code = None
        self.code_until = 0.0
        self.tries = 0

    def save(self):
        with self.lock:
            tmp = self.file.with_suffix(".tmp")
            tmp.write_text(json.dumps(self.data, ensure_ascii=False, indent=1), "utf-8")
            if os.name != "nt":
                tmp.chmod(0o600)
            tmp.replace(self.file)

    def _certificate(self) -> str:
        from cryptography import x509
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import ec
        from cryptography.x509.oid import NameOID

        if not (self.cert.exists() and self.key.exists()):
            key = ec.generate_private_key(ec.SECP256R1())
            name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Chahyn PC")])
            now = datetime.datetime.now(datetime.timezone.utc)
            cert = (
                x509.CertificateBuilder().subject_name(name).issuer_name(name)
                .public_key(key.public_key()).serial_number(x509.random_serial_number())
                .not_valid_before(now - datetime.timedelta(days=2))
                .not_valid_after(now + datetime.timedelta(days=7300))
                .sign(key, hashes.SHA256())
            )
            self.key.write_bytes(key.private_bytes(
                serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                serialization.NoEncryption()))
            if os.name != "nt":
                self.key.chmod(0o600)
            self.cert.write_bytes(cert.public_bytes(serialization.Encoding.PEM))
        cert = x509.load_pem_x509_certificate(self.cert.read_bytes())
        return cert.fingerprint(hashes.SHA256()).hex()

    # --- Appairage : le code ne circule jamais, seulement une preuve HMAC liée au certificat ---
    def new_code(self) -> str:
        with self.lock:
            self.code = "".join(secrets.choice(ALPHABET) for _ in range(10))
            self.code_until = time.monotonic() + CODE_SECONDS
            self.tries = 0
            return self.code

    def code_valid(self) -> bool:
        return bool(self.code) and time.monotonic() < self.code_until

    def pair(self, proof: str, device: str):
        """Renvoie (jeton, preuve du PC) ou None."""
        with self.lock:
            if not self.code_valid():
                return None
            good = sign(self.code, "phone|" + self.fingerprint)
            if not hmac.compare_digest(good.encode(), proof.encode()):
                self.tries += 1
                if self.tries >= MAX_TRIES:
                    self.code = None
                return None
            answer = sign(self.code, "pc|" + self.fingerprint)
            self.code = None
            token = secrets.token_urlsafe(32)
            self.data["devices"][hashlib.sha256(token.encode()).hexdigest()] = {
                "name": device[:60] or "Téléphone", "added": int(time.time())}
            self.save()
            return token, answer

    def device_for(self, token: str):
        digest = hashlib.sha256(token.encode()).hexdigest()
        return digest if digest in self.data["devices"] else None

    def revoke(self, digest: str):
        with self.lock:
            self.data["devices"].pop(digest, None)
            self.save()


def pc_name() -> str:
    return socket.gethostname()


def network():
    """(adresses IPv4 triées, adresse MAC principale)"""
    import psutil

    primary = None
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("192.0.2.1", 9))  # aucun paquet envoyé : lit juste la route
            primary = s.getsockname()[0]
    except OSError:
        pass
    stats = psutil.net_if_stats()
    found, mac = [], ""
    for name, addrs in psutil.net_if_addrs().items():
        if name in stats and not stats[name].isup:
            continue
        link = next((a.address for a in addrs if a.family == psutil.AF_LINK), "")
        for a in addrs:
            if a.family != socket.AF_INET or a.address.startswith(("127.", "169.254.")):
                continue
            virtual = any(w in name.lower() for w in ("vethernet", "virtualbox", "vmware", "docker"))
            rank = 0 if a.address == primary else 3 if virtual else 1
            found.append((rank, a.address))
            if a.address == primary:
                mac = link.replace("-", ":")
    return [ip for _, ip in sorted(found)], mac
