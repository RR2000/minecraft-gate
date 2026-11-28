package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import dev.raoulrondinella.minecraftgate.runtime.ContainerRuntime;
import org.slf4j.Logger;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * State of the servers registered in Velocity, sent to the app (POST /worlds). A sleeping world is not pinged: only
 * its container is inspected, so nothing wakes it up. Velocity's ping does not go through ServerPreConnectEvent, so
 * AutoStopper never sees it anyway.
 */
final class WorldStatus {
    private final ProxyServer server;
    private final Logger log;
    private final GateConfig cfg;
    private final ContainerRuntime runtime;
    private final AccessClient client;
    private final Consumer<String> onOnline;
    private volatile boolean failing;

    WorldStatus(ProxyServer server, Logger log, GateConfig cfg, ContainerRuntime runtime, AccessClient client,
                Consumer<String> onOnline) {
        this.server = server;
        this.log = log;
        this.cfg = cfg;
        this.runtime = runtime;
        this.client = client;
        this.onOnline = onOnline;
    }

    JsonObject snapshot() {
        JsonArray worlds = new JsonArray();
        List<RegisteredServer> all = server.getAllServers().stream()
                .sorted((a, b) -> a.getServerInfo().getName().compareTo(b.getServerInfo().getName())).toList();
        for (RegisteredServer rs : all) {
            String name = rs.getServerInfo().getName();
            boolean world = cfg.worlds().contains(name);
            JsonObject w = new JsonObject();
            w.addProperty("name", name);
            w.addProperty("world", world);
            w.addProperty("players", rs.getPlayersConnected().size());
            String state;
            ContainerRuntime.State cs = null;
            if (world) {
                try {
                    cs = runtime.state(name);
                } catch (IOException e) {
                    cs = null;
                }
            }
            if (cs == ContainerRuntime.State.STOPPED) {
                state = "sleeping";
            } else if (cs == ContainerRuntime.State.ABSENT) {
                state = "absent";
            } else {
                ServerPing ping = ping(rs);
                if (ping != null) {
                    state = "online";
                    w.addProperty("version", ping.getVersion().getName());
                    if (world) {
                        onOnline.accept(name);
                    }
                } else {
                    state = cs == ContainerRuntime.State.RUNNING ? "starting" : "offline";
                }
            }
            w.addProperty("state", state);
            worlds.add(w);
        }
        JsonObject body = new JsonObject();
        body.addProperty("at", Instant.now().toString());
        body.add("worlds", worlds);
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
            client.worlds(snapshot());
            if (failing) {
                failing = false;
            }
        } catch (IOException | RuntimeException e) {
            if (!failing) {
                log.warn("world status not sent: {}", e.getMessage());
            }
            failing = true;
        }
    }
}
