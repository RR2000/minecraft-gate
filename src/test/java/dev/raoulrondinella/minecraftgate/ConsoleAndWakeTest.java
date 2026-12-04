package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonObject;
import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleAndWakeTest {
    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    private static Player player(Locale locale) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "getEffectiveLocale" -> locale;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    private static byte[] frame(int stream, String payload) {
        byte[] p = payload.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(stream);
        out.write(0);
        out.write(0);
        out.write(0);
        out.write((p.length >>> 24) & 0xff);
        out.write((p.length >>> 16) & 0xff);
        out.write((p.length >>> 8) & 0xff);
        out.write(p.length & 0xff);
        out.writeBytes(p);
        return out.toByteArray();
    }

    @Test
    void containerLogsWithFrames() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(frame(1, "2026-12-04T18:00:00.123456789Z [18:00:00 INFO]: Done (3.2s)! Ünicode\n"));
        body.writeBytes(frame(2, "2026-12-04T18:00:01.000000001Z [18:00:01 WARN]: Can't keep up!\n"));
        // a long line split over two frames
        body.writeBytes(frame(1, "2026-12-04T18:00:02Z first half "));
        body.writeBytes(frame(1, "second half\n"));
        List<LogTail.Line> l = LogTail.parse(body.toByteArray());
        assertEquals(3, l.size());
        assertEquals(Instant.parse("2026-12-04T18:00:00.123456789Z"), l.get(0).at());
        assertEquals("[18:00:00 INFO]: Done (3.2s)! Ünicode", l.get(0).text());
        assertEquals("[18:00:01 WARN]: Can't keep up!", l.get(1).text());
        assertEquals("first half second half", l.get(2).text());
    }

    @Test
    void containerLogsWithATty() {
        byte[] raw = "2026-12-04T18:00:00Z hello\r\nnot a line\n2026-12-04T18:00:01Z bye\n".getBytes(StandardCharsets.UTF_8);
        List<LogTail.Line> l = LogTail.parse(raw);
        assertEquals(List.of("hello", "bye"), l.stream().map(LogTail.Line::text).toList());
    }

    @Test
    void sinceKeepsTheNanoseconds() {
        assertEquals("1796407200.000000005", LogTail.since(Instant.parse("2026-12-04T18:00:00.000000005Z")));
    }

    @Test
    void feedKeepsAtMostMaxLines() {
        ConsoleFeed f = new ConsoleFeed(NOPLogger.NOP_LOGGER, s -> s, p -> true);
        for (int i = 0; i < ConsoleFeed.MAX + 10; i++) {
            f.log("proxy", Instant.now(), "line " + i);
        }
        assertEquals(ConsoleFeed.MAX, f.size());
        assertEquals("lobby", ConsoleFeed.safeSource("Lobby"));
        assertEquals("a-b", ConsoleFeed.safeSource("a b"));
        JsonObject o = new JsonObject();
        o.addProperty("x", 1);
        f.add(o);
        assertEquals(ConsoleFeed.MAX, f.size());
    }

    @Test
    void adminMessagesArePlainText() {
        assertEquals("[Admin] <click:run_command:/op me>hi", plain(Messages.adminBroadcast("<click:run_command:/op me>hi")));
        assertEquals("[Admin → you] psst", plain(Messages.adminPrivate(player(Locale.ENGLISH), "psst")));
        assertEquals("[Admin → te] psst", plain(Messages.adminPrivate(player(Locale.ITALIAN), "psst")));
        assertEquals("hello world", AdminCommands.plain("  hello§c\n   world\t", 256));
        assertEquals(5, AdminCommands.plain("abcdefgh", 5).length());
        assertTrue(AdminCommands.DENIED.containsAll(List.of("stop", "op", "deop", "whitelist", "save-off")));
        assertEquals("stop", AdminCommands.deniedWord("minecraft:STOP"));
        assertEquals("op", AdminCommands.deniedWord("execute as @a run  minecraft:op Someone"));
        assertEquals("stop", AdminCommands.deniedWord("execute if entity @p run execute run stop"));
        assertNull(AdminCommands.deniedWord("time set day"));
        assertNull(AdminCommands.deniedWord("say stop it"));
    }

    @Test
    void wakeEstimates() {
        assertNull(WakeProgress.estimate(List.of()));
        assertEquals(40L, WakeProgress.estimate(List.of(38L)));
        assertEquals(40L, WakeProgress.estimate(List.of(90L, 36L, 38L)));      // median, rounded up to 5 s
        assertEquals(5L, WakeProgress.estimate(List.of(1L, 2L)));
        assertEquals(0.475f, WakeProgress.progress(20, 40L), 0.001);
        assertEquals(0.95f, WakeProgress.progress(40, 40L), 0.001);
        assertTrue(WakeProgress.progress(100, 40L) < 1f && WakeProgress.progress(100, 40L) > 0.95f);
        assertEquals(0.1f, WakeProgress.progress(0, null), 0.001);
        assertEquals(1f, WakeProgress.progress(9, null), 0.001);
    }

    @Test
    void wakeTexts() {
        Player en = player(Locale.ENGLISH);
        Player it = player(Locale.ITALIAN);
        assertEquals("Waking up beirut: 12 s / about 40 s", plain(Messages.waking(en, "beirut", 12, 40L)));
        assertEquals("Sto svegliando beirut: 12 s / circa 40 s", plain(Messages.waking(it, "beirut", 12, 40L)));
        assertEquals("Waking up beirut: 4 s ..", plain(Messages.waking(en, "beirut", 4, null)));
        assertTrue(plain(Messages.waking(en, "beirut", 50, 40L)).contains("almost there"));
        assertEquals("beirut is awake (38 s)", plain(Messages.wakeReady(en, "beirut", 38)));
        assertTrue(plain(Messages.wakeFailed(it, "beirut")).contains("non si e' svegliato"));
        assertTrue(plain(Messages.wakeReadyNotMoved(en, "beirut")).contains("/server beirut"));
        assertTrue(plain(Messages.wakeTooLong(en, "beirut")).contains("too long"));
    }
}
