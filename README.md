# minecraft-gate

Plugin per **Velocity 4.3.x** che fa da cancello ai mondi Minecraft di ferraglia
(`lobby.raoulrondinella.dev`). Prende il posto della whitelist YAWL e dello script di sincronizzazione.

- A ogni ingresso chiede all'app **minecraft-access** se il nome e' attivo. Tiene una copia locale della lista:
  se l'app e' giu', chi e' gia' attivo entra lo stesso; bannati e nomi riservati restano fuori.
- Chi non e' attivo finisce nel limbo **`attesa`** (PicoLimbo): niente `/server`, nessun comando, nessun mondo,
  fuori dopo 5 minuti. In chat riceve un link cliccabile e firmato
  `https://minecraft.raoulrondinella.dev/c/<token>` per chiedere l'accesso. Il plugin non scrive niente nell'app:
  la richiesta nasce solo quando qualcuno apre il link.
- Quando la richiesta e' approvata (il plugin se ne accorge entro ~5 secondi): un premium ancora nel limbo va in lobby
  con "Approvato, benvenuto!", un offline riceve "Approvato! Scrivi /login <la password che hai scelto>".
- Password degli offline: l'app manda l'hash BCrypt della password scelta sul sito, il plugin la scrive in
  LibreLogin con la sua API, dentro il proxy. Mai in chiaro, mai rcon, mai nei log. `/register` resta spento.
- Nomi riservati del giro: nessuno entra con quei nomi finche' non sono attivi (i premium li protegge comunque
  Mojang, tramite LibreLogin).
- Stato dei mondi verso l'app ogni 30 secondi, senza svegliarli.
- Comandi del pannello admin dalla coda dell'app: sveglia, dormi, kick, ban, backup ora, operatore si'/no.
- Tentativi rifiutati, password sbagliate e raffiche vanno all'app per il pannello. Nei log niente nomi ne' IP
  interi (IPv4 /24, IPv6 /48).

## Come entra un giocatore

```
client ── Velocity ── PreLogin (minecraft-gate, prima di tutti)
                        │  raffica dallo stesso indirizzo?            -> fuori "Troppi tentativi"
                        │  GET /players/{nome} (o copia locale)
                        │  banned / reserved                          -> fuori
                        │  active offline: account LibreLogin con l'hash dell'app (prima che LibreLogin guardi il nome)
                      LibreLogin: premium -> Mojang; offline -> limbo "login" e /login
                      Login (minecraft-gate)
                        │  active ma tipo sbagliato (premium/offline)  -> fuori
                        │  non attivo: posto in attesa per IP e in totale, link all'ora per IP -> se no fuori
                        │  token firmato (nome, premium, uuid, uuid Mojang, scadenza 15 min)
                      ServerPreConnect (minecraft-gate, prima di AutoStopper)
                        │  in attesa: qualunque server diventa "attesa", da dentro -> negato
                        │  AutoStopper guarda il server del risultato: attesa o nessuno = non sveglia niente
                      limbo "attesa": link in chat ogni minuto, comandi negati, fuori a 5 minuti
                      sync ogni 5 s: approvato -> lobby (premium) o /login (offline)
```

LibreLogin crea una riga nel suo database per ogni nome nuovo che si presenta. Se chi e' rimasto in attesa esce
senza essere approvato, il plugin cancella quella riga (solo se nata durante quella connessione e senza password).

## Installazione

Il jar si scarica dalla release (versione fissa, con il suo SHA256), per esempio nella variabile `PLUGINS` di
`itzg/mc-proxy` al posto di YAWL:

```
https://github.com/RR2000/minecraft-gate/releases/download/v1.0.0/minecraft-gate-1.0.0.jar
```

Serve LibreLogin (dipendenza obbligatoria: Velocity carica prima LibreLogin). AutoStopper resta com'e'.

1. **velocity.toml**: un server in piu', `attesa = "minecraft-attesa:25565"` (PicoLimbo, non in `try`).
2. **PicoLimbo `attesa`**: come `login`, con messaggio di benvenuto e boss bar "in attesa di approvazione".
3. **LibreLogin** (`config.conf`, `messages.conf`):
   - `limbo=[login]` resta cosi' (l'attesa la gestisce il plugin);
   - `seconds-to-authorize=600`: chi viene approvato mentre aspetta ha il tempo di fare `/login`;
   - `prompt-register`, `title-register`, `sub-title-register`: LibreLogin li ripete ogni 10 secondi a chi non ha
     ancora un account (chi e' in attesa): testo neutro, es. "In attesa di approvazione: apri il link in chat;
     quando arriva l'ok scrivi /login <password>";
   - `info-premium-logged-in`: neutro ("Account originale verificato."), lo vede anche un premium in attesa.
4. **socket-proxy** (`wollomatic/socket-proxy`, solo da `minecraft-proxy`): oltre a cio' che serve ad AutoStopper,
   il backup.

   ```
   -allowGET=^(/v[0-9.]+)?/(_ping|containers/minecraft-(<mondi>|backup)/json)$
   -allowPOST=^(/v[0-9.]+)?/containers/minecraft-(<mondi>|backup)/(start|stop)$
   ```
5. **Mondi**: RCON acceso con una password uguale per tutti (`RCON_PASSWORD` di `itzg/minecraft-server`), usata solo
   per operatore e salvataggi prima del backup.
6. **Backup ora**: un container `minecraft-backup` gia' creato e fermo, che fa il backup e si ferma da solo; il
   plugin lo accende, aspetta l'uscita e riporta l'exit code. I mondi accesi vengono prima salvati (`save-off`,
   `save-all flush`) e rimessi a posto dopo (`save-on`): lo script di backup puo' copiarli anche accesi.
7. **Variabili d'ambiente** del container del proxy (sotto).

## Configurazione

Tutto da variabili d'ambiente. I segreti anche come `NOME_FILE` (percorso di un file, per i secret di Docker).
Se mancano `MC_PLUGIN_TOKEN` o `MC_LINK_KEY`, o il server d'attesa non esiste, **l'ingresso resta chiuso per tutti**.

| variabile | default | cosa |
|---|---|---|
| `MC_PLUGIN_TOKEN` | - | token verso minecraft-access (segreto) |
| `MC_LINK_KEY` | - | chiave HMAC dei link, almeno 32 caratteri, uguale nell'app (segreto) |
| `MC_RCON_PASSWORD` | - | RCON dei mondi, per operatore e backup (segreto, facoltativo) |
| `MC_ACCESS_URL` | `http://minecraft-access:8080` | l'app, per nome sulla rete interna `minecraft` |
| `MC_GATE_APP_TIMEOUT_MS` | `2000` | attesa massima di una risposta dell'app (poi copia locale) |
| `MC_GATE_SYNC_SECONDS` | `5` | ogni quanto: novita' dall'app, coda dei comandi, eventi |
| `MC_GATE_WORLDS_SECONDS` | `30` | ogni quanto: stato dei mondi |
| `MC_GATE_LINK_BASE` | `https://minecraft.raoulrondinella.dev/c/` | inizio del link |
| `MC_GATE_LINK_MINUTES` | `15` | validita' del link |
| `MC_GATE_WAIT_SERVER` | `attesa` | server Velocity del limbo d'attesa |
| `MC_GATE_LOBBY_SERVER` | `lobby` | dove va un premium approvato |
| `MC_GATE_WAIT_MINUTES` | `5` | quanto si resta nel limbo |
| `MC_GATE_WAIT_PER_IP` | `2` | giocatori in attesa contemporanei per indirizzo (IPv6: per /64) |
| `MC_GATE_WAIT_TOTAL` | `10` | giocatori in attesa contemporanei in tutto |
| `MC_GATE_LINKS_PER_IP_HOUR` | `5` | link all'ora per indirizzo |
| `MC_GATE_BURST_ATTEMPTS` | `20` | ingressi oltre i quali e' una raffica... |
| `MC_GATE_BURST_WINDOW_SECONDS` | `60` | ...in questa finestra |
| `MC_GATE_BURST_BLOCK_MINUTES` | `10` | blocco dell'indirizzo dopo una raffica |
| `MC_GATE_WORLDS` | `sbambapuncs,val-di-susa,beirut,vecchia-lobby,raoul-server,small-pps` | server Velocity che sono mondi |
| `MC_GATE_DOCKER_ENDPOINT` | `tcp://minecraft-docker:2375` | socket-proxy; vuoto = niente Docker |
| `MC_GATE_CONTAINER_PREFIX` | `minecraft-` | container = prefisso + mondo; altri nomi rifiutati |
| `MC_GATE_BACKUP_CONTAINER` | `minecraft-backup` | container del backup |
| `MC_GATE_BACKUP_TIMEOUT_MINUTES` | `60` | attesa massima del backup |
| `MC_GATE_RCON_PORT` | `25575` | porta RCON dei mondi |

File nella cartella del plugin (`plugins/minecraft-gate/`): `whitelist-copia.json` (nomi attivi, bannati e
riservati, con la versione della password gia' applicata: mai hash) e `operatori-da-applicare.json` (operatore da
dare ai mondi che dormono, al risveglio).

## Contratto API (plugin -> minecraft-access)

- Base: `${MC_ACCESS_URL}/api/gate/v1`, rete interna, niente da internet (swag non la espone).
- Autenticazione: `Authorization: Bearer ${MC_PLUGIN_TOKEN}` su ogni chiamata; senza = `401`.
- JSON UTF-8. Risposte `2xx` = ok; qualunque altro codice o timeout = app non disponibile (il plugin usa la copia
  locale e riprova al giro dopo). Campi sconosciuti: ignorati da entrambe le parti.
- Nomi: come in Minecraft (`[A-Za-z0-9_]{3,16}`), confronti senza maiuscole, ma l'app restituisce sempre il nome con
  le maiuscole giuste (LibreLogin rifiuta chi entra con maiuscole diverse da quelle registrate).

### Stati

| `state` | significato | cosa fa il plugin |
|---|---|---|
| `active` | puo' entrare; `kind` = `premium` o `offline` | entra (premium: Mojang; offline: `/login`) |
| `pending` | c'e' una richiesta aperta, non ancora approvata | limbo d'attesa |
| `unknown` | nome mai visto o richiesta rifiutata/scaduta | limbo d'attesa, link nuovo |
| `reserved` | nome del giro non ancora rivendicato | fuori, "rivendicalo dal sito" |
| `banned` | bannato | fuori |

### `GET /players/{nome}` - a ogni ingresso

```json
{"name": "Pippo_99", "state": "active", "kind": "offline",
 "password": {"hash": "$2b$12$abcdefghijklmnopqrstuuJ0123456789abcdefghijklmnopqrstu", "version": 3}}
```

- `kind` e `password` solo per `active`; `password` solo per gli offline (hash BCrypt `$2a$`, `$2b$` o `$2y$`, costo
  10-14, password di almeno 8 caratteri come vuole LibreLogin). `version` cresce di 1 a ogni password nuova: il plugin
  riscrive LibreLogin solo se `version` e' piu' alta dell'ultima applicata.
- Nome mai visto: `200` con `{"name": "...", "state": "unknown"}` (non `404`).
- Sola lettura: questa chiamata non deve creare niente nel database.

### `GET /sync?since={cursor}` - ogni 5 secondi

```json
{"cursor": "1842", "full": false,
 "players": [{"name": "Pippo_99", "state": "active", "kind": "offline", "password": {"hash": "$2b$...", "version": 1}},
             {"name": "Steve", "state": "banned"}],
 "reserved": ["DottTuono", "Rugger"]}
```

- `cursor`: stringa opaca dell'app (es. un contatore di revisione); il plugin la rimanda in `since`.
- Senza `since`, o con un `since` che l'app non riconosce: `full: true` e in `players` **tutti** gli `active` e
  `banned` (chi manca non e' attivo). Con `full: false`: solo i nomi cambiati dopo `since`, con lo stato nuovo
  (anche `unknown`/`pending` per chi non e' piu' attivo).
- `reserved`: sempre la lista intera dei nomi riservati non ancora attivi.
- Un nome che diventa `active` mentre il giocatore e' nel limbo = approvazione: il plugin lo sposta (premium) o gli
  dice di fare `/login` (offline). Un nome che passa da `active` ad altro mentre gioca: disconnesso.

### `GET /commands` e `POST /commands/{id}` - comandi del pannello

```json
{"commands": [
  {"id": "c-17", "action": "wake",   "target": "sbambapuncs"},
  {"id": "c-18", "action": "sleep",  "target": "sbambapuncs"},
  {"id": "c-19", "action": "kick",   "target": "Pippo_99", "args": {"reason": "facoltativo"}},
  {"id": "c-20", "action": "ban",    "target": "Pippo_99"},
  {"id": "c-21", "action": "backup", "target": "*"},
  {"id": "c-22", "action": "op",     "target": "RaoulNome", "args": {"value": true, "world": "facoltativo"}}
]}
```

- La coda restituisce i comandi senza esito; il plugin ne esegue ciascuno una volta sola (ricorda gli id) e manda
  l'esito: `POST /commands/{id}` con `{"ok": true, "message": "sbambapuncs acceso"}`, poi l'app non lo
  restituisce piu'. Comandi vecchi senza esito: li scade l'app.
- `wake`/`sleep`: solo i mondi di `MC_GATE_WORLDS`, container `minecraft-<mondo>` (start/stop via socket-proxy;
  prima di dormire chi e' dentro va in lobby).
- `kick`: disconnette se connesso (`ok: false` se non c'e').
- `ban`: l'app ha gia' segnato il nome `banned` (arrivera' anche con la sync); il plugin lo disconnette subito e lo
  segna bannato nella copia locale.
- `backup`: `target` = un mondo o `*`; vedi Installazione, punto 6.
- `op`: `args.value` obbligatorio; via RCON sui mondi accesi, gli altri al risveglio. Solo il nome di Raoul.

### `POST /worlds` - ogni 30 secondi

```json
{"at": "2026-11-28T18:00:00Z", "worlds": [
  {"name": "attesa", "world": false, "players": 1, "state": "online", "version": "1.21.11"},
  {"name": "sbambapuncs", "world": true, "players": 0, "state": "sleeping"}]}
```

`state`: `online` (risponde al ping), `starting` (container acceso, non ancora pronto), `sleeping` (container fermo),
`absent` (container inesistente), `offline` (non risponde). I mondi che dormono non vengono pingati: si guarda solo
il container.

### `POST /events` - eventi di sicurezza, a ogni giro se ce ne sono

```json
{"events": [
  {"at": "2026-11-28T18:00:00Z", "type": "denied", "reason": "reserved", "name": "DottTuono", "net": "203.0.113.0/24"},
  {"at": "2026-11-28T18:00:05Z", "type": "burst", "net": "198.51.100.0/24"},
  {"at": "2026-11-28T18:01:00Z", "type": "wrong_password", "name": "Pippo_99", "net": "203.0.113.0/24"}]}
```

`type`: `denied` (con `reason`: `reserved`, `banned`, `kind_mismatch`, `wait_limit`, `link_limit`,
`premium_conflict`), `burst`, `wrong_password`. `net` e' sempre in forma ridotta. Al massimo 100 per chiamata;
se l'app e' giu' il plugin ne tiene 500 in memoria.

### Il token del link (`/c/<token>`)

```
token   = base64url(payload) "." base64url(HMAC-SHA256(MC_LINK_KEY, base64url(payload)))   (senza padding "=")
payload = {"v":1,"name":"Pippo_99","premium":false,"uuid":"<uuid nei mondi>","premium_uuid":"<uuid Mojang, solo premium>",
           "exp":1795000000,"nonce":"<12 caratteri>"}
```

- Chiave: i byte UTF-8 di `MC_LINK_KEY`; la firma si calcola sui caratteri ASCII della prima parte, cosi' com'e'.
- L'app verifica la firma (confronto a tempo costante), `v == 1` e `exp` (secondi Unix) nel futuro; solo dopo crea
  la richiesta. `premium: true` vuol dire che Mojang ha verificato l'account (il nome e' suo): `premium_uuid` e'
  l'UUID dell'account. `uuid` e' quello con cui si gioca nei mondi (offline, calcolato dal nome:
  `UUID.nameUUIDFromBytes("OfflinePlayer:" + nome)`, anche per i premium).
- Lo stesso link si puo' aprire piu' volte entro la scadenza: l'app tenga una richiesta per nome.
- Implementazione di riferimento: `LinkTokens.java` (e `LinkTokensTest.vettoreFissoPerLApp`).

L'app finta in `test/fake-access/fake_access.py` implementa tutto questo contratto (piu' qualche endpoint di prova).

## Sviluppo

```
./gradlew test jar          # serve un JDK 25 (l'API di Velocity 4.3 e' compilata per Java 25), Gradle gira anche su 21
```

Test unitari: firma e verifica dei token, conversione degli hash BCrypt verificata con la stessa libreria di
LibreLogin, copia locale della whitelist, limiti, configurazione, contratto HTTP contro un server finto.

Prova completa senza client vero: `tools/mcping.py --entra` di ferraglia (client offline minimo, protocollo 1.20.1)
contro un Velocity di prova con l'app finta. Vedi [docs/prova.md](docs/prova.md).

## Release

Tag `vX.Y.Z` su `main`: le Actions costruiscono `minecraft-gate-X.Y.Z.jar` e lo pubblicano nella release con il suo
SHA256. Le note vengono da `CHANGELOG.md`.
