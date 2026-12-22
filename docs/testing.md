# Testing minecraft-gate

## Bench on develop (no real client)

On develop (`/home/raoul/mc-prova`, docker network `mc-prova`, Velocity on `127.0.0.1:25599`):
`minecraft-proxy` (Velocity 4.3.1, LibreLogin, AutoStopper, minecraft-gate), `minecraft-login`, `minecraft-waiting`
and `minecraft-lobby` (PicoLimbo), `minecraft-docker` (socket-proxy), `minecraft-sbambapuncs` (Paper, stopped),
`minecraft-backup` (fake), `minecraft_web` (the fake app from `test/fake-access`, with the app's own `game.py`).

The client is `tools/mcping.py --join` from ferraglia: offline, protocol 1.20.1, prints chat, links, server switches
and disconnects, sends commands at given times. The fake app is driven from develop inside its container
(`/test/approve`, `/test/state`, `/test/command`, `/test/link`, `/test/down`, `/test/dump`).

```
python3 -I mcping.py --join fgx_alpha raoulrondinella.dev 127.0.0.1 25599 30 8 "server sbambapuncs"
```

The host name in the handshake does not matter: `raoulrondinella.dev`, `sbambapuncs.raoulrondinella.dev` or a made-up
name must lead to the same entrance.

Use names that are not Mojang accounts: for a premium name LibreLogin asks for the Mojang handshake, which this
client cannot do. The exception, on purpose: an offline **reserved** name that is also a Mojang account (e.g.
`Pancake`, reserved as offline) must get the waiting room and the claim link (`--login` says "accepted", not "asks
for the original account"): the plugin creates its offline LibreLogin account before LibreLogin asks Mojang.

### Bedrock links on the bench

`tools/minecraft-bench.sh` in ferraglia also joins as Bedrock players without a Bedrock client: it builds Floodgate's
handshake data (AES-GCM with the bench's own `key.pem`, inside the proxy container; never printed) and `mcping.py
--floodgate <file>` sends it, then prints the name and UUID of Velocity's login success. Scenarios: a Bedrock name
linked to a premium Java name and one linked to an offline Java name land as that name with its CRACKED UUID and no
`/login`; an unlinked Bedrock name stays `.name` with Floodgate's UUID; a Java join as the offline name right after
its Bedrock player left is refused ("in from Bedrock") and later still asks for `/login`; a link to another person's
Java name is refused by the app (and by the database).

### Restart notice on the bench

`tools/minecraft-bench.sh` (gate 1.7 and later) keeps the test player in the lobby, runs ferraglia's
`compose/minecraft-game/restart-notice.sh` against the bench (a short countdown through `update-notice` in the plugin
folder), then restarts the bench proxy: the player must see the countdown boss bar and the chat line, the script must
read `players=1` from `update-notice.done`, and the disconnect must be the "Update in progress" screen, not Velocity's
"Proxy shutting down".

### Holds for new settings (1.9.0)

Proved by unit tests only (`WorldHoldsTest`: request file and its replacement, hold fresh/expired by its time,
expired file removed, the join decision, command checks, players moved or disconnected, texts in English and
Italian) and by ferraglia's CI, which boots the real proxy with the jar and writes a hold. By Raoul's decision
(22/12/2026) this change does not go through the develop bench.

## With a real client (Raoul)

To do once the bench (or prod) is ready. You need an original Minecraft account and an offline client (or a second
launcher). For each test: what to do, what must happen. With the game in Italian the plugin's messages are in Italian, otherwise in English.

1. **Offline stranger.** Join with a name never seen before.
   Expect: a limbo with the "Waiting for approval" boss bar, a yellow message in chat with the link
   "Click here to request access", repeated every minute with the minutes left. `/server` and any other command:
   "You are waiting for approval". The command tab list is empty. After 5 minutes without opening the link: out
   with "Waiting time is over and no request came from the link". After confirming on the site and still not
   approved: out with "Your request is waiting for approval. Come back once it is approved".
   Meanwhile no world wakes up (panel, or `docker ps`).
2. **The link.** Click it: the browser opens `minecraft.raoulrondinella.dev/c/...` (develop:
   `minecraft-dev.raoulrondinella.dev`). Sign in (either button, the one in the header too: you come back to the
   link), offline: choose the game password, then press "Link <name>". Expect: the page "Request sent" that tells
   you to go back to Minecraft and wait. Within ~10 seconds the chat changes from the link to "Request sent, waiting
   for approval". The link expires after 15 minutes. If you are an admin (`MC_ADMIN_EMAILS`), your own name is
   approved at once: the page says "Done" and you go on as in 3 or 4.
3. **Offline approval.** Stay in the waiting room and get approved from the panel.
   Expect: within ~5 seconds "Approved! Type /login <the password you chose>"; `/login <password>` takes you to the
   lobby. Wrong password: LibreLogin's error (and a `wrong_password` event in the panel).
4. **Premium approval.** With the original account and a name that is not active: waiting room as above (LibreLogin
   says "Original account verified"). On approval: "Approved, welcome!" and you are moved to the lobby by yourself.
5. **Already active.** Leave and join again: offline goes to the login limbo (`/login`) and then the lobby; premium
   goes straight to the lobby. From the lobby `/server sbambapuncs` wakes the world as before (AutoStopper).
6. **Reserved name.** Join with a crew name that has not been claimed (exact spelling): the waiting room, with
   "This name is reserved for a ferraglia player: if it is yours, claim it with the link" and the link; no world.
   Open the link and confirm: the request is a claim. Once approved you get in with the same UUID (inventory and
   builds still there). The same name with other upper/lower case: out at once with "This name is reserved as
   <exact spelling>".
7. **Wrong account type.** An active premium name used by an offline client: Mojang is required, the client cannot
   join. An active offline name used by an original account with the same name: it only gets in with the password.
8. **App down.** Stop the app (`minecraft_web`): active players still get in; a stranger goes to the waiting room with a
   link (the site does not answer until the app is back); in the proxy log a single "minecraft-access is not
   answering" warning.
9. **Panel.** Wake and sleep a world (whoever is inside goes back to the lobby), kick, suspend (disconnected right
   away, cannot join again), operator on/off (running worlds right away, the others when they wake), backup now
   (result with the exit code).
10. **Limits.** From the same address a third stranger while two are waiting: "Too many requests from your network".
    Many joins in one minute: "Too many attempts"; the panel shows the refused logins (and the app raises its burst
    alarm).

11. **Bedrock and Java as one player** (Geyser on develop: `192.168.69.175:19132` from the home network or WireGuard).
    Join once from Bedrock with your gamertag and get it approved (code in the waiting room). On the site, Account:
    the Bedrock name now offers "Play as" one of your active Java names; confirm. Join again from Bedrock: you are
    the Java name, with its inventory and place, no `/login`. Join from Java with the same name while the Bedrock
    one is in: refused ("in from Bedrock"). "Separate" on the site: the next Bedrock join is `.Gamertag` again, with
    its old inventory.

What to check in the proxy log (`docker logs minecraft-proxy`): the plugin never logs player names, full addresses
(only `x.y.z.0/24`), hashes or tokens. Velocity itself logs player names on connect/disconnect while
`log-player-connections = true` (addresses are already withheld by `enable-player-address-logging = false`).
