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
  world, the lobby or one player, shown as `[Admin]` in gold, always plain text), console commands on a running world
  (`console`, through RCON; `stop`, `op`, `whitelist`, `save-off`... refused) and restarts for new world settings
  (`settings_restart`, below "Restart for new settings"); operator on/off from the names.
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

### Bedrock and Java as one player

The owner of a Bedrock name and of a Java name (premium or offline, both active) can link them on the site. A linked
Bedrock join then plays **as the Java name**: same name, same CRACKED UUID (the one the worlds use for every name),
so the same inventory, position, XP and operator. The `.Gamertag` playerdata stays where it is and is used again if
the names are separated.

- **Only the app decides.** Floodgate's own linking stays off (`player-link: enabled: false`, no `/linkaccount`). For
  each Bedrock join, the gate's handler inside Floodgate's handshake (Floodgate 2.x `HandshakeHandler` API) reads the
  local copy: the `.Gamertag` must be active, linked, the join must come from the Xbox account the app has for the
  name (`bedrock_id`, the first one the gate reported online), and the linked UUID must be the CRACKED one of the
  linked name. Anything else: no link, the player is `.Gamertag` as before. A link that came with the Geyser data is
  replaced. The handler never calls the app.
- **No password from Bedrock, never skipped from Java.** LibreLogin lets in, without a password, any UUID Floodgate
  counts as its own, and Floodgate counts the Java UUID of a linked player while it is online and for 20 seconds
  after it leaves. So at Login the gate refuses a Java join (not through Floodgate) whose UUID Floodgate counts:
  "This player is in from Bedrock right now". The Java side of an offline name keeps its LibreLogin password; with
  `kick-existing-players = false` a second connection of the same player is refused anyway.
- **At Login** a linked join is checked again (the link may have changed since the handshake): the Java name must be
  active (suspended: banned). A `.Gamertag` join whose name the app ties to another Xbox account is refused (the
  gamertag was given up and taken by someone else); one that came in unlinked while the app now has the link is told
  to join again.
- **Changes while playing**: linking, separating, another Java name or another Xbox account disconnect whoever plays
  from that Bedrock name ("join again"); a suspended name is banned as before.
- **Skin**: a linked Bedrock player has the default skin (Floodgate looks up Mojang skins by UUID, and the CRACKED UUID
  has none).
- **Floodgate version**: the `HandshakeHandler` API is deprecated and gone in Floodgate 3; the gate needs Floodgate
  2.x (tested with 2.2.5 b141). Without Floodgate (or with an API it cannot use) nothing is ever linked.

### The world menu (`/worlds`)

Nobody types a world's name. `/worlds` opens the menu, and it opens by itself two seconds after a player who may play
reaches the lobby (`MC_GATE_LOBBY_SERVER`):

- **Java**: a clickable line per world in the chat; a click runs `/worlds <name>`, which joins that world (also typed,
  with tab completion).
- **Bedrock**: a Floodgate form (Cumulus `SimpleForm`) with one button per world; without Floodgate, or if the form
  cannot be sent, the chat lines.
- Order: the player's **last world** first, then the worlds of `MC_GATE_WORLDS` in their order. The last world is
  kept by the name the gate sees (a linked Bedrock player: the Java name, so Bedrock and Java share it), in
  `last-worlds.json` of the plugin folder, written when a player reaches a world.
- A sleeping world (state from the last round of `/status`) says it will be woken; joining it is the same connection
  as `/server`, so AutoStopper wakes it and the progress bar shows.

### A game on another version than a world

Worlds move to a new Minecraft by themselves (ferraglia, "Minecraft versions"), and ViaVersion on the proxy translates
newer clients but never older ones. A friend who ends up on the wrong version is told what to do, in their language
(Italian for an Italian client, English otherwise):

- **A world refuses the client** (Paper's "Outdated client! Please use X" / "Outdated server! I'm still on X", or the
  vanilla keys `multiplayer.disconnect.outdated_client`, `outdated_server`, `incompatible`): instead of the bare kick,
  a guide. An older game: update it (latest release in the launcher). A newer game: in the launcher,
  Installations > New installation, the world's version, until the server catches up. Coming from the lobby the player
  stays there and reads it in the chat; without a server the player goes to the lobby (`MC_GATE_LOBBY_SERVER`) with it;
  refused by the lobby itself, it is the disconnect screen. Other kicks are left alone.
- **A client newer than the proxy and ViaVersion** cannot join at all: Velocity refuses it in the handshake, before
  any plugin, with the client's own "Incompatible client" text. The server list helps first: for such a client the
  version reads `Minecraft X` (the newest version the proxy speaks, the worlds' version) and the description
  `Your game is too new / Gioco troppo nuovo` - `Launcher: pick / scegli Minecraft X`, both languages, since a ping
  carries no language.

### Which Minecraft the worlds run (`/version`)

Paper's own `/version` checks only Paper's stable channel: on 20/12/2026 it told players "You are running the latest
version" on 26.3 while Minecraft 26.4.1 was out (Paper had it only as an alpha). Friends keep their game on the
worlds' version on purpose and want to know which version to use and when to switch. The proxy tells them, in their
language:

- **`/version`** (also `/ver`, `/about`, `/icanhasbukkit`, with or without `bukkit:`) **without arguments**, in a world
  or in the lobby, is answered by the gate and never reaches Paper. In a world: the version it runs (its server list
  ping, the configured one if the ping does not answer in 2 s) and Paper's channel for it; then "That is the newest
  Minecraft release", or that Minecraft X is out, what Paper has of it (nothing, an alpha/beta, a stable build), when
  the worlds move (as soon as Paper marks it stable; soon, when nobody is playing, if Paper already has it stable; at
  Paper's first build while ViaVersion does not accept the new game: ferraglia's `paper-update`) and, for Java players,
  "Play with Minecraft <worlds' version> until then: the lobby tells you when the worlds move". A pinned world
  (skyblock) says why it stays. In the lobby: the version of the worlds, the pinned ones that differ, the same lines.
  `/version <plugin>` and `/paper version` still go to Paper. Waiting room and login: not touched.
- **Arriving in the lobby**, one line after the world menu, at most once a day per player and again at once when the
  state changes: while the worlds are behind the newest release, what is out, when the worlds move and which version
  to play with until then; once they moved, to a Java game older than the worlds (as the proxy sees it), "The worlds
  are now on Minecraft X and your game is on Y: update it to X to play". Nothing when there is nothing to tell.
- Never "you can already join with the new version": ViaVersion lists 26.4 and 26.4.1, but on 19/12/2026 a friend's
  26.4 client was disconnected a few seconds after reaching the lobby, five times, and the cause is not known. For the
  same reason these texts have no clickable parts (the world menu, which does, arrived that same day).

The data is the JSON that ferraglia's `tools/minecraft_versions.py` writes every hour (and at every deploy of the
game) for the Versions page of minecraft-access, mounted read only in the proxy (`MC_GATE_VERSIONS_FILE`): Mojang's
newest release, Paper's channels, whether ViaVersion accepts the release, and per world its configured version, its
channel (`latest-stable` or `pinned`) and the reason of a pin in English and Italian for the players
(`players.en`, `players.it`). Read again only when it changes. **No file, or not readable**: the command goes to Paper as
before (one warning in the log). **Older than 6 hours, or without Mojang's release** (Mojang did not answer at the
last run): the world's version only and "I cannot check for a newer Minecraft right now", never a claim either way.

### Restarts and deploys

When the proxy stops, every player gets a disconnect screen that says why, in their language, instead of Velocity's
"Proxy shutting down": the gate does it on `ProxyPreShutdownEvent`, which Velocity fires after it stops accepting
joins and before it disconnects everybody itself (`ProxyShutdownEvent` comes only after that, too late).

- After a restart notice (below, within the last 10 minutes): "Update in progress - the server is back in about a
  minute. Your world is saved, just join again."
- Any other stop (a reboot of the host, a restart by hand): "The server is restarting - it is back in a few minutes".

A deploy that is about to restart the proxy warns the players first (ferraglia, `compose/minecraft-game/deploy.sh`):

1. it writes the file `update-notice` in the plugin folder (`plugins/minecraft-gate/`), one line with the seconds of
   the countdown (clamped to 5-120);
2. the gate looks for it every second and removes it (a deploy that still finds it after a few seconds knows no gate
   took it). A request older than 30 seconds (written while the proxy was down) is ignored;
3. with nobody on the proxy it answers at once; otherwise every player (lobby, waiting room, worlds) gets a boss bar
   counting down every second (yellow, red for the last 10 s), a chat line with the reason at the start, at 30 and at
   10 seconds (and once to who joins meanwhile), a title at the start and the big number for the last 5 seconds. It
   ends early when the last player leaves;
4. the answer is the file `update-notice.done`, `players=<n>` (players online when the request came), written at the
   end of the countdown: the deploy saves the worlds and restarts the proxy. The bar then says "restarting now" until
   the proxy goes down (at most 60 s, for a deploy that failed afterwards).

This part does not depend on the configuration: it works even when joining is closed.

### Restart for new settings (holds)

The owners of a world change its settings on minecraft-access's Settings page and choose "restart now" or "at the
next restart"; ferraglia's settings agent on the host applies them (its README, "World settings"). The gate is the
courier and the door, through files in its folder (`plugins/minecraft-gate/settings/`), so host and proxy need no
network between them:

- **Request**: the panel command `settings_restart` (`{"world", "mode": "now"|"next", "restart": <id>}`) writes
  `settings/requests/<world>.json`, one compact line `{"world":"tbilisi","mode":"now","restart":5,"at":"<UTC
  instant>"}`, atomically; a newer request for the same world replaces it. The host takes it and removes it when done.
- **Hold**: `settings/holds/<world>` (one line, the time it was written). A world is on hold while the file exists and
  was modified less than **15 minutes** ago: the host touches it to extend while it works. Written by the gate for
  `now` (at once, with the request) and by the host for `next` (when the world sleeps, while it applies); removed by
  the host once the new settings are in place. A file older than 15 minutes (a host that never answered) is removed
  here, with a warning in the log.
- **While on hold**: the players of the world are sent to the lobby with "This world is restarting to apply new
  settings: it is back in a few minutes" (Italian: "Questo mondo si sta riavviando per applicare le nuove
  impostazioni: torna tra qualche minuto"); without a lobby, the same text as disconnect screen. A join to the world
  (`/worlds`, `/server`) is refused with the same text in `ServerPreConnect`, after the gate's own check and before
  AutoStopper, so the world is never woken with the old settings; a first connection aimed at it goes to the lobby.
  The file is checked at every join, so a hold written by the host counts at once; every second the folder is scanned
  for holds that appeared (their players moved out) or went away. Log lines: `world <w> on hold (new settings)` and
  `world <w> released`. The world menu shows the world as "restarting: new settings".
- The answer to the panel: `on hold, N players moved to the lobby; handed to the host` (`now`) or `handed to the host
  (at the next restart)` (`next`). How the settings got in (or why not) the host tells the app itself.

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
| `MC_GATE_VERSIONS_FILE` | `/versions/versions.json` | the versions JSON of ferraglia (`/version`, above), read only; empty or missing = `/version` stays Paper's |

Files in the plugin folder (`plugins/minecraft-gate/`): `whitelist-cache.json` (names with status, premium flag,
the version whose password is already in LibreLogin and the operator flag already applied: never hashes) and `pending-ops.json` (operator changes
for sleeping worlds, applied when they wake up), `logs-cursor.json` (time of the last container log line sent, per
container), `wake-times.json` (the last 5 wake durations per world, for the estimate), `last-worlds.json` (the world
menu), `settings/requests/<world>.json` and `settings/holds/<world>` (restart for new settings, above) and, only for
a moment during a deploy, `update-notice` and `update-notice.done` (restart notice, above).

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
  - Bedrock names: `bedrock_id` (the Xbox account the app ties the name to) and `linked` (`{"name", "uuid"}` of the
    Java name it plays as, or null). See "Bedrock and Java as one player".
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
  save-on, ban-ip, pardon-ip), `settings_restart` (`world`, `mode` `now`|`next`, `restart` id: the request file for
  the host and, with `now`, the hold; see "Restart for new settings"). `say` and `console` older than 2 minutes are
  refused (failed, not run).
  A command handed out again (result not delivered) gets the stored result, it is not run twice.
- **`POST /status`** every `MC_GATE_WORLDS_SECONDS`: `{"proxy": {"version"}, "worlds": [{"name", "status", "version",
  "players"}], "online": [{"name", "world", "bedrock_id"}]}`; `bedrock_id` (Floodgate's UUID of the Xbox account)
  only for a Bedrock player playing as `.Gamertag`. World `status`: `online` (answers the ping), `starting` (container
  running, no answer yet), `asleep` (container stopped: never pinged), `off` (no container or no answer). `world` of
  a player is `null` outside the worlds (waiting room, login, lobby).
- **`POST /refused`** on every round: `{"attempts": [{"name", "reason", "ip"}]}`, reasons `reserved_wrong_case`, `suspended`,
  `premium_name_offline`, `offline_name_premium`, `waiting_room_full`, `too_many_links`, `too_many_attempts`,
  `wrong_password`, `bedrock_link_busy` (a Java join as a player that is in from Bedrock), `bedrock_other_xbox` (a
  Bedrock name from another Xbox account), `bedrock_link_unknown` (a linked join the app no longer has). The app turns the address into a keyed fingerprint at once and detects bursts itself; the plugin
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
