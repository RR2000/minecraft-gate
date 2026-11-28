# minecraft-gate

A **Velocity 4.3.x** plugin that guards the ferraglia Minecraft worlds (`lobby.raoulrondinella.dev`). It replaces
the YAWL whitelist and the old sync script.

- On every join it asks the **minecraft-access** app whether the name is active. It keeps a local copy of the list:
  if the app is down, active players still get in; banned and reserved names stay out.
- Anyone who is not active lands in the **`waiting`** room (PicoLimbo): no `/server`, no commands, no worlds, sent
  away after 5 minutes. In chat they get a signed, clickable link
  `https://minecraft.raoulrondinella.dev/c/<token>` to request access. The plugin writes nothing to the app: the
  request only exists once someone opens the link.
- When the request is approved (the plugin notices within ~5 seconds): a premium player still in the waiting room
  is moved to the lobby with "Approved, welcome!", an offline player gets "Approved! Type /login <the password you
  chose>".
- Offline passwords: the app sends the BCrypt hash of the password chosen on the site, the plugin writes it into
  LibreLogin through its API, inside the proxy. Never in clear text, never through rcon, never in the logs.
  `/register` stays disabled.
- Reserved names of the old crew: nobody joins with them until they are active (premium names are protected by
  Mojang anyway, through LibreLogin).
- World status to the app every 30 seconds, without waking anything up.
- Panel commands from the app's queue: wake, sleep, kick, ban, backup now, operator on/off.
- Denied attempts, wrong passwords and bursts go to the app for the panel. The logs carry no player names and no
  full addresses (IPv4 /24, IPv6 /48).

Player messages are in English, with an Italian translation picked from the client's locale (chat). Disconnect
screens shown before the client sends its locale carry both.

## How a player gets in

```
client -- Velocity -- PreLogin (minecraft-gate, before everyone else)
                        |  burst from the same address?                 -> out, "Too many attempts"
                        |  GET /players/{name} (or the local copy)
                        |  banned / reserved                            -> out
                        |  active offline: LibreLogin account with the app's hash (before LibreLogin sees the name)
                      LibreLogin: premium -> Mojang; offline -> "login" limbo and /login
                      Login (minecraft-gate)
                        |  active but wrong account type (premium/offline) -> out
                        |  not active: waiting seat per address and in total, links per hour per address -> else out
                        |  signed token (name, premium, uuid, Mojang uuid, expires in 15 min)
                      ServerPreConnect (minecraft-gate, before AutoStopper)
                        |  waiting: any target becomes "waiting"; from inside -> denied
                        |  AutoStopper only looks at the server in the result: waiting room or none = nothing wakes
                      "waiting" room: link in chat every minute, commands denied, out after 5 minutes
                      sync every 5 s: approved -> lobby (premium) or /login (offline)
```

LibreLogin creates a row in its database for every new name that shows up. If a waiting player leaves without
being approved, the plugin deletes that row (only if it was created during that connection and has no password).

## Installation

Download the jar from a release (fixed version, with its SHA256), e.g. in the `PLUGINS` variable of
`itzg/mc-proxy` instead of YAWL:

```
https://github.com/RR2000/minecraft-gate/releases/download/v1.0.0/minecraft-gate-1.0.0.jar
```

LibreLogin is required (hard dependency: Velocity loads it first). AutoStopper stays as it is.

1. **velocity.toml**: one more server, `waiting = "minecraft-waiting:25565"` (PicoLimbo, not in `try`).
2. **PicoLimbo `waiting`**: like `login`, with a welcome text and a "waiting for approval" boss bar.
3. **LibreLogin** (`config.conf`, `messages.conf`):
   - `limbo=[login]` stays as it is (the plugin handles the waiting room);
   - `seconds-to-authorize=600`: a player approved while waiting has time to `/login`;
   - `prompt-register`, `title-register`, `sub-title-register`: LibreLogin repeats them every 10 seconds to players
     without an account (the waiting ones): a neutral text, e.g. "Waiting for approval: open the link in the chat.
     Once approved type /login <password>";
   - `info-premium-logged-in`: neutral ("Original account verified."), a waiting premium player sees it too.
4. **socket-proxy** (`wollomatic/socket-proxy`, reachable only from `minecraft-proxy`): what AutoStopper needs, plus
   the backup container. Only inspect, start and stop of containers named `minecraft-*`:

   ```
   -allowGET=^(/v[0-9.]+)?/(_ping|containers/minecraft-(<worlds>|backup)/json)$
   -allowPOST=^(/v[0-9.]+)?/containers/minecraft-(<worlds>|backup)/(start|stop)$
   ```
5. **Worlds**: RCON on, with the same password for all of them (`RCON_PASSWORD` of `itzg/minecraft-server`), used
   only for operator changes and for saving before a backup.
6. **Backup now**: a `minecraft-backup` container, created and stopped, that runs the backup and exits; the plugin
   starts it, waits for it to exit and reports the exit code. Running worlds are saved first (`save-off`,
   `save-all flush`) and restored afterwards (`save-on`), so the backup script can copy them while running.
7. **Environment variables** of the proxy container (below). The app is reached by name on the internal `minecraft`
   network.

## Configuration

Everything comes from environment variables (in ferraglia: `ci.env`, with the secrets from OpenBao
`kv/ferraglia/minecraft/{develop,prod}`). Secrets can also be given as `NAME_FILE` (path of a file, for Docker
secrets). If `MC_PLUGIN_TOKEN` or `MC_LINK_KEY` is missing, or the waiting server does not exist, **joining stays
closed for everyone**.

| variable | default | what |
|---|---|---|
| `MC_PLUGIN_TOKEN` | - | token for minecraft-access (secret) |
| `MC_LINK_KEY` | - | HMAC key of the links, at least 32 characters, same value in the app (secret) |
| `MC_RCON_PASSWORD` | - | RCON of the worlds, for operator changes and backups (secret, optional) |
| `MC_ACCESS_URL` | `http://minecraft-access:8080` | the app, by name on the internal network |
| `MC_GATE_APP_TIMEOUT_MS` | `2000` | longest wait for an app answer (then the local copy) |
| `MC_GATE_SYNC_SECONDS` | `5` | how often: changes from the app, command queue, events |
| `MC_GATE_WORLDS_SECONDS` | `30` | how often: world status |
| `MC_GATE_LINK_BASE` | `https://minecraft.raoulrondinella.dev/c/` | start of the link |
| `MC_GATE_LINK_MINUTES` | `15` | link validity |
| `MC_GATE_WAIT_SERVER` | `waiting` | Velocity server of the waiting room |
| `MC_GATE_LOBBY_SERVER` | `lobby` | where an approved premium player goes |
| `MC_GATE_WAIT_MINUTES` | `5` | how long a player can stay in the waiting room |
| `MC_GATE_WAIT_PER_IP` | `2` | concurrent waiting players per address (IPv6: per /64) |
| `MC_GATE_WAIT_TOTAL` | `10` | concurrent waiting players in total |
| `MC_GATE_LINKS_PER_IP_HOUR` | `5` | links per hour per address |
| `MC_GATE_BURST_ATTEMPTS` | `10` | joins above which it is a burst (Velocity already allows one every 3 s)... |
| `MC_GATE_BURST_WINDOW_SECONDS` | `60` | ...within this window |
| `MC_GATE_BURST_BLOCK_MINUTES` | `10` | how long the address is blocked after a burst |
| `MC_GATE_WORLDS` | `sbambapuncs,val-di-susa,beirut,vecchia-lobby,raoul-server,small-pps` | Velocity servers that are worlds |
| `MC_GATE_DOCKER_ENDPOINT` | `tcp://minecraft-docker:2375` | socket-proxy; empty = no Docker |
| `MC_GATE_CONTAINER_PREFIX` | `minecraft-` | container = prefix + world; other names are refused |
| `MC_GATE_BACKUP_CONTAINER` | `minecraft-backup` | backup container |
| `MC_GATE_BACKUP_TIMEOUT_MINUTES` | `60` | longest wait for the backup |
| `MC_GATE_RCON_PORT` | `25575` | RCON port of the worlds |

Files in the plugin folder (`plugins/minecraft-gate/`): `whitelist-cache.json` (active, banned and reserved names,
with the password version already written to LibreLogin: never hashes) and `pending-ops.json` (operator changes
for sleeping worlds, applied when they wake up).

## API contract (plugin -> minecraft-access)

- Base: `${MC_ACCESS_URL}/api/gate/v1`, internal network only (swag does not expose it).
- Authentication: `Authorization: Bearer ${MC_PLUGIN_TOKEN}` on every call; without it = `401`.
- UTF-8 JSON. `2xx` = ok; any other status or a timeout = app unavailable (the plugin uses the local copy and
  retries on the next round). Unknown fields are ignored on both sides.
- Names: as in Minecraft (`[A-Za-z0-9_]{3,16}`), compared case-insensitively, but the app always returns the name
  with the right case (LibreLogin refuses joins whose case differs from the registered one).

### States

| `state` | meaning | what the plugin does |
|---|---|---|
| `active` | may join; `kind` = `premium` or `offline` | in (premium: Mojang; offline: `/login`) |
| `pending` | there is an open request, not approved yet | waiting room |
| `unknown` | never seen, or request rejected/expired | waiting room, new link |
| `reserved` | old crew name not claimed yet | out, "claim it on the site" |
| `banned` | banned | out |

### `GET /players/{name}` - on every join

```json
{"name": "Pippo_99", "state": "active", "kind": "offline",
 "password": {"hash": "$2b$12$abcdefghijklmnopqrstuuJ0123456789abcdefghijklmnopqrstu", "version": 3}}
```

- `kind` and `password` only for `active`; `password` only for offline players (BCrypt hash `$2a$`, `$2b$` or `$2y$`,
  cost 10-14, password of at least 8 characters as LibreLogin wants). `version` grows by 1 with every new password:
  the plugin rewrites LibreLogin only when `version` is higher than the last one it applied.
- Never seen name: `200` with `{"name": "...", "state": "unknown"}` (not `404`).
- Read only: this call must not create anything in the database.

### `GET /sync?since={cursor}` - every 5 seconds

```json
{"cursor": "1842", "full": false,
 "players": [{"name": "Pippo_99", "state": "active", "kind": "offline", "password": {"hash": "$2b$...", "version": 1}},
             {"name": "Steve", "state": "banned"}],
 "reserved": ["DottTuono", "Rugger"]}
```

- `cursor`: opaque string from the app (e.g. a revision counter); the plugin sends it back in `since`.
- Without `since`, or with a `since` the app does not recognise: `full: true` and `players` holds **all** `active`
  and `banned` names (anyone missing is not active). With `full: false`: only names changed after `since`, with their
  new state (also `unknown`/`pending` for names that are no longer active).
- `reserved`: always the whole list of reserved names that are not active yet.
- A name becoming `active` while the player is in the waiting room = approval: the plugin moves them (premium) or
  tells them to `/login` (offline). A name going from `active` to anything else while playing: disconnected.

### `GET /commands` and `POST /commands/{id}` - panel commands

```json
{"commands": [
  {"id": "c-17", "action": "wake",   "target": "sbambapuncs"},
  {"id": "c-18", "action": "sleep",  "target": "sbambapuncs"},
  {"id": "c-19", "action": "kick",   "target": "Pippo_99", "args": {"reason": "optional"}},
  {"id": "c-20", "action": "ban",    "target": "Pippo_99"},
  {"id": "c-21", "action": "backup", "target": "*"},
  {"id": "c-22", "action": "op",     "target": "RaoulName", "args": {"value": true, "world": "optional"}}
]}
```

- The queue returns commands without a result; the plugin runs each one only once (it remembers the ids) and sends
  the result: `POST /commands/{id}` with `{"ok": true, "message": "sbambapuncs started"}`; after that the app no
  longer returns it. Old commands without a result: the app expires them.
- `wake`/`sleep`: only worlds in `MC_GATE_WORLDS`, container `minecraft-<world>` (start/stop through the
  socket-proxy; before sleeping, whoever is inside goes back to the lobby).
- `kick`: disconnects if connected (`ok: false` if not).
- `ban`: the app has already marked the name `banned` (it also arrives with the sync); the plugin disconnects it
  right away and marks it banned in the local copy.
- `backup`: `target` = a world or `*`; see Installation, step 6.
- `op`: `args.value` required; through RCON on running worlds, the others when they wake up. Raoul's name only.

### `POST /worlds` - every 30 seconds

```json
{"at": "2026-11-28T18:00:00Z", "worlds": [
  {"name": "waiting", "world": false, "players": 1, "state": "online", "version": "1.21.11"},
  {"name": "sbambapuncs", "world": true, "players": 0, "state": "sleeping"}]}
```

`state`: `online` (answers the ping), `starting` (container running, not ready yet), `sleeping` (container stopped),
`absent` (no such container), `offline` (no answer). Sleeping worlds are never pinged: only their container is
inspected.

### `POST /events` - security events, on every round when there are any

```json
{"events": [
  {"at": "2026-11-28T18:00:00Z", "type": "denied", "reason": "reserved", "name": "DottTuono", "net": "203.0.113.0/24"},
  {"at": "2026-11-28T18:00:05Z", "type": "burst", "net": "198.51.100.0/24"},
  {"at": "2026-11-28T18:01:00Z", "type": "wrong_password", "name": "Pippo_99", "net": "203.0.113.0/24"}]}
```

`type`: `denied` (with `reason`: `reserved`, `banned`, `kind_mismatch`, `wait_limit`, `link_limit`,
`premium_conflict`), `burst`, `wrong_password`. `net` is always reduced. At most 100 per call; while the app is down
the plugin keeps 500 in memory.

### The link token (`/c/<token>`)

```
token   = base64url(payload) "." base64url(HMAC-SHA256(MC_LINK_KEY, base64url(payload)))   (no "=" padding)
payload = {"v":1,"name":"Pippo_99","premium":false,"uuid":"<uuid in the worlds>","premium_uuid":"<Mojang uuid, premium only>",
           "exp":1795000000,"nonce":"<12 characters>"}
```

- Key: the UTF-8 bytes of `MC_LINK_KEY`; the signature is computed over the ASCII characters of the first part, as is.
- The app checks the signature (constant-time comparison), `v == 1` and `exp` (Unix seconds) in the future; only then
  does it create the request. `premium: true` means Mojang verified the account (the name is theirs): `premium_uuid` is
  the account UUID. `uuid` is the one used in the worlds (offline, derived from the name:
  `UUID.nameUUIDFromBytes("OfflinePlayer:" + name)`, for premium players too).
- The same link can be opened several times before it expires: the app should keep one request per name.
- Reference implementation: `LinkTokens.java` (and `LinkTokensTest.referenceComputationForTheApp`).

The fake app in `test/fake-access/fake_access.py` implements this whole contract (plus a few test endpoints).

## Development

```
./gradlew test jar          # needs a JDK 25 (the Velocity 4.3 API is built for Java 25); Gradle itself runs on 21
```

Unit tests: token signing and verification, BCrypt hash conversion verified with the same library LibreLogin uses,
local whitelist copy, limits, configuration, HTTP contract against a fake server.

End-to-end test without a real client: `tools/mcping.py --join` in ferraglia (minimal offline client, protocol
1.20.1) against a test Velocity with the fake app. See [docs/testing.md](docs/testing.md).

## Release

A `vX.Y.Z` tag on `main`: Actions build `minecraft-gate-X.Y.Z.jar` and publish it in the release with its SHA256.
Release notes come from `CHANGELOG.md`.
