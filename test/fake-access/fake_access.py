"""Fake minecraft-access app for testing the plugin (standard library, plus bcrypt).

Implements the plugin API published by minecraft-access (its README, "Plugin API": base /api/plugin, Bearer token,
port 8081) with in-memory state, plus a few /test/... endpoints to drive the tests (approve, suspend, reserve, queue
commands, simulate the app being down, check a game link).

If the app's own minecraft_access/game.py sits next to this file, it is used for the password hashes, the
LibreLogin split and the link check, so the bench tests the plugin against the app's real code.

    MC_PLUGIN_TOKEN=... MC_LINK_KEY=... python3 -I fake_access.py [port]
"""
import base64
import hashlib
import hmac
import json
import os
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
try:
    import game                     # minecraft_access/game.py from the app repository
except ImportError:
    game = None
import bcrypt

TOKEN = os.environ["MC_PLUGIN_TOKEN"]
LINK_KEY = os.environ.get("MC_LINK_KEY", "")
LOCK = threading.Lock()
names = {}         # lowercase name -> dict as in GET /names
version = 0
commands = []      # {id, kind, args, created_at}
taken = {}         # id -> time handed out
results = {}       # id -> {result, message}
refused = []
status = {}
codes = {}          # Bedrock code -> token (POST /api/plugin/link-codes)
down_until = 0.0


def crack(name):
    b = bytearray(hashlib.md5(("OfflinePlayer:" + name).encode()).digest())
    b[6] = (b[6] & 0x0F) | 0x30
    b[8] = (b[8] & 0x3F) | 0x80
    h = b.hex()
    return f"{h[:8]}-{h[8:12]}-{h[12:16]}-{h[16:20]}-{h[20:]}"


def hash_pw(pw):
    if game:
        return game.hash_password(pw)
    return bcrypt.hashpw(pw.encode(), bcrypt.gensalt(rounds=10, prefix=b"2a")).decode()


def split(h):
    if game:
        return game.librelogin_fields(h)
    _, v, cost, rest = h.split("$")
    return {"algo": "BCrypt-" + v.upper(), "salt": rest[:22], "hash": f"{cost}${rest[22:]}"}


def touch(name, **fields):
    global version
    version += 1
    n = names.setdefault(name.lower(), {"name": name, "premium": False, "uuid": crack(name), "status": "reserved",
                                        "operator": False, "password": None})
    n.update(fields)
    n["active"] = n["status"] == "active"
    n["version"] = version


def view(n):
    hashed = n["password"] if n["active"] and not n["premium"] else None
    return {"name": n["name"], "premium": n["premium"], "uuid": n["uuid"], "status": n["status"],
            "active": n["active"], "operator": n["operator"] and n["active"], "password": hashed,
            "librelogin": split(hashed) if hashed else None, "version": n["version"]}


def read_link(token):
    if game:
        claims, err = game.read_link_token(LINK_KEY, token)
        return {"ok": claims is not None, "error": err, "name": claims and claims["name"],
                "premium": claims and claims["premium"], "checked_by": "minecraft_access/game.py"}
    parts = token.split(".")
    want = base64.urlsafe_b64encode(hmac.new(LINK_KEY.encode(), (parts[0] + "." + parts[1]).encode(),
                                             hashlib.sha256).digest()).rstrip(b"=").decode()
    return {"ok": hmac.compare_digest(want, parts[2]), "checked_by": "fake"}


class H(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.command, urlparse(self.path).path))

    def reply(self, code, body=None):
        data = b"" if body is None else json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return json.loads(self.rfile.read(n) or b"{}")

    def auth(self):
        if self.headers.get("Authorization") != "Bearer " + TOKEN:
            self.reply(404, {"error": 404})
            return False
        if time.time() < down_until and not urlparse(self.path).path.startswith("/test/"):
            self.reply(503, {"error": 503})
            return False
        return True

    def do_GET(self):
        if not self.auth():
            return
        u = urlparse(self.path)
        with LOCK:
            if u.path == "/api/plugin/names":
                after = int(parse_qs(u.query).get("after", ["0"])[0])
                rows = sorted((n for n in names.values() if n["version"] > after), key=lambda n: n["version"])[:1000]
                top = rows[-1]["version"] if rows else after
                return self.reply(200, {"version": top, "more": len(rows) == 1000, "names": [view(n) for n in rows]})
            if u.path == "/api/plugin/commands":
                now = time.time()
                out = []
                for c in commands:
                    if c["id"] in results:
                        continue
                    if c["id"] in taken and now - taken[c["id"]] < 120:
                        continue
                    taken[c["id"]] = now
                    out.append(c)
                return self.reply(200, {"commands": out[:50]})
            if u.path == "/test/dump":
                return self.reply(200, {"refused": refused, "status": status, "results": results, "version": version,
                                       "codes": sorted(codes)})
        self.reply(404, {"error": 404})

    def do_POST(self):
        global down_until
        if not self.auth():
            return
        u = urlparse(self.path)
        b = self.body()
        with LOCK:
            if u.path.startswith("/api/plugin/commands/"):
                cid = int(u.path.rsplit("/", 1)[1])
                if b.get("result") not in ("done", "failed") or cid not in taken:
                    return self.reply(400 if cid in taken else 404, {"error": 400})
                results[cid] = b
                return self.reply(200, {"ok": True})
            if u.path == "/api/plugin/status":
                status.clear()
                status.update(b)
                return self.reply(200, {"ok": True})
            if u.path == "/api/plugin/link-codes":
                if b.get("drop"):
                    codes.pop(b.get("code"), None)
                else:
                    codes[b.get("code")] = b.get("token")
                return self.reply(200, {"ok": True})
            if u.path == "/api/plugin/refused":
                refused.extend(b.get("attempts", []))
                return self.reply(200, {"ok": True, "saved": len(b.get("attempts", []))})
            if u.path == "/test/approve":   # {name, premium, password?} plain password: the app hashes it
                pw = hash_pw(b["password"]) if b.get("password") else names.get(b["name"].lower(), {}).get("password")
                touch(b["name"], status="active", premium=bool(b.get("premium")), password=pw)
                if b.get("lobby", True):
                    commands.append({"id": len(commands) + 1, "kind": "lobby", "args": {"name": b["name"]},
                                     "created_at": time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime())})
                return self.reply(200, {"version": version})
            if u.path == "/test/state":     # {name, status, operator?}
                fields = {"status": b["status"]}
                if "operator" in b:
                    fields["operator"] = b["operator"]
                touch(b["name"], **fields)
                return self.reply(200, {"version": version})
            if u.path == "/test/command":   # {kind, args}
                commands.append({"id": len(commands) + 1, "kind": b["kind"], "args": b.get("args", {}),
                                 "created_at": time.strftime("%Y-%m-%dT%H:%M:%S+00:00", time.gmtime())})
                return self.reply(200, {"id": len(commands)})
            if u.path == "/test/link":      # {token}
                return self.reply(200, read_link(b["token"]))
            if u.path == "/test/down":      # {seconds}
                down_until = time.time() + float(b.get("seconds", 30))
                return self.reply(200, {})
        self.reply(404, {"error": 404})


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8081
    ThreadingHTTPServer(("0.0.0.0", port), H).serve_forever()
