package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import dev.raoulrondinella.minecraftgate.runtime.ContainerRuntime;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Proxy, world and player status for the app (POST /status). A sleeping world is never pinged: only its container
 * is inspected, so nothing wakes it up. Velocity's ping does not go through ServerPreConnectEvent, so AutoStopper
 * never sees it anyway. Player list: name and world (null = waiting room, login or lobby).
 */
final class WorldStatus {
    private static final Pattern VERSION = Pattern.compile("\\d+(\\.\\d+)+");

    private final ProxyServer server;
    private final Logger log;
    private final GateConfig cfg;
    private final ContainerRuntime runtime;
    private final AccessClient client;
    private final Consumer<String> onOnline;
    private final ViaProtocols via;
    private volatile boolean failing;

    WorldStatus(ProxyServer server, Logger log, GateConfig cfg, ContainerRuntime runtime, AccessClient client,
                Consumer<String> onOnline, ViaProtocols via) {
        this.server = server;
        this.log = log;
        this.cfg = cfg;
        this.runtime = runtime;
        this.client = client;
        this.onOnline = onOnline;
        this.via = via;
    }

    static String version(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = VERSION.matcher(text);
        return m.find() ? m.group() : null;
    }

    JsonObject snapshot() {
        JsonArray worlds = new JsonArray();
        for (String name : cfg.worlds()) {
            Optional<RegisteredServer> rs = server.getServer(name);
            JsonObject w = new JsonObject();
            w.addProperty("name", name);
            w.addProperty("players", rs.map(r -> r.getPlayersConnected().size()).orElse(0));
            ContainerRuntime.State cs;
            try {
                cs = runtime.state(name);
            } catch (IOException e) {
                cs = null;
            }
            String state;
            if (cs == ContainerRuntime.State.STOPPED) {
                state = "asleep";
            } else if (cs == ContainerRuntime.State.ABSENT || rs.isEmpty()) {
                state = "off";
            } else {
                ServerPing ping = ping(rs.get());
                if (ping != null) {
                    state = "online";
                    String v = version(ping.getVersion().getName());
                    if (v != null) {
                        w.addProperty("version", v);
                    }
                    onOnline.accept(name);
                    via.seen(name, ping);           // ViaVersion on the proxy: the world's real protocol
                } else {
                    state = cs == ContainerRuntime.State.RUNNING ? "starting" : "off";
                }
            }
            w.addProperty("status", state);
            worlds.add(w);
        }
        JsonArray online = new JsonArray();
        for (Player p : server.getAllPlayers()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", p.getUsername());
            String srv = p.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse(null);
            if (srv != null && cfg.worlds().contains(srv)) {
                o.addProperty("world", srv);
            } else {
                o.add("world", JsonNull.INSTANCE);
            }
            online.add(o);
        }
        JsonObject proxy = new JsonObject();
        String pv = version(server.getVersion().getVersion());
        if (pv != null) {
            proxy.addProperty("version", pv);
        }
        JsonObject body = new JsonObject();
        body.add("proxy", proxy);
        body.add("worlds", worlds);
        body.add("online", online);
        return body;
    }

    private static ServerPing ping(RegisteredServer rs) {
        try {
            ServerPing p = rs.ping().get(3, TimeUnit.SECONDS);
            // An answer from a Velocity is the proxy itself: a resolver that maps unknown names to 127.0.0.1 (the
            // TIM router does it through the "homenet.telecomitalia.it" search domain) makes a missing container
            // resolve to the proxy. That is not the world.
            return p.getVersion().getName().startsWith("Velocity") ? null : p;
        } catch (Exception e) {
            return null;
        }
    }

    void sendOnce() {
        try {
            client.status(snapshot());
            failing = false;
        } catch (IOException | RuntimeException e) {
            if (!failing) {
                log.warn("status not sent: {}", e.getMessage());
            }
            failing = true;
        }
    }
}
