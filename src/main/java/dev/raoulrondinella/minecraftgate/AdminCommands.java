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
 * Panel commands from the app's queue (GET /commands), one at a time on a separate thread, result sent with
 * POST /commands/{id}. Docker: only inspect/start/stop of minecraft-* containers; operator and saves through RCON.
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
        Thread t = new Thread(r, "minecraft-gate-commands");
        t.setDaemon(true);
        return t;
    });
    private final Set<String> seen = Collections.synchronizedSet(new LinkedHashSet<>());
    /** operator changes for sleeping worlds, applied when they wake up: world -> name -> yes/no */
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
        this.opsFile = dataDir.resolve("pending-ops.json");
        loadOps();
    }

    /** Asks the app for the queue and schedules the new commands. */
    void pollOnce() {
        List<Api.Command> list;
        try {
            list = client.commands();
        } catch (IOException | RuntimeException e) {
            return; // the sync already reports the app being down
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
                log.info("command {} {}: {}", c.action(), o.ok() ? "ok" : "failed", o.message());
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
        // result not delivered: the id stays in "seen", the command is not repeated
        log.warn("command result not delivered to the app");
    }

    Outcome run(Api.Command c) throws IOException {
        String action = c.action() == null ? "" : c.action();
        String target = c.target();
        JsonObject args = c.args() == null ? new JsonObject() : c.args();
        return switch (action) {
            case "wake" -> {
                world(target);
                runtime.start(target);
                yield new Outcome(true, target + " started");
            }
            case "sleep" -> {
                world(target);
                server.getServer(target).ifPresent(this::sendToLobby);
                runtime.stop(target);
                yield new Outcome(true, target + " stopped");
            }
            case "kick" -> {
                player(target);
                boolean online = gate.kick(target, Messages.kicked(str(args, "reason")));
                yield new Outcome(online, online ? "disconnected" : "not connected");
            }
            case "ban" -> {
                player(target);
                cache.put(new Api.Player(target, Api.BANNED, null, null));
                cache.saveIfDirty();
                boolean online = gate.kick(target, Messages.banned());
                yield new Outcome(true, online ? "banned and disconnected" : "banned");
            }
            case "op" -> {
                player(target);
                JsonElement v = args.get("value");
                if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isBoolean()) {
                    throw new IOException("args.value (true/false) missing");
                }
                yield op(target, v.getAsBoolean(), str(args, "world"));
            }
            case "backup" -> backup(target);
            default -> throw new IOException("unknown action");
        };
    }

    private void world(String w) throws IOException {
        if (w == null || !cfg.worlds().contains(w)) {
            throw new IOException("unknown world");
        }
    }

    private static void player(String n) throws IOException {
        if (n == null || !PLAYER.matcher(n).matches()) {
            throw new IOException("invalid name");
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
            p.sendMessage(Messages.worldStopping(p));
            lobby.ifPresent(l -> moves.add(p.createConnectionRequest(l).connect()));
        }
        try {
            java.util.concurrent.CompletableFuture.allOf(moves.toArray(java.util.concurrent.CompletableFuture[]::new))
                    .get(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            // whoever does not move is disconnected by the stop
        }
    }

    private String rcon(String world, String command) throws IOException {
        if (cfg.rconPassword() == null) {
            throw new IOException("MC_RCON_PASSWORD not set");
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
                    // running but not ready yet: on the next "online"
                }
            }
            synchronized (pendingOps) {
                pendingOps.computeIfAbsent(w, k -> new LinkedHashMap<>()).put(name, value);
            }
            later.add(w);
        }
        saveOps();
        return new Outcome(true, (value ? "operator" : "not operator") + "; now: " + String.join(", ", now)
                + (later.isEmpty() ? "" : "; on wake-up: " + String.join(", ", later)));
    }

    /** Called when a world answers the ping: applies the pending operator changes. */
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
            log.info("pending operator changes applied on {}", world);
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
                        log.warn("save before backup failed on {}", w);
                    }
                }
            }
        }
        try {
            int code = runtime.runJob(cfg.backupContainer(), cfg.backupTimeout());
            return new Outcome(code == 0, "backup finished, exit code " + code
                    + (flushed.isEmpty() ? "" : "; running worlds saved first: " + String.join(", ", flushed)));
        } finally {
            for (String w : flushed) {
                try {
                    rcon(w, "save-on");
                } catch (IOException e) {
                    log.warn("save-on failed on {}: run it by hand", w);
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
            log.warn("unreadable pending operator changes: ignored");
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
            log.warn("pending operator changes not saved: {}", e.getMessage());
        }
    }

    void shutdown() {
        worker.shutdownNow();
    }
}
