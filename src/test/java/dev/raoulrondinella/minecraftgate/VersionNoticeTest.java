package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class VersionNoticeTest {
    private static final Instant NOW = Instant.parse("2026-12-20T11:00:00Z");
    private static final List<String> WORLDS = List.of("sbambapuncs", "val-di-susa", "skyblock", "tbilisi");

    /** The file of tools/minecraft_versions.py on prod, 20/12/2026 (trimmed). */
    static String json(String generated, String release, String newest, String newestChannel, String stable,
                       Object viaAccepts, String anchor, String skyblock) {
        return """
                {"generated_at": "%s", "errors": [],
                 "mojang": {"release": "%s", "snapshot": "26.5-snapshot-2"},
                 "paper": {"newest": "%s", "newest_channel": "%s", "stable": "%s",
                           "channels": %s},
                 "viaversion": {"enabled": true, "version": "5.13.2", "release_supported": %s},
                 "worlds": [
                  {"name": "sbambapuncs", "configured": "%s", "channel": "latest-stable", "reason": null},
                  {"name": "val-di-susa", "configured": "%s", "channel": "latest-stable", "reason": null},
                  {"name": "skyblock", "configured": "%s", "channel": "pinned",
                   "reason": "BentoBox 3.25.1 and its addons (worlds/skyblock/plugins.txt) support Paper 26.3.",
                   "players": {"en": "its plugins (BentoBox and its addons) do not support a newer Paper yet.",
                               "it": "i suoi plugin (BentoBox e i suoi addon) non supportano ancora un Paper piu' nuovo."}},
                  {"name": "tbilisi", "configured": "%s", "channel": "latest-stable"}]}
                """.formatted(generated, release, newest, newestChannel, stable, channels(newest, newestChannel, stable),
                viaAccepts, anchor, anchor, skyblock, anchor);
    }

    /** "channels" of the file: the newest down to the stable one (as minecraft_versions.py scans them). */
    private static String channels(String newest, String newestChannel, String stable) {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put(newest, newestChannel);
        if (newest.equals("26.4.1") && !stable.equals("26.4.1")) {
            m.put("26.4", "ALPHA");
        }
        m.put(stable, "STABLE");
        StringBuilder b = new StringBuilder("{");
        m.forEach((k, v) -> b.append(b.length() > 1 ? ", " : "").append('"').append(k).append("\": \"").append(v).append('"'));
        return b.append('}').toString();
    }

    /** Today: Minecraft 26.4.1 out, Paper 26.4.1 only ALPHA, the worlds on 26.3, ViaVersion accepts 26.4.1. */
    static final String TODAY = json("2026-12-20T10:23:04+00:00", "26.4.1", "26.4.1", "ALPHA", "26.3", true,
            "26.3", "26.3");

    private static String plain(Component c) {
        return c == null ? null : PlainTextComponentSerializer.plainText().serialize(c);
    }

    private static ServerConnection on(String name) {
        ServerInfo info = new ServerInfo(name, InetSocketAddress.createUnresolved(name, 25565));
        return (ServerConnection) Proxy.newProxyInstance(ServerConnection.class.getClassLoader(),
                new Class<?>[]{ServerConnection.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "getServerInfo" -> info;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    /** A player on a server (null = none) that records its chat. */
    static final class Fake {
        final UUID id = UUID.randomUUID();
        final List<Component> chat = new ArrayList<>();
        String at;
        ProtocolVersion version = ProtocolVersion.MINECRAFT_26_3;
        final Player player;

        Fake(Locale locale, String at) {
            this.at = at;
            this.player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                    (proxy, m, args) -> switch (m.getName()) {
                        case "getEffectiveLocale" -> locale;
                        case "getUniqueId" -> id;
                        case "isActive" -> true;
                        case "getProtocolVersion" -> version;
                        case "getCurrentServer" -> Optional.ofNullable(this.at == null ? null : on(this.at));
                        case "sendMessage" -> {
                            chat.add((Component) args[0]);
                            yield null;
                        }
                        case "hashCode" -> id.hashCode();
                        case "equals" -> proxy == args[0];
                        case "toString" -> "player(" + locale + ")";
                        default -> throw new UnsupportedOperationException(m.getName());
                    });
        }

        List<String> lines() {
            return chat.stream().map(VersionNoticeTest::plain).toList();
        }
    }

    private static VersionNotice.Status today() {
        return VersionNotice.parse(TODAY);
    }

    /** client: the player's Java version, null for a Bedrock player. */
    private static String world(Locale l, String world, String running, VersionNotice.Status s, String client) {
        return plain(VersionNotice.worldAnswer(new Fake(l, world).player, world, running, s, NOW, client));
    }

    private static String lobby(Locale l, VersionNotice.Status s, String client) {
        return plain(VersionNotice.lobbyAnswer(new Fake(l, "lobby").player, s, WORLDS, NOW, client));
    }

    private static String notice(Locale l, VersionNotice.Status s, String client) {
        return plain(VersionNotice.lobbyNotice(new Fake(l, "lobby").player, s, WORLDS, NOW, client));
    }

    // ------------------------------------------------------------------------------------------- what players read

    @Test
    void todayInAWorldEnglish() {
        assertEquals("""
                sbambapuncs runs Minecraft 26.3 on Paper (stable build).
                Minecraft 26.4.1 is out, but Paper has it only as an alpha (a test build).
                The worlds move to it by themselves as soon as Paper marks it stable.
                Play with Minecraft 26.3 until then: the lobby tells you when the worlds move.""",
                world(Locale.US, "sbambapuncs", "26.3", today(), "26.3"));
    }

    @Test
    void todayInAWorldItalian() {
        assertEquals("""
                sbambapuncs gira su Minecraft 26.3 con Paper (build stabile).
                E' uscito Minecraft 26.4.1, ma Paper ce l'ha solo in alpha (una versione di prova).
                I mondi ci passano da soli appena Paper la segna come stabile.
                Fino ad allora gioca con Minecraft 26.3: quando i mondi passano te lo dice la lobby.""",
                world(Locale.ITALY, "sbambapuncs", "26.3", today(), "26.3"));
    }

    @Test
    void neverLatestAndNeverToUpdateWhileTheWorldsWait() {
        for (Locale l : List.of(Locale.US, Locale.ITALY)) {
            for (String client : java.util.Arrays.asList("26.3", null)) {
                List<String> all = new ArrayList<>();
                for (String w : WORLDS) {
                    all.add(world(l, w, null, today(), client));
                }
                all.add(lobby(l, today(), client));
                all.add(notice(l, today(), client));
                for (String s : all) {
                    String x = s.toLowerCase(Locale.ROOT);
                    assertFalse(x.contains("latest") || x.contains("newest") || x.contains("ultima"), s);
                    assertFalse(x.contains("update it") || x.contains("aggiornalo") || x.contains("already join")
                            || x.contains("gia' entrare"), s);
                }
            }
        }
    }

    @Test
    void skyblockSaysWhyItStays() {
        assertEquals("""
                skyblock runs Minecraft 26.3 on Paper (stable build).
                Minecraft 26.4.1 is out.
                skyblock stays on 26.3 for now: its plugins (BentoBox and its addons) do not support a newer Paper yet.""",
                world(Locale.US, "skyblock", "26.3", today(), "26.3"));
        assertEquals("""
                skyblock gira su Minecraft 26.3 con Paper (build stabile).
                E' uscito Minecraft 26.4.1.
                skyblock per ora resta su 26.3: i suoi plugin (BentoBox e i suoi addon) non supportano ancora un Paper piu' nuovo.""",
                world(Locale.ITALY, "skyblock", "26.3", today(), null));
    }

    @Test
    void theLobbyTellsAboutAllTheWorlds() {
        assertEquals("""
                The worlds run Minecraft 26.3 on Paper (stable build).
                Minecraft 26.4.1 is out, but Paper has it only as an alpha (a test build).
                The worlds move to it by themselves as soon as Paper marks it stable.
                skyblock stays on 26.3 for now: its plugins (BentoBox and its addons) do not support a newer Paper yet.
                Play with Minecraft 26.3 until then: the lobby tells you when the worlds move.""",
                lobby(Locale.US, today(), "26.3"));
        assertFalse(lobby(Locale.US, today(), null).contains("Play with"), "Bedrock: no advice about the Java game");
    }

    @Test
    void theLobbyLineToday() {
        assertEquals("[Server] Minecraft 26.4.1 is out, but Paper has it only as an alpha (a test build). The worlds "
                + "stay on 26.3 and move to it by themselves as soon as Paper marks it stable. Play with Minecraft 26.3 "
                + "until then: the lobby tells you when the worlds move. Details: /version", notice(Locale.US, today(), "26.3"));
        assertEquals("[Server] E' uscito Minecraft 26.4.1, ma Paper ce l'ha solo in alpha (una versione di prova). I "
                        + "mondi restano su 26.3 e ci passano da soli appena Paper la segna come stabile. Fino ad allora gioca "
                        + "con Minecraft 26.3: quando i mondi passano te lo dice la lobby. Dettagli: /version",
                notice(Locale.ITALY, today(), "26.3"));
        assertEquals("[Server] Minecraft 26.4.1 is out, but Paper has it only as an alpha (a test build). The worlds "
                + "stay on 26.3 and move to it by themselves as soon as Paper marks it stable. Details: /version",
                notice(Locale.US, today(), null), "Bedrock: no advice about the Java game");
        Component c = VersionNotice.lobbyNotice(new Fake(Locale.US, "lobby").player, today(), WORLDS, NOW, "26.3");
        assertTrue(noClicks(c), "plain text: no click or hover anywhere");
    }

    private static boolean noClicks(Component c) {
        return c.clickEvent() == null && c.hoverEvent() == null && c.children().stream().allMatch(VersionNoticeTest::noClicks);
    }

    /** The worlds moved to 26.4.1 (stable), skyblock stays on 26.3. */
    private static VersionNotice.Status moved() {
        return VersionNotice.parse(json("2026-12-20T10:23:04+00:00", "26.4.1", "26.4.1", "STABLE", "26.4.1", true,
                "26.4.1", "26.3"));
    }

    @Test
    void afterTheMoveAnOlderGameIsToldToUpdate() {
        assertEquals("[Server] The worlds are now on Minecraft 26.4.1 and your game is on 26.3: update it to 26.4.1 to "
                + "play (Minecraft Launcher: the latest release).", notice(Locale.US, moved(), "26.3"));
        assertEquals("[Server] I mondi ora sono su Minecraft 26.4.1 e il tuo gioco e' su 26.3: aggiornalo a 26.4.1 per "
                + "giocare (Minecraft Launcher: l'ultima versione).", notice(Locale.ITALY, moved(), "26.3"));
        assertNull(VersionNotice.lobbyNotice(null, moved(), WORLDS, NOW, "26.4.1"), "the right game: nothing to tell");
        assertNull(VersionNotice.lobbyNotice(null, moved(), WORLDS, NOW, null), "Bedrock: nothing about Java");
        assertEquals("""
                The worlds run Minecraft 26.4.1 on Paper (stable build).
                skyblock runs Minecraft 26.3 on Paper.
                That is the newest Minecraft release.
                skyblock stays on 26.3 for now: its plugins (BentoBox and its addons) do not support a newer Paper yet.
                The worlds are now on Minecraft 26.4.1 and your game is on 26.3: update it to 26.4.1 to play (Minecraft Launcher: the latest release).""",
                lobby(Locale.US, moved(), "26.3"));
        // moved to 26.4.1 while Mojang is already on 26.5: the launcher's latest release would be the wrong one
        VersionNotice.Status ahead = VersionNotice.parse(json("2026-12-20T10:23:04+00:00", "26.5", "26.4.1", "STABLE",
                "26.4.1", true, "26.4.1", "26.3"));
        assertTrue(notice(Locale.US, ahead, "26.3").endsWith(
                "update it to 26.4.1 to play (Minecraft Launcher: Installations, New installation, version 26.4.1)."));
        assertTrue(notice(Locale.ITALY, ahead, "26.3").endsWith(
                "(Minecraft Launcher: Installazioni, Nuova installazione, versione 26.4.1)."));
    }

    @Test
    void onTheNewestReleaseItSaysSo() {
        assertEquals("""
                sbambapuncs runs Minecraft 26.4.1 on Paper (stable build).
                That is the newest Minecraft release.""", world(Locale.US, "sbambapuncs", "26.4.1", moved(), "26.4.1"));
        assertEquals("""
                sbambapuncs gira su Minecraft 26.4.1 con Paper (build stabile).
                E' l'ultima versione di Minecraft.""", world(Locale.ITALY, "sbambapuncs", null, moved(), "26.4.1"));
        assertEquals("""
                The worlds run Minecraft 26.4.1 on Paper (stable build).
                skyblock runs Minecraft 26.3 on Paper.
                That is the newest Minecraft release.
                skyblock stays on 26.3 for now: its plugins (BentoBox and its addons) do not support a newer Paper yet.""",
                lobby(Locale.US, moved(), "26.4.1"));
    }

    @Test
    void stableInPaperMeansSoon() {
        VersionNotice.Status s = VersionNotice.parse(json("2026-12-20T10:23:04+00:00", "26.4.1", "26.4.1", "STABLE",
                "26.4.1", true, "26.3", "26.3"));
        assertEquals("""
                val-di-susa runs Minecraft 26.3 on Paper.
                Minecraft 26.4.1 is out and Paper has a stable build of it.
                The worlds move to it by themselves soon, when nobody is playing.""",
                world(Locale.US, "val-di-susa", "26.3", s, null));
        assertTrue(world(Locale.ITALY, "val-di-susa", "26.3", s, null)
                .contains("E' uscito Minecraft 26.4.1 e Paper ce l'ha in versione stabile.\n"
                        + "I mondi ci passano da soli a breve, quando non gioca nessuno."));
    }

    @Test
    void noPaperBuildAtAll() {
        VersionNotice.Status s = VersionNotice.parse(json("2026-12-20T10:23:04+00:00", "26.5", "26.4.1", "ALPHA",
                "26.3", true, "26.3", "26.3"));
        assertTrue(world(Locale.US, "tbilisi", "26.3", s, null).contains(
                "Minecraft 26.5 is out, but Paper does not have it yet.\n"
                        + "The worlds move to it by themselves as soon as Paper marks it stable."));
        assertTrue(world(Locale.ITALY, "tbilisi", "26.3", s, null).contains(
                "E' uscito Minecraft 26.5, ma Paper non ce l'ha ancora.\n"
                        + "I mondi ci passano da soli appena Paper la segna come stabile."));
    }

    @Test
    void whenTheNewGameCannotJoinTheWorldsMoveAtTheFirstBuild() {
        assertEquals(VersionNotice.Move.SOON, VersionNotice.move("STABLE", true));
        assertEquals(VersionNotice.Move.SOON, VersionNotice.move("RECOMMENDED", null));
        assertEquals(VersionNotice.Move.WHEN_STABLE, VersionNotice.move("ALPHA", true));
        assertEquals(VersionNotice.Move.WHEN_STABLE, VersionNotice.move("BETA", null));
        assertEquals(VersionNotice.Move.WHEN_STABLE, VersionNotice.move(null, true));
        assertEquals(VersionNotice.Move.SOON, VersionNotice.move("ALPHA", false), "paper-update takes the alpha");
        assertEquals(VersionNotice.Move.WHEN_ANY_BUILD, VersionNotice.move(null, false));
        VersionNotice.Status s = VersionNotice.parse(json("2026-12-20T10:23:04+00:00", "26.5", "26.4.1", "ALPHA",
                "26.3", false, "26.3", "26.3"));
        String en = world(Locale.US, "sbambapuncs", "26.3", s, null);
        assertTrue(en.endsWith("The worlds move to it by themselves as soon as Paper has a build of it."), en);
        assertTrue(world(Locale.ITALY, "sbambapuncs", "26.3", s, null)
                .endsWith("I mondi ci passano da soli appena Paper ne ha una build."));
    }

    @Test
    void anOldFileMakesNoClaim() {
        VersionNotice.Status s = VersionNotice.parse(json("2026-12-20T04:00:00+00:00", "26.4.1", "26.4.1", "ALPHA",
                "26.3", true, "26.3", "26.3"));
        assertEquals("""
                sbambapuncs runs Minecraft 26.3 on Paper (stable build).
                I cannot check for a newer Minecraft right now.""", world(Locale.US, "sbambapuncs", "26.3", s, "26.3"));
        assertTrue(world(Locale.ITALY, "sbambapuncs", "26.3", s, "26.3")
                .endsWith("Adesso non riesco a controllare se c'e' un Minecraft piu' nuovo."));
        assertNull(VersionNotice.lobbyNotice(null, s, WORLDS, NOW, "26.3"));
        // Mojang did not answer at the last run: no release in the file
        VersionNotice.Status none = VersionNotice.parse("""
                {"generated_at": "2026-12-20T10:23:04+00:00", "mojang": {}, "paper": {}, "viaversion": {},
                 "worlds": [{"name": "sbambapuncs", "configured": "26.3", "channel": "latest-stable"}]}""");
        assertEquals("""
                sbambapuncs runs Minecraft 26.3 on Paper.
                I cannot check for a newer Minecraft right now.""", world(Locale.US, "sbambapuncs", null, none, "26.3"));
    }

    @Test
    void theRunningVersionWinsOverTheConfiguredOne() {
        // a world awake during a move keeps its old Paper until it sleeps: its ping tells
        assertTrue(world(Locale.US, "sbambapuncs", "26.2", today(), null)
                .startsWith("sbambapuncs runs Minecraft 26.2 on Paper.\n"));
        assertTrue(world(Locale.US, "sbambapuncs", "not a version", today(), null)
                .startsWith("sbambapuncs runs Minecraft 26.3 on Paper (stable build).\n"));
        assertEquals("I do not know which version gone runs right now.", world(Locale.US, "gone", null, today(), null));
        assertEquals("26.3", VersionNotice.versionIn("Paper 26.3"));
        assertEquals("26.4.1", VersionNotice.versionIn("Paper 26.4.1"));
        assertNull(VersionNotice.versionIn("Paper"));
        assertNull(VersionNotice.versionIn(null));
    }

    // ------------------------------------------------------------------------------------------- commands and events

    @Test
    void whichCommands() {
        for (String c : List.of("version", "ver", "about", "icanhasbukkit", "VERSION", " ver ", "bukkit:version",
                "bukkit:about")) {
            assertTrue(VersionNotice.isVersionCommand(c), c);
        }
        for (String c : List.of("version BentoBox", "ver Geyser", "paper version", "versions", "worlds", "")) {
            assertFalse(VersionNotice.isVersionCommand(c), c);
        }
    }

    private final AtomicReference<Instant> clockNow = new AtomicReference<>(NOW);
    private final List<Runnable> scheduled = new ArrayList<>();

    private VersionNotice notice(Path file, CompletableFuture<String> ping) {
        Clock clock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return clockNow.get();
            }
        };
        return new VersionNotice(NOPLogger.NOP_LOGGER, WORLDS, "lobby", file, p -> true, w -> ping, id -> false, clock,
                (task, delay) -> {
                    assertEquals(VersionNotice.NOTICE_DELAY, delay);
                    scheduled.add(task);
                });
    }

    private static CommandExecuteEvent command(Player p, String cmd, CommandExecuteEvent.SignedState signed) {
        return new CommandExecuteEvent(p, cmd, new CommandExecuteEvent.InvocationInfo(signed,
                CommandExecuteEvent.Source.PLAYER));
    }

    private Path write(Path dir, String json) throws Exception {
        Path f = dir.resolve("versions.json");
        Files.writeString(f, json, StandardCharsets.UTF_8);
        return f;
    }

    @Test
    void versionInAWorldIsAnsweredHereNotByPaper(@TempDir Path dir) throws Exception {
        VersionNotice n = notice(write(dir, TODAY), CompletableFuture.completedFuture("26.3"));
        Fake p = new Fake(Locale.US, "sbambapuncs");
        CommandExecuteEvent e = command(p.player, "version", CommandExecuteEvent.SignedState.UNSIGNED);
        n.onCommand(e);
        assertFalse(e.getResult().isAllowed(), "not forwarded to Paper");
        assertEquals(1, p.chat.size());
        assertTrue(p.lines().getFirst().startsWith("sbambapuncs runs Minecraft 26.3"));
        // with an argument (a plugin's version) Paper answers, as before
        CommandExecuteEvent args = command(p.player, "version BentoBox", CommandExecuteEvent.SignedState.UNSIGNED);
        n.onCommand(args);
        assertTrue(args.getResult().isAllowed());
        // signed arguments cannot be denied without a kick: left alone
        CommandExecuteEvent signed = command(p.player, "ver", CommandExecuteEvent.SignedState.SIGNED_WITH_ARGS);
        n.onCommand(signed);
        assertTrue(signed.getResult().isAllowed());
        CommandExecuteEvent noArgs = command(p.player, "ver", CommandExecuteEvent.SignedState.SIGNED_WITHOUT_ARGS);
        n.onCommand(noArgs);
        assertFalse(noArgs.getResult().isAllowed());
        assertEquals(2, p.chat.size());
    }

    @Test
    void aPingThatFailsFallsBackToTheConfiguredVersion(@TempDir Path dir) throws Exception {
        VersionNotice n = notice(write(dir, TODAY), CompletableFuture.failedFuture(new java.io.IOException("asleep")));
        Fake p = new Fake(Locale.US, "val-di-susa");
        n.onCommand(command(p.player, "about", CommandExecuteEvent.SignedState.UNSIGNED));
        assertTrue(p.lines().getFirst().startsWith("val-di-susa runs Minecraft 26.3 on Paper (stable build)."));
    }

    @Test
    void lobbyAndWaitingRoom(@TempDir Path dir) throws Exception {
        VersionNotice n = notice(write(dir, TODAY), CompletableFuture.completedFuture(null));
        Fake lobby = new Fake(Locale.US, "lobby");
        CommandExecuteEvent e = command(lobby.player, "version", CommandExecuteEvent.SignedState.UNSIGNED);
        n.onCommand(e);
        assertFalse(e.getResult().isAllowed());
        assertTrue(lobby.lines().getFirst().startsWith("The worlds run Minecraft 26.3"));
        Fake waiting = new Fake(Locale.US, "waiting");
        CommandExecuteEvent w = command(waiting.player, "version", CommandExecuteEvent.SignedState.UNSIGNED);
        n.onCommand(w);
        assertTrue(w.getResult().isAllowed());
        assertTrue(waiting.chat.isEmpty());
    }

    @Test
    void withoutTheFilePaperAnswersAsBefore(@TempDir Path dir) throws Exception {
        VersionNotice n = notice(dir.resolve("missing.json"), CompletableFuture.completedFuture("26.3"));
        Fake p = new Fake(Locale.US, "sbambapuncs");
        CommandExecuteEvent e = command(p.player, "version", CommandExecuteEvent.SignedState.UNSIGNED);
        n.onCommand(e);
        assertTrue(e.getResult().isAllowed());
        Files.writeString(dir.resolve("broken.json"), "{not json", StandardCharsets.UTF_8);
        VersionNotice b = notice(dir.resolve("broken.json"), CompletableFuture.completedFuture("26.3"));
        CommandExecuteEvent e2 = command(p.player, "version", CommandExecuteEvent.SignedState.UNSIGNED);
        b.onCommand(e2);
        assertTrue(e2.getResult().isAllowed());
        assertTrue(p.chat.isEmpty());
        assertNull(notice(null, null).status());
    }

    @Test
    void theFileIsReadAgainWhenItChanges(@TempDir Path dir) throws Exception {
        Path f = write(dir, TODAY);
        Files.setLastModifiedTime(f, FileTime.from(NOW.minusSeconds(60)));
        VersionNotice n = notice(f, null);
        assertEquals("26.3", n.status().worlds().get("sbambapuncs").configured());
        Files.writeString(f, json("2026-12-20T10:23:04+00:00", "26.4.1", "26.4.1", "STABLE", "26.4.1", true, "26.4.1",
                "26.3"), StandardCharsets.UTF_8);
        Files.setLastModifiedTime(f, FileTime.from(NOW));
        assertEquals("26.4.1", n.status().worlds().get("sbambapuncs").configured());
    }

    @Test
    void theLobbyLineOnceADayAndAgainWhenSomethingChanges(@TempDir Path dir) throws Exception {
        Path f = write(dir, TODAY);
        VersionNotice n = notice(f, null);
        Fake p = new Fake(Locale.US, "lobby");
        Runnable arrive = () -> {
            n.onPostConnect(new com.velocitypowered.api.event.player.ServerPostConnectEvent(p.player, null));
            scheduled.removeFirst().run();
        };
        arrive.run();
        assertEquals(1, p.chat.size());
        assertTrue(p.lines().getFirst().startsWith("[Server] Minecraft 26.4.1 is out"));
        arrive.run();
        clockNow.set(NOW.plus(Duration.ofHours(23)));
        arrive.run();
        assertEquals(1, p.chat.size(), "once a day");
        // Paper marks it stable: the state changes, told again at once
        Files.writeString(f, json("2026-12-21T09:23:04+00:00", "26.4.1", "26.4.1", "STABLE", "26.4.1", true, "26.3",
                "26.3"), StandardCharsets.UTF_8);
        Files.setLastModifiedTime(f, FileTime.from(NOW.plus(Duration.ofHours(23))));
        arrive.run();
        assertEquals(2, p.chat.size());
        assertTrue(p.lines().getLast().contains("soon, when nobody is playing"));
        clockNow.set(NOW.plus(Duration.ofHours(48)));
        Files.writeString(f, json("2026-12-22T10:23:04+00:00", "26.4.1", "26.4.1", "STABLE", "26.4.1", true, "26.3",
                "26.3"), StandardCharsets.UTF_8);
        Files.setLastModifiedTime(f, FileTime.from(NOW.plus(Duration.ofHours(48))));
        arrive.run();
        assertEquals(3, p.chat.size(), "a day later, again");
        // the worlds moved: a 26.3 game is told at once to update, once
        Files.writeString(f, json("2026-12-22T11:23:04+00:00", "26.4.1", "26.4.1", "STABLE", "26.4.1", true, "26.4.1",
                "26.3"), StandardCharsets.UTF_8);
        Files.setLastModifiedTime(f, FileTime.from(NOW.plus(Duration.ofHours(49))));
        clockNow.set(NOW.plus(Duration.ofHours(49)));
        arrive.run();
        assertEquals(4, p.chat.size());
        assertTrue(p.lines().getLast().startsWith("[Server] The worlds are now on Minecraft 26.4.1 and your game is on 26.3"));
        arrive.run();
        assertEquals(4, p.chat.size());
        // a Bedrock player (no Java version): nothing to tell once the worlds moved
        VersionNotice b = new VersionNotice(NOPLogger.NOP_LOGGER, WORLDS, "lobby", f, x -> true, w -> null, id -> true,
                Clock.fixed(NOW.plus(Duration.ofHours(49)), ZoneOffset.UTC), (task, delay) -> task.run());
        Fake bed = new Fake(Locale.US, "lobby");
        b.noticeOnce(bed.player);
        assertTrue(bed.chat.isEmpty());
        // a world is not the lobby: nothing scheduled
        p.at = "sbambapuncs";
        n.onPostConnect(new com.velocitypowered.api.event.player.ServerPostConnectEvent(p.player, null));
        assertTrue(scheduled.isEmpty());
    }
}
