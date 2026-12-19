package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyPreShutdownEvent;
import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Restart notice: a deploy that is about to restart the proxy (ferraglia, compose/minecraft-game/deploy.sh) warns the
 * players first, and the restart itself says why instead of Velocity's bare "Proxy shutting down".
 *
 * <p>Request: the deploy writes the file {@code update-notice} in the plugin folder, one line with the seconds of the
 * countdown (clamped to 5-120). The gate looks for it every second. A request older than {@link #STALE} (written while
 * the proxy was down) is removed and ignored. Otherwise it is removed (so the deploy knows a gate took it) and:
 * <ul>
 *   <li>nobody on the proxy: the answer at once;</li>
 *   <li>else a countdown for everybody on the proxy (lobby, waiting room, worlds): a boss bar refreshed every second,
 *   a chat line with the reason at the start, at 30 and at 10 seconds, a title at the start and for the last 5
 *   seconds; it ends early when the last player leaves.</li>
 * </ul>
 * Answer: the file {@code update-notice.done}, {@code players=<n>} (players online when the request came), written when
 * the countdown is over; the deploy then saves the worlds and restarts the proxy. After the countdown the bar says
 * "restarting now" until the proxy goes down, at most {@link #AFTER} (a deploy that failed afterwards).
 *
 * <p>Shutdown: on {@link ProxyPreShutdownEvent} (Velocity fires it after it stops accepting connections and before it
 * disconnects everybody with its own text; {@code ProxyShutdownEvent} only comes after that) every player is
 * disconnected with the update text if a request came within {@link #RECENT}, a generic restart text otherwise.
 */
final class UpdateNotice {
    static final String REQUEST = "update-notice";
    static final String DONE = "update-notice.done";
    static final int MIN_SECONDS = 5;
    static final int MAX_SECONDS = 120;
    static final Duration STALE = Duration.ofSeconds(30);
    static final Duration RECENT = Duration.ofMinutes(10);
    static final Duration AFTER = Duration.ofSeconds(60);

    private final Logger log;
    private final Path dir;
    private final Supplier<Collection<Player>> players;
    private final Clock clock;

    /** players with a bar of the current countdown */
    private final Map<UUID, Shown> bars = new HashMap<>();
    private Instant end;            // end of the countdown, null = none
    private int total;
    private int startPlayers;
    private long lastLeft = -1;
    private Instant lastRequest;    // the last request taken, for the text at shutdown

    private record Shown(Player player, BossBar bar) {}

    UpdateNotice(Logger log, Path dataDir, Supplier<Collection<Player>> players, Clock clock) {
        this.log = log;
        this.dir = dataDir;
        this.players = players;
        this.clock = clock;
    }

    /** Seconds of a request: one integer, clamped to 5-120; null if it is not a number. */
    static Integer parseSeconds(String body) {
        try {
            int s = Integer.parseInt(body == null ? "" : body.trim());
            return Math.max(MIN_SECONDS, Math.min(MAX_SECONDS, s));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * A chat line at the start (before = -1) and when the seconds left reach 30 and 10 (only those below the start);
     * "reach", not "equal": a tick that comes late and skips a second still says it.
     */
    static boolean chatAt(long before, long left, int total) {
        if (before < 0) {
            return true;
        }
        for (int mark : new int[]{30, 10}) {
            if (mark < total && before > mark && left <= mark) {
                return true;
            }
        }
        return false;
    }

    /** A title with the number for each of the last 5 seconds (the title at the start is apart). */
    static boolean titleAt(long left, int total) {
        return left >= 1 && left <= 5 && left < total;
    }

    /** Every second, from the scheduler: a new request, then the countdown. */
    synchronized void tick() {
        Instant now = clock.instant();
        takeRequest(now);
        if (end == null) {
            return;
        }
        long left = Math.max(0, (Duration.between(now, end).toMillis() + 999) / 1000);
        Collection<Player> online = players.get();
        if (left > 0 && online.isEmpty()) {
            log.info("restart notice: nobody left online, countdown over");
            end = now;
            left = 0;
        }
        if (left > 0) {
            countdown(online, left);
        } else if (lastLeft != 0) {
            for (Player p : online) {
                show(p, 0).name(Messages.restartBar(p, 0));
            }
            lastLeft = 0;
            answer(startPlayers);
        } else if (now.isAfter(end.plus(AFTER))) {
            clear();
            end = null;
        } else {
            for (Player p : online) {
                show(p, 0);
            }
        }
    }

    private void takeRequest(Instant now) {
        Path req = dir.resolve(REQUEST);
        String body;
        Instant written;
        try {
            written = Files.getLastModifiedTime(req).toInstant();
            body = Files.readString(req, StandardCharsets.UTF_8);
            Files.deleteIfExists(req);
        } catch (NoSuchFileException e) {
            return;
        } catch (IOException e) {
            log.warn("restart notice: unreadable request ({}), ignored", e.getMessage());
            return;
        }
        if (written.isBefore(now.minus(STALE))) {
            log.info("restart notice: request older than {} s, ignored", STALE.toSeconds());
            return;
        }
        Integer s = parseSeconds(body);
        if (s == null) {
            log.warn("restart notice: the request is not a number of seconds, ignored");
            return;
        }
        lastRequest = now;
        int n = players.get().size();
        if (end != null && lastLeft != 0) {
            log.info("restart notice: a countdown is already running, the new request waits for it");
            return;     // the running countdown answers
        }
        clear();
        if (n == 0) {
            end = null;
            answer(0);
            log.info("restart notice: nobody online, no countdown");
            return;
        }
        total = s;
        startPlayers = n;
        end = now.plusSeconds(s);
        lastLeft = -1;
        log.info("restart notice: {} s countdown for {} players", s, n);
    }

    private void countdown(Collection<Player> online, long left) {
        boolean newSecond = left != lastLeft;
        for (Player p : online) {
            Shown had = bars.get(p.getUniqueId());
            boolean fresh = had == null || had.player() != p;
            BossBar bar = show(p, left);
            if (!newSecond && !fresh) {
                continue;
            }
            bar.name(Messages.restartBar(p, left));
            bar.progress(Math.max(0f, Math.min(1f, (float) left / total)));
            bar.color(left <= 10 ? BossBar.Color.RED : BossBar.Color.YELLOW);
            boolean chat = newSecond && chatAt(lastLeft, left, total);
            if (chat || fresh) {
                p.sendMessage(Messages.restartChat(p, left));   // and once to who joins during the countdown
            }
            if (newSecond && titleAt(left, total) || fresh && lastLeft < 0) {
                p.showTitle(lastLeft < 0
                        ? Title.title(Messages.restartTitle(p), Messages.restartSubtitle(p, left),
                                Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(3), Duration.ofMillis(500)))
                        : Title.title(Messages.restartNumber(left), Messages.restartTitle(p),
                                Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ZERO)));
            }
        }
        // players gone: their bar is forgotten (Velocity drops it with the connection)
        bars.values().removeIf(s -> !s.player().isActive());
        lastLeft = left;
    }

    /** The bar of a player, shown if it is not yet. */
    private BossBar show(Player p, long left) {
        Shown s = bars.get(p.getUniqueId());
        if (s == null || s.player() != p) {        // new, or the same player joined again
            BossBar bar = BossBar.bossBar(Messages.restartBar(p, left), total == 0 ? 1f : Math.min(1f, (float) left / total),
                    left <= 10 ? BossBar.Color.RED : BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            p.showBossBar(bar);
            s = new Shown(p, bar);
            bars.put(p.getUniqueId(), s);
        }
        return s.bar();
    }

    private void clear() {
        for (Iterator<Shown> it = bars.values().iterator(); it.hasNext(); ) {
            Shown s = it.next();
            try {
                s.player().hideBossBar(s.bar());
            } catch (RuntimeException e) {
                // gone
            }
            it.remove();
        }
    }

    private void answer(int n) {
        Path done = dir.resolve(DONE);
        Path tmp = dir.resolve(DONE + ".tmp");
        try {
            Files.writeString(tmp, "players=" + n + "\n", StandardCharsets.UTF_8);
            Files.move(tmp, done, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warn("restart notice: answer not written ({}): the deploy waits for its timeout", e.getMessage());
        }
    }

    /** Is the shutdown a deploy's restart (a request within the last 10 minutes)? */
    synchronized boolean updating() {
        return lastRequest != null && !clock.instant().isAfter(lastRequest.plus(RECENT));
    }

    @Subscribe
    public void onPreShutdown(ProxyPreShutdownEvent e) {
        boolean update = updating();
        List<Player> all = List.copyOf(players.get());
        for (Player p : all) {
            try {
                p.disconnect(update ? Messages.updateKick(p) : Messages.restartKick(p));
            } catch (RuntimeException ex) {
                // Velocity disconnects it with its own text right after
            }
        }
        if (!all.isEmpty()) {
            log.info("shutdown: {} players disconnected with the {} text", all.size(), update ? "update" : "restart");
        }
    }
}
