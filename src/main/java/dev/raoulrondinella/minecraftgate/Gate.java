package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.command.PlayerAvailableCommandsEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.player.GameProfileRequestEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * The gate. On every join it asks minecraft-access whether the name is active (falling back to the local copy when
 * the app is down); anyone who is not goes to the waiting room with a signed link, without commands or worlds, and is
 * sent away after a few minutes. Every few seconds it asks the app what changed: approvals (move to the lobby or
 * /login), bans, passwords.
 *
 * Order with the other plugins (priority Short.MAX_VALUE, above PostOrder.FIRST): PreLogin runs before LibreLogin
 * (LAST, which skips denied logins); ServerPreConnect runs before AutoStopper (NORMAL, which only looks at the server
 * in the result: the waiting room or no server means nothing to wake up).
 */
final class Gate {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    /** What the app said about a name, kept between PreLogin and Login. */
    private static final class Lookup {
        final Api.Player player;
        final boolean fromCache;
        final Instant at = Instant.now();
        volatile UUID mojang;

        Lookup(Api.Player player, boolean fromCache) {
            this.player = player;
            this.fromCache = fromCache;
        }
    }

    private final Object plugin;
    private final ProxyServer server;
    private final Logger log;
    private final GateConfig cfg;
    private final AccessClient client;
    private final WhitelistCache cache;
    private final LibreLoginBridge ll;
    private final LinkTokens tokens;
    private final Limits limits;
    private final SecurityEvents events;
    private final Map<String, Lookup> lookups = new ConcurrentHashMap<>();
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final AtomicBoolean syncing = new AtomicBoolean();
    private volatile boolean appDown;
    private volatile Instant lastAppWarning = Instant.EPOCH;

    Gate(Object plugin, ProxyServer server, Logger log, GateConfig cfg, AccessClient client, WhitelistCache cache,
         LibreLoginBridge ll, SecurityEvents events) {
        this.plugin = plugin;
        this.server = server;
        this.log = log;
        this.cfg = cfg;
        this.client = client;
        this.cache = cache;
        this.ll = ll;
        this.events = events;
        this.tokens = new LinkTokens(cfg.linkKey(), cfg.linkTtl(), Clock.systemUTC());
        this.limits = new Limits(cfg.limits(), Clock.systemUTC());
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    Optional<Session> session(String name) {
        return sessions.values().stream().filter(s -> s.name.equalsIgnoreCase(name)).findFirst();
    }

    // ---------------------------------------------------------------- joining

    @Subscribe(priority = Short.MAX_VALUE)
    public EventTask onPreLogin(PreLoginEvent e) {
        if (!e.getResult().isAllowed()) {
            return null;
        }
        InetAddress addr = e.getConnection().getRemoteAddress().getAddress();
        String ipKey = Net.limitKey(addr);
        String net = Net.reduced(addr);
        switch (limits.attempt(ipKey)) {
            case STARTED -> {
                log.warn("burst of joins from {}: blocked for {} min", net, cfg.limits().burstBlock().toMinutes());
                events.add("burst", null, null, net);
                e.setResult(PreLoginEvent.PreLoginComponentResult.denied(Messages.burst()));
                return null;
            }
            case BLOCKED -> {
                e.setResult(PreLoginEvent.PreLoginComponentResult.denied(Messages.burst()));
                return null;
            }
            default -> { }
        }
        String name = e.getUsername();
        if (!NAME.matcher(name).matches()) {
            return null; // LibreLogin rejects invalid names with its own message
        }
        return EventTask.async(() -> {
            Lookup l = lookup(name);
            String state = l.player.state();
            if (Api.BANNED.equals(state)) {
                events.add("denied", "banned", name, net);
                log.info("join denied from {}: banned", net);
                e.setResult(PreLoginEvent.PreLoginComponentResult.denied(Messages.banned()));
                return;
            }
            if (Api.RESERVED.equals(state)) {
                events.add("denied", "reserved", name, net);
                log.info("join denied from {}: reserved name", net);
                e.setResult(PreLoginEvent.PreLoginComponentResult.denied(Messages.reserved()));
                return;
            }
            if (l.player.active() && Api.OFFLINE.equals(l.player.kind())) {
                // before LibreLogin looks at the name: the offline account must already exist with its password,
                // otherwise the Mojang owner of the same name would be auto-registered as premium
                applyPassword(l.player);
            }
            lookups.put(key(name), l);
        });
    }

    /** Ask the app; if it does not answer, use the local copy (which has no passwords). */
    private Lookup lookup(String name) {
        try {
            Api.Player p = client.player(name);
            if (p == null || p.state() == null) {
                throw new IOException("empty answer");
            }
            cache.put(p);
            appUp();
            return new Lookup(p, false);
        } catch (IOException | RuntimeException ex) {
            appDown(ex);
            WhitelistCache.Entry en = cache.get(name);
            String state = cache.state(name);
            return new Lookup(new Api.Player(en != null ? en.name() : name, state, en != null ? en.kind() : null, null), true);
        }
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onProfile(GameProfileRequestEvent e) {
        Lookup l = lookups.get(key(e.getUsername()));
        if (l != null && e.isOnlineMode()) {
            l.mojang = e.getOriginalProfile().getId();
        }
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onLogin(LoginEvent e) {
        if (!e.getResult().isAllowed()) {
            return;
        }
        Player p = e.getPlayer();
        Lookup l = lookups.remove(key(p.getUsername()));
        if (l == null) {
            WhitelistCache.Entry en = cache.get(p.getUsername());
            l = new Lookup(new Api.Player(p.getUsername(), cache.state(p.getUsername()), en == null ? null : en.kind(), null), true);
        }
        InetAddress addr = p.getRemoteAddress().getAddress();
        String ipKey = Net.limitKey(addr);
        String net = Net.reduced(addr);
        boolean premium = p.isOnlineMode();
        if (l.player.active()) {
            String kind = l.player.kind();
            if (Api.PREMIUM.equals(kind) && !premium || Api.OFFLINE.equals(kind) && premium) {
                events.add("denied", "kind_mismatch", p.getUsername(), net);
                log.info("join denied from {}: wrong account type", net);
                e.setResult(ResultedEvent.ComponentResult.denied(premium ? Messages.needsOffline() : Messages.needsPremium()));
                return;
            }
            sessions.put(p.getUniqueId(), new Session(p.getUniqueId(), p.getUsername(), ipKey, net, premium, l.at, false));
            return;
        }
        if (Api.BANNED.equals(l.player.state())) {
            e.setResult(ResultedEvent.ComponentResult.denied(Messages.banned()));
            return;
        }
        if (Api.RESERVED.equals(l.player.state())) {
            e.setResult(ResultedEvent.ComponentResult.denied(Messages.reserved()));
            return;
        }
        if (!limits.enterPending(ipKey)) {
            events.add("denied", "wait_limit", p.getUsername(), net);
            log.info("waiting room full for {} (waiting: {})", net, limits.pendingTotal());
            e.setResult(ResultedEvent.ComponentResult.denied(Messages.tooMany()));
            cleanupLater(p.getUsername(), l.at);
            return;
        }
        if (!limits.issueLink(ipKey)) {
            limits.leavePending(ipKey);
            events.add("denied", "link_limit", p.getUsername(), net);
            log.info("too many links this hour from {}", net);
            e.setResult(ResultedEvent.ComponentResult.denied(Messages.tooMany()));
            cleanupLater(p.getUsername(), l.at);
            return;
        }
        Session s = new Session(p.getUniqueId(), p.getUsername(), ipKey, net, premium, l.at, true);
        s.link = cfg.linkBase() + tokens.issue(p.getUsername(), premium, p.getUniqueId(), l.mojang);
        sessions.put(p.getUniqueId(), s);
        log.info("new player waiting from {} ({}){}", net, premium ? "premium" : "offline",
                l.fromCache ? ", app down" : "");
    }

    @Subscribe
    public void onPostLogin(PostLoginEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null || !s.pending) {
            return;
        }
        Player p = e.getPlayer();
        s.kick = server.getScheduler().buildTask(plugin, () -> {
            if (s.pending) {
                p.disconnect(Messages.waitTimeout());
            }
        }).delay(cfg.waitTime().toMillis(), TimeUnit.MILLISECONDS).schedule();
        s.reminder = server.getScheduler().buildTask(plugin, () -> {
            if (s.pending && inWaitingRoom(p)) {
                p.sendMessage(Messages.link(p, s.link, minutesLeft(s)));
            }
        }).delay(1, TimeUnit.MINUTES).repeat(1, TimeUnit.MINUTES).schedule();
    }

    private long minutesLeft(Session s) {
        long left = cfg.waitTime().minus(Duration.between(s.joinedAt, Instant.now())).toSeconds();
        return Math.max(1, (left + 59) / 60);
    }

    private boolean inWaitingRoom(Player p) {
        return p.getCurrentServer().map(c -> c.getServerInfo().getName().equals(cfg.waitServer())).orElse(false);
    }

    // ---------------------------------------------------------------- waiting room

    @Subscribe(priority = Short.MAX_VALUE)
    public void onServerPreConnect(ServerPreConnectEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null && !s.pending) {
            return;
        }
        // waiting (or unknown to the plugin): only the waiting room. AutoStopper runs later and only looks at the
        // server in the result: the waiting room or no server means nothing to wake up.
        String target = e.getOriginalServer().getServerInfo().getName();
        if (target.equals(cfg.waitServer())) {
            return;
        }
        Optional<RegisteredServer> wait = server.getServer(cfg.waitServer());
        if (e.getPlayer().getCurrentServer().isEmpty() && wait.isPresent()) {
            e.setResult(ServerPreConnectEvent.ServerResult.allowed(wait.get()));
        } else {
            e.setResult(ServerPreConnectEvent.ServerResult.denied());
            e.getPlayer().sendMessage(Messages.waitingNoWorlds(e.getPlayer()));
        }
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null && s.pending && inWaitingRoom(e.getPlayer())) {
            e.getPlayer().sendMessage(Messages.link(e.getPlayer(), s.link, minutesLeft(s)));
        }
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onCommand(CommandExecuteEvent e) {
        if (e.getCommandSource() instanceof Player p) {
            Session s = sessions.get(p.getUniqueId());
            if (s == null || s.pending) {
                e.setResult(CommandExecuteEvent.CommandResult.denied());
                p.sendMessage(Messages.waitingNoWorlds(p));
            }
        }
    }

    @Subscribe
    public void onAvailableCommands(PlayerAvailableCommandsEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null || s.pending) {
            e.getRootNode().getChildren().clear();
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent e) {
        Session s = sessions.remove(e.getPlayer().getUniqueId());
        if (s == null) {
            return;
        }
        s.cancelTasks();
        if (s.pending) {
            limits.leavePending(s.ipKey);
            cleanupLater(s.name, s.seenAt);
        }
    }

    /**
     * The row LibreLogin created for a name that never got in (with its IP) goes away a few seconds after the player,
     * unless the name was approved in the meantime or is connected again.
     */
    private void cleanupLater(String name, Instant seenAt) {
        server.getScheduler().buildTask(plugin, () -> {
            if (!cache.active(name) && session(name).isEmpty()) {
                try {
                    ll.deleteIfCreatedSince(name, seenAt.minusSeconds(5));
                } catch (RuntimeException ex) {
                    log.warn("LibreLogin cleanup failed: {}", ex.getClass().getSimpleName());
                }
            }
        }).delay(3, TimeUnit.SECONDS).schedule();
    }

    void onWrongPassword(UUID uuid) {
        Session s = sessions.get(uuid);
        if (s != null) {
            events.add("wrong_password", null, s.name, s.net);
        }
    }

    // ---------------------------------------------------------------- sync with the app

    /** One round: changes from the app (approvals, bans, passwords) and the security events to send. */
    void syncOnce() {
        if (!syncing.compareAndSet(false, true)) {
            return;
        }
        try {
            Api.Sync sync = client.sync(cache.cursor());
            appUp();
            cache.apply(sync);
            if (sync.players() != null) {
                for (Api.Player p : sync.players()) {
                    handleChange(p);
                }
            }
            cache.saveIfDirty();
            events.flush(client);
        } catch (IOException | RuntimeException ex) {
            appDown(ex);
        } finally {
            limits.sweep();
            dropAbandonedJoins();
            syncing.set(false);
        }
    }

    /**
     * Joins that passed PreLogin but never reached Login (e.g. a premium name whose client did not complete the
     * Mojang handshake): LibreLogin already created a row for the name at PreLogin; remove it, like on disconnect.
     */
    private void dropAbandonedJoins() {
        Instant old = Instant.now().minusSeconds(120);
        for (Map.Entry<String, Lookup> e : lookups.entrySet()) {
            Lookup l = e.getValue();
            if (!l.at.isBefore(old) || !lookups.remove(e.getKey(), l)) {
                continue;
            }
            cleanupLater(l.player.name(), l.at);
        }
    }

    private void handleChange(Api.Player p) {
        if (p.active() && Api.OFFLINE.equals(p.kind())) {
            applyPassword(p);
        }
        Optional<Session> os = session(p.name());
        if (os.isEmpty()) {
            return;
        }
        Session s = os.get();
        Optional<Player> op = server.getPlayer(s.uuid);
        if (op.isEmpty()) {
            return;
        }
        Player player = op.get();
        if (p.active()) {
            if (s.pending) {
                promote(s, player, p);
            }
        } else if (Api.BANNED.equals(p.state())) {
            player.disconnect(Messages.banned());
        } else if (!s.pending) {
            player.disconnect(Messages.revoked());
        }
    }

    private void promote(Session s, Player player, Api.Player p) {
        if (Api.PREMIUM.equals(p.kind()) != s.premium) {
            player.disconnect(Messages.approvedOtherKind());
            return;
        }
        s.pending = false;
        s.cancelTasks();
        limits.leavePending(s.ipKey);
        log.info("a waiting player was approved ({})", s.premium ? "premium" : "offline");
        if (s.premium) {
            player.sendMessage(Messages.approvedPremium(player));
            server.getServer(cfg.lobbyServer()).ifPresent(l -> player.createConnectionRequest(l).fireAndForget());
        } else {
            player.sendMessage(Messages.approvedOffline(player));
        }
    }

    private void applyPassword(Api.Player p) {
        Api.Password pw = p.password();
        if (pw == null || pw.hash() == null || pw.version() <= cache.appliedPasswordVersion(p.name())) {
            return;
        }
        if (!Bcrypt.valid(pw.hash())) {
            log.warn("invalid password hash from the app: ignored");
            return;
        }
        try {
            LibreLoginBridge.Applied r = ll.applyPassword(p.name(), pw.hash());
            if (r == LibreLoginBridge.Applied.PREMIUM_CONFLICT) {
                log.warn("password not applied: the name is premium in LibreLogin");
                events.add("denied", "premium_conflict", p.name(), null);
                return;
            }
            cache.markPasswordApplied(p.name(), pw.version());
        } catch (RuntimeException ex) {
            log.warn("password not written to LibreLogin: {}", ex.getClass().getSimpleName());
        }
    }

    private void appUp() {
        if (appDown) {
            appDown = false;
            log.info("minecraft-access is answering again");
        }
    }

    private void appDown(Exception ex) {
        if (!appDown || lastAppWarning.isBefore(Instant.now().minus(Duration.ofMinutes(10)))) {
            log.warn("minecraft-access is not answering ({}): using the local copy ({} names)", ex.getMessage(), cache.size());
            lastAppWarning = Instant.now();
        }
        appDown = true;
    }

    // ---------------------------------------------------------------- for the panel commands

    boolean kick(String name, Component reason) {
        Optional<Player> p = server.getPlayer(name);
        p.ifPresent(x -> x.disconnect(reason));
        return p.isPresent();
    }

    void shutdown() {
        sessions.values().forEach(Session::cancelTasks);
        try {
            cache.saveIfDirty();
        } catch (IOException ex) {
            log.warn("local copy not saved: {}", ex.getMessage());
        }
    }
}
