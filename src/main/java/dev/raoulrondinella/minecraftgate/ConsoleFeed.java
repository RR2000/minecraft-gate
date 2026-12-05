package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import org.slf4j.Logger;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * What the console of the panel shows: chat, joins, leaves, moves between servers (from Velocity's events) and the
 * container logs ({@link LogTail}), sent to the app with POST /console every few seconds. Kept in memory while the
 * app does not answer, at most {@value #MAX} lines (the oldest go first).
 *
 * Every line goes after the other plugins (lowest priority): a chat that LibreLogin or the gate denied is not
 * reported. Chat is reported only for players who may play and are past the login: never from the waiting room or the
 * login limbo, where a password typed without "/login" would be chat. Commands are never reported (passwords).
 * The addresses in the log lines are replaced by the app before anything is written.
 */
final class ConsoleFeed {
    static final int MAX = 5000;
    private static final int BATCH = 500;

    private final Logger log;
    private final Function<String, String> sourceOf;
    private final Predicate<Player> mayChat;
    private final ArrayDeque<JsonObject> queue = new ArrayDeque<>();
    private int dropped;
    private boolean failing;

    /**
     * @param sourceOf Velocity server name -> source in the console (a world, "lobby", ...)
     * @param mayChat  whether a player's chat may be reported (active and past the login)
     */
    ConsoleFeed(Logger log, Function<String, String> sourceOf, Predicate<Player> mayChat) {
        this.log = log;
        this.sourceOf = sourceOf;
        this.mayChat = mayChat;
    }

    synchronized void add(JsonObject line) {
        if (queue.size() >= MAX) {
            queue.pollFirst();
            dropped++;
        }
        queue.addLast(line);
    }

    synchronized int size() {
        return queue.size();
    }

    void log(String source, Instant at, String text) {
        JsonObject o = new JsonObject();
        o.addProperty("source", source);
        o.addProperty("kind", "log");
        o.addProperty("at", at.toString());
        o.addProperty("text", text.length() > 2000 ? text.substring(0, 2000) : text);
        add(o);
    }

    void event(String kind, String source, String name, String text) {
        JsonObject o = new JsonObject();
        o.addProperty("source", source);
        o.addProperty("kind", kind);
        o.addProperty("at", Instant.now().toString());
        o.addProperty("name", name);
        if (text != null) {
            o.addProperty("text", text.length() > 2000 ? text.substring(0, 2000) : text);
        }
        add(o);
    }

    private String source(Player p) {
        return p.getCurrentServer().map(c -> sourceOf.apply(c.getServerInfo().getName())).orElse("proxy");
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onChat(PlayerChatEvent e) {
        if (!e.getResult().isAllowed() || !mayChat.test(e.getPlayer())) {
            return;
        }
        event("chat", source(e.getPlayer()), e.getPlayer().getUsername(), e.getMessage());
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onJoin(PostLoginEvent e) {
        event("join", "proxy", e.getPlayer().getUsername(), null);
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onSwitch(ServerPostConnectEvent e) {
        Optional<String> to = e.getPlayer().getCurrentServer().map(c -> sourceOf.apply(c.getServerInfo().getName()));
        to.ifPresent(s -> event("switch", s, e.getPlayer().getUsername(), null));
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onLeave(DisconnectEvent e) {
        if (e.getLoginStatus() == DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN) {
            event("leave", "proxy", e.getPlayer().getUsername(), null);
        }
    }

    /** Velocity server names as console sources: lower case, only [a-z0-9_-]. */
    static String safeSource(String server) {
        String s = server.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        return s.isEmpty() ? "proxy" : s.length() > 32 ? s.substring(0, 32) : s;
    }

    /** Sends what is queued; called by the scheduler. Lines stay queued while the app does not answer. */
    void flush(AccessClient client) {
        for (int round = 0; round < 10; round++) {
            List<JsonObject> batch = new ArrayList<>();
            int lost;
            synchronized (this) {
                lost = dropped;
                for (JsonObject o : queue) {
                    if (batch.size() >= BATCH) {
                        break;
                    }
                    batch.add(o);
                }
            }
            if (batch.isEmpty() && lost == 0) {
                return;
            }
            JsonArray lines = new JsonArray();
            batch.forEach(lines::add);
            if (lost > 0) {
                JsonObject o = new JsonObject();
                o.addProperty("source", "proxy");
                o.addProperty("kind", "log");
                o.addProperty("at", Instant.now().toString());
                o.addProperty("level", "warn");
                o.addProperty("text", "minecraft-gate: " + lost + " console lines lost while the app was not answering");
                lines.add(o);
            }
            JsonObject body = new JsonObject();
            body.add("lines", lines);
            try {
                client.console(body);
            } catch (IOException | RuntimeException e) {
                if (!failing) {
                    log.warn("console lines not sent, kept for later: {}", e.getMessage());
                }
                failing = true;
                return;
            }
            failing = false;
            synchronized (this) {
                for (JsonObject o : batch) {
                    if (queue.peekFirst() == o) {
                        queue.pollFirst();      // lines dropped meanwhile (queue full) are not removed twice
                    }
                }
                dropped -= lost;
            }
        }
    }
}
