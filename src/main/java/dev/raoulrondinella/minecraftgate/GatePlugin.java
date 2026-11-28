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
 * minecraft-gate: entry point di Velocity. Configurazione dall'ambiente; se manca qualcosa di essenziale l'ingresso
 * resta chiuso per tutti (meglio fuori che dentro senza controlli).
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
            close("configurazione non valida: " + ex.getMessage());
            return;
        }
        List<String> missing = cfg.missing();
        if (!missing.isEmpty()) {
            close("mancano " + String.join(", ", missing));
            return;
        }
        if (server.getServer(cfg.waitServer()).isEmpty()) {
            close("in velocity.toml manca il server d'attesa \"" + cfg.waitServer() + "\"");
            return;
        }
        WhitelistCache cache = new WhitelistCache(dataDir.resolve("whitelist-copia.json"));
        try {
            java.nio.file.Files.createDirectories(dataDir);
            cache.load();
        } catch (IOException ex) {
            log.warn("copia locale della whitelist illeggibile, si riparte vuota: {}", ex.getMessage());
        }
        LibreLoginBridge ll;
        try {
            ll = LibreLoginBridge.find(server);
        } catch (RuntimeException ex) {
            close("LibreLogin non disponibile: " + ex.getMessage());
            return;
        }
        AccessClient client = new AccessClient(cfg.appUrl(), cfg.pluginToken(), cfg.appTimeout());
        ContainerRuntime runtime = cfg.dockerEndpoint() == null || cfg.dockerEndpoint().isBlank()
                ? ContainerRuntime.OFF
                : new ContainerRuntime(new DockerHttp(cfg.dockerEndpoint(), cfg.containerPrefix()));
        SecurityEvents events = new SecurityEvents();
        gate = new Gate(this, server, log, cfg, client, cache, ll, events);
        ll.onWrongPassword(gate::onWrongPassword);
        commands = new AdminCommands(server, log, cfg, runtime, client, gate, cache, dataDir);
        WorldStatus worlds = new WorldStatus(server, log, cfg, runtime, client, commands::onWorldOnline);
        server.getEventManager().register(this, gate);
        server.getScheduler().buildTask(this, () -> {
            gate.syncOnce();
            commands.pollOnce();
        }).delay(1, TimeUnit.SECONDS).repeat(cfg.syncEvery().toMillis(), TimeUnit.MILLISECONDS).schedule();
        server.getScheduler().buildTask(this, worlds::sendOnce)
                .delay(5, TimeUnit.SECONDS).repeat(cfg.worldsEvery().toMillis(), TimeUnit.MILLISECONDS).schedule();
        log.info("minecraft-gate pronto: {} nomi nella copia locale, attesa \"{}\", {} mondi, docker {}", cache.size(),
                cfg.waitServer(), cfg.worlds().size(), runtime == ContainerRuntime.OFF ? "spento" : "via socket-proxy");
    }

    private void close(String why) {
        closed = true;
        log.error("minecraft-gate: {}. Ingresso CHIUSO per tutti finche' non si sistema e si riavvia il proxy.", why);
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
