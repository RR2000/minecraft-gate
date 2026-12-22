package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.velocitypowered.api.proxy.ConnectionRequestBuilder;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

class WorldHoldsTest {
    private static final List<String> WORLDS = List.of("sbambapuncs", "tbilisi", "skyblock");
    private static final String EN = "This world is restarting to apply new settings: it is back in a few minutes.";
    private static final String IT =
            "Questo mondo si sta riavviando per applicare le nuove impostazioni: torna tra qualche minuto.";

    @TempDir
    Path dir;

    private final MutableClock clock = new MutableClock(Instant.now().truncatedTo(ChronoUnit.SECONDS));
    private final Map<String, List<Player>> players = new HashMap<>();
    private final List<Runnable> queued = new ArrayList<>();
    private Optional<RegisteredServer> lobby = Optional.of(server("lobby"));

    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    private static RegisteredServer server(String name) {
        ServerInfo info = new ServerInfo(name, InetSocketAddress.createUnresolved(name, 25565));
        return (RegisteredServer) Proxy.newProxyInstance(RegisteredServer.class.getClassLoader(),
                new Class<?>[]{RegisteredServer.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "getServerInfo" -> info;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "server(" + name + ")";
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    /** A player in a world: records chat, moves (connection requests) and disconnects. */
    static final class P {
        final List<String> chat = new CopyOnWriteArrayList<>();
        final List<String> movedTo = new CopyOnWriteArrayList<>();
        String disconnected;
        final Player player;

        P(Locale locale) {
            player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                    (proxy, m, args) -> switch (m.getName()) {
                        case "getEffectiveLocale" -> locale;
                        case "sendMessage" -> {
                            chat.add(plain((Component) args[0]));
                            yield null;
                        }
                        case "disconnect" -> {
                            disconnected = plain((Component) args[0]);
                            yield null;
                        }
                        case "createConnectionRequest" -> request(((RegisteredServer) args[0]).getServerInfo().getName());
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "player(" + locale + ")";
                        default -> throw new UnsupportedOperationException(m.getName());
                    });
        }

        private ConnectionRequestBuilder request(String to) {
            return (ConnectionRequestBuilder) Proxy.newProxyInstance(ConnectionRequestBuilder.class.getClassLoader(),
                    new Class<?>[]{ConnectionRequestBuilder.class}, (proxy, m, args) -> switch (m.getName()) {
                        case "connect" -> {
                            movedTo.add(to);
                            yield CompletableFuture.completedFuture(null);
                        }
                        default -> throw new UnsupportedOperationException(m.getName());
                    });
        }
    }

    private WorldHolds holds() {
        return new WorldHolds(NOPLogger.NOP_LOGGER, dir, WORLDS, clock,
                w -> List.copyOf(players.getOrDefault(w, List.of())), () -> lobby, queued::add,
                new Messages("https://minecraft.raoulrondinella.dev"));
    }

    private static JsonObject args(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private Path hold(String world, Instant modified) throws IOException {
        Path f = dir.resolve("settings").resolve("holds").resolve(world);
        Files.createDirectories(f.getParent());
        Files.writeString(f, modified + "\n", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(f, FileTime.from(modified));
        return f;
    }

    @Test
    void requestsAreCheckedWorldModeAndId() throws IOException {
        WorldHolds.Request r = WorldHolds.parse(args("{\"world\":\"tbilisi\",\"mode\":\"now\",\"restart\":5}"), WORLDS);
        assertEquals(new WorldHolds.Request("tbilisi", "now", 5), r);
        assertEquals("next", WorldHolds.parse(args("{\"world\":\"skyblock\",\"mode\":\"next\",\"restart\":1}"), WORLDS).mode());
        for (String bad : List.of(
                "{\"world\":\"lobby\",\"mode\":\"now\",\"restart\":5}",          // not a world of the configuration
                "{\"world\":\"../tbilisi\",\"mode\":\"now\",\"restart\":5}",
                "{\"mode\":\"now\",\"restart\":5}",
                "{\"world\":\"tbilisi\",\"mode\":\"later\",\"restart\":5}",
                "{\"world\":\"tbilisi\",\"restart\":5}",
                "{\"world\":\"tbilisi\",\"mode\":\"now\",\"restart\":0}",
                "{\"world\":\"tbilisi\",\"mode\":\"now\",\"restart\":-3}",
                "{\"world\":\"tbilisi\",\"mode\":\"now\",\"restart\":\"5\"}",
                "{\"world\":\"tbilisi\",\"mode\":\"now\",\"restart\":1.5}",
                "{\"world\":\"tbilisi\",\"mode\":\"now\"}")) {
            assertThrows(IOException.class, () -> WorldHolds.parse(args(bad), WORLDS), bad);
        }
        assertThrows(IOException.class, () -> WorldHolds.parse(null, WORLDS));
    }

    @Test
    void nextWritesTheRequestOnlyAndANewerOneReplacesIt() throws IOException {
        WorldHolds h = holds();
        P inside = new P(Locale.ENGLISH);
        players.put("tbilisi", List.of(inside.player));
        assertEquals("handed to the host (at the next restart)",
                h.handle(args("{\"world\":\"tbilisi\",\"mode\":\"next\",\"restart\":7}")));
        Path req = dir.resolve("settings/requests/tbilisi.json");
        JsonObject o = JsonParser.parseString(Files.readString(req)).getAsJsonObject();
        assertEquals("tbilisi", o.get("world").getAsString());
        assertEquals("next", o.get("mode").getAsString());
        assertEquals(7, o.get("restart").getAsLong());
        assertEquals(clock.instant(), Instant.parse(o.get("at").getAsString()));
        assertEquals(1, Files.readString(req).trim().lines().count(), "one compact line");
        assertFalse(Files.exists(dir.resolve("settings/holds/tbilisi")), "next: no hold");
        assertFalse(h.held("tbilisi"));
        assertTrue(inside.chat.isEmpty() && inside.movedTo.isEmpty(), "next: nobody moved");

        h.handle(args("{\"world\":\"tbilisi\",\"mode\":\"now\",\"restart\":8}"));
        o = JsonParser.parseString(Files.readString(req)).getAsJsonObject();
        assertEquals("now", o.get("mode").getAsString());
        assertEquals(8, o.get("restart").getAsLong());
        try (var files = Files.list(req.getParent())) {
            assertEquals(List.of("tbilisi.json"), files.map(f -> f.getFileName().toString()).toList(), "no tmp left");
        }
    }

    @Test
    void nowHoldsTheWorldAndMovesItsPlayersToTheLobby() throws IOException {
        WorldHolds h = holds();
        P en = new P(Locale.ENGLISH);
        P it = new P(Locale.ITALIAN);
        P elsewhere = new P(Locale.ENGLISH);
        players.put("tbilisi", List.of(en.player, it.player));
        players.put("sbambapuncs", List.of(elsewhere.player));
        String answer = h.handle(args("{\"world\":\"tbilisi\",\"mode\":\"now\",\"restart\":3}"));
        assertEquals("on hold, 2 players moved to the lobby; handed to the host", answer);
        assertTrue(Files.exists(dir.resolve("settings/holds/tbilisi")));
        assertTrue(Files.exists(dir.resolve("settings/requests/tbilisi.json")));
        assertTrue(h.held("tbilisi"));
        assertFalse(h.held("sbambapuncs"));
        assertEquals(List.of(EN), en.chat);
        assertEquals(List.of(IT), it.chat);
        assertEquals(List.of("lobby"), en.movedTo);
        assertEquals(List.of("lobby"), it.movedTo);
        assertTrue(elsewhere.chat.isEmpty() && elsewhere.movedTo.isEmpty());
        // the next tick does not move them a second time
        h.tick();
        queued.forEach(Runnable::run);
        assertEquals(1, en.movedTo.size());
    }

    @Test
    void withoutALobbyThePlayersAreDisconnectedWithTheText() throws IOException {
        lobby = Optional.empty();
        WorldHolds h = holds();
        P p = new P(Locale.ITALIAN);
        players.put("tbilisi", List.of(p.player));
        assertEquals("on hold, 1 player moved to the lobby; handed to the host",
                h.handle(args("{\"world\":\"tbilisi\",\"mode\":\"now\",\"restart\":3}")));
        assertEquals(IT, p.disconnected);
    }

    @Test
    void aHoldCountsForFifteenMinutesFromItsLastTouchThenGoesAway() throws IOException {
        WorldHolds h = holds();
        assertFalse(h.held("tbilisi"), "no file");
        Path f = hold("tbilisi", clock.instant().minus(Duration.ofMinutes(14)));
        assertTrue(h.held("tbilisi"));
        Files.setLastModifiedTime(f, FileTime.from(clock.instant().minus(Duration.ofMinutes(1))));   // the host touched it
        clock.advance(Duration.ofMinutes(13));
        assertTrue(h.held("tbilisi"));
        clock.advance(Duration.ofMinutes(2));
        assertFalse(h.held("tbilisi"), "15 minutes without news");
        assertFalse(Files.exists(f), "the old hold is removed");
        hold("lobby", clock.instant());
        assertFalse(h.held("lobby"), "only the worlds of the configuration");
    }

    @Test
    void onlyAnAllowedConnectionToAHeldWorldIsChanged() {
        assertEquals(WorldHolds.Decision.PASS, WorldHolds.decide(true, true, false, true, true));
        assertEquals(WorldHolds.Decision.PASS, WorldHolds.decide(false, true, true, true, true), "already denied");
        assertEquals(WorldHolds.Decision.PASS, WorldHolds.decide(true, false, true, true, true), "lobby, waiting room");
        assertEquals(WorldHolds.Decision.DENY, WorldHolds.decide(true, true, true, true, true), "from the lobby");
        assertEquals(WorldHolds.Decision.DENY, WorldHolds.decide(true, true, true, true, false));
        assertEquals(WorldHolds.Decision.LOBBY, WorldHolds.decide(true, true, true, false, true), "first connection");
        assertEquals(WorldHolds.Decision.DENY, WorldHolds.decide(true, true, true, false, false));
    }

    @Test
    void aHoldWrittenByTheHostMovesThePlayersAtTheNextTickAndItsEndIsSeen() throws IOException {
        WorldHolds h = holds();
        P p = new P(Locale.ENGLISH);
        players.put("skyblock", List.of(p.player));
        assertEquals(List.of(), h.tick());
        Path f = hold("skyblock", clock.instant());
        assertEquals(List.of("skyblock"), h.tick());
        assertEquals(1, queued.size(), "moved off the tick");
        queued.forEach(Runnable::run);
        assertEquals(List.of("lobby"), p.movedTo);
        assertEquals(List.of(EN), p.chat);
        assertEquals(List.of(), h.tick(), "still held: nothing again");
        Files.delete(f);
        assertEquals(List.of(), h.tick());
        assertFalse(h.held("skyblock"));
        // nobody inside: nothing to run
        queued.clear();
        hold("tbilisi", clock.instant());
        assertEquals(List.of("tbilisi"), h.tick());
        assertTrue(queued.isEmpty());
    }

    @Test
    void theMenuSaysAHeldWorldIsRestarting() throws IOException {
        WorldHolds h = holds();
        hold("tbilisi", clock.instant());
        var state = h.menuState(w -> "asleep");
        assertEquals("restarting", state.apply("tbilisi"));
        assertEquals("asleep", state.apply("skyblock"));
        assertEquals("tbilisi\n(restarting: new settings)", Messages.worldButton(null, "tbilisi", false, "restarting"));
        assertEquals("tbilisi\n(l'ultimo in cui eri, si riavvia: nuove impostazioni)",
                Messages.worldButton(new P(Locale.ITALIAN).player, "tbilisi", true, "restarting"));
    }

    @Test
    void messagesInEnglishAndItalian() {
        Messages m = new Messages("https://minecraft.raoulrondinella.dev");
        assertEquals(EN, plain(m.settingsRestart(new P(Locale.ENGLISH).player)));
        assertEquals(IT, plain(m.settingsRestart(new P(Locale.ITALIAN).player)));
        assertEquals(EN, plain(m.settingsRestart(null)));
        assertEquals(IT, plain(m.settingsRestartDisconnect(new P(Locale.ITALIAN).player)));
    }
}
