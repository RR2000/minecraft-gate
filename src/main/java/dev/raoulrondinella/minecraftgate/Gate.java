package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonObject;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.command.PlayerAvailableCommandsEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/**
 * The gate. On every join it asks minecraft-access what changed (GET /names after the last version) and decides from
 * its local copy, which also covers the app being down. Anyone who is not active goes to the waiting room with a
 * signed link, without commands or worlds, and is sent away after a few minutes. The same sync runs every few
 * seconds: approvals (move to the lobby or /login), suspensions, passwords, operator flags.
 *
 * Order with the other plugins (priority Short.MAX_VALUE, above PostOrder.FIRST): ServerPreConnect runs before
 * AutoStopper (NORMAL, which only looks at the server in the result: the waiting room or no server means nothing to
 * wake up). PreLogin runs after Floodgate (EARLY, which marks Bedrock joins "force offline mode") and before
 * LibreLogin (LAST, which skips denied logins).
 *
 * Bedrock (Geyser + Floodgate on the proxy): at PreLogin a Bedrock join still has the bare gamertag, which may be the
 * spelling of a Java name: nothing is looked up or written for it. From Login on it has Floodgate's name (".Gamertag")
 * and UUID; the app keeps such names as premium (Xbox proved the identity), LibreLogin lets them in without a
 * password, and the waiting room shows a short code to type on the site instead of a link.
 *
 * Bedrock and Java as one player (BedrockLinks): a Bedrock name its owner linked to one of their Java names on the site
 * is let in by Floodgate as that Java name, with its CRACKED UUID (FloodgateHook, during Floodgate's handshake). At
 * Login such a join is checked again against the local copy. A Java join with the name and UUID a Bedrock player
 * plays as, while Floodgate still counts that UUID as its own (online, or a few seconds after leaving), is refused:
 * LibreLogin would take it for the Bedrock player and skip the password.
 */
final class Gate {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    /** A join between PreLogin and Login. */
    private record Lookup(String name, Instant at, boolean fromCache) {}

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
    private final Messages messages;
    private final Map<String, Lookup> lookups = new ConcurrentHashMap<>();
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    /** passwords not written to LibreLogin yet (failed write): retried every round, memory only */
    private final Map<String, Api.Name> passwordRetry = new ConcurrentHashMap<>();
    private final Object syncLock = new Object();
    private volatile BiConsumer<String, Boolean> operatorHandler = (n, v) -> { };
    private volatile boolean appDown;
    private final boolean floodgate;
    /** Floodgate's side: links in the handshake, who it counts as its player (NONE without Floodgate) */
    private final BedrockBridge bridge;
    /** joins Floodgate marked at PreLogin (by connection address), until their Login */
    private final Map<SocketAddress, Instant> floodgateJoins = new ConcurrentHashMap<>();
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
        this.messages = new Messages(cfg.siteUrl());
        this.tokens = new LinkTokens(cfg.linkKey(), cfg.linkTtl(), Clock.systemUTC());
        this.limits = new Limits(cfg.limits(), Clock.systemUTC());
        this.floodgate = server.getPluginManager().isLoaded("floodgate");
        BedrockBridge b = BedrockBridge.NONE;
        if (floodgate) {
            log.info("Floodgate found: Bedrock players get a code in the waiting room");
            try {
                b = floodgateHook(log);
                b.install(cache::get);
            } catch (RuntimeException | LinkageError ex) {
                log.warn("Floodgate API not usable ({}): Bedrock names are never linked to Java ones",
                        ex.getClass().getSimpleName());
                b = BedrockBridge.NONE;
            }
        }
        this.bridge = b;
    }

    /** Only called with Floodgate on the proxy: FloodgateHook needs its classes. */
    private static BedrockBridge floodgateHook(Logger log) {
        return new FloodgateHook(log);
    }

    Messages messages() {
        return messages;
    }

    /** Floodgate (Bedrock forms, links), or NONE. */
    BedrockBridge bridge() {
        return bridge;
    }

    void onOperatorChange(BiConsumer<String, Boolean> handler) {
        this.operatorHandler = handler;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    Optional<Session> session(String name) {
        return sessions.values().stream().filter(s -> s.name.equalsIgnoreCase(name)).findFirst();
    }

    /** Past the gate: an active name, not in the waiting room. */
    boolean mayPlay(Player p) {
        Session s = sessions.get(p.getUniqueId());
        return s != null && !s.pending;
    }

    Collection<Session> sessions() {
        return sessions.values();
    }

    // ---------------------------------------------------------------- joining

    /** After Floodgate (EARLY = Short.MAX_VALUE / 2), before LibreLogin (LAST). */
    static final short PRE_LOGIN_PRIORITY = Short.MAX_VALUE / 4;

    @Subscribe(priority = PRE_LOGIN_PRIORITY)
    public EventTask onPreLogin(PreLoginEvent e) {
        if (!e.getResult().isAllowed()) {
            return null;
        }
        InetAddress addr = e.getConnection().getRemoteAddress().getAddress();
        String ip = addr.getHostAddress();
        String ipKey = Net.limitKey(addr);
        String net = Net.reduced(addr);
        String name = e.getUsername();
        switch (limits.attempt(ipKey)) {
            case STARTED -> {
                log.warn("burst of joins from {}: blocked for {} min", net, cfg.limits().burstBlock().toMinutes());
                events.add("too_many_attempts", NAME.matcher(name).matches() ? name : null, ip);
                e.setResult(PreLoginEvent.PreLoginComponentResult.denied(messages.burst()));
                return null;
            }
            case BLOCKED -> {
                e.setResult(PreLoginEvent.PreLoginComponentResult.denied(messages.burst()));
                return null;
            }
            default -> { }
        }
        if (floodgate && e.getResult().isForceOfflineMode()) {
            // Bedrock: the bare gamertag, not the name it will play with (see the class comment); Login needs to know
            // that this connection came through Floodgate
            floodgateJoins.put(e.getConnection().getRemoteAddress(), Instant.now());
            return null;
        }
        if (!NAME.matcher(name).matches()) {
            return null; // LibreLogin rejects invalid names with its own message
        }
        return EventTask.async(() -> {
            boolean fresh = syncNow();
            Admission a = admission(cache.get(name), name, false);
            if (a == Admission.SUSPENDED) {
                events.add("suspended", name, ip);
                log.info("join denied from {}: suspended", net);
                e.setResult(PreLoginEvent.PreLoginComponentResult.denied(messages.banned(null)));
                return;
            }
            if (a == Admission.WRONG_CASE) {
                events.add("reserved_wrong_case", name, ip);
                log.info("join denied from {}: reserved name with another spelling", net);
                e.setResult(PreLoginEvent.PreLoginComponentResult.denied(messages.reservedSpelling(null, cache.get(name).name())));
                return;
            }
            // an offline name of the app (reserved, claimed, active) gets its offline LibreLogin row now, before
            // LibreLogin looks at the name: otherwise, if a Mojang account has the same name, LibreLogin registers
            // it as premium and the offline player is asked for the original account
            WhitelistCache.Entry en = cache.get(name);
            if (keepsOfflineRow(en)) {
                ensureOffline(en.name());
            }
            lookups.put(key(name), new Lookup(name, Instant.now(), !fresh));
        });
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onLogin(LoginEvent e) {
        if (!e.getResult().isAllowed()) {
            return;
        }
        Player p = e.getPlayer();
        InetAddress addr = p.getRemoteAddress().getAddress();
        String ip = addr.getHostAddress();
        String ipKey = Net.limitKey(addr);
        String net = Net.reduced(addr);
        boolean viaFloodgate = floodgate && floodgateJoins.remove(p.getRemoteAddress()) != null;
        if (floodgate && !viaFloodgate && bridge.isFloodgatePlayer(p.getUniqueId())) {
            // a Java client with the name and UUID a Bedrock player plays as (see the class comment)
            events.add("bedrock_link_busy", p.getUsername(), ip);
            lookups.remove(key(p.getUsername()));
            log.info("join denied from {}: that player is in from Bedrock right now", net);
            e.setResult(ResultedEvent.ComponentResult.denied(messages.linkedBusy(p)));
            return;
        }
        boolean bedrock = LinkCodes.bedrock(floodgate, p.getUniqueId(), p.getUsername());
        if (viaFloodgate && !bedrock) {
            onLinkedLogin(e, p, ip, ipKey, net);
            return;
        }
        Lookup l = lookups.remove(key(p.getUsername()));
        if (l == null) {
            // a Floodgate join skips the PreLogin lookup on purpose (it never asks the app): not "app down"
            l = new Lookup(p.getUsername(), Instant.now(), !viaFloodgate);
        }
        boolean premium = p.isOnlineMode() || bedrock;
        WhitelistCache.Entry en = cache.get(p.getUsername());
        if (bedrock && BedrockLinks.otherXbox(en, p.getUniqueId())) {
            events.add("bedrock_other_xbox", p.getUsername(), ip);
            log.info("join denied from {}: a Bedrock name of another Xbox account", net);
            e.setResult(ResultedEvent.ComponentResult.denied(messages.otherXbox(p)));
            return;
        }
        if (bedrock && bridge != BedrockBridge.NONE && BedrockLinks.forJoin(en, p.getUniqueId()) != null) {
            // linked on the site after the handshake read the local copy: the next join plays as the Java name
            e.setResult(ResultedEvent.ComponentResult.denied(messages.joinAgainLinked(p, en.linkedName())));
            return;
        }
        switch (admission(en, p.getUsername(), premium)) {
            case PLAY -> {
                sessions.put(p.getUniqueId(), new Session(p.getUniqueId(), p.getUsername(), ip, ipKey, net, premium, bedrock,
                        l.at(), false));
                return;
            }
            case WRONG_TYPE -> {
                events.add(en.premium() ? "premium_name_offline" : "offline_name_premium", p.getUsername(), ip);
                log.info("join denied from {}: wrong account type", net);
                e.setResult(ResultedEvent.ComponentResult.denied(premium ? messages.needsOffline(p) : messages.needsPremium(p)));
                return;
            }
            case SUSPENDED -> {
                e.setResult(ResultedEvent.ComponentResult.denied(messages.banned(p)));
                return;
            }
            case WRONG_CASE -> {
                e.setResult(ResultedEvent.ComponentResult.denied(messages.reservedSpelling(p, en.name())));
                return;
            }
            case WAIT -> { }
        }
        if (!limits.enterPending(ipKey)) {
            events.add("waiting_room_full", p.getUsername(), ip);
            log.info("waiting room full for {} (waiting: {})", net, limits.pendingTotal());
            e.setResult(ResultedEvent.ComponentResult.denied(messages.tooMany(p)));
            cleanupLater(p.getUsername(), l.at());
            return;
        }
        if (!limits.issueLink(ipKey)) {
            limits.leavePending(ipKey);
            events.add("too_many_links", p.getUsername(), ip);
            log.info("too many links this hour from {}", net);
            e.setResult(ResultedEvent.ComponentResult.denied(messages.tooMany(p)));
            cleanupLater(p.getUsername(), l.at());
            return;
        }
        Session s = new Session(p.getUniqueId(), p.getUsername(), ip, ipKey, net, premium, bedrock, l.at(), true);
        s.link = cfg.linkBase() + tokens.issue(p.getUsername(), premium);
        sessions.put(p.getUniqueId(), s);
        if (bedrock) {
            sendCode(s);
        }
        log.info("new player waiting from {} ({}{}){}", net, bedrock ? "bedrock" : premium ? "premium" : "offline",
                en == null ? "" : ", " + en.status(), l.fromCache() ? ", app down" : "");
    }

    /** A join Floodgate let in as a Java name: the link must still hold in the local copy, the Java name be active. */
    private void onLinkedLogin(LoginEvent e, Player p, String ip, String ipKey, String net) {
        BedrockBridge.LinkedJoin lj = bridge.linked(p.getUniqueId());
        WhitelistCache.Entry b = lj == null ? null : cache.get(lj.bedrockName());
        switch (BedrockLinks.admission(b, cache.get(p.getUsername()), lj == null ? null : lj.floodgateId(),
                p.getUsername(), p.getUniqueId())) {
            case PLAY -> {
                sessions.put(p.getUniqueId(), new Session(p.getUniqueId(), p.getUsername(), ip, ipKey, net, true, true,
                        Instant.now(), false, lj.bedrockName()));
                log.info("a Bedrock player joined from {} as the Java name it is linked to", net);
            }
            case SUSPENDED -> {
                events.add("suspended", p.getUsername(), ip);
                e.setResult(ResultedEvent.ComponentResult.denied(messages.banned(p)));
            }
            case NOT_ACTIVE -> {
                log.info("join denied from {}: the linked Java name is not active", net);
                e.setResult(ResultedEvent.ComponentResult.denied(messages.linkedNotActive(p)));
            }
            case NO_LINK -> {
                events.add("bedrock_link_unknown", p.getUsername(), ip);
                log.info("join denied from {}: a Bedrock link the app does not have (any more)", net);
                e.setResult(ResultedEvent.ComponentResult.denied(messages.linkChanged(p)));
            }
        }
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
                p.disconnect(requested(s.name) ? messages.waitTimeoutRequested(p) : messages.waitTimeout(p));
            }
        }).delay(cfg.waitTime().toMillis(), TimeUnit.MILLISECONDS).schedule();
        s.reminder = server.getScheduler().buildTask(plugin, () -> {
            if (s.pending && inWaitingRoom(p)) {
                p.sendMessage(waitingMessage(p, s));
            }
        }).delay(1, TimeUnit.MINUTES).repeat(1, TimeUnit.MINUTES).schedule();
    }

    /** What a join gets, from the local copy of the names. */
    enum Admission { PLAY, WAIT, SUSPENDED, WRONG_TYPE, WRONG_CASE }

    /**
     * Active names play (with the right account type), suspended ones stay out. Everything else waits in the waiting
     * room with a link, never in a world: new names, requested, rejected, and reserved names of the old crew, whose
     * link is a claim (same name, same offline UUID: inventory and builds are still there once approved). A reserved
     * name only with the exact spelling of the reservation: the offline UUID depends on the case, another spelling would
     * be another player in the worlds.
     */
    static Admission admission(WhitelistCache.Entry en, String name, boolean premium) {
        if (en == null) {
            return Admission.WAIT;
        }
        if (en.active()) {
            return en.premium() == premium ? Admission.PLAY : Admission.WRONG_TYPE;
        }
        if (Api.SUSPENDED.equals(en.status())) {
            return Admission.SUSPENDED;
        }
        if (Api.RESERVED.equals(en.status()) && !en.name().equals(name)) {
            return Admission.WRONG_CASE;
        }
        return Admission.WAIT;
    }

    /**
     * Names the app knows as offline accounts: reserved for the old crew (the admin said which ones are offline),
     * claimed or requested from an offline client, active offline. Their LibreLogin row must exist and be offline
     * before the join, and it is never removed when a waiting player leaves.
     */
    static boolean keepsOfflineRow(WhitelistCache.Entry en) {
        return en != null && !en.premium()
                && (Api.RESERVED.equals(en.status()) || Api.REQUESTED.equals(en.status()) || en.active());
    }

    private void ensureOffline(String name) {
        try {
            switch (ll.ensureOffline(name)) {
                case CREATED -> log.info("offline LibreLogin account created for a name of the app");
                case TURNED_OFFLINE -> log.warn("LibreLogin account of an offline name was premium: now offline");
                case RESPELLED -> log.info("LibreLogin account of an offline name had another spelling: replaced");
                case PRESENT -> { }
            }
        } catch (RuntimeException ex) {
            log.warn("offline LibreLogin account not checked: {}", ex.getClass().getSimpleName());
        }
    }

    /** The name was linked on the site and waits for an approver (status "requested" from GET /names). */
    private boolean requested(String name) {
        return Api.REQUESTED.equals(cache.status(name));
    }

    /** In the waiting room: the link to click, or "request sent, wait here" once the request exists. */
    private Component waitingMessage(Player p, Session s) {
        if (requested(s.name)) {
            return messages.requestSent(p, minutesLeft(s));
        }
        boolean reserved = Api.RESERVED.equals(cache.status(s.name));
        String code = s.code;
        return code != null ? messages.code(p, LinkCodes.shown(code), minutesLeft(s), reserved)
                : messages.link(p, s.link, minutesLeft(s), reserved);
    }

    /** The code of a Bedrock player goes to the app first; until it is there (or if the app is down) the link shows. */
    private void sendCode(Session s) {
        String code = LinkCodes.generate();
        String token = s.link.substring(cfg.linkBase().length());
        server.getScheduler().buildTask(plugin, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("code", code);
            body.addProperty("token", token);
            try {
                client.linkCode(body);
                if (s.pending && sessions.get(s.uuid) == s) {
                    s.code = code;
                } else {
                    dropCode(code);
                }
            } catch (IOException ex) {
                log.warn("Bedrock code not sent to the app ({}): the link is shown instead", ex.getMessage());
            }
        }).schedule();
    }

    /** The code is forgotten as soon as its waiting player leaves or gets in. */
    private void dropCode(Session s) {
        String code = s.code;
        s.code = null;
        if (code != null) {
            server.getScheduler().buildTask(plugin, () -> dropCode(code)).schedule();
        }
    }

    private void dropCode(String code) {
        JsonObject body = new JsonObject();
        body.addProperty("code", code);
        body.addProperty("drop", true);
        try {
            client.linkCode(body);
        } catch (IOException ex) {
            log.warn("Bedrock code not dropped ({}): it expires by itself", ex.getMessage());
        }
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
            e.getPlayer().sendMessage(messages.waitingNoWorlds(e.getPlayer()));
        }
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null && s.pending && inWaitingRoom(e.getPlayer())) {
            e.getPlayer().sendMessage(waitingMessage(e.getPlayer(), s));
        }
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onCommand(CommandExecuteEvent e) {
        if (e.getCommandSource() instanceof Player p) {
            Session s = sessions.get(p.getUniqueId());
            if (s == null || s.pending) {
                e.setResult(CommandExecuteEvent.CommandResult.denied());
                p.sendMessage(messages.waitingNoWorlds(p));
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
        dropCode(s);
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
            if (!cache.active(name) && !keepsOfflineRow(cache.get(name)) && session(name).isEmpty()) {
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
            events.add("wrong_password", s.name, s.ip);
        }
    }

    // ---------------------------------------------------------------- sync with the app

    /** Asks the app what changed and applies it. false if the app did not answer (the local copy stays). */
    boolean syncNow() {
        synchronized (syncLock) {
            try {
                Api.Names page;
                do {
                    page = client.names(cache.cursor());
                    List<WhitelistCache.Entry> before = cache.apply(page);
                    for (int i = 0; i < page.names().size(); i++) {
                        handleChange(page.names().get(i), before.get(i));
                    }
                } while (page.more() && !page.names().isEmpty());
                appUp();
                return true;
            } catch (IOException | RuntimeException ex) {
                appDown(ex);
                return false;
            } finally {
                passwordRetry.values().forEach(this::applyPassword);
                for (WhitelistCache.Entry en : cache.operatorChanges()) {
                    boolean want = en.operator() && en.active();
                    operatorHandler.accept(en.name(), want);
                    cache.markOperatorApplied(en.name(), want);
                }
                try {
                    cache.saveIfDirty();
                } catch (IOException ex) {
                    log.warn("local copy not saved: {}", ex.getMessage());
                }
            }
        }
    }

    /** One periodic round: sync, refused logins, housekeeping. */
    void roundOnce() {
        if (syncNow()) {
            try {
                events.flush(client);
            } catch (IOException ex) {
                appDown(ex);
            }
        }
        limits.sweep();
        dropAbandonedJoins();
        Instant old = Instant.now().minusSeconds(120);
        floodgateJoins.values().removeIf(at -> at.isBefore(old));
    }

    /**
     * Joins that passed PreLogin but never reached Login (e.g. a premium name whose client did not complete the
     * Mojang handshake): LibreLogin already created a row for the name at PreLogin; remove it, like on disconnect.
     */
    private void dropAbandonedJoins() {
        Instant old = Instant.now().minusSeconds(120);
        for (Map.Entry<String, Lookup> e : lookups.entrySet()) {
            Lookup l = e.getValue();
            if (l.at().isBefore(old) && lookups.remove(e.getKey(), l)) {
                cleanupLater(l.name(), l.at());
            }
        }
    }

    private void handleChange(Api.Name n, WhitelistCache.Entry old) {
        if (n.active() && !n.premium() && n.password() != null) {
            applyPassword(n);
        }
        if (n.name().startsWith(LinkCodes.BEDROCK_PREFIX)) {
            relink(n, old);
        }
        Optional<Session> os = session(n.name());
        if (os.isEmpty()) {
            return;
        }
        Session s = os.get();
        Optional<Player> op = server.getPlayer(s.uuid);
        if (op.isEmpty()) {
            return;
        }
        Player player = op.get();
        if (n.active()) {
            if (s.pending) {
                promote(s, player, n.premium());
            }
        } else if (Api.REQUESTED.equals(n.status())) {
            // the player has just confirmed on the site: say at once that there is nothing more to click
            if (s.pending && (old == null || !Api.REQUESTED.equals(old.status())) && inWaitingRoom(player)) {
                player.sendMessage(messages.requestSent(player, minutesLeft(s)));
            }
        } else if (Api.SUSPENDED.equals(n.status())) {
            player.disconnect(messages.banned(player));
        } else if (!s.pending) {
            player.disconnect(messages.revoked(player));
        }
    }

    /**
     * A Bedrock name whose link changed (linked, separated, another Java name, another Xbox account) or that stopped
     * being active: whoever plays from it right now, as itself or as the Java name, joins again and gets the new state.
     */
    private void relink(Api.Name n, WhitelistCache.Entry old) {
        String was = old == null ? null : old.linkedName();
        String now = n.linked() == null ? null : n.linked().name();
        boolean changed = !Objects.equals(was, now)
                || !Objects.equals(old == null ? null : old.bedrockId(), n.bedrock_id());
        for (Session s : sessions.values()) {
            boolean fromIt = n.name().equalsIgnoreCase(s.linkedFrom)
                    || (s.bedrock && s.linkedFrom == null && n.name().equalsIgnoreCase(s.name) && now != null);
            if (!fromIt || (!changed && n.active())) {
                continue;
            }
            server.getPlayer(s.uuid).ifPresent(pl -> pl.disconnect(Api.SUSPENDED.equals(n.status())
                    ? messages.banned(pl) : messages.linkChanged(pl)));
        }
    }

    /** "lobby" command from the panel: after a fresh sync, a waiting approved player goes on. */
    boolean promoteIfApproved(String name) {
        syncNow();
        Optional<Session> os = session(name);
        WhitelistCache.Entry en = cache.get(name);
        if (os.isEmpty() || en == null || !en.active()) {
            return false;
        }
        Session s = os.get();
        Optional<Player> p = server.getPlayer(s.uuid);
        if (s.pending && p.isPresent()) {
            promote(s, p.get(), en.premium());
        }
        return true;
    }

    private synchronized void promote(Session s, Player player, boolean premiumName) {
        if (!s.pending) {
            return;
        }
        if (premiumName != s.premium) {
            player.disconnect(messages.approvedOtherKind(player));
            return;
        }
        s.pending = false;
        dropCode(s);
        s.cancelTasks();
        limits.leavePending(s.ipKey);
        log.info("a waiting player was approved ({})", s.premium ? "premium" : "offline");
        if (s.premium) {
            player.sendMessage(messages.approvedPremium(player));
            server.getServer(cfg.lobbyServer()).ifPresent(l -> player.createConnectionRequest(l).fireAndForget());
        } else {
            player.sendMessage(messages.approvedOffline(player));
        }
    }

    private void applyPassword(Api.Name n) {
        if (n.version() <= cache.appliedPasswordVersion(n.name())) {
            passwordRetry.remove(key(n.name()));
            return;
        }
        if (!Bcrypt.valid(n.password())) {
            log.warn("invalid password hash from the app: ignored");
            passwordRetry.remove(key(n.name()));
            return;
        }
        try {
            LibreLoginBridge.Applied r = ll.applyPassword(n.name(), n.password());
            passwordRetry.remove(key(n.name()));
            if (r == LibreLoginBridge.Applied.TURNED_OFFLINE) {
                log.warn("LibreLogin account of an active offline name was premium: now offline, password applied");
            }
            cache.markPasswordApplied(n.name(), n.version());
        } catch (RuntimeException ex) {
            passwordRetry.put(key(n.name()), n);
            log.warn("password not written to LibreLogin, retrying: {}", ex.getClass().getSimpleName());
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
            log.warn("minecraft-access is not answering ({}): using the local copy ({} active names)", ex.getMessage(),
                    cache.activeCount());
            lastAppWarning = Instant.now();
        }
        appDown = true;
    }

    // ---------------------------------------------------------------- for the panel commands

    boolean kick(String name, String reason) {
        Optional<Player> p = server.getPlayer(name);
        p.ifPresent(x -> x.disconnect(messages.kicked(x, reason)));
        return p.isPresent();
    }

    void shutdown() {
        bridge.uninstall();
        sessions.values().forEach(Session::cancelTasks);
        try {
            cache.saveIfDirty();
        } catch (IOException ex) {
            log.warn("local copy not saved: {}", ex.getMessage());
        }
    }
}
