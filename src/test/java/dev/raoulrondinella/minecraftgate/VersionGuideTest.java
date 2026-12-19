package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import com.velocitypowered.api.proxy.server.ServerPing;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.Locale;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class VersionGuideTest {
    private static final Messages MSG = new Messages("https://minecraft-dev.raoulrondinella.dev");

    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    private static RegisteredServer server(String name) {
        ServerInfo info = new ServerInfo(name, InetSocketAddress.createUnresolved(name, 25565));
        return (RegisteredServer) Proxy.newProxyInstance(RegisteredServer.class.getClassLoader(),
                new Class<?>[]{RegisteredServer.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "getServerInfo" -> info;
                    case "toString" -> "server(" + name + ")";
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    private static ServerConnection on(String name) {
        ServerInfo info = new ServerInfo(name, InetSocketAddress.createUnresolved(name, 25565));
        return (ServerConnection) Proxy.newProxyInstance(ServerConnection.class.getClassLoader(),
                new Class<?>[]{ServerConnection.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "getServerInfo" -> info;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    /** A Player with a locale, a client version and the server it is on (null = none yet). */
    private static Player player(Locale locale, ProtocolVersion version, String current) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "getEffectiveLocale" -> locale;
                    case "getProtocolVersion" -> version;
                    case "getCurrentServer" -> Optional.ofNullable(current == null ? null : on(current));
                    case "getUsername" -> "Someone";
                    case "toString" -> "player(" + locale + ")";
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    private static VersionGuide guide() {
        return new VersionGuide(NOPLogger.NOP_LOGGER, MSG, "lobby",
                n -> n.equals("lobby") ? Optional.of(server("lobby")) : Optional.empty(), "26.3");
    }

    @Test
    void paperAndVanillaKicksAreRead() {
        assertEquals(new VersionGuide.Mismatch(VersionGuide.Kind.CLIENT_TOO_OLD, "26.4.1"),
                VersionGuide.parse(Component.text("Outdated client! Please use 26.4.1")));
        assertEquals(new VersionGuide.Mismatch(VersionGuide.Kind.CLIENT_TOO_NEW, "26.3"),
                VersionGuide.parse(Component.text("Outdated server! I'm still on 26.3")));
        assertEquals(new VersionGuide.Mismatch(VersionGuide.Kind.CLIENT_TOO_OLD, "1.21.11"),
                VersionGuide.parse(Component.translatable("multiplayer.disconnect.outdated_client", Component.text("1.21.11"))));
        assertEquals(new VersionGuide.Mismatch(VersionGuide.Kind.CLIENT_TOO_NEW, "26.3"),
                VersionGuide.parse(Component.translatable("multiplayer.disconnect.outdated_server", Component.text("26.3"))));
        assertEquals(new VersionGuide.Mismatch(VersionGuide.Kind.OTHER, "26.4"),
                VersionGuide.parse(Component.translatable("multiplayer.disconnect.incompatible", Component.text("26.4"))));
    }

    @Test
    void otherKicksAreLeftAlone() {
        assertNull(VersionGuide.parse(null));
        assertNull(VersionGuide.parse(Component.text("You have been kicked")));
        assertNull(VersionGuide.parse(Component.text("Server closed")));
        assertNull(VersionGuide.parse(Component.text("Outdated client!")), "no version to show: not ours");
        assertNull(VersionGuide.parse(Component.translatable("multiplayer.disconnect.kicked")));
        assertNull(guide().result(player(Locale.ITALY, ProtocolVersion.MAXIMUM_VERSION, "lobby"), server("beirut"),
                Component.text("Timed out")));
    }

    @Test
    void theClientVersionTellsTheDirectionWhenTheWorldDoesNot() {
        assertEquals(VersionGuide.Kind.CLIENT_TOO_OLD, VersionGuide.direction(VersionGuide.Kind.OTHER, "26.3", "26.4.1"));
        assertEquals(VersionGuide.Kind.CLIENT_TOO_NEW, VersionGuide.direction(VersionGuide.Kind.OTHER, "26.4.1", "26.4"));
        assertEquals(VersionGuide.Kind.OTHER, VersionGuide.direction(VersionGuide.Kind.OTHER, null, "26.4"));
        assertEquals(VersionGuide.Kind.CLIENT_TOO_OLD, VersionGuide.direction(VersionGuide.Kind.CLIENT_TOO_OLD, "26.9", "26.4"),
                "the world's own word wins");
        assertTrue(VersionGuide.compare("1.21.11", "26.1") < 0);
        assertTrue(VersionGuide.compare("26.4.1", "26.4") > 0);
        assertEquals(0, VersionGuide.compare("26.4", "26.4.0"));
    }

    @Test
    void italianForItalianClientsEnglishOtherwise() {
        Player it = player(Locale.ITALY, ProtocolVersion.MAXIMUM_VERSION, "lobby");
        Player de = player(Locale.GERMANY, ProtocolVersion.MAXIMUM_VERSION, "lobby");
        String tooNewIt = plain(MSG.clientTooNew(it, "tbilisi", "26.4.1"));
        String tooNewDe = plain(MSG.clientTooNew(de, "tbilisi", "26.4.1"));
        assertTrue(tooNewIt.startsWith("tbilisi non supporta ancora la tua versione di Minecraft: gira su 26.4.1."), tooNewIt);
        assertTrue(tooNewIt.contains("Installazioni") && tooNewIt.contains("Nuova installazione") && tooNewIt.contains("26.4.1"));
        assertTrue(tooNewDe.startsWith("tbilisi does not support your Minecraft version yet: it runs on 26.4.1."), tooNewDe);
        assertTrue(tooNewDe.contains("Installations") && tooNewDe.contains("New installation"));
        String oldIt = plain(MSG.clientTooOld(it, "beirut", "26.4.1"));
        String oldEn = plain(MSG.clientTooOld(player(Locale.US, ProtocolVersion.MAXIMUM_VERSION, null), "beirut", "26.4.1"));
        assertTrue(oldIt.contains("il tuo gioco e' piu' vecchio") && oldIt.contains("Aggiornalo"), oldIt);
        assertTrue(oldEn.contains("your game is older") && oldEn.contains("Update it"), oldEn);
        assertTrue(plain(MSG.clientOtherVersion(it, "beirut", "26.4")).contains("non accetta la versione del tuo gioco"));
        assertTrue(plain(MSG.clientOtherVersion(null, "beirut", "26.4")).contains("does not accept your game version"));
    }

    @Test
    void fromTheLobbyTheGuideShowsWhereThePlayerIs() {
        Player p = player(Locale.ITALY, ProtocolVersion.MAXIMUM_VERSION, "lobby");
        KickedFromServerEvent.ServerKickResult r = guide().result(p, server("tbilisi"),
                Component.text("Outdated client! Please use 26.4.1"));
        assertInstanceOf(KickedFromServerEvent.Notify.class, r);
        assertTrue(plain(((KickedFromServerEvent.Notify) r).getMessageComponent()).startsWith("tbilisi gira su Minecraft 26.4.1"));
    }

    @Test
    void withoutAServerThePlayerGoesToTheLobbyWithTheGuide() {
        Player p = player(Locale.ENGLISH, ProtocolVersion.MAXIMUM_VERSION, null);
        KickedFromServerEvent.ServerKickResult r = guide().result(p, server("beirut"),
                Component.text("Outdated server! I'm still on 26.3"));
        KickedFromServerEvent.RedirectPlayer redirect = assertInstanceOf(KickedFromServerEvent.RedirectPlayer.class, r);
        assertEquals("lobby", redirect.getServer().getServerInfo().getName());
        assertTrue(plain(redirect.getMessageComponent()).startsWith("beirut does not support your Minecraft version yet"));
    }

    @Test
    void kickedFromTheLobbyItselfTheGuideIsTheDisconnectScreen() {
        Player p = player(Locale.ENGLISH, ProtocolVersion.MAXIMUM_VERSION, "lobby");
        KickedFromServerEvent.ServerKickResult r = guide().result(p, server("lobby"),
                Component.text("Outdated client! Please use 26.5"));
        KickedFromServerEvent.DisconnectPlayer d = assertInstanceOf(KickedFromServerEvent.DisconnectPlayer.class, r);
        assertTrue(plain(d.getReasonComponent()).contains("lobby runs on Minecraft 26.5"));
    }

    @Test
    void theServerListHelpsOnlyClientsTheProxyDoesNotKnow() {
        ServerPing ping = new ServerPing(new ServerPing.Version(777, "Velocity 1.7.2-26.3"), null,
                Component.text("ferraglia"), null);
        assertSame(ping, guide().ping(ProtocolVersion.MAXIMUM_VERSION, ping));
        ServerPing unknown = guide().ping(ProtocolVersion.UNKNOWN, ping);
        assertEquals("Minecraft 26.3", unknown.getVersion().getName());
        assertEquals(ProtocolVersion.MAXIMUM_VERSION.getProtocol(), unknown.getVersion().getProtocol());
        String motd = plain(unknown.getDescriptionComponent());
        assertEquals("Your game is too new / Gioco troppo nuovo\nLauncher: pick / scegli Minecraft 26.3", motd);
        for (String line : motd.split("\n")) {
            assertTrue(line.length() <= 45, "fits the server list: " + line);
        }
    }
}
