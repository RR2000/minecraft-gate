package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.slf4j.Logger;

import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A friend whose Minecraft is on another version than a world gets told what to do, in their language (Italian for an
 * Italian client, English otherwise), instead of the bare "Outdated client" of the server.
 * <ul>
 *   <li>A world refuses the client (Paper: "Outdated client! Please use X", "Outdated server! I'm still on X", or the
 *   vanilla translatable keys): the kick is replaced by a guide, and the player stays where they were (the lobby) or
 *   is sent to the lobby. Older game: update it. Newer game: pick the world's version in the launcher, until the
 *   server catches up (ferraglia moves the worlds and ViaVersion by itself, usually within days).</li>
 *   <li>A client newer than the proxy and ViaVersion cannot even join: Velocity refuses it in the handshake, before any
 *   plugin, with the client's own "Incompatible client" text. What the gate can do is the server list: for such a
 *   client the version shows "Minecraft X" (the newest the proxy speaks, the worlds' version) and the description
 *   says, in both languages since a ping carries no language, to pick it in the launcher.</li>
 * </ul>
 */
final class VersionGuide {
    enum Kind { CLIENT_TOO_OLD, CLIENT_TOO_NEW, OTHER }

    record Mismatch(Kind kind, String version) {
    }

    private static final Pattern VERSION = Pattern.compile("(?<![0-9.])(\\d+\\.\\d+(?:\\.\\d+)?)(?![0-9.])");
    private static final Pattern OLD = Pattern.compile("(?i)outdated client");
    private static final Pattern NEW = Pattern.compile("(?i)outdated server|i.?m still on");
    private static final Pattern OTHER = Pattern.compile("(?i)incompatible client");

    private final Logger log;
    private final Messages messages;
    private final String lobby;
    private final Function<String, Optional<RegisteredServer>> servers;
    private final String newest;

    /**
     * @param newest the newest version the proxy speaks natively (ProtocolVersion.MAXIMUM_VERSION), shown to clients it
     *               does not know
     */
    VersionGuide(Logger log, Messages messages, String lobby, Function<String, Optional<RegisteredServer>> servers,
                 String newest) {
        this.log = log;
        this.messages = messages;
        this.lobby = lobby;
        this.servers = servers;
        this.newest = newest;
    }

    /** What a kick from a world says about versions; null when it is about something else. */
    static Mismatch parse(Component reason) {
        if (reason == null) {
            return null;
        }
        String plain = PlainTextComponentSerializer.plainText().serialize(reason);
        Kind kind = null;
        String args = "";
        if (reason instanceof TranslatableComponent t) {
            kind = switch (t.key()) {
                case "multiplayer.disconnect.outdated_client" -> Kind.CLIENT_TOO_OLD;
                case "multiplayer.disconnect.outdated_server" -> Kind.CLIENT_TOO_NEW;
                case "multiplayer.disconnect.incompatible" -> Kind.OTHER;
                default -> null;
            };
            StringBuilder b = new StringBuilder();
            t.arguments().forEach(a -> b.append(PlainTextComponentSerializer.plainText().serialize(a.asComponent()))
                    .append(' '));
            args = b.toString();
        }
        if (kind == null) {
            kind = OLD.matcher(plain).find() ? Kind.CLIENT_TOO_OLD : NEW.matcher(plain).find() ? Kind.CLIENT_TOO_NEW
                    : OTHER.matcher(plain).find() ? Kind.OTHER : null;
        }
        if (kind == null) {
            return null;
        }
        Matcher m = VERSION.matcher(args.isBlank() ? plain : args);
        return m.find() ? new Mismatch(kind, m.group(1)) : null;
    }

    /** OTHER made precise with the client's version when it is known; the others unchanged. */
    static Kind direction(Kind kind, String client, String world) {
        if (kind != Kind.OTHER || client == null || !VERSION.matcher(client).matches()) {
            return kind;
        }
        int c = compare(client, world);
        return c < 0 ? Kind.CLIENT_TOO_OLD : c > 0 ? Kind.CLIENT_TOO_NEW : Kind.OTHER;
    }

    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0);
            if (d != 0) {
                return d;
            }
        }
        return 0;
    }

    Component text(Player p, String world, Mismatch m) {
        String client = p.getProtocolVersion() == null || p.getProtocolVersion().isUnknown() ? null
                : p.getProtocolVersion().getMostRecentSupportedVersion();
        return switch (direction(m.kind(), client, m.version())) {
            case CLIENT_TOO_OLD -> messages.clientTooOld(p, world, m.version());
            case CLIENT_TOO_NEW -> messages.clientTooNew(p, world, m.version());
            case OTHER -> messages.clientOtherVersion(p, world, m.version());
        };
    }

    /**
     * The result for a version kick: a message where the player is (a move from the lobby), else the lobby with the
     * message, else the message as the disconnect screen. null = not a version kick, leave it to the others.
     */
    KickedFromServerEvent.ServerKickResult result(Player p, RegisteredServer from, Component reason) {
        Mismatch m = parse(reason);
        if (m == null) {
            return null;
        }
        String world = from.getServerInfo().getName();
        Component msg = text(p, world, m);
        boolean elsewhere = p.getCurrentServer().map(c -> !c.getServerInfo().getName().equals(world)).orElse(false);
        if (elsewhere) {
            return KickedFromServerEvent.Notify.create(msg);
        }
        Optional<RegisteredServer> l = world.equals(lobby) ? Optional.empty() : servers.apply(lobby);
        return l.<KickedFromServerEvent.ServerKickResult>map(s -> KickedFromServerEvent.RedirectPlayer.create(s, msg))
                .orElseGet(() -> KickedFromServerEvent.DisconnectPlayer.create(msg));
    }

    @Subscribe
    public void onKicked(KickedFromServerEvent e) {
        KickedFromServerEvent.ServerKickResult r = result(e.getPlayer(), e.getServer(),
                e.getServerKickReason().orElse(null));
        if (r != null) {
            log.info("{}: {} refused the client version ({}), guide shown", e.getPlayer().getUsername(),
                    e.getServer().getServerInfo().getName(),
                    PlainTextComponentSerializer.plainText().serialize(e.getServerKickReason().orElse(Component.empty())));
            e.setResult(r);
        }
    }

    /** The server list for a client the proxy does not know; the ping unchanged for everybody else. */
    ServerPing ping(ProtocolVersion client, ServerPing ping) {
        if (client == null || !client.isUnknown()) {
            return ping;
        }
        return ping.asBuilder()
                .version(new ServerPing.Version(ProtocolVersion.MAXIMUM_VERSION.getProtocol(), "Minecraft " + newest))
                .description(Messages.pingTooNew(newest))
                .build();
    }

    @Subscribe
    public void onPing(ProxyPingEvent e) {
        e.setPing(ping(e.getConnection().getProtocolVersion(), e.getPing()));
    }
}
