package dev.raoulrondinella.minecraftgate;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.kyori.adventure.text.Component;
import dev.raoulrondinella.minecraftgate.runtime.ContainerRuntime;
import dev.raoulrondinella.minecraftgate.runtime.Rcon;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Panel commands from the app's queue (GET /commands: lobby, kick, wake, sleep, backup, say, console, settings_restart), one at a time on a separate
 * thread, result sent with POST /commands/{id}. Operator flags come with the names and are applied here too.
 * Docker: only inspect/start/stop of minecraft-* containers; operator and saves through RCON.
 */
final class AdminCommands {
    /** Java names, and Bedrock ones from Floodgate (".Gamertag", 16 characters in all). */
    private static final Pattern PLAYER = Pattern.compile("[A-Za-z0-9_]{3,16}|\\.[A-Za-z0-9_]{1,15}");
    private static final Gson GSON = new Gson();
    /** A message or a console command older than this is not run any more (the plugin was down meanwhile). */
    static final Duration FRESH = Duration.ofMinutes(2);
    /** Console commands refused here too (the app refuses them first): the panel and the plugin own them. */
    static final Set<String> DENIED = Set.of("stop", "restart", "reload", "rl", "op", "deop", "whitelist", "save-off",
            "save-on", "ban-ip", "pardon-ip");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}§]");
    private static final Pattern COLOUR = Pattern.compile("§.");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    record Outcome(boolean ok, String message) {}

    private final ProxyServer server;
    private final Logger log;
    private final GateConfig cfg;
    private final ContainerRuntime runtime;
    private final AccessClient client;
    private final Gate gate;
    private final Path opsFile;
    private final WorldHolds holds;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "minecraft-gate-commands");
        t.setDaemon(true);
        return t;
    });
    /** commands queued or running in this process */
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    /** results already computed: a command handed out again (result not delivered) is not run twice */
    private final Map<Long, Outcome> done = new LinkedHashMap<>(64, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Outcome> eldest) {
            return size() > 500;
        }
    };
    /** operator changes for sleeping worlds, applied when they wake up: world -> name -> yes/no */
    private final Map<String, Map<String, Boolean>> pendingOps = new LinkedHashMap<>();

    AdminCommands(ProxyServer server, Logger log, GateConfig cfg, ContainerRuntime runtime, AccessClient client,
                  Gate gate, Path dataDir, WorldHolds holds) {
        this.server = server;
        this.log = log;
        this.cfg = cfg;
        this.runtime = runtime;
        this.client = client;
        this.gate = gate;
        this.opsFile = dataDir.resolve("pending-ops.json");
        this.holds = holds;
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
            Outcome known;
            synchronized (done) {
                known = done.get(c.id());
            }
            if (known != null) {
                worker.submit(() -> report(c.id(), known));
                continue;
            }
            if (!running.add(c.id())) {
                continue;
            }
            worker.submit(() -> {
                Outcome o;
                try {
                    o = run(c);
                } catch (IOException | RuntimeException e) {
                    o = new Outcome(false, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                }
                log.info("command {} {}: {}", c.kind(), o.ok() ? "done" : "failed", o.message());
                synchronized (done) {
                    done.put(c.id(), o);
                }
                running.remove(c.id());
                report(c.id(), o);
            });
        }
    }

    private void report(long id, Outcome o) {
        try {
            client.commandResult(id, o.ok(), o.message());
        } catch (IOException e) {
            // the app hands the command out again after 2 minutes: the stored result is sent then
            log.warn("command result not delivered to the app: {}", e.getMessage());
        }
    }

    Outcome run(Api.Command c) throws IOException {
        String kind = c.kind() == null ? "" : c.kind();
        JsonObject args = c.args() == null ? new JsonObject() : c.args();
        return switch (kind) {
            case "lobby" -> {
                String name = player(str(args, "name"));
                boolean moved = gate.promoteIfApproved(name);
                yield new Outcome(true, moved ? "approved player handled" : "not online or not active");
            }
            case "kick" -> {
                String name = player(str(args, "name"));
                boolean online = gate.kick(name, str(args, "reason"));
                yield new Outcome(true, online ? "disconnected" : "not online");
            }
            case "wake" -> {
                String w = world(str(args, "world"));
                runtime.start(w);
                yield new Outcome(true, w + " started");
            }
            case "sleep" -> {
                String w = world(str(args, "world"));
                server.getServer(w).ifPresent(this::sendToLobby);
                runtime.stop(w);
                yield new Outcome(true, w + " stopped");
            }
            case "backup" -> backup(world(str(args, "world")));
            // new settings for a world (minecraft-access's Settings page): the request for ferraglia's settings agent,
            // and with mode now the hold (players to the lobby, no join, no wake) until the host is done
            case "settings_restart" -> new Outcome(true, holds.handle(args));
            case "say" -> {
                checkFresh(c);
                yield say(args);
            }
            case "console" -> {
                checkFresh(c);
                yield console(world(str(args, "world")), str(args, "command"));
            }
            default -> throw new IOException("unknown command");
        };
    }

    private static void checkFresh(Api.Command c) throws IOException {
        Instant at;
        try {
            at = OffsetDateTime.parse(c.created_at()).toInstant();
        } catch (RuntimeException e) {
            throw new IOException("no creation time");
        }
        if (at.isBefore(Instant.now().minus(FRESH))) {
            throw new IOException("expired: older than 2 minutes, not run");
        }
    }

    /** Plain text, one line, at most 256 characters: no colour codes, no control characters. */
    static String plain(String s, int max) {
        String t = s == null ? "" : SPACES.matcher(CONTROL.matcher(COLOUR.matcher(s).replaceAll("")).replaceAll(" ")).replaceAll(" ").trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private Outcome say(JsonObject args) throws IOException {
        String text = plain(str(args, "text"), 256);
        if (text.isEmpty()) {
            throw new IOException("empty message");
        }
        String target = str(args, "target");
        if ("player".equals(target)) {
            String name = player(str(args, "name"));
            Optional<Player> p = server.getPlayer(name);
            if (p.isEmpty()) {
                return new Outcome(false, name + " is not online: not delivered");
            }
            p.get().sendMessage(Messages.adminPrivate(p.get(), text));
            return new Outcome(true, "delivered to " + name);
        }
        Collection<Player> to;
        if ("world".equals(target)) {
            String w = str(args, "world");
            w = cfg.lobbyServer().equals(w) ? w : world(w);     // the lobby too: it is where most players wait
            to = server.getServer(w).map(RegisteredServer::getPlayersConnected).orElse(List.of());
        } else if ("all".equals(target)) {
            to = server.getAllPlayers();
        } else {
            throw new IOException("unknown target");
        }
        Component msg = Messages.adminBroadcast(text);
        to.forEach(p -> p.sendMessage(msg));
        return new Outcome(true, to.size() == 1 ? "delivered to 1 player" : "delivered to " + to.size() + " players");
    }

    /** The refused word of a command, or null: its first word and every word after "run" (execute ... run stop). */
    static String deniedWord(String cmd) {
        String[] words = cmd.trim().split("\\s+");
        for (int i = 0; i < words.length; i++) {
            if (i == 0 || words[i - 1].equalsIgnoreCase("run")) {
                String w = words[i].substring(words[i].lastIndexOf(':') + 1).toLowerCase(java.util.Locale.ROOT);
                if (DENIED.contains(w)) {
                    return w;
                }
            }
        }
        return null;
    }

    /** A console command on a running world, through RCON; the answer goes back to the panel. */
    private Outcome console(String world, String command) throws IOException {
        String cmd = plain(command, 200);
        if (cmd.startsWith("/")) {
            cmd = cmd.substring(1).trim();
        }
        if (cmd.isEmpty()) {
            throw new IOException("empty command");
        }
        String word = deniedWord(cmd);
        if (word != null) {
            throw new IOException("\"" + word + "\" is not allowed from the console");
        }
        if (runtime.state(world) != ContainerRuntime.State.RUNNING) {
            return new Outcome(false, world + " is asleep: wake it up first");
        }
        String out = plain(COLOUR.matcher(rcon(world, cmd)).replaceAll(""), 500);
        return new Outcome(true, out.isEmpty() ? "done (no output)" : out);
    }

    private String world(String w) throws IOException {
        if (w == null || !cfg.worlds().contains(w)) {
            throw new IOException("unknown world");
        }
        return w;
    }

    private static String player(String n) throws IOException {
        if (n == null || !PLAYER.matcher(n).matches()) {
            throw new IOException("invalid name");
        }
        return n;
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private void sendToLobby(RegisteredServer rs) {
        Optional<RegisteredServer> lobby = server.getServer(cfg.lobbyServer());
        List<CompletableFuture<?>> moves = new ArrayList<>();
        for (Player p : rs.getPlayersConnected()) {
            p.sendMessage(gate.messages().worldStopping(p));
            lobby.ifPresent(l -> moves.add(p.createConnectionRequest(l).connect()));
        }
        try {
            CompletableFuture.allOf(moves.toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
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

    /** Operator flag of a name changed in the app: running worlds now, sleeping ones when they wake up. */
    void setOperator(String name, boolean value) {
        if (!PLAYER.matcher(name).matches()) {
            return;
        }
        worker.submit(() -> {
            List<String> now = new ArrayList<>();
            for (String w : cfg.worlds()) {
                try {
                    if (runtime.state(w) == ContainerRuntime.State.RUNNING) {
                        rcon(w, (value ? "op " : "deop ") + name);
                        now.add(w);
                        continue;
                    }
                } catch (IOException e) {
                    // not reachable now: on the next "online"
                }
                synchronized (pendingOps) {
                    pendingOps.computeIfAbsent(w, k -> new LinkedHashMap<>()).put(name, value);
                }
            }
            saveOps();
            log.info("operator {}: applied on {} running worlds, the others when they wake up", value ? "on" : "off",
                    now.size());
        });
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

    private Outcome backup(String world) throws IOException {
        boolean flushed = false;
        if (cfg.rconPassword() != null && runtime.state(world) == ContainerRuntime.State.RUNNING) {
            try {
                rcon(world, "save-off");
                rcon(world, "save-all flush");
                flushed = true;
            } catch (IOException e) {
                log.warn("save before backup failed on {}", world);
            }
        }
        try {
            int code = runtime.runJob(cfg.backupContainer(), cfg.backupTimeout());
            return new Outcome(code == 0, "backup finished, exit code " + code + (flushed ? "; world saved first" : ""));
        } finally {
            if (flushed) {
                try {
                    rcon(world, "save-on");
                } catch (IOException e) {
                    log.warn("save-on failed on {}: run it by hand", world);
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
