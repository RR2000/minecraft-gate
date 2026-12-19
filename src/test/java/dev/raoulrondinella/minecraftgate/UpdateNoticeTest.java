package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

class UpdateNoticeTest {
    private static final Instant T = Instant.parse("2026-12-19T15:00:00Z");

    @TempDir
    Path dir;

    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    /** A player that records what the notice does to it. */
    static final class Fake {
        final Locale locale;
        final UUID id = UUID.randomUUID();
        final List<String> chat = new ArrayList<>();
        final List<String> titles = new ArrayList<>();
        final List<BossBar> bars = new ArrayList<>();
        String disconnected;
        boolean active = true;
        final Player player;

        Fake(Locale locale) {
            this.locale = locale;
            this.player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                    (proxy, m, args) -> switch (m.getName()) {
                        case "getEffectiveLocale" -> locale;
                        case "getUniqueId" -> id;
                        case "isActive" -> active;
                        case "sendMessage" -> {
                            chat.add(plain((Component) args[0]));
                            yield null;
                        }
                        case "showTitle" -> {
                            Title t = (Title) args[0];
                            titles.add(plain(t.title()) + " / " + plain(t.subtitle()));
                            yield null;
                        }
                        case "showBossBar" -> {
                            bars.add((BossBar) args[0]);
                            yield null;
                        }
                        case "hideBossBar" -> {
                            bars.remove((BossBar) args[0]);
                            yield null;
                        }
                        case "disconnect" -> {
                            disconnected = plain((Component) args[0]);
                            active = false;
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "fake(" + locale + ")";
                        default -> throw new UnsupportedOperationException(m.getName());
                    });
        }

        String bar() {
            return bars.isEmpty() ? null : plain(bars.getLast().name());
        }
    }

    private final List<Player> online = new CopyOnWriteArrayList<>();
    private final MutableClock clock = new MutableClock(T);

    private UpdateNotice notice() {
        return new UpdateNotice(NOPLogger.NOP_LOGGER, dir, () -> List.copyOf(online), clock);
    }

    private void request(String body, Instant written) throws IOException {
        Path f = dir.resolve(UpdateNotice.REQUEST);
        Files.writeString(f, body, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(f, FileTime.from(written));
    }

    private String done() throws IOException {
        Path f = dir.resolve(UpdateNotice.DONE);
        return Files.exists(f) ? Files.readString(f, StandardCharsets.UTF_8).trim() : null;
    }

    private void seconds(UpdateNotice n, int s) {
        for (int i = 0; i < s; i++) {
            clock.advance(Duration.ofSeconds(1));
            n.tick();
        }
    }

    @Test
    void secondsAreClamped() {
        assertEquals(60, UpdateNotice.parseSeconds("60\n"));
        assertEquals(5, UpdateNotice.parseSeconds("1"));
        assertEquals(120, UpdateNotice.parseSeconds("600"));
        assertNull(UpdateNotice.parseSeconds("soon"));
        assertNull(UpdateNotice.parseSeconds(null));
    }

    @Test
    void chatAtTheStartAt30AndAt10EvenIfATickIsLate() {
        assertTrue(UpdateNotice.chatAt(-1, 60, 60));
        assertFalse(UpdateNotice.chatAt(60, 59, 60));
        assertTrue(UpdateNotice.chatAt(31, 30, 60));
        assertTrue(UpdateNotice.chatAt(31, 29, 60));        // 30 skipped
        assertFalse(UpdateNotice.chatAt(30, 29, 60));
        assertTrue(UpdateNotice.chatAt(11, 10, 60));
        assertFalse(UpdateNotice.chatAt(10, 9, 60));
        assertTrue(UpdateNotice.chatAt(11, 10, 20));        // a 20 s countdown: start and 10
        assertFalse(UpdateNotice.chatAt(31, 30, 30));       // 30 is the start itself, said once
        assertTrue(UpdateNotice.titleAt(5, 60));
        assertTrue(UpdateNotice.titleAt(1, 60));
        assertFalse(UpdateNotice.titleAt(6, 60));
        assertFalse(UpdateNotice.titleAt(0, 60));
    }

    @Test
    void nobodyOnlineAnswersAtOnce() throws IOException {
        UpdateNotice n = notice();
        request("60", T);
        n.tick();
        assertFalse(Files.exists(dir.resolve(UpdateNotice.REQUEST)), "the request is taken");
        assertEquals("players=0", done());
        assertTrue(n.updating());
    }

    @Test
    void aStaleRequestIsDroppedWithoutAnswer() throws IOException {
        UpdateNotice n = notice();
        online.add(new Fake(Locale.ENGLISH).player);
        request("60", T.minusSeconds(45));
        n.tick();
        assertFalse(Files.exists(dir.resolve(UpdateNotice.REQUEST)));
        assertNull(done());
        assertFalse(n.updating());
    }

    @Test
    void countdownInThePlayersLanguageThenTheAnswer() throws IOException {
        UpdateNotice n = notice();
        Fake en = new Fake(Locale.US);
        Fake it = new Fake(Locale.ITALY);
        online.add(en.player);
        online.add(it.player);
        request("60", T);
        n.tick();
        assertNull(done(), "no answer before the end");
        assertEquals("Update: the server restarts in 60 s", en.bar());
        assertEquals("Aggiornamento: il server riparte tra 60 s", it.bar());
        assertEquals(1, en.chat.size());
        assertTrue(en.chat.get(0).startsWith("[Server] Update in progress: the server restarts in 60 s."), en.chat.get(0));
        assertTrue(it.chat.get(0).startsWith("[Server] Aggiornamento in corso"), it.chat.get(0));
        assertEquals(List.of("Update in progress / The server restarts in 60 s"), en.titles);

        seconds(n, 30);                                     // 30 left
        assertEquals("Update: the server restarts in 30 s", en.bar());
        assertEquals(2, en.chat.size());
        assertEquals(BossBar.Color.YELLOW, en.bars.getLast().color());
        assertEquals(0.5f, en.bars.getLast().progress(), 0.001f);

        Fake late = new Fake(Locale.ITALY);                 // joins during the countdown: the bar and the reason once
        online.add(late.player);
        seconds(n, 1);
        assertEquals("Aggiornamento: il server riparte tra 29 s", late.bar());
        assertEquals(1, late.chat.size());

        seconds(n, 19);                                     // 10 left
        assertEquals(3, en.chat.size());
        assertEquals(BossBar.Color.RED, en.bars.getLast().color());
        seconds(n, 9);                                      // 1 left: titles 5..1
        assertEquals(List.of("5", "4", "3", "2", "1"), en.titles.subList(1, en.titles.size()).stream()
                .map(t -> t.substring(0, t.indexOf(' '))).toList());
        assertNull(done());

        seconds(n, 1);
        assertEquals("players=2", done(), "players online when the request came");
        assertEquals("Update: the server restarts now", en.bar());
        assertEquals(3, en.chat.size(), "no more chat");
        assertEquals(1, en.bars.size(), "one bar per player");

        seconds(n, 61);                                     // the proxy did not go down: the bar goes away
        assertTrue(en.bars.isEmpty() && it.bars.isEmpty() && late.bars.isEmpty());
    }

    @Test
    void theCountdownEndsWhenTheLastPlayerLeaves() throws IOException {
        UpdateNotice n = notice();
        Fake en = new Fake(Locale.ENGLISH);
        online.add(en.player);
        request("60", T);
        n.tick();
        seconds(n, 5);
        online.clear();
        en.active = false;
        seconds(n, 1);
        assertEquals("players=1", done());
    }

    @Test
    void shutdownDisconnectsEverybodyWithTheUpdateText() throws IOException {
        UpdateNotice n = notice();
        Fake en = new Fake(Locale.ENGLISH);
        Fake it = new Fake(Locale.ITALY);
        online.add(en.player);
        online.add(it.player);
        request("60", T);
        n.tick();
        seconds(n, 60);
        n.onPreShutdown(null);
        assertEquals("Update in progress\nThe server is back in about a minute.\nYour world is saved, just join again.",
                en.disconnected);
        assertTrue(it.disconnected.startsWith("Aggiornamento in corso\nIl server torna tra un minuto circa."), it.disconnected);
    }

    @Test
    void shutdownWithoutARecentRequestIsAPlainRestart() throws IOException {
        UpdateNotice n = notice();
        Fake en = new Fake(Locale.ENGLISH);
        Fake it = new Fake(Locale.ITALY);
        online.add(en.player);
        online.add(it.player);
        n.onPreShutdown(null);
        assertTrue(en.disconnected.startsWith("The server is restarting"), en.disconnected);
        assertTrue(it.disconnected.startsWith("Il server si sta riavviando"), it.disconnected);

        // a request long ago (a deploy that did not restart the proxy) does not make a later stop an update
        online.clear();
        request("60", T);
        n.tick();
        clock.advance(UpdateNotice.RECENT.plusSeconds(1));
        assertFalse(n.updating());
    }
}
