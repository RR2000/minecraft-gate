package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import org.slf4j.Logger;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Optional: ViaVersion on the proxy (ferraglia README, "ViaVersion"). ViaVersion translates a client newer than a world
 * down to the world's version, which it reads from its config (a fixed list: its periodic pings are off). A world that
 * answers a ping of the gate (while waking up: WakeProgress; awake: WorldStatus; and once more right before a player
 * connects to it) tells its real protocol, and the gate writes it into ViaVersion's detected versions
 * (ProtocolDetectorService.setProtocolVersion: the call ViaVersion itself makes after its own pings, which comes
 * before its config). Nothing is pinged for this alone except that last ping, and a sleeping world is never pinged.
 *
 * <p>Without ViaVersion: nothing at all. ViaVersion's API is reached by reflection through its own class loader, so the
 * plugin has no dependency on it; a failure of the API turns this off with one warning, and ViaVersion keeps its
 * config. A protocol ViaVersion does not know is not set (one warning per world and protocol). Logs: only the
 * world's name and the protocol number.
 */
final class ViaProtocols {
    /** The part of ViaVersion's API in use. */
    interface Api {
        /** The protocol ViaVersion uses for that server now (detected, else its config), -1 if none; or null while
         *  ViaVersion is not ready yet. */
        Integer current(String server) throws ReflectiveOperationException;

        boolean registered(int protocol) throws ReflectiveOperationException;

        void set(String server, int protocol) throws ReflectiveOperationException;
    }

    static final ViaProtocols OFF = new ViaProtocols(null, null, Set.of());
    private static final long PRE_CONNECT_PING_MS = 2000;

    private final Logger log;
    private final Set<String> worlds;
    private final Map<String, Integer> unknownWarned = new ConcurrentHashMap<>();
    private volatile Api api;

    ViaProtocols(Logger log, Api api, Collection<String> worlds) {
        this.log = log;
        this.api = api;
        this.worlds = Set.copyOf(worlds);
    }

    static ViaProtocols find(ProxyServer server, Logger log, Collection<String> worlds) {
        Optional<Object> via = server.getPluginManager().getPlugin("viaversion").flatMap(PluginContainer::getInstance);
        if (via.isEmpty()) {
            return OFF;
        }
        log.info("ViaVersion found: a world that answers a ping goes into its protocol list");
        return new ViaProtocols(log, new Reflected(via.get().getClass().getClassLoader()), worlds);
    }

    boolean on() {
        return api != null;
    }

    /** A ping answer of a server: its protocol into ViaVersion if it is a world, not the proxy, and it changed. */
    void seen(String server, ServerPing ping) {
        Api a = api;
        if (a == null || ping == null || ping.getVersion() == null || !worlds.contains(server)) {
            return;
        }
        String name = ping.getVersion().getName();
        if (name != null && name.startsWith("Velocity")) {
            return;                 // the proxy itself (see WorldStatus), not the world
        }
        int protocol = ping.getVersion().getProtocol();
        if (protocol <= 0) {
            return;
        }
        try {
            Integer now = a.current(server);
            if (now == null || now == protocol) {
                return;             // ViaVersion not ready yet, or nothing new
            }
            if (!a.registered(protocol)) {
                if (!Integer.valueOf(protocol).equals(unknownWarned.put(server, protocol))) {
                    log.warn("viaversion: {} protocol {} is unknown to ViaVersion: not set", server, protocol);
                }
                return;
            }
            a.set(server, protocol);
            log.info("viaversion: {} protocol {}", server, protocol);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            api = null;
            log.warn("viaversion: its API is not usable ({}): the protocols stay as its config says",
                    e.getClass().getSimpleName());
        }
    }

    /**
     * Right before a player connects to a world (after the gate and AutoStopper: the world is up, or the connection
     * would not be allowed), one ping with a short timeout, so ViaVersion knows the world's protocol before the
     * connection opens. Registered only when ViaVersion is there.
     */
    @Subscribe(priority = Short.MIN_VALUE)
    public EventTask onServerPreConnect(ServerPreConnectEvent e) {
        Optional<RegisteredServer> to = e.getResult().getServer();
        if (!on() || !e.getResult().isAllowed() || to.isEmpty()) {
            return null;
        }
        String name = to.get().getServerInfo().getName();
        if (!worlds.contains(name)) {
            return null;
        }
        return EventTask.resumeWhenComplete(to.get().ping()
                .orTimeout(PRE_CONNECT_PING_MS, TimeUnit.MILLISECONDS)
                .handle((ping, ex) -> {
                    if (ping != null) {
                        seen(name, ping);
                    }
                    return null;
                }));
    }

    /** ViaVersion's API by reflection, from its class loader (resolved at the first use, once ViaVersion is up). */
    static final class Reflected implements Api {
        private final ClassLoader loader;
        private Object detector;
        private Method serverProtocolVersion;
        private Method setProtocolVersion;
        private Method getVersion;
        private Method isRegistered;

        Reflected(ClassLoader loader) {
            this.loader = loader;
        }

        private synchronized Object detector() throws ReflectiveOperationException {
            if (detector == null) {
                Class<?> via = Class.forName("com.viaversion.viaversion.api.Via", true, loader);
                if (!Boolean.TRUE.equals(via.getMethod("isLoaded").invoke(null))) {
                    return null;
                }
                Class<?> platform = Class.forName("com.viaversion.viaversion.api.platform.ViaServerProxyPlatform", true,
                        loader);
                Class<?> service = Class.forName("com.viaversion.viaversion.api.platform.ProtocolDetectorService", true,
                        loader);
                Class<?> version = Class.forName("com.viaversion.viaversion.api.protocol.version.ProtocolVersion", true,
                        loader);
                Object p = via.getMethod("proxyPlatform").invoke(null);
                Object d = platform.getMethod("protocolDetectorService").invoke(p);
                serverProtocolVersion = service.getMethod("serverProtocolVersion", String.class);
                setProtocolVersion = service.getMethod("setProtocolVersion", String.class, int.class);
                getVersion = version.getMethod("getVersion");
                isRegistered = version.getMethod("isRegistered", int.class);
                detector = d;
            }
            return detector;
        }

        @Override
        public Integer current(String server) throws ReflectiveOperationException {
            Object d = detector();
            if (d == null) {
                return null;
            }
            return (Integer) getVersion.invoke(call(serverProtocolVersion, d, server));
        }

        @Override
        public boolean registered(int protocol) throws ReflectiveOperationException {
            return detector() != null && Boolean.TRUE.equals(call(isRegistered, null, protocol));
        }

        @Override
        public void set(String server, int protocol) throws ReflectiveOperationException {
            Object d = detector();
            if (d != null) {
                call(setProtocolVersion, d, server, protocol);
            }
        }

        private static Object call(Method m, Object target, Object... args) throws ReflectiveOperationException {
            try {
                return m.invoke(target, args);
            } catch (InvocationTargetException e) {
                if (e.getCause() instanceof RuntimeException r) {
                    throw r;
                }
                throw e;
            }
        }
    }
}
