package dev.raoulrondinella.minecraftgate;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.raoulrondinella.minecraftgate.runtime.ContainerRuntime;
import dev.raoulrondinella.minecraftgate.runtime.Rcon;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Comandi del pannello dalla coda dell'app (GET /commands), uno alla volta su un thread a parte, esito con
 * POST /commands/{id}. Docker solo inspect/start/stop dei container minecraft-*; operatore e salvataggi via RCON.
 */
final class AdminCommands {
    private static final Pattern PLAYER = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final Gson GSON = new Gson();

    record Outcome(boolean ok, String message) {}

    private final ProxyServer server;
    private final Logger log;
    private final GateConfig cfg;
    private final ContainerRuntime runtime;
    private final AccessClient client;
    private final Gate gate;
    private final WhitelistCache cache;
    private final Path opsFile;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "minecraft-gate-comandi");
        t.setDaemon(true);
        return t;
    });
    private final Set<String> seen = Collections.synchronizedSet(new LinkedHashSet<>());
    /** operatore da applicare ai mondi spenti quando si svegliano: mondo -> nome -> si'/no */
    private final Map<String, Map<String, Boolean>> pendingOps = new LinkedHashMap<>();

    AdminCommands(ProxyServer server, Logger log, GateConfig cfg, ContainerRuntime runtime, AccessClient client,
                  Gate gate, WhitelistCache cache, Path dataDir) {
        this.server = server;
        this.log = log;
        this.cfg = cfg;
        this.runtime = runtime;
        this.client = client;
        this.gate = gate;
        this.cache = cache;
        this.opsFile = dataDir.resolve("operatori-da-applicare.json");
        loadOps();
    }

    /** Chiede la coda all'app e mette in fila i comandi nuovi. */
    void pollOnce() {
        List<Api.Command> list;
        try {
            list = client.commands();
        } catch (IOException | RuntimeException e) {
            return; // l'app giu' la segnala gia' la sync
        }
        for (Api.Command c : list) {
            if (c.id() == null || !seen.add(c.id())) {
                continue;
            }
            synchronized (seen) {
                while (seen.size() > 1000) {
                    seen.remove(seen.iterator().next());
                }
            }
            worker.submit(() -> {
                Outcome o;
                try {
                    o = run(c);
                } catch (IOException | RuntimeException e) {
                    o = new Outcome(false, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                }
                log.info("comando {} {}: {}", c.action(), o.ok() ? "ok" : "fallito", o.message());
                report(c.id(), o);
            });
        }
    }

    private void report(String id, Outcome o) {
        for (int i = 0; i < 3; i++) {
            try {
                client.commandResult(id, o.ok(), o.message());
                return;
            } catch (IOException e) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        // esito non consegnato: l'id resta in "seen", il comando non si ripete
        log.warn("esito di un comando non consegnato all'app");
    }

    Outcome run(Api.Command c) throws IOException {
        String action = c.action() == null ? "" : c.action();
        String target = c.target();
        JsonObject args = c.args() == null ? new JsonObject() : c.args();
        return switch (action) {
            case "wake" -> {
                world(target);
                runtime.start(target);
                yield new Outcome(true, target + " acceso");
            }
            case "sleep" -> {
                world(target);
                server.getServer(target).ifPresent(this::sendToLobby);
                runtime.stop(target);
                yield new Outcome(true, target + " spento");
            }
            case "kick" -> {
                player(target);
                boolean online = gate.kick(target, Messages.kicked(str(args, "reason")));
                yield new Outcome(online, online ? "disconnesso" : "non e' connesso");
            }
            case "ban" -> {
                player(target);
                cache.put(new Api.Player(target, Api.BANNED, null, null));
                cache.saveIfDirty();
                boolean online = gate.kick(target, Messages.banned());
                yield new Outcome(true, online ? "bannato e disconnesso" : "bannato");
            }
            case "op" -> {
                player(target);
                JsonElement v = args.get("value");
                if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isBoolean()) {
                    throw new IOException("args.value (true/false) mancante");
                }
                yield op(target, v.getAsBoolean(), str(args, "world"));
            }
            case "backup" -> backup(target);
            default -> throw new IOException("azione sconosciuta");
        };
    }

    private void world(String w) throws IOException {
        if (w == null || !cfg.worlds().contains(w)) {
            throw new IOException("mondo sconosciuto");
        }
    }

    private static void player(String n) throws IOException {
        if (n == null || !PLAYER.matcher(n).matches()) {
            throw new IOException("nome non valido");
        }
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private void sendToLobby(RegisteredServer rs) {
        Optional<RegisteredServer> lobby = server.getServer(cfg.lobbyServer());
        List<java.util.concurrent.CompletableFuture<?>> moves = new ArrayList<>();
        for (Player p : rs.getPlayersConnected()) {
            p.sendMessage(Messages.worldStopping());
            lobby.ifPresent(l -> moves.add(p.createConnectionRequest(l).connect()));
        }
        try {
            java.util.concurrent.CompletableFuture.allOf(moves.toArray(java.util.concurrent.CompletableFuture[]::new))
                    .get(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            // chi non si sposta viene disconnesso dallo stop
        }
    }

    private String rcon(String world, String command) throws IOException {
        if (cfg.rconPassword() == null) {
            throw new IOException("MC_RCON_PASSWORD non impostata");
        }
        return Rcon.command(cfg.containerPrefix() + world, cfg.rconPort(), cfg.rconPassword(), command);
    }

    private Outcome op(String name, boolean value, String onlyWorld) throws IOException {
        List<String> worlds = onlyWorld == null ? cfg.worlds() : List.of(onlyWorld);
        if (onlyWorld != null) {
            world(onlyWorld);
        }
        List<String> now = new ArrayList<>();
        List<String> later = new ArrayList<>();
        for (String w : worlds) {
            if (runtime.state(w) == ContainerRuntime.State.RUNNING) {
                try {
                    rcon(w, (value ? "op " : "deop ") + name);
                    now.add(w);
                    continue;
                } catch (IOException e) {
                    // acceso ma non ancora pronto: al prossimo "online"
                }
            }
            synchronized (pendingOps) {
                pendingOps.computeIfAbsent(w, k -> new LinkedHashMap<>()).put(name, value);
            }
            later.add(w);
        }
        saveOps();
        return new Outcome(true, (value ? "operatore" : "non operatore") + "; subito: " + String.join(", ", now)
                + (later.isEmpty() ? "" : "; al risveglio: " + String.join(", ", later)));
    }

    /** Chiamato quando un mondo risponde al ping: applica gli operatori rimasti in sospeso. */
    void onWorldOnline(String world) {
        Map<String, Boolean> todo;
        synchronized (pendingOps) {
            todo = pendingOps.get(world);
            if (todo == null || todo.isEmpty()) {
                return;
            }
            todo = new LinkedHashMap<>(todo);
        }
        Map<String, Boolean> fTodo = todo;
        worker.submit(() -> {
            for (Map.Entry<String, Boolean> e : fTodo.entrySet()) {
                try {
                    rcon(world, (e.getValue() ? "op " : "deop ") + e.getKey());
                    synchronized (pendingOps) {
                        Map<String, Boolean> m = pendingOps.get(world);
                        if (m != null && e.getValue().equals(m.get(e.getKey()))) {
                            m.remove(e.getKey());
                            if (m.isEmpty()) {
                                pendingOps.remove(world);
                            }
                        }
                    }
                } catch (IOException ex) {
                    return;
                }
            }
            saveOps();
            log.info("operatori in sospeso applicati su {}", world);
        });
    }

    private Outcome backup(String target) throws IOException {
        if (target != null && !target.equals("*")) {
            world(target);
        }
        List<String> flushed = new ArrayList<>();
        if (cfg.rconPassword() != null) {
            for (String w : cfg.worlds()) {
                if ((target == null || target.equals("*") || target.equals(w))
                        && runtime.state(w) == ContainerRuntime.State.RUNNING) {
                    try {
                        rcon(w, "save-off");
                        rcon(w, "save-all flush");
                        flushed.add(w);
                    } catch (IOException e) {
                        log.warn("salvataggio prima del backup non riuscito su {}", w);
                    }
                }
            }
        }
        try {
            int code = runtime.runJob(cfg.backupContainer(), cfg.backupTimeout());
            return new Outcome(code == 0, "backup finito, uscita " + code
                    + (flushed.isEmpty() ? "" : "; mondi accesi salvati prima: " + String.join(", ", flushed)));
        } finally {
            for (String w : flushed) {
                try {
                    rcon(w, "save-on");
                } catch (IOException e) {
                    log.warn("save-on non riuscito su {}: da rifare a mano", w);
                }
            }
        }
    }

    private void loadOps() {
        try {
            if (Files.exists(opsFile)) {
                Map<String, Map<String, Boolean>> m = GSON.fromJson(Files.readString(opsFile, StandardCharsets.UTF_8),
                        new TypeToken<Map<String, Map<String, Boolean>>>() { }.getType());
                if (m != null) {
                    m.forEach((k, v) -> pendingOps.put(k, new LinkedHashMap<>(v)));
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("operatori in sospeso illeggibili: ignorati");
        }
    }

    private void saveOps() {
        try {
            String json;
            synchronized (pendingOps) {
                json = GSON.toJson(pendingOps);
            }
            Files.writeString(opsFile, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("operatori in sospeso non salvati: {}", e.getMessage());
        }
    }

    void shutdown() {
        worker.shutdownNow();
    }
}
