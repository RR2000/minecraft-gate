package dev.raoulrondinella.minecraftgate;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import dev.raoulrondinella.minecraftgate.runtime.ContainerRuntime;
import net.kyori.adventure.bossbar.BossBar;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * While a sleeping world wakes up (AutoStopper starts it and keeps the player in the lobby until it answers), every
 * player waiting for it sees a boss bar, refreshed every second: the seconds so far and, once a wake has been
 * measured, about how long it takes until a player is moved in (the median of the last wakes of that world, or of
 * all worlds). Without a measure the bar moves and the text has moving dots, so it never looks frozen. At the end a
 * chat line: awake (with the seconds), awake but not moved in (type /server), did not wake up, or taking too long.
 *
 * A wait is recognised without AutoStopper's help: 2 seconds after a player asked for a world, if the player is not
 * there yet and the world does not answer a ping, it is waking up. A world that answers is a normal connection.
 */
final class WakeProgress {
    private static final Gson GSON = new Gson();
    private static final int KEEP = 5;
    static final Duration RECOGNISE = Duration.ofSeconds(2);
    /** awake but the player was not moved in after this long: tell them to type /server */
    static final Duration NOT_MOVED = Duration.ofSeconds(20);
    /** container still stopped after this long: the start failed */
    static final Duration START_FAILED = Duration.ofSeconds(25);
    static final Duration TOO_LONG = Duration.ofMinutes(5);

    /** One world waking up and who waits for it. */
    static final class Wake {
        final String world;
        final Instant start;
        final Map<UUID, BossBar> waiters = new ConcurrentHashMap<>();
        volatile Instant readyAt;
        volatile boolean measured;

        Wake(String world, Instant start) {
            this.world = world;
            this.start = start;
        }
    }

    private final Object plugin;
    private final ProxyServer server;
    private final Logger log;
    private final GateConfig cfg;
    private final ContainerRuntime runtime;
    private final Predicate<Player> mayPlay;
    private final Path timesFile;
    private final ViaProtocols via;
    private final Map<String, Wake> wakes = new ConcurrentHashMap<>();
    /** world -> last wake durations in seconds, oldest first */
    private final Map<String, List<Long>> times = new LinkedHashMap<>();

    WakeProgress(Object plugin, ProxyServer server, Logger log, GateConfig cfg, ContainerRuntime runtime,
                 Predicate<Player> mayPlay, Path dataDir, ViaProtocols via) {
        this.via = via;
        this.plugin = plugin;
        this.server = server;
        this.log = log;
        this.cfg = cfg;
        this.runtime = runtime;
        this.mayPlay = mayPlay;
        this.timesFile = dataDir.resolve("wake-times.json");
        load();
    }

    void start() {
        server.getScheduler().buildTask(plugin, this::tick).repeat(1, TimeUnit.SECONDS).schedule();
        server.getScheduler().buildTask(plugin, this::check).delay(5, TimeUnit.SECONDS).repeat(5, TimeUnit.SECONDS).schedule();
    }

    // ---------------------------------------------------------------- estimate (pure, tested)

    /** Median of the durations, rounded up to 5 seconds; null without any. */
    static Long estimate(List<Long> durations) {
        if (durations == null || durations.isEmpty()) {
            return null;
        }
        List<Long> s = new ArrayList<>(durations);
        s.sort(Long::compare);
        long m = s.size() % 2 == 1 ? s.get(s.size() / 2) : (s.get(s.size() / 2 - 1) + s.get(s.size() / 2) + 1) / 2;
        return Math.max(5, (m + 4) / 5 * 5);
    }

    /** The bar: elapsed / estimate up to 95%, then slowly towards 99%; without an estimate it fills every 10 s. */
    static float progress(long elapsed, Long estimate) {
        if (estimate == null) {
            return (elapsed % 10 + 1) / 10f;
        }
        if (elapsed <= estimate) {
            return Math.min(0.95f, Math.max(0.02f, (float) elapsed / estimate * 0.95f));
        }
        return Math.min(0.99f, 0.95f + (elapsed - estimate) / 600f);
    }

    synchronized Long estimateFor(String world) {
        Long e = estimate(times.get(world));
        if (e != null) {
            return e;
        }
        List<Long> all = new ArrayList<>();
        times.values().forEach(all::addAll);
        return estimate(all);
    }

    synchronized void record(String world, long seconds) {
        if (seconds < 1 || seconds > TOO_LONG.toSeconds()) {
            return;
        }
        List<Long> l = times.computeIfAbsent(world, k -> new ArrayList<>());
        l.add(seconds);
        while (l.size() > KEEP) {
            l.remove(0);
        }
        save();
    }

    // ---------------------------------------------------------------- events

    @Subscribe(priority = Short.MIN_VALUE)
    public void onPreConnect(ServerPreConnectEvent e) {
        Player p = e.getPlayer();
        String world = e.getOriginalServer().getServerInfo().getName();
        if (!cfg.worlds().contains(world) || !mayPlay.test(p) || on(p, world)) {
            return;
        }
        Instant asked = Instant.now();
        server.getScheduler().buildTask(plugin, () -> recognise(p, world, asked))
                .delay(RECOGNISE.toMillis(), TimeUnit.MILLISECONDS).schedule();
    }

    private void recognise(Player p, String world, Instant asked) {
        if (!p.isActive() || on(p, world)) {
            return;
        }
        Wake w = wakes.get(world);
        if (w == null) {
            Optional<RegisteredServer> rs = server.getServer(world);
            if (rs.isEmpty() || answers(rs.get())) {
                return;             // a normal connection, or a refusal of the world: not a wake
            }
            w = wakes.computeIfAbsent(world, k -> new Wake(k, asked));
            log.info("{} is waking up for a player", world);
        }
        Wake fw = w;
        fw.waiters.computeIfAbsent(p.getUniqueId(), id -> {
            long el = Duration.between(fw.start, Instant.now()).toSeconds();
            Long est = estimateFor(world);
            BossBar bar = BossBar.bossBar(Messages.waking(p, world, el, est), progress(el, est), BossBar.Color.YELLOW,
                    BossBar.Overlay.PROGRESS);
            p.showBossBar(bar);
            return bar;
        });
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onPostConnect(ServerPostConnectEvent e) {
        Player p = e.getPlayer();
        String now = p.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("");
        for (Wake w : wakes.values()) {
            BossBar bar = w.waiters.remove(p.getUniqueId());
            if (bar == null) {
                continue;
            }
            p.hideBossBar(bar);
            if (now.equals(w.world)) {
                long s = Duration.between(w.start, Instant.now()).toSeconds();
                p.sendMessage(Messages.wakeReady(p, w.world, s));
                measure(w, Instant.now());     // what the player waited: until moved in, not until the first ping
            }
            endIfEmpty(w);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent e) {
        for (Wake w : wakes.values()) {
            if (w.waiters.remove(e.getPlayer().getUniqueId()) != null) {
                endIfEmpty(w);
            }
        }
    }

    private void measure(Wake w, Instant ready) {
        if (!w.measured) {
            w.measured = true;
            record(w.world, Duration.between(w.start, ready).toSeconds());
        }
    }

    private void endIfEmpty(Wake w) {
        if (w.waiters.isEmpty()) {
            wakes.remove(w.world, w);
        }
    }

    private void end(Wake w, java.util.function.Function<Player, net.kyori.adventure.text.Component> message) {
        wakes.remove(w.world, w);
        for (UUID id : new ArrayList<>(w.waiters.keySet())) {
            BossBar bar = w.waiters.remove(id);
            server.getPlayer(id).ifPresent(p -> {
                p.hideBossBar(bar);
                p.sendMessage(message.apply(p));
            });
        }
    }

    // ---------------------------------------------------------------- every second: the bars; every 5: the world

    void tick() {
        for (Wake w : wakes.values()) {
            long el = Duration.between(w.start, Instant.now()).toSeconds();
            Long est = estimateFor(w.world);
            w.waiters.forEach((id, bar) -> server.getPlayer(id).ifPresent(p -> {
                bar.name(Messages.waking(p, w.world, el, est));
                bar.progress(progress(el, est));
            }));
        }
    }

    void check() {
        Instant now = Instant.now();
        for (Wake w : wakes.values()) {
            Duration el = Duration.between(w.start, now);
            Optional<RegisteredServer> rs = server.getServer(w.world);
            if (rs.isPresent() && answers(rs.get())) {
                if (w.readyAt == null) {
                    w.readyAt = now;
                } else if (Duration.between(w.readyAt, now).compareTo(NOT_MOVED) > 0) {
                    end(w, p -> Messages.wakeReadyNotMoved(p, w.world));
                }
                continue;
            }
            ContainerRuntime.State st;
            try {
                st = runtime.state(w.world);
            } catch (IOException ex) {
                st = null;
            }
            if (st != null && st != ContainerRuntime.State.RUNNING && el.compareTo(START_FAILED) > 0) {
                log.warn("{} did not wake up (container {})", w.world, st.name().toLowerCase(java.util.Locale.ROOT));
                end(w, p -> Messages.wakeFailed(p, w.world));
            } else if (el.compareTo(TOO_LONG) > 0) {
                log.warn("{} is taking more than {} minutes to wake up", w.world, TOO_LONG.toMinutes());
                end(w, p -> Messages.wakeTooLong(p, w.world));
            }
        }
    }

    private static boolean on(Player p, String world) {
        return p.getCurrentServer().map(c -> c.getServerInfo().getName().equals(world)).orElse(false);
    }

    /** A real world answers the ping (not a Velocity: see WorldStatus); a world that answers tells ViaVersion its
     *  protocol (ViaProtocols: nothing without ViaVersion). */
    private boolean answers(RegisteredServer rs) {
        try {
            ServerPing ping = rs.ping().get(2, TimeUnit.SECONDS);
            if (ping.getVersion().getName().startsWith("Velocity")) {
                return false;
            }
            via.seen(rs.getServerInfo().getName(), ping);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private synchronized void load() {
        try {
            if (Files.exists(timesFile)) {
                Map<String, List<Long>> m = GSON.fromJson(Files.readString(timesFile, StandardCharsets.UTF_8),
                        new TypeToken<Map<String, List<Long>>>() { }.getType());
                if (m != null) {
                    m.forEach((k, v) -> times.put(k, new ArrayList<>(v)));
                }
            }
        } catch (IOException | RuntimeException e) {
            log.warn("unreadable wake times: starting without estimates");
        }
    }

    private synchronized void save() {
        try {
            Files.writeString(timesFile, GSON.toJson(times), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("wake times not saved: {}", e.getMessage());
        }
    }

    /** For the shutdown: no bar stays on a screen. */
    void shutdown() {
        for (Wake w : wakes.values()) {
            w.waiters.forEach((id, bar) -> server.getPlayer(id).ifPresent(p -> p.hideBossBar(bar)));
        }
        wakes.clear();
    }
}
