# minecraft-gate

A **Velocity 4.3.x** plugin that guards the ferraglia Minecraft worlds (`raoulrondinella.dev`, default port). It replaces
the YAWL whitelist and the old sync script.

The plugin never looks at the host name the client used: `raoulrondinella.dev`, `lobby.raoulrondinella.dev` or any
other name all get the same entrance (login or waiting room, then the lobby). Worlds are reached from inside, with
`/server`; Velocity has no forced hosts.

- On every join it asks the **minecraft-access** app what changed and decides from its local copy of the names:
  if the app is down, active players still get in; suspended names stay out.
- Anyone who is not active lands in the **`waiting`** room (PicoLimbo): no `/server`, no commands, no worlds, sent
  away after 5 minutes. In chat they get a signed, clickable link
  `https://minecraft.raoulrondinella.dev/c/<token>` (the site of `MC_GATE_SITE_URL`; on develop
  `minecraft-dev.raoulrondinella.dev`) to request access. The plugin writes nothing to the app: the
  request only exists once the player opens the link, signs in and confirms.
- Once the request is there (the name is `requested` in `GET /names`), the chat stops showing the link and says
  "Request sent, waiting for approval: stay here, you are moved in automatically". If the 5 minutes run out first,
  the disconnect screen says the request is waiting and to come back once it is approved (the site shows it under
  "My Minecraft accounts"; prod also sends an e-mail).
- When the request is approved (the app's `lobby` command arrives within ~3 seconds, the name sync within 10): a premium player still in the waiting room
  is moved to the lobby with "Approved, welcome!", an offline player gets "Approved! Type /login <the password you
  chose>".
- Offline passwords: the app sends the BCrypt hash of the password chosen on the site, the plugin writes it into
  LibreLogin through its API, inside the proxy. Never in clear text, never through rcon, never in the logs.
  `/register` stays disabled.
- Reserved names of the old crew: whoever joins with one lands in the waiting room like a new player, and the link
  is a **claim** ("This name is reserved for a ferraglia player: if it is yours, claim it with the link"). Nobody
  reaches a world with it until an approver accepts the claim; then the player gets in with the same name and the
  same offline (CRACKED) UUID, so inventory and builds are still there. Only the exact spelling of the reservation can
  claim it (the offline UUID depends on upper and lower case): another spelling is refused at the door with the
  right one.
- Proxy, world and player status to the app every 30 seconds, without waking anything up.
- Panel commands from the app's queue: lobby, kick, wake, sleep, backup now, admin messages (`say`: everyone, one
  world, the lobby or one player, shown as `[Admin]` in gold, always plain text) and console commands on a running world
  (`console`, through RCON; `stop`, `op`, `whitelist`, `save-off`... refused); operator on/off from the names.
- The panel's **console**: chat, joins, leaves and moves (Velocity events, only for players past the login: never
  the waiting room or the login limbo, never commands) and the container logs of the proxy and the worlds (read
  through the socket-proxy) go to the app every 2 seconds. The app masks the addresses before writing anything.
- **Waking up**: while a sleeping world wakes up for them, waiting players see a boss bar refreshed every second with
  the seconds so far and about how long it takes (median of the last measured wakes), then a chat line when the world
  is ready, did not wake up, or takes too long.
- Refused logins (denied joins, wrong passwords, bursts) go to the app for the panel. The logs carry no player names
  and no full addresses (IPv4 /24, IPv6 /48).

Player messages are in English, with an Italian translation picked from the client's locale. Screens shown before
the client sends its locale (a refused join) are in English only. The site named in the texts and the link is the
host of `MC_GATE_SITE_URL`.

## How a player gets in

```
client -- Velocity -- PreLogin (minecraft-gate, after Floodgate, before LibreLogin)
                        |  Bedrock (Floodgate's "force offline"): nothing here, the name is still the bare gamertag
                        |  burst from the same address?                 -> out, "Too many attempts"
                        |  GET /names?after=<last version> (or the local copy)
                        |  suspended, or reserved with another spelling -> out
                        |  offline name of the app (reserved offline, requested, active): offline LibreLogin
                        |    account now, before LibreLogin asks Mojang (the active ones with the app's hash)
                      LibreLogin: premium -> Mojang; offline -> "login" limbo and /login
                      Login (minecraft-gate)
                        |  active but wrong account type (premium/offline) -> out
                        |  not active: waiting seat per address and in total, links per hour per address -> else out
                        |  signed token (name, premium, CRACKED uuid, expires in 15 min)
                      ServerPreConnect (minecraft-gate, before AutoStopper)
                        |  waiting: any target becomes "waiting"; from inside -> denied
                        |  AutoStopper only looks at the server in the result: waiting room or none = nothing wakes
                      "waiting" room: link in chat every minute (once requested: "request sent, wait here"),
                        commands denied, out after 5 minutes (once requested: "waiting for approval, come back")
                      "lobby" command or name sync: approved -> lobby (premium) or /login (offline)
```

LibreLogin creates a row in its database for every new name that shows up. If a waiting player leaves without
being approved, the plugin deletes that row (only if it was created during that connection and has no password).

Offline names the app knows (reserved by the admin as offline, requested from an offline client, active offline) get
their offline LibreLogin row at PreLogin, before LibreLogin looks at the name, and keep it when the player leaves.
With `auto-register=true` LibreLogin asks Mojang about every name it has no row for: if a Mojang account has the same
name, it registers the name as premium and the offline player is asked for the original account and never reaches
the waiting room. With the row already there LibreLogin never asks. A row LibreLogin had made premium for such a name
becomes offline (the app decides the type); premium names are left to LibreLogin and Mojang.

### Bedrock (Geyser + Floodgate)

With Floodgate on the proxy (Geyser on UDP 19132, `auth-type: floodgate`, Floodgate's `username-prefix: "."`,
global linking off), Bedrock players arrive as `.Gamertag` (16 characters in all, spaces as `_`) with Floodgate's
UUID (upper 64 bits zero). For the gate they are premium names: Xbox proved who they are, LibreLogin lets them in
without a password and without a row of its own. The app must know them as premium (it treats every `.` name so).
At PreLogin a Bedrock join still has the bare gamertag, which can be the spelling of a Java name: the gate does
nothing for it there.

Bedrock players cannot click links: the waiting room shows a code of 8 characters without look-alikes (`K7M2-QX4P`)
to type on `<site>/code`, which opens the same page as the link. The app keeps it 10 minutes at most, once, and
drops it when the player leaves or gets in. Until the app has the code, the link is shown as text.

### ViaVersion (optional)

With [ViaVersion](https://github.com/ViaVersion/ViaVersion) on the proxy (ferraglia keeps its periodic pings off and
a fixed protocol list in its config), a world that answers a ping of the gate writes its real protocol into
ViaVersion's detected versions (`ProtocolDetectorService.setProtocolVersion`, the call ViaVersion makes after its own
pings; it comes before the config): while it wakes up (the wake pings), when awake (the status pings) and once more
right before a player connects to it (`ServerPreConnect`, after AutoStopper, 2 s timeout). Only worlds of
`MC_GATE_WORLDS`, never an answer from a Velocity, never a protocol ViaVersion does not know. A sleeping world is
never pinged. Log: `viaversion: <world> protocol <number>` when it changes. Without ViaVersion nothing happens
(optional dependency, its API reached by reflection: no compile dependency); if its API fails, the gate stops using
it with one warning and ViaVersion keeps its config.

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
   -allowGET=^(/v[0-9.]+)?/(_ping|containers/minecraft-(<worlds>|backup)/json|containers/minecraft-(proxy|<worlds>)/logs)$
   -allowPOST=^(/v[0-9.]+)?/containers/minecraft-(<worlds>|backup)/(start|stop)$
   ```

   The `logs` part is for the panel's console (read only); without it the console gets only chat, joins and leaves
   (one warning in the log).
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
| `MC_ACCESS_URL` | `http://minecraft_web:8081` | the app's plugin API, by name on the overlay network `minecraft` |
| `MC_GATE_APP_TIMEOUT_MS` | `2000` | longest wait for an app answer (then the local copy) |
| `MC_GATE_SYNC_SECONDS` | `10` | how often: name changes from the app, refused logins (also on every join) |
| `MC_GATE_COMMANDS_SECONDS` | `3` | how often: the panel command queue |
| `MC_GATE_WORLDS_SECONDS` | `30` | how often: proxy, world and player status |
| `MC_GATE_SITE_URL` | `https://minecraft.raoulrondinella.dev` | the minecraft-access site: shown in the texts (its host) and start of the link; develop: `https://minecraft-dev.raoulrondinella.dev` |
| `MC_GATE_LINK_BASE` | `${MC_GATE_SITE_URL}/c/` | start of the link, only to override it |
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
| `MC_GATE_LOGS_SECONDS` | `2` | how often: console lines to the app (container logs and events); `0` = no container logs |
| `MC_GATE_PROXY_CONTAINER` | `minecraft-proxy` | container of the proxy, for its log in the console |
| `MC_GATE_LOGIN_SERVER` | `login` | Velocity server of LibreLogin's limbo (no chat from there in the console) |

Files in the plugin folder (`plugins/minecraft-gate/`): `whitelist-cache.json` (names with status, premium flag,
the version whose password is already in LibreLogin and the operator flag already applied: never hashes) and `pending-ops.json` (operator changes
for sleeping worlds, applied when they wake up), `logs-cursor.json` (time of the last container log line sent, per
container) and `wake-times.json` (the last 5 wake durations per world, for the estimate).

## API contract (plugin -> minecraft-access)

The contract is published by minecraft-access: [its README, "Plugin API"](https://github.com/RR2000/minecraft-access#plugin-api-contract-for-minecraft-gate)
is authoritative. How the plugin uses it:

- Base `${MC_ACCESS_URL}/api/plugin` (default `http://minecraft_web:8081`, the stack service on the overlay network
  `minecraft`; port 8081 is never published). `Authorization: Bearer ${MC_PLUGIN_TOKEN}` on every call. Anything
  wrong answers `404`; any non-2xx or a timeout counts as "app down" (the local copy is used, retried next round).
- **`GET /names?after=<version>`**: every `MC_GATE_SYNC_SECONDS` and on every join (so the decision is fresh), pages
  until `more` is false. The plugin keeps the last `version`; names are never deleted.
  - `status`: `active` may play; `requested`, `rejected` and names never seen go to the waiting room with a new link
    (`requested`: the chat says "request sent, wait here" instead of the link, and so does the final disconnect);
    `reserved` (names of the old crew) goes to the waiting room too and its link is a claim, only with the exact
    spelling of the name; `suspended` is refused at the door (banned).
  - `premium` must match the connection: an active premium name needs Mojang (LibreLogin), an active offline name
    must not come from an original account with the same name.
  - `password` (raw `$2a$10$...`, active offline names only) is written into LibreLogin with its API when the name's
    `version` moves; our own split equals the app's `librelogin` field (tested).
  - `operator`: given or taken through RCON on the running worlds, on the others when they wake up.
  - A name that becomes `active` while its player is in the waiting room is promoted (premium: lobby; offline:
    "type /login"); one that stops being active while playing is disconnected.
- **`GET /commands`** every `MC_GATE_COMMANDS_SECONDS`, **`POST /commands/<id>`** with
  `{"result": "done"|"failed", "message": "..."}` (500 characters at most). Kinds: `lobby` (name approved: sync and
  promote), `kick` (`name`, `reason`), `wake`/`sleep` (`world`, container `minecraft-<world>` through the socket-proxy;
  before sleeping players go back to the lobby), `backup` (`world`: saved through RCON, then the `minecraft-backup`
  container runs), `say` (`target` `all`|`world`|`player`, `world` (a world or the lobby) or `name`, `text`: plain text, at most 256
  characters, `[Admin]` prefix; a player not online = failed), `console` (`world`, `command`: through RCON on a
  running world, the answer as message; refused words: stop, restart, reload, rl, op, deop, whitelist, save-off,
  save-on, ban-ip, pardon-ip). `say` and `console` older than 2 minutes are refused (failed, not run).
  A command handed out again (result not delivered) gets the stored result, it is not run twice.
- **`POST /status`** every `MC_GATE_WORLDS_SECONDS`: `{"proxy": {"version"}, "worlds": [{"name", "status", "version",
  "players"}], "online": [{"name", "world"}]}`. World `status`: `online` (answers the ping), `starting` (container
  running, no answer yet), `asleep` (container stopped: never pinged), `off` (no container or no answer). `world` of
  a player is `null` outside the worlds (waiting room, login, lobby).
- **`POST /refused`** on every round: `{"attempts": [{"name", "reason", "ip"}]}`, reasons `reserved_wrong_case`, `suspended`,
  `premium_name_offline`, `offline_name_premium`, `waiting_room_full`, `too_many_links`, `too_many_attempts`,
  `wrong_password`. The app turns the address into a keyed fingerprint at once and detects bursts itself; the plugin
  never logs it.

- **`POST /console`** every `MC_GATE_LOGS_SECONDS` when there is something: `{"lines": [{"source", "kind", "at",
  "name", "text", "level"}]}`, at most 500 lines. `source` = `proxy` or a Velocity server; `kind` `log` (container
  log line, `name` empty), `chat`, `join`, `leave`, `switch`. Kept in memory while the app does not answer (at most
  5000 lines, then a "lines lost" note).

- **`POST /link-codes`** for Bedrock players in the waiting room: `{"code", "token"}` (8 characters of
  `23456789ABCDEFGHJKMNPQRSTVWXYZ`, the token of their link) when they arrive, `{"code", "drop": true}` when they
  leave or get in.

### The game link (`/c/<token>`)

```
token   = "v1." + base64url(payload) + "." + base64url(HMAC-SHA256(MC_LINK_KEY, "v1." + base64url(payload)))
payload = {"n":"<name>","p":1|0,"u":"<CRACKED uuid>","e":<unix expiry>,"r":"<9 random bytes, base64url>"}
```

base64url without padding, compact JSON, key = UTF-8 bytes of `MC_LINK_KEY`. `p` = 1 when Mojang checked the
account; `u` = `UUID.nameUUIDFromBytes("OfflinePlayer:" + name)` (the UUID the worlds use, for premium names too);
`e` at most 15 minutes ahead; a new link at every join. Implementation: `LinkTokens.java`; the app's reference is
`make_link_token` in `minecraft_access/game.py`, and the bench checks our links with the app's `read_link_token`.

`test/fake-access/fake_access.py` implements this API in memory (plus test endpoints) and, when the app's `game.py`
sits next to it, uses the app's own hashing and link check.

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
