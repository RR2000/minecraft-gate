package dev.raoulrondinella.minecraftgate;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.raoulrondinella.minecraftgate.runtime.ContainerRuntime;
import dev.raoulrondinella.minecraftgate.runtime.DockerHttp;
import org.slf4j.Logger;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.Set;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * minecraft-gate: Velocity entry point. Configuration from the environment; if something essential is missing,
 * joining stays closed for everyone (better out than in without checks).
 */
public final class GatePlugin {
    private final ProxyServer server;
    private final Logger log;
    private final Path dataDir;
    private Gate gate;
    private AdminCommands commands;
    private WakeProgress wake;
    private LogTail tail;
    private volatile boolean closed;

    @Inject
    public GatePlugin(ProxyServer server, Logger log, @DataDirectory Path dataDir) {
        this.server = server;
        this.log = log;
        this.dataDir = dataDir;
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent e) {
        // restart notice first, independent of the configuration: a deploy's countdown, and a clear disconnect screen
        // when the proxy stops even if joining is closed
        UpdateNotice notice = new UpdateNotice(log, dataDir, server::getAllPlayers, java.time.Clock.systemUTC());
        server.getEventManager().register(this, notice);
        server.getScheduler().buildTask(this, () -> {
            try {
                notice.tick();
            } catch (RuntimeException ex) {
                log.warn("restart notice: {}", ex.toString());
            }
        }).delay(1, TimeUnit.SECONDS).repeat(1, TimeUnit.SECONDS).schedule();
        GateConfig cfg;
        try {
            cfg = GateConfig.from(System::getenv);
        } catch (IOException | RuntimeException ex) {
            close("invalid configuration: " + ex.getMessage());
            return;
        }
        List<String> missing = cfg.missing();
        if (!missing.isEmpty()) {
            close("missing " + String.join(", ", missing));
            return;
        }
        if (server.getServer(cfg.waitServer()).isEmpty()) {
            close("the waiting server \"" + cfg.waitServer() + "\" is not in velocity.toml");
            return;
        }
        WhitelistCache cache = new WhitelistCache(dataDir.resolve("whitelist-cache.json"));
        try {
            java.nio.file.Files.createDirectories(dataDir);
            cache.load();
        } catch (IOException ex) {
            log.warn("unreadable local whitelist copy, starting empty: {}", ex.getMessage());
        }
        LibreLoginBridge ll;
        try {
            ll = LibreLoginBridge.find(server);
        } catch (RuntimeException ex) {
            close("LibreLogin not available: " + ex.getMessage());
            return;
        }
        AccessClient client = new AccessClient(cfg.appUrl(), cfg.pluginToken(), cfg.appTimeout());
        boolean dockerOn = cfg.dockerEndpoint() != null && !cfg.dockerEndpoint().isBlank();
        DockerHttp docker = dockerOn ? new DockerHttp(cfg.dockerEndpoint(), cfg.containerPrefix()) : null;
        ContainerRuntime runtime = dockerOn ? new ContainerRuntime(docker) : ContainerRuntime.OFF;
        SecurityEvents events = new SecurityEvents();
        gate = new Gate(this, server, log, cfg, client, cache, ll, events);
        ll.onWrongPassword(gate::onWrongPassword);
        // restart for new settings (ferraglia's settings agent): files in settings/ of the plugin folder
        WorldHolds holds = new WorldHolds(log, dataDir, cfg.worlds(), java.time.Clock.systemUTC(),
                w -> server.getServer(w).map(RegisteredServer::getPlayersConnected).orElse(List.of()),
                () -> server.getServer(cfg.lobbyServer()),
                task -> server.getScheduler().buildTask(this, task).schedule(), gate.messages());
        server.getEventManager().register(this, holds);
        server.getScheduler().buildTask(this, () -> {
            try {
                holds.tick();
            } catch (RuntimeException ex) {
                log.warn("world holds: {}", ex.toString());
            }
        }).delay(1, TimeUnit.SECONDS).repeat(1, TimeUnit.SECONDS).schedule();
        commands = new AdminCommands(server, log, cfg, runtime, client, gate, dataDir, holds);
        gate.onOperatorChange(commands::setOperator);
        WorldStatus status = new WorldStatus(server, log, cfg, runtime, client, commands::onWorldOnline);
        server.getEventManager().register(this, gate);
        // the world menu: /worlds, and on arrival in the lobby (the last world first)
        LastWorlds lastWorlds = new LastWorlds(dataDir.resolve("last-worlds.json"));
        try {
            lastWorlds.load();
        } catch (IOException ex) {
            log.warn("unreadable last worlds, starting empty: {}", ex.getMessage());
        }
        WorldMenu menu = new WorldMenu(this, server, log, cfg, gate.bridge(), gate::mayPlay, lastWorlds,
                holds.menuState(status::state));
        server.getEventManager().register(this, menu);
        server.getCommandManager().register(server.getCommandManager().metaBuilder("worlds").plugin(this).build(), menu);
        // a client on another Minecraft version than a world: a guide instead of "Outdated client" (and the server list
        // of a client newer than the proxy)
        server.getEventManager().register(this, new VersionGuide(log, gate.messages(), cfg.lobbyServer(), server::getServer,
                com.velocitypowered.api.network.ProtocolVersion.MAXIMUM_VERSION.getMostRecentSupportedVersion()));
        // /version from the proxy: the worlds' real version and whether a newer Minecraft is out (Paper only checks its
        // own stable channel); one line about it on arrival in the lobby
        String vf = cfg.versionsFile();
        server.getEventManager().register(this, new VersionNotice(log, cfg.worlds(), cfg.lobbyServer(),
                vf == null || vf.isBlank() ? null : Path.of(vf), gate::mayPlay,
                world -> server.getServer(world)
                        .map(s -> s.ping().thenApply(ping -> VersionNotice.versionIn(ping.getVersion().getName())))
                        .orElseGet(() -> java.util.concurrent.CompletableFuture.completedFuture(null)),
                gate.bridge()::isFloodgatePlayer, java.time.Clock.systemUTC(),
                (task, delay) -> server.getScheduler().buildTask(this, task)
                        .delay(delay.toMillis(), TimeUnit.MILLISECONDS).schedule()));
        // console of the panel: chat (only past the gate and the login), joins, leaves, moves, container logs
        Set<String> limbos = Set.of(cfg.waitServer(), cfg.loginServer());
        ConsoleFeed feed = new ConsoleFeed(log, ConsoleFeed::safeSource, p -> gate.mayPlay(p)
                && p.getCurrentServer().map(c -> !limbos.contains(c.getServerInfo().getName())).orElse(false));
        server.getEventManager().register(this, feed);
        if (docker != null && !cfg.logsEvery().isZero()) {
            tail = new LogTail(docker, log, feed, cfg, dataDir,
                    Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime()));
        }
        long feedEvery = cfg.logsEvery().isZero() ? 2000 : cfg.logsEvery().toMillis();
        server.getScheduler().buildTask(this, () -> {
            if (tail != null) {
                tail.pollOnce();
            }
            feed.flush(client);
        }).delay(3, TimeUnit.SECONDS).repeat(feedEvery, TimeUnit.MILLISECONDS).schedule();
        // a sleeping world waking up: progress for the players who wait for it
        wake = new WakeProgress(this, server, log, cfg, runtime, gate::mayPlay, dataDir);
        server.getEventManager().register(this, wake);
        wake.start();
        server.getScheduler().buildTask(this, gate::roundOnce)
                .delay(1, TimeUnit.SECONDS).repeat(cfg.syncEvery().toMillis(), TimeUnit.MILLISECONDS).schedule();
        server.getScheduler().buildTask(this, commands::pollOnce)
                .delay(2, TimeUnit.SECONDS).repeat(cfg.commandsEvery().toMillis(), TimeUnit.MILLISECONDS).schedule();
        server.getScheduler().buildTask(this, status::sendOnce)
                .delay(5, TimeUnit.SECONDS).repeat(cfg.worldsEvery().toMillis(), TimeUnit.MILLISECONDS).schedule();
        log.info("minecraft-gate ready: {} active names in the local copy, waiting server \"{}\", {} worlds, docker {}", cache.activeCount(),
                cfg.waitServer(), cfg.worlds().size(), runtime == ContainerRuntime.OFF ? "off" : "via socket-proxy");
    }

    private void close(String why) {
        closed = true;
        log.error("minecraft-gate: {}. Joining is CLOSED for everyone until this is fixed and the proxy restarted.", why);
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onPreLogin(PreLoginEvent e) {
        if (closed) {
            e.setResult(PreLoginEvent.PreLoginComponentResult.denied(Messages.closed()));
        }
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent e) {
        if (commands != null) {
            commands.shutdown();
        }
        if (wake != null) {
            wake.shutdown();
        }
        if (tail != null) {
            tail.save();
        }
        if (gate != null) {
            gate.shutdown();
        }
    }
}
