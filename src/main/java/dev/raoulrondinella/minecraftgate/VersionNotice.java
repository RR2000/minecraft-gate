package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which Minecraft the worlds run, and whether a newer one is out, told by the proxy instead of Paper's own
 * {@code /version} (Paper only checks its own stable channel: on 20/12/2026 it said "You are running the latest version"
 * on 26.3 while Minecraft 26.4.1 was out and Paper had it only as an alpha).
 * <ul>
 *   <li>{@code /version} (also {@code /ver}, {@code /about}, {@code /icanhasbukkit}, with or without {@code bukkit:})
 *   without arguments, in a world or in the lobby: answered here, never forwarded. In a world: the version it runs
 *   (its server list ping, else the configured one) and Paper's channel for it; then either "the newest release",
 *   or that Minecraft X is out, what Paper has of it and when the worlds move, or, for a pinned world, why it stays.
 *   With arguments ({@code /version BentoBox}) the command goes to the world as before; {@code /paper version} too.</li>
 *   <li>On arrival in the lobby, one chat line, once a day per player and per state: when the worlds are behind the
 *   newest Minecraft release, which version to play with until they move; when the player's Java game is older than
 *   the worlds (they moved), to update it. No clickable parts: on 19/12/2026 a 26.4 client through ViaVersion was
 *   disconnected seconds after reaching the lobby, cause not known; plain text is the safest.</li>
 * </ul>
 * The data: the JSON of ferraglia's {@code tools/minecraft_versions.py} (the Versions page of minecraft-access), written
 * every hour on the host and mounted read only ({@code MC_GATE_VERSIONS_FILE}). Missing or unreadable: the command
 * goes to Paper as before. Older than {@link #MAX_AGE}, or without Mojang's release: no claim about newer versions.
 */
final class VersionNotice {
    /** The file is rewritten every hour; older than this, what it says about Mojang and Paper is not trusted. */
    static final Duration MAX_AGE = Duration.ofHours(6);
    /** The lobby line again only after this long (or when the state changes). */
    static final Duration NOTICE_EVERY = Duration.ofHours(24);
    /** After the arrival in the lobby: after the world menu (WorldMenu.OPEN_DELAY), so it is the last line. */
    static final Duration NOTICE_DELAY = Duration.ofSeconds(3);
    /** Longest wait for the world's ping before the configured version is used. */
    static final Duration PING_TIMEOUT = Duration.ofSeconds(2);

    static final Set<String> COMMANDS = Set.of("version", "ver", "about", "icanhasbukkit", "bukkit:version",
            "bukkit:ver", "bukkit:about", "bukkit:icanhasbukkit");
    private static final Pattern RELEASE = Pattern.compile("\\d+(\\.\\d+){1,2}");
    private static final Pattern IN_TEXT = Pattern.compile("(?<![0-9.])(\\d+\\.\\d+(?:\\.\\d+)?)(?![0-9.])");

    /** When the worlds move to the newest release. */
    enum Move {
        /** Paper has it stable (or any build, while the newest game cannot join): paper-update moves them soon. */
        SOON,
        /** Paper has no stable build yet: they move once it is stable. */
        WHEN_STABLE,
        /** The newest game cannot join (ViaVersion does not know it) and Paper has nothing yet: at its first build. */
        WHEN_ANY_BUILD
    }

    /** One world of the file: its configured Paper version, pinned or following the newest stable, and why. */
    record World(String configured, boolean pinned, String reason, String reasonEn, String reasonIt) {
    }

    /** What the file says. paper: version -> channel of its newest build (STABLE, ALPHA, ...). */
    record Status(Instant generated, String release, Map<String, String> paper, Boolean viaAccepts,
                  Map<String, World> worlds) {
        String channel(String version) {
            return version == null ? null : paper.get(version);
        }

        /** Mojang's release, if the file knows it and is recent. */
        String release(Instant now) {
            return release != null && generated != null && !generated.isBefore(now.minus(MAX_AGE)) ? release : null;
        }
    }

    private final Logger log;
    private final List<String> worlds;
    private final String lobby;
    private final Path file;
    private final Predicate<Player> mayPlay;
    private final Function<String, CompletableFuture<String>> running;
    private final Predicate<UUID> bedrock;
    private final Clock clock;
    private final BiConsumer<Runnable, Duration> later;
    private final Map<UUID, Seen> seen = new ConcurrentHashMap<>();
    private volatile Cached cached;
    private volatile String lastProblem;

    private record Cached(FileTime modified, long size, Status status) {
    }

    private record Seen(String key, Instant at) {
    }

    /**
     * @param running the Minecraft version a world runs now (its ping), completing with null when unknown
     * @param bedrock whether a player plays from Bedrock (no "join with Minecraft X" line for them)
     * @param later   runs a task after a delay (the proxy's scheduler)
     */
    VersionNotice(Logger log, List<String> worlds, String lobby, Path file, Predicate<Player> mayPlay,
                  Function<String, CompletableFuture<String>> running, Predicate<UUID> bedrock, Clock clock,
                  BiConsumer<Runnable, Duration> later) {
        this.log = log;
        this.worlds = worlds;
        this.lobby = lobby;
        this.file = file;
        this.mayPlay = mayPlay;
        this.running = running;
        this.bedrock = bedrock;
        this.clock = clock;
        this.later = later;
    }

    // ---------------------------------------------------------------------------------------------- the file

    static Status parse(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        Instant generated = null;
        String g = str(o, "generated_at");
        if (g != null) {
            generated = OffsetDateTime.parse(g).toInstant();
        }
        String release = str(obj(o, "mojang"), "release");
        JsonObject p = obj(o, "paper");
        Map<String, String> paper = new HashMap<>();
        JsonObject ch = obj(p, "channels");
        if (ch != null) {
            for (Map.Entry<String, JsonElement> e : ch.entrySet()) {
                if (e.getValue().isJsonPrimitive()) {
                    paper.put(e.getKey(), e.getValue().getAsString().toUpperCase(Locale.ROOT));
                }
            }
        }
        String newest = str(p, "newest"), newestCh = str(p, "newest_channel"), stable = str(p, "stable");
        if (newest != null && newestCh != null) {
            paper.putIfAbsent(newest, newestCh.toUpperCase(Locale.ROOT));
        }
        if (stable != null) {
            paper.putIfAbsent(stable, "STABLE");
        }
        JsonObject via = obj(o, "viaversion");
        Boolean viaAccepts = via != null && via.has("release_supported") && via.get("release_supported").isJsonPrimitive()
                ? via.get("release_supported").getAsBoolean() : null;
        Map<String, World> ws = new LinkedHashMap<>();
        if (o.has("worlds") && o.get("worlds").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("worlds")) {
                if (!e.isJsonObject()) {
                    continue;
                }
                JsonObject w = e.getAsJsonObject();
                String name = str(w, "name");
                if (name == null) {
                    continue;
                }
                JsonObject players = obj(w, "players");
                ws.put(name, new World(str(w, "configured"), "pinned".equals(str(w, "channel")), str(w, "reason"),
                        str(players, "en"), str(players, "it")));
            }
        }
        return new Status(generated, release, Map.copyOf(paper), viaAccepts, ws);
    }

    private static JsonObject obj(JsonObject o, String key) {
        return o != null && o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : null;
    }

    private static String str(JsonObject o, String key) {
        if (o == null || !o.has(key) || !o.get(key).isJsonPrimitive()) {
            return null;
        }
        String s = o.get(key).getAsString().trim();
        return s.isEmpty() ? null : s;
    }

    /** The file as it is now (read again only when it changed); null when there is none or it cannot be read. */
    Status status() {
        if (file == null) {
            return null;
        }
        try {
            FileTime t = Files.getLastModifiedTime(file);
            long size = Files.size(file);
            Cached c = cached;
            if (c != null && c.modified().equals(t) && c.size() == size) {
                return c.status();
            }
            Status s = parse(Files.readString(file, StandardCharsets.UTF_8));
            cached = new Cached(t, size, s);
            lastProblem = null;
            return s;
        } catch (NoSuchFileException ex) {
            problem("no versions file " + file + ": /version stays Paper's own");
        } catch (IOException | RuntimeException ex) {
            problem("versions file " + file + " not readable (" + ex.getClass().getSimpleName() + "): /version stays Paper's own");
        }
        return null;
    }

    private void problem(String what) {
        if (!what.equals(lastProblem)) {
            lastProblem = what;
            log.warn(what);
        }
    }

    // ---------------------------------------------------------------------------------------------- the rules

    static boolean valid(String v) {
        return v != null && RELEASE.matcher(v).matches();
    }

    /** The version in a ping's text ("Paper 26.3" -> 26.3), null if none. */
    static String versionIn(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = IN_TEXT.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    static boolean stable(String channel) {
        return "STABLE".equals(channel) || "RECOMMENDED".equals(channel);
    }

    static Move move(String releaseChannel, Boolean viaAccepts) {
        boolean gap = Boolean.FALSE.equals(viaAccepts);
        if (stable(releaseChannel) || (gap && releaseChannel != null)) {
            return Move.SOON;
        }
        return gap ? Move.WHEN_ANY_BUILD : Move.WHEN_STABLE;
    }

    /** a older than b (both valid). */
    static boolean older(String a, String b) {
        return VersionGuide.compare(a, b) < 0;
    }

    /** The version of the worlds that follow the newest stable Paper (the most common one, the newest on a tie). */
    static String followers(Status s, List<String> worlds) {
        Map<String, Integer> n = new HashMap<>();
        for (String w : worlds) {
            World x = s.worlds().get(w);
            if (x != null && !x.pinned() && valid(x.configured())) {
                n.merge(x.configured(), 1, Integer::sum);
            }
        }
        return n.entrySet().stream()
                .max(Comparator.<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue)
                        .thenComparing(Map.Entry::getKey, VersionGuide::compare))
                .map(Map.Entry::getKey).orElse(null);
    }

    private static String reason(Player p, World w) {
        String r = Messages.italian(p) ? w.reasonIt() : w.reasonEn();
        return r != null ? r : w.reason();
    }

    /**
     * The answer to /version in a world.
     * @param client the player's Java version as the proxy sees it; null for Bedrock (or unknown): no advice about it
     */
    static Component worldAnswer(Player p, String world, String runningVersion, Status s, Instant now, String client) {
        World w = s.worlds().get(world);
        String v = valid(runningVersion) ? runningVersion : w != null && valid(w.configured()) ? w.configured() : null;
        List<Component> lines = new ArrayList<>();
        if (v == null) {
            lines.add(Messages.versionWorldUnknown(p, world));
            return join(lines);
        }
        lines.add(Messages.versionWorld(p, world, v, s.channel(v)));
        String r = s.release(now);
        if (!valid(r)) {
            lines.add(Messages.versionCannotCheck(p));
        } else if (!older(v, r)) {
            lines.add(Messages.versionNewest(p));
        } else if (w != null && w.pinned()) {
            lines.add(Messages.versionOut(p, r));
            lines.add(Messages.versionPinned(p, world, v, reason(p, w)));
        } else {
            String rc = s.channel(r);
            lines.add(Messages.versionOut(p, r, rc));
            lines.add(Messages.versionWhen(p, move(rc, s.viaAccepts()), null));
            if (client != null) {
                lines.add(Messages.versionPlayWith(p, v));
            }
        }
        return join(lines);
    }

    /** The answer to /version in the lobby: the version of the worlds, and the pinned ones that differ. */
    static Component lobbyAnswer(Player p, Status s, List<String> worlds, Instant now, String client) {
        String f = followers(s, worlds);
        Map<String, String> pinned = new LinkedHashMap<>();
        for (String w : worlds) {
            World x = s.worlds().get(w);
            if (x != null && x.pinned() && valid(x.configured())) {
                pinned.put(w, x.configured());
            }
        }
        List<Component> lines = new ArrayList<>();
        if (f != null) {
            lines.add(Messages.versionLobby(p, f, s.channel(f)));
        }
        pinned.forEach((w, v) -> {
            if (!v.equals(f)) {
                lines.add(Messages.versionWorld(p, w, v, s.channel(v)));
            }
        });
        boolean outdated = f != null && valid(client) && older(client, f);
        String r = s.release(now);
        if (!valid(r)) {
            lines.add(Messages.versionCannotCheck(p));
            if (outdated) {
                lines.add(Messages.versionUpdate(p, f, client, false));
            }
            return join(lines);
        }
        boolean followersBehind = f != null && older(f, r);
        if (followersBehind) {
            String rc = s.channel(r);
            lines.add(Messages.versionOut(p, r, rc));
            lines.add(Messages.versionWhen(p, move(rc, s.viaAccepts()), null));
        } else if (f != null) {
            lines.add(Messages.versionNewest(p));
        }
        boolean said = followersBehind;
        for (Map.Entry<String, String> e : pinned.entrySet()) {
            if (older(e.getValue(), r)) {
                if (!said && f == null) {
                    lines.add(Messages.versionOut(p, r));
                    said = true;
                }
                lines.add(Messages.versionPinned(p, e.getKey(), e.getValue(), reason(p, s.worlds().get(e.getKey()))));
            }
        }
        if (outdated) {
            lines.add(Messages.versionUpdate(p, f, client, f.equals(r)));
        } else if (followersBehind && client != null) {
            lines.add(Messages.versionPlayWith(p, f));
        }
        return join(lines);
    }

    /**
     * The lobby line, null when there is nothing to tell: a Java game older than the worlds (they moved: update it),
     * else the worlds behind the newest release (which version to play with until they move).
     */
    static Component lobbyNotice(Player p, Status s, List<String> worlds, Instant now, String client) {
        String f = followers(s, worlds);
        if (f == null) {
            return null;
        }
        String r = s.release(now);
        if (valid(client) && older(client, f)) {
            return Messages.versionUpdateNotice(p, f, client, f.equals(r));
        }
        if (!valid(r) || !older(f, r)) {
            return null;
        }
        String rc = s.channel(r);
        return Messages.versionNotice(p, r, rc, move(rc, s.viaAccepts()), f, client != null);
    }

    /** What makes the lobby line different for this player: shown again at once when it changes. */
    static String noticeKey(Status s, List<String> worlds, Instant now, String client) {
        String f = followers(s, worlds);
        if (valid(client) && f != null && older(client, f)) {
            return "update|" + f + "|" + client;
        }
        String r = s.release(now);
        return "behind|" + f + "|" + r + "|" + s.channel(r) + "|" + move(s.channel(r), s.viaAccepts());
    }

    /** The player's Java version as the proxy sees it; null for Bedrock players or when it is not known. */
    private String client(Player p) {
        if (bedrock.test(p.getUniqueId())) {
            return null;
        }
        var v = p.getProtocolVersion();
        return v == null || v.isUnknown() ? null : versionIn(v.getMostRecentSupportedVersion());
    }

    private static Component join(List<Component> lines) {
        return Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), lines);
    }

    // ---------------------------------------------------------------------------------------------- the events

    /** {@code version} and its aliases without arguments (the command as Velocity gives it, without the slash). */
    static boolean isVersionCommand(String command) {
        String[] w = command.trim().split("\\s+");
        return w.length == 1 && COMMANDS.contains(w[0].toLowerCase(Locale.ROOT));
    }

    private String where(Player p) {
        return p.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse(null);
    }

    @Subscribe
    public void onCommand(CommandExecuteEvent e) {
        if (!(e.getCommandSource() instanceof Player p) || !e.getResult().isAllowed() || !isVersionCommand(e.getCommand())) {
            return;
        }
        // a signed command with signed arguments cannot be denied without a kick (never the case without arguments)
        if (e.getInvocationInfo() != null
                && e.getInvocationInfo().signedState() == CommandExecuteEvent.SignedState.SIGNED_WITH_ARGS) {
            return;
        }
        String at = where(p);
        boolean inWorld = at != null && worlds.contains(at);
        if (!(inWorld || Objects.equals(at, lobby)) || !mayPlay.test(p)) {
            return;
        }
        Status s = status();
        if (s == null) {
            return;     // no data: Paper answers as before
        }
        e.setResult(CommandExecuteEvent.CommandResult.denied());
        String client = client(p);
        if (!inWorld) {
            p.sendMessage(lobbyAnswer(p, s, worlds, clock.instant(), client));
            return;
        }
        CompletableFuture<String> v;
        try {
            v = running.apply(at);
        } catch (RuntimeException ex) {
            v = CompletableFuture.completedFuture(null);
        }
        v.completeOnTimeout(null, PING_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                .exceptionally(x -> null)
                .thenAccept(rv -> p.sendMessage(worldAnswer(p, at, rv, s, clock.instant(), client)));
    }

    @Subscribe
    public void onPostConnect(ServerPostConnectEvent e) {
        Player p = e.getPlayer();
        if (!Objects.equals(where(p), lobby) || !mayPlay.test(p)) {
            return;
        }
        later.accept(() -> {
            if (p.isActive() && Objects.equals(where(p), lobby)) {
                noticeOnce(p);
            }
        }, NOTICE_DELAY);
    }

    /** The lobby line, if there is one and this player has not seen it in the last day. */
    void noticeOnce(Player p) {
        Status s = status();
        if (s == null) {
            return;
        }
        Instant now = clock.instant();
        String client = client(p);
        Component c = lobbyNotice(p, s, worlds, now, client);
        if (c == null) {
            return;
        }
        String key = noticeKey(s, worlds, now, client);
        seen.values().removeIf(x -> x.at().isBefore(now.minus(NOTICE_EVERY)));
        Seen before = seen.get(p.getUniqueId());
        if (before != null && before.key().equals(key)) {
            return;
        }
        seen.put(p.getUniqueId(), new Seen(key, now));
        p.sendMessage(c);
    }
}
