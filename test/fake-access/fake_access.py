"""App minecraft-access finta, per le prove del plugin (solo libreria standard, piu' bcrypt se c'e').

Implementa il contratto del README (base /api/gate/v1, token Bearer) con lo stato in memoria, e qualche endpoint
/test/... per pilotare le prove (approvare, bannare, riservare, mettere comandi in coda, simulare l'app giu').
E' anche un riferimento eseguibile del contratto per chi scrive l'app vera.

    MC_PLUGIN_TOKEN=... python3 -I fake_access.py [porta]
"""
import json
import os
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlparse

try:
    import bcrypt
except ImportError:  # senza bcrypt si possono usare solo hash gia' fatti
    bcrypt = None

TOKEN = os.environ["MC_PLUGIN_TOKEN"]
LOCK = threading.Lock()
players = {}       # nome minuscolo -> {name, state, kind, password: {hash, version} | None, rev}
reserved = set()   # nomi minuscoli
commands = []      # {id, action, target, args}
results = {}       # id -> {ok, message}
events = []
worlds = {}
rev = 0
down_until = 0.0


def bump(name, **fields):
    global rev
    rev += 1
    p = players.setdefault(name.lower(), {"name": name, "state": "unknown", "kind": None, "password": None})
    p.update(fields)
    p["name"] = name
    p["rev"] = rev


def view(p):
    out = {"name": p["name"], "state": p["state"]}
    if p["state"] == "active":
        out["kind"] = p["kind"]
        if p["kind"] == "offline" and p["password"]:
            out["password"] = p["password"]
    return out


class H(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.command, urlparse(self.path).path.split("/players/")[0]))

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
            self.reply(401, {"error": "token"})
            return False
        if time.time() < down_until and not urlparse(self.path).path.startswith("/test/"):
            self.reply(503, {"error": "giu'"})
            return False
        return True

    def do_GET(self):
        if not self.auth():
            return
        u = urlparse(self.path)
        with LOCK:
            if u.path.startswith("/api/gate/v1/players/"):
                name = unquote(u.path.rsplit("/", 1)[1])
                p = players.get(name.lower())
                if p and p["state"] != "unknown":
                    return self.reply(200, view(p))
                state = "reserved" if name.lower() in reserved else "unknown"
                return self.reply(200, {"name": name, "state": state})
            if u.path == "/api/gate/v1/sync":
                since = parse_qs(u.query).get("since", [None])[0]
                full = since is None or not since.isdigit() or int(since) > rev
                s = 0 if full else int(since)
                ps = [view(p) for p in players.values() if p["rev"] > s and (not full or p["state"] in ("active", "banned"))]
                return self.reply(200, {"cursor": str(rev), "full": full, "players": ps,
                                        "reserved": sorted(reserved - {k for k, p in players.items() if p["state"] == "active"})})
            if u.path == "/api/gate/v1/commands":
                return self.reply(200, {"commands": [c for c in commands if c["id"] not in results]})
            if u.path == "/test/dump":
                return self.reply(200, {"events": events, "worlds": worlds, "results": results, "rev": rev})
        self.reply(404, {"error": "?"})

    def do_POST(self):
        global down_until
        if not self.auth():
            return
        u = urlparse(self.path)
        b = self.body()
        with LOCK:
            if u.path.startswith("/api/gate/v1/commands/"):
                results[unquote(u.path.rsplit("/", 1)[1])] = b
                return self.reply(204)
            if u.path == "/api/gate/v1/worlds":
                worlds.clear()
                worlds.update(b)
                return self.reply(204)
            if u.path == "/api/gate/v1/events":
                events.extend(b.get("events", []))
                return self.reply(204)
            if u.path == "/test/approve":   # {name, kind, password?} password in chiaro: la hasha l'app
                pw = None
                if b.get("password"):
                    old = players.get(b["name"].lower(), {}).get("password") or {"version": 0}
                    h = bcrypt.hashpw(b["password"].encode(), bcrypt.gensalt(10)).decode()
                    pw = {"hash": h, "version": old["version"] + 1}
                bump(b["name"], state="active", kind=b["kind"], password=pw)
                return self.reply(200, {"rev": rev})
            if u.path == "/test/state":     # {name, state}
                bump(b["name"], state=b["state"])
                return self.reply(200, {"rev": rev})
            if u.path == "/test/reserve":   # {name}
                reserved.add(b["name"].lower())
                return self.reply(200, {"rev": rev})
            if u.path == "/test/command":   # {id, action, target, args}
                commands.append(b)
                return self.reply(200, {})
            if u.path == "/test/down":      # {seconds}
                down_until = time.time() + float(b.get("seconds", 30))
                return self.reply(200, {})
        self.reply(404, {"error": "?"})


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8080
    ThreadingHTTPServer(("0.0.0.0", port), H).serve_forever()
