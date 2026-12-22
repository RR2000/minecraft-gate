package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Restart for new settings (ferraglia's world settings, minecraft-access's Settings page). Pure files in the plugin
 * folder, so the host (ferraglia's settings agent, outside the proxy) and the gate talk without any network:
 * <ul>
 *   <li>{@code settings/requests/<world>.json}: written here by the panel command {@code settings_restart}
 *   ({@code {"world","mode","restart","at"}}, a newer request replaces the file); the host takes it, applies the new
 *   settings and removes it;</li>
 *   <li>{@code settings/holds/<world>}: the world is on hold while the file exists and was modified less than
 *   {@link #MAX_AGE} ago (the host touches it to extend). Written here for mode {@code now} and by the host (mode
 *   {@code next}, when the world sleeps); removed by the host once the settings are in place, or here when it is too
 *   old (a host that never answered).</li>
 * </ul>
 * While a world is on hold its players go to the lobby with a generic text, and nobody gets in: the join is refused
 * before AutoStopper sees it, so the world is never woken with the old settings.
 */
final class WorldHolds {
    static final String DIR = "settings";
    static final Duration MAX_AGE = Duration.ofMinutes(15);
    static final Duration MOVE_WAIT = Duration.ofSeconds(10);
    private static final Pattern WORLD = Pattern.compile("[a-z0-9-]{1,32}");

    /** What a connection to a world becomes. */
    enum Decision { PASS, DENY, LOBBY }

    /** A valid settings_restart request. */
    record Request(String world, String mode, long restart) {}

    private final Logger log;
    private final Path holds;
    private final Path requests;
    private final List<String> worlds;
    private final Clock clock;
    private final Function<String, Collection<Player>> playersIn;
    private final Supplier<Optional<RegisteredServer>> lobby;
    private final Executor async;
    private final Messages messages;
    /** worlds on hold at the last tick */
    private final Set<String> heldLast = new HashSet<>();

    WorldHolds(Logger log, Path dataDir, List<String> worlds, Clock clock,
               Function<String, Collection<Player>> playersIn, Supplier<Optional<RegisteredServer>> lobby,
               Executor async, Messages messages) {
        this.log = log;
        this.holds = dataDir.resolve(DIR).resolve("holds");
        this.requests = dataDir.resolve(DIR).resolve("requests");
        this.worlds = List.copyOf(worlds);
        this.clock = clock;
        this.playersIn = playersIn;
        this.lobby = lobby;
        this.async = async;
        this.messages = messages;
    }

    Path holdFile(String world) {
        return holds.resolve(world);
    }

    Path requestFile(String world) {
        return requests.resolve(world + ".json");
    }

    // ---------------------------------------------------------------- the command

    /** The args of settings_restart, checked: a world of the configuration, mode now|next, a positive id. */
    static Request parse(JsonObject args, List<String> worlds) throws IOException {
        String world = str(args, "world");
        if (world == null || !WORLD.matcher(world).matches() || !worlds.contains(world)) {
            throw new IOException("unknown world");
        }
        String mode = str(args, "mode");
        if (!"now".equals(mode) && !"next".equals(mode)) {
            throw new IOException("mode must be now or next");
        }
        JsonElement r = args == null ? null : args.get("restart");
        long id;
        try {
            if (r == null || !r.isJsonPrimitive() || !r.getAsJsonPrimitive().isNumber()) {
                throw new NumberFormatException();
            }
            id = Long.parseLong(r.getAsString());
        } catch (NumberFormatException e) {
            throw new IOException("restart must be a positive integer");
        }
        if (id <= 0) {
            throw new IOException("restart must be a positive integer");
        }
        return new Request(world, mode, id);
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o == null ? null : o.get(k);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() ? null : e.getAsString();
    }

    /** Compact JSON of a request file. */
    static String requestJson(Request r, Instant at) {
        JsonObject o = new JsonObject();
        o.addProperty("world", r.world());
        o.addProperty("mode", r.mode());
        o.addProperty("restart", r.restart());
        o.addProperty("at", at.toString());
        return o.toString();
    }

    /**
     * settings_restart: the request for the host; mode now also puts the world on hold and moves its players to the
     * lobby (waits for the moves at most {@link #MOVE_WAIT}: run it off the scheduler). Returns the answer for the panel.
     */
    String handle(JsonObject args) throws IOException {
        Request r = parse(args, worlds);
        Instant now = clock.instant();
        if ("now".equals(r.mode())) {
            hold(r.world());
        }
        writeAtomic(requestFile(r.world()), requestJson(r, now) + "\n");
        if (!"now".equals(r.mode())) {
            return "handed to the host (at the next restart)";
        }
        synchronized (this) {
            heldLast.add(r.world());     // the tick must not move them a second time
        }
        log.info("world {} on hold (new settings)", r.world());
        int n = moveOut(r.world(), true);
        return "on hold, " + (n == 1 ? "1 player" : n + " players") + " moved to the lobby; handed to the host";
    }

    /** The hold file of a world, now (one line: the instant). */
    void hold(String world) throws IOException {
        writeAtomic(holdFile(world), clock.instant() + "\n");
    }

    private static void writeAtomic(Path target, String text) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling("." + target.getFileName() + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // ---------------------------------------------------------------- holds

    /** On hold: the file exists and is younger than MAX_AGE. A file too old is removed (warned once, here). */
    boolean held(String world) {
        if (world == null || !worlds.contains(world)) {
            return false;
        }
        Path f = holdFile(world);
        Instant modified;
        try {
            modified = Files.getLastModifiedTime(f).toInstant();
        } catch (NoSuchFileException e) {
            return false;
        } catch (IOException e) {
            return true;            // there but unreadable: better closed than woken with the old settings
        }
        if (Duration.between(modified, clock.instant()).compareTo(MAX_AGE) < 0) {
            return true;
        }
        try {
            if (Files.deleteIfExists(f)) {
                log.warn("world {} on hold for more than {} minutes without news from the host: hold removed", world,
                        MAX_AGE.toMinutes());
            }
        } catch (IOException e) {
            log.warn("old hold of world {} not removed: {}", world, e.getMessage());
        }
        return false;
    }

    /** What a connection becomes: only an allowed connection to a world on hold is changed. */
    static Decision decide(boolean allowed, boolean toWorld, boolean held, boolean onServer, boolean lobbyPresent) {
        if (!allowed || !toWorld || !held) {
            return Decision.PASS;
        }
        return !onServer && lobbyPresent ? Decision.LOBBY : Decision.DENY;
    }

    /** After the gate's own check (waiting room), before AutoStopper (NORMAL): a world on hold is never woken. */
    @Subscribe(priority = Short.MAX_VALUE - 1)
    public void onServerPreConnect(ServerPreConnectEvent e) {
        ServerPreConnectEvent.ServerResult result = e.getResult();
        String target = result.getServer().map(s -> s.getServerInfo().getName()).orElse(null);
        boolean toWorld = target != null && worlds.contains(target);
        if (!result.isAllowed() || !toWorld) {
            return;
        }
        Player p = e.getPlayer();
        Optional<RegisteredServer> l = lobby.get();
        Decision d = decide(true, true, held(target), p.getCurrentServer().isPresent(), l.isPresent());
        switch (d) {
            case PASS -> { }
            case LOBBY -> {
                e.setResult(ServerPreConnectEvent.ServerResult.allowed(l.get()));
                p.sendMessage(messages.settingsRestart(p));
            }
            case DENY -> {
                e.setResult(ServerPreConnectEvent.ServerResult.denied());
                p.sendMessage(messages.settingsRestart(p));
            }
        }
    }

    /**
     * Every second: holds that appeared (also the ones the host writes) move the world's players to the lobby, without
     * waiting; holds that went away are logged. Returns the worlds that became held.
     */
    List<String> tick() {
        List<String> appeared = new ArrayList<>();
        List<String> gone = new ArrayList<>();
        synchronized (this) {
            for (String w : worlds) {
                boolean h = held(w);
                if (h && heldLast.add(w)) {
                    appeared.add(w);
                } else if (!h && heldLast.remove(w)) {
                    gone.add(w);
                }
            }
        }
        for (String w : gone) {
            log.info("world {} released", w);
        }
        for (String w : appeared) {
            log.info("world {} on hold (new settings)", w);
            if (!playersIn.apply(w).isEmpty()) {
                async.execute(() -> moveOut(w, false));
            }
        }
        return appeared;
    }

    /**
     * The players of a world to the lobby with the hold text (no lobby: disconnected with it). wait: up to
     * MOVE_WAIT for the moves. Returns how many players there were.
     */
    int moveOut(String world, boolean wait) {
        Collection<Player> there = List.copyOf(playersIn.apply(world));
        Optional<RegisteredServer> l = lobby.get();
        List<CompletableFuture<?>> moves = new ArrayList<>();
        for (Player p : there) {
            if (l.isPresent()) {
                p.sendMessage(messages.settingsRestart(p));
                moves.add(p.createConnectionRequest(l.get()).connect());
            } else {
                p.disconnect(messages.settingsRestartDisconnect(p));
            }
        }
        if (wait && !moves.isEmpty()) {
            try {
                CompletableFuture.allOf(moves.toArray(CompletableFuture[]::new))
                        .get(MOVE_WAIT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                // whoever did not move is disconnected when the host stops the world
            }
        }
        return there.size();
    }

    /** The state the world menu shows: "restarting" for a world on hold, else the status of the last round. */
    Function<String, String> menuState(Function<String, String> status) {
        return w -> held(w) ? "restarting" : status.apply(w);
    }
}
