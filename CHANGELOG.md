# Changelog

## 1.9.0

- **A restart for new world settings, without waking the world with the old ones.** New panel command
  `settings_restart` (`world`, `mode` `now`|`next`, `restart` id) from minecraft-access's Settings page: the gate
  writes `settings/requests/<world>.json` in its folder for ferraglia's settings agent on the host, which applies the
  new settings. With `now` the world is also put **on hold**: its players go to the lobby with "This world is
  restarting to apply new settings: it is back in a few minutes" (Italian for Italian clients).
- **On hold** = the file `settings/holds/<world>` exists and was touched less than 15 minutes ago (written by the
  gate for `now`, by the host for `next` while the world sleeps; removed by the host when the settings are in place,
  here when it is older). While a world is on hold, a join to it is refused with the same text before AutoStopper
  sees it, so nothing wakes it; a first connection to it goes to the lobby. The world menu says "restarting: new
  settings". No wake progress bar for a refused join.

## 1.8.0

- **`/version` no longer says "latest" when Minecraft has a newer release.** Paper checks only its own stable
  channel. `/version`, `/ver`, `/about`, `/icanhasbukkit` (also `bukkit:`) without arguments, in a world or in the
  lobby, are answered by the proxy: the world's real version (its ping) and Paper's channel for it, then either "That
  is the newest Minecraft release" or that Minecraft X is out, what Paper has of it, when the worlds move and which
  version to play with until then, or why a pinned world stays. English and Italian. With arguments, and
  `/paper version`, Paper answers as before.
- **One line in the lobby**, once a day per player and again when the state changes: while the worlds are behind,
  which version to play with until they move; after a move, to a Java game older than the worlds, to update it.
  Plain text, no click (a 26.4 client through ViaVersion was disconnected in the lobby on 19/12/2026, cause unknown).
- Data: ferraglia's versions JSON (`tools/minecraft_versions.py`, every hour), mounted read only,
  `MC_GATE_VERSIONS_FILE` (default `/versions/versions.json`). Without it nothing changes; older than 6 hours, no
  claim about newer versions.

## 1.7.0

- **The proxy says why it goes down.** On Velocity's `ProxyPreShutdownEvent` (after it stops accepting joins, before
  it disconnects everybody with its own "Proxy shutting down"; `ProxyShutdownEvent` only comes after that) every
  player is disconnected with a clear screen in their language: "Update in progress - the server is back in about a
  minute, your world is saved, just join again" after a deploy's notice, "The server is restarting" otherwise.
- **Restart notice for deploys.** A deploy writes `update-notice` (seconds of the countdown, 5-120) in the plugin
  folder; the gate takes it within a second and, if anybody is on the proxy (lobby, waiting room or a world), shows a
  countdown to all of them: a boss bar refreshed every second (yellow, red in the last 10 s), a chat line with the
  reason at the start, at 30 and at 10 seconds (and once to who joins meanwhile), a title at the start and the big
  number for the last 5 seconds. It ends early when the last player leaves. The answer `update-notice.done`
  (`players=<n>`) tells the deploy to go on; with nobody online it comes at once. Works even when joining is closed
  by a configuration problem. In ferraglia: `compose/minecraft-game/deploy.sh`.

## 1.6.0

- **A guide for a game on another version than a world.** A world that refuses the client ("Outdated client",
  "Outdated server", or the vanilla keys) no longer shows the bare kick: older game, update it; newer game, pick the
  world's version in the launcher (Installations > New installation) until the server catches up. In Italian for
  Italian clients, English otherwise; the player stays in the lobby (or is sent there) with the text in the chat.
- **Server list for a client newer than the proxy** (Velocity refuses it before any plugin): version `Minecraft X`
  and a two-line description in English and Italian, "pick Minecraft X in the launcher".

## 1.5.0

- **World menu, no world names to type.** `/worlds` opens it, and it opens by itself when a player who may play
  reaches the lobby. Java: a clickable line per world in the chat (`/worlds <name>` joins directly). Bedrock: a
  Floodgate form (Cumulus SimpleForm) with one button per world. The player's **last world** comes first (kept by the
  name the gate sees, so a linked Bedrock player shares it with their Java name, in `last-worlds.json` of the plugin
  folder); a sleeping world says it will be woken, and joining it goes through the usual wake-up and progress bar.
  Texts in English and Italian.
- The "app down" label is no longer written for every Bedrock join (log only).

## 1.4.0

Needs minecraft-access with Bedrock links (`bedrock_id` and `linked` in `GET /names`, `bedrock_id` in `/status`).
Without Floodgate (prod today) nothing changes.

- **Bedrock and Java as one player.** A `.Gamertag` its owner linked on the site to one of their Java names (premium
  or offline) plays as that Java name with its CRACKED UUID: same inventory, position, XP, operator. Set inside
  Floodgate's handshake (Floodgate 2.x `HandshakeHandler`, from the local copy only), only for the Xbox account the
  app has for the name and only to the CRACKED UUID of the linked name. No password from Bedrock (Xbox proved the
  identity); from Java nothing changes: a Java join whose UUID Floodgate counts as its own (a linked Bedrock player
  online or just gone) is refused, so LibreLogin can never skip an offline name's password for it.
- At Login: a linked join must still be the app's link and its Java name active; a `.Gamertag` from another Xbox
  account than the one the app has is refused; one that came in unlinked while the link now exists is told to join
  again. A link that changes while playing disconnects with "join again".
- `POST /status`: `bedrock_id` (Floodgate's UUID) for Bedrock players online as `.Gamertag`, so the app ties the name
  to its Xbox account. New refused reasons `bedrock_link_busy`, `bedrock_other_xbox`, `bedrock_link_unknown`.
- `floodgate` is an optional dependency in `velocity-plugin.json` (loaded first when present). The build compiles
  against Floodgate 2.2.5 b141 (CI, SHA256 pinned) or the stand-ins in `src/floodgateStubs` (local); nothing of
  Floodgate is packaged.

## 1.3.0

Tested on the develop bench as 1.3.0-rc.1 (https://github.com/RR2000/ferraglia/actions/runs/47461872500), with Geyser
and Floodgate on the proxy. Without Floodgate (prod today) the Bedrock paths stay inert.

- Waking up: a wake is measured until the first waiting player is moved into the world, not until the world first
  answers the ping (about 20 s earlier on the bench): the estimate is what players wait. Wakes where nobody got in
  are not measured.
- `say` to `world` also takes the lobby (`MC_GATE_LOBBY_SERVER`): the console of minecraft-access offers it.
- **Bedrock** (Geyser + Floodgate on the proxy, Floodgate's `username-prefix` "."; nothing changes without
  Floodgate). A Bedrock player is a Floodgate UUID (upper 64 bits zero) with a name starting with ".": premium for the
  app (Xbox proved the identity), never a LibreLogin row (LibreLogin lets Floodgate players in by itself). PreLogin now
  runs after Floodgate (priority `Short.MAX_VALUE / 4`) and skips Bedrock joins, which there still have the bare
  gamertag: the offline LibreLogin row of a Java name with the same spelling is never touched. In the waiting room a
  Bedrock player, who cannot click links, gets a code of 8 characters without look-alikes (K7M2-QX4P) to type on
  `<site>/code`: sent to the app (`POST /api/plugin/link-codes` `{"code", "token"}`), dropped (`{"code", "drop":
  true}`) when the player leaves or gets in; while the app does not have it, the link is shown as before. Panel
  commands (say, kick, operator) take Bedrock names. Needs minecraft-access with `/code`.

## 1.2.0

Needs minecraft-access with the console (`POST /api/plugin/console`, command kinds `say` and `console`).
- **Console** of the panel: chat, joins, leaves and moves between servers (from Velocity's events, after the other
  plugins: a denied chat is not reported; never from the waiting room or the login limbo; never commands) and the
  container logs of the proxy and the worlds (`GET /containers/minecraft-.../logs` through the socket-proxy, a cursor
  per container in `logs-cursor.json`) go to the app every `MC_GATE_LOGS_SECONDS` (2). Kept in memory while the app
  does not answer (5000 lines at most). The socket-proxy must allow `GET .../logs` (README, step 4), else only the
  events reach the console.
- New command kinds: `say` (admin message to everyone, one world or one online player, `[Admin]` in gold, plain
  text, 256 characters) and `console` (a command on a running world through RCON, the answer as the result;
  stop/restart/reload/op/deop/whitelist/save-off/save-on/ban-ip/pardon-ip refused). Both refused when older than
  2 minutes.
- **Waking up**: a player waiting for a sleeping world sees a boss bar, refreshed every second, with the seconds so
  far and the estimate from the last measured wakes (`wake-times.json`; moving dots without a measure), then a chat
  line: ready, ready but not moved in (type /server), did not wake up, or taking too long. English and Italian.
- New variables `MC_GATE_LOGS_SECONDS`, `MC_GATE_PROXY_CONTAINER`, `MC_GATE_LOGIN_SERVER`.

## 1.1.3

- Offline names of the app (reserved as offline, requested from an offline client, active offline) get their offline
  LibreLogin account at PreLogin, before LibreLogin looks at the name, and keep it when a waiting player leaves.
  Before, LibreLogin (`auto-register=true`) asked Mojang about a reserved name it did not know: if a Mojang account
  had the same name, the old friend was asked for the original account and never reached the waiting room.
  Needs minecraft-access with the account type of reserved names (`premium` of a reserved name = the type the admin
  gave; before, every reserved name was offline).
- A LibreLogin row that is premium for a name the app says is offline becomes offline (also when the password of an
  active offline name is written; before, the password was not applied).

## 1.1.2

- The site in the texts and in the link comes from the new `MC_GATE_SITE_URL` (default
  `https://minecraft.raoulrondinella.dev`; develop: `https://minecraft-dev.raoulrondinella.dev`). The link is
  `${MC_GATE_SITE_URL}/c/<token>` unless `MC_GATE_LINK_BASE` is set. Before, the texts always said
  `minecraft.raoulrondinella.dev`, on develop too.
- No Italian for clients that are not in Italian: disconnect screens are English, translated only when the client's
  locale is Italian (before, they always added the Italian line). Refused joins, before the client sends its locale,
  are English only.
- Reserved names (the old crew) are no longer refused at the door: they get the waiting room and a link like a new
  name, and the link is a claim in minecraft-access (same name, same offline UUID). They reach no world until the
  claim is approved. Only the exact spelling of the reservation: another case would be another offline UUID, so it
  is refused with the right spelling (refused-login reason `reserved_wrong_case` instead of `reserved`).

## 1.1.1

Clearer waiting room once the request is sent:
- When the name becomes `requested` (the player confirmed on the site), the chat says at once "Request sent, waiting
  for approval: stay here, you are moved in automatically" and the reminder every minute says the same, instead of
  the link.
- The disconnect at the end of the 5 minutes says what to do: with a request, "waiting for approval, come back once
  it is approved"; without, "no request came from the link, join again for a new one".

## 1.1.0

Aligned to the plugin API published by minecraft-access (base /api/plugin on port 8081):
- GET /names?after=<version> (on every join and every 10 s) instead of a per-name lookup; statuses reserved,
  requested, active, rejected, suspended; operator flag from the names (RCON, sleeping worlds on wake-up).
- Commands lobby, kick, wake, sleep, backup with {"result": "done"|"failed"}; a command handed out again gets the
  stored result instead of running twice.
- POST /status (proxy, worlds online/starting/asleep/off, players and their world) and POST /refused.
- Game links "v1.<payload>.<hmac>" with the compact payload n/p/u/e/r of the app (checked on the bench with the app's
  own read_link_token).
- Host names with "_" (the swarm service minecraft_web) are resolved by the plugin: java.net.URI refuses them.

## 1.0.0

First version: whitelist from minecraft-access with a local copy, waiting room with a signed link, per-address
limits and bursts, approval with a move to the lobby or /login, BCrypt passwords written to LibreLogin through its
API, reserved names, world status, panel commands (wake, sleep, kick, ban, backup, operator), security events.
Player messages in English with an Italian translation.
