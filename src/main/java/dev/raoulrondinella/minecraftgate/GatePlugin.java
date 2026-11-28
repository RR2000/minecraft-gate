package dev.raoulrondinella.minecraftgate;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.raoulrondinella.minecraftgate.runtime.ContainerRuntime;
import dev.raoulrondinella.minecraftgate.runtime.DockerHttp;
import org.slf4j.Logger;

import java.io.IOException;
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
    private volatile boolean closed;

    @Inject
    public GatePlugin(ProxyServer server, Logger log, @DataDirectory Path dataDir) {
        this.server = server;
        this.log = log;
        this.dataDir = dataDir;
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent e) {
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
        ContainerRuntime runtime = cfg.dockerEndpoint() == null || cfg.dockerEndpoint().isBlank()
                ? ContainerRuntime.OFF
                : new ContainerRuntime(new DockerHttp(cfg.dockerEndpoint(), cfg.containerPrefix()));
        SecurityEvents events = new SecurityEvents();
        gate = new Gate(this, server, log, cfg, client, cache, ll, events);
        ll.onWrongPassword(gate::onWrongPassword);
        commands = new AdminCommands(server, log, cfg, runtime, client, gate, dataDir);
        gate.onOperatorChange(commands::setOperator);
        WorldStatus status = new WorldStatus(server, log, cfg, runtime, client, commands::onWorldOnline);
        server.getEventManager().register(this, gate);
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
        if (gate != null) {
            gate.shutdown();
        }
    }
}
