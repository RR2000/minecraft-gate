package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;

/**
 * The world menu, so nobody has to type a world's name: on arrival in the lobby and with {@code /worlds}. Java: a
 * clickable line per world in the chat. Bedrock: a Floodgate form with one button per world. The player's last world
 * (by the name the gate sees: a linked Bedrock player is their Java name) comes first; a sleeping world says it will
 * be woken, and joining it goes through the usual wake-up (AutoStopper, the progress bar). {@code /worlds <name>}
 * joins a world directly (the chat lines run it).
 */
final class WorldMenu implements SimpleCommand {
    /** After the arrival in the lobby: the client has to show the lobby before a form or the chat lines. */
    static final Duration OPEN_DELAY = Duration.ofSeconds(2);

    private final Object plugin;
    private final ProxyServer server;
    private final Logger log;
    private final GateConfig cfg;
    private final BedrockBridge bridge;
    private final Predicate<Player> mayPlay;
    private final LastWorlds last;
    private final Function<String, String> state;

    WorldMenu(Object plugin, ProxyServer server, Logger log, GateConfig cfg, BedrockBridge bridge,
              Predicate<Player> mayPlay, LastWorlds last, Function<String, String> state) {
        this.plugin = plugin;
        this.server = server;
        this.log = log;
        this.cfg = cfg;
        this.bridge = bridge;
        this.mayPlay = mayPlay;
        this.last = last;
        this.state = state;
    }

    @Subscribe
    public void onPostConnect(ServerPostConnectEvent e) {
        Player p = e.getPlayer();
        String now = p.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("");
        if (cfg.worlds().contains(now)) {
            try {
                last.put(p.getUsername(), now);
            } catch (IOException ex) {
                log.warn("last world not saved: {}", ex.getMessage());
            }
        } else if (now.equals(cfg.lobbyServer()) && mayPlay.test(p)) {
            server.getScheduler().buildTask(plugin, () -> {
                if (p.isActive() && p.getCurrentServer().map(c -> c.getServerInfo().getName().equals(cfg.lobbyServer()))
                        .orElse(false)) {
                    open(p);
                }
            }).delay(OPEN_DELAY.toMillis(), TimeUnit.MILLISECONDS).schedule();
        }
    }

    /** The menu for this player: a form on Bedrock, the chat lines on Java (or if the form cannot be sent). */
    void open(Player p) {
        String lw = last.get(p.getUsername());
        List<String> worlds = LastWorlds.order(cfg.worlds(), lw);
        if (worlds.isEmpty()) {
            return;
        }
        List<String> buttons = new ArrayList<>(worlds.size());
        for (String w : worlds) {
            buttons.add(Messages.worldButton(p, w, w.equals(lw), state.apply(w)));
        }
        boolean sent = bridge.sendButtons(p.getUniqueId(), Messages.worldsTitle(p), Messages.worldsContent(p), buttons,
                i -> {
                    if (i >= 0 && i < worlds.size()) {
                        join(p, worlds.get(i));
                    }
                });
        if (!sent) {
            p.sendMessage(Messages.worldsChat(p, worlds, lw, state));
        }
    }

    /** Into a world: the same connection as /server, so a sleeping world is woken with its progress bar. */
    void join(Player p, String world) {
        if (!p.isActive() || !mayPlay.test(p)) {
            return;
        }
        if (p.getCurrentServer().map(c -> c.getServerInfo().getName().equals(world)).orElse(false)) {
            p.sendMessage(Messages.worldAlreadyIn(p, world));
            return;
        }
        Optional<RegisteredServer> rs = server.getServer(world);
        if (rs.isEmpty()) {
            p.sendMessage(Messages.worldUnknown(p, world));
            return;
        }
        p.createConnectionRequest(rs.get()).fireAndForget();
    }

    /** The world of the configuration with this name, whatever the case; null if none. */
    static String find(List<String> worlds, String name) {
        for (String w : worlds) {
            if (w.equalsIgnoreCase(name)) {
                return w;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- /worlds [name]

    @Override
    public void execute(Invocation inv) {
        if (!(inv.source() instanceof Player p) || !mayPlay.test(p)) {
            return;             // the console has no worlds to join; a waiting player is stopped by the gate already
        }
        String[] args = inv.arguments();
        if (args.length == 0) {
            open(p);
            return;
        }
        String w = find(cfg.worlds(), args[0]);
        if (w == null) {
            p.sendMessage(Messages.worldUnknown(p, args[0]));
            open(p);
            return;
        }
        join(p, w);
    }

    @Override
    public List<String> suggest(Invocation inv) {
        String[] args = inv.arguments();
        String start = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (args.length > 1) {
            return List.of();
        }
        return cfg.worlds().stream().filter(w -> w.toLowerCase(Locale.ROOT).startsWith(start)).toList();
    }
}
