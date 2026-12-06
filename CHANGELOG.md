# Changelog

## Unreleased

- **ViaVersion** (optional, nothing changes without it): a world that answers a ping of the gate (waking up, awake,
  right before a player connects) writes its real protocol into ViaVersion's detected versions, so a proxy with
  ViaVersion pings off and a fixed list still knows a world that moved to a new version. Only `MC_GATE_WORLDS`, only
  protocols ViaVersion knows; log: world name and protocol number. API by reflection (signatures checked against
  ViaVersion 5.12.3); optional dependency `viaversion` in `velocity-plugin.json`.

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
