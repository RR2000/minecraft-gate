package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class MessagesTest {
    private static final Messages DEV = new Messages("https://minecraft-dev.raoulrondinella.dev");

    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    /** A Player that only answers getEffectiveLocale (all the texts need). */
    private static Player player(Locale locale) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "getEffectiveLocale" -> locale;
                    case "toString" -> "player(" + locale + ")";
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    @Test
    void theSiteComesFromTheConfiguration() {
        assertEquals("minecraft-dev.raoulrondinella.dev", DEV.site());
        Player en = player(Locale.ENGLISH);
        List<Component> withSite = List.of(DEV.requestSent(en, 3), DEV.waitTimeoutRequested(en), DEV.waitTimeout(en),
                DEV.needsOffline(en));
        for (Component c : withSite) {
            String s = plain(c);
            assertTrue(s.contains("minecraft-dev.raoulrondinella.dev"), s);
            assertFalse(s.contains("minecraft.raoulrondinella.dev"), s);
        }
        assertTrue(plain(new Messages("https://minecraft.raoulrondinella.dev/").waitTimeout(null))
                .contains("minecraft.raoulrondinella.dev"));
    }

    @Test
    void englishUnlessTheClientIsItalian() {
        Player en = player(Locale.US);
        Player it = player(Locale.ITALY);
        assertEquals("Approved, welcome!", plain(DEV.approvedPremium(en)));
        assertEquals("Approvato, benvenuto!", plain(DEV.approvedPremium(it)));
        assertTrue(plain(DEV.link(en, "https://minecraft-dev.raoulrondinella.dev/c/x", 4, false)).contains("Click here to request access"));
        assertTrue(plain(DEV.link(it, "https://minecraft-dev.raoulrondinella.dev/c/x", 4, false)).contains("Clicca qui"));
        assertTrue(plain(DEV.revoked(it)).startsWith("Il tuo accesso"));
    }

    @Test
    void bedrockGetsACodeToType() {
        String en = plain(DEV.code(player(Locale.ENGLISH), "K7M2-QX4P", 4, false));
        assertTrue(en.contains("minecraft-dev.raoulrondinella.dev/code") && en.contains("K7M2-QX4P"), en);
        assertTrue(en.contains("once, for 10 minutes") && en.contains("4 more min"), en);
        String it = plain(DEV.code(player(Locale.ITALY), "K7M2-QX4P", 2, true));
        assertTrue(it.contains("scrivi questo codice") && it.contains("rivendicalo col codice"), it);
    }

    @Test
    void reservedNames() {
        Player en = player(Locale.ENGLISH);
        String link = plain(DEV.link(en, "https://minecraft-dev.raoulrondinella.dev/c/x", 5, true));
        assertTrue(link.startsWith("This name is reserved for a ferraglia player: if it is yours, claim it with the link."), link);
        assertTrue(link.contains("Click here to request access"), link);
        String wrongCase = plain(DEV.reservedSpelling(null, "Old_Friend"));
        assertTrue(wrongCase.contains("reserved as Old_Friend") && wrongCase.contains("join as exactly Old_Friend"), wrongCase);
    }

    @Test
    void noItalianForEnglishOrUnknownClients() {
        Player en = player(Locale.ENGLISH);
        Player none = player(null);
        List<Function<Player, Component>> screens = List.of(DEV::waitTimeoutRequested, DEV::waitTimeout,
                p -> DEV.reservedSpelling(p, "Old_Friend"), p -> DEV.link(p, "https://x/c/y", 2, true),
                DEV::banned, DEV::tooMany, DEV::needsPremium, DEV::needsOffline, DEV::approvedOtherKind, DEV::revoked,
                p -> DEV.kicked(p, null), p -> DEV.kicked(p, "spam"), p -> DEV.requestSent(p, 2),
                p -> DEV.link(p, "https://x/c/y", 2, false), DEV::waitingNoWorlds, DEV::approvedOffline, DEV::worldStopping);
        for (Player p : new Player[]{en, none, null}) {
            for (Function<Player, Component> f : screens) {
                String s = plain(f.apply(p)).toLowerCase(Locale.ROOT);
                for (String word : List.of("richiesta", "rientra", "nome", "sei ", "account originale", "mondo", "accesso",
                        "approvat", "riprova", "scrivi")) {
                    assertFalse(s.contains(word), () -> "Italian \"" + word + "\" in: " + s);
                }
            }
        }
        assertFalse(plain(DEV.burst()).contains("riprova"));
        assertFalse(plain(Messages.closed()).contains("riprova"));
    }
    @Test
    void restartTextsInThePlayersLanguage() {
        Player en = player(Locale.UK);
        Player it = player(Locale.ITALY);
        Player none = player(null);
        assertEquals("Update in progress\nThe server is back in about a minute.\nYour world is saved, just join again.",
                plain(Messages.updateKick(en)));
        assertEquals("Aggiornamento in corso\nIl server torna tra un minuto circa.\nIl tuo mondo e' salvato, basta rientrare.",
                plain(Messages.updateKick(it)));
        assertEquals(plain(Messages.updateKick(en)), plain(Messages.updateKick(none)));
        assertTrue(plain(Messages.restartKick(en)).startsWith("The server is restarting\nIt is back in a few minutes."));
        assertTrue(plain(Messages.restartKick(it)).startsWith("Il server si sta riavviando\nTorna tra qualche minuto."));
        assertEquals("[Server] Update in progress: the server restarts in 60 s. Your world is saved: it is back in about a "
                + "minute, just join again.", plain(Messages.restartChat(en, 60)));
        assertEquals("[Server] Aggiornamento in corso: il server riparte tra 30 s. Il tuo mondo e' salvato: torna tra un "
                + "minuto circa, basta rientrare.", plain(Messages.restartChat(it, 30)));
        assertEquals("Update: the server restarts in 42 s", plain(Messages.restartBar(en, 42)));
        assertEquals("Aggiornamento: il server riparte tra 42 s", plain(Messages.restartBar(it, 42)));
        assertEquals("Update: the server restarts now", plain(Messages.restartBar(none, 0)));
        assertEquals("Aggiornamento: il server riparte adesso", plain(Messages.restartBar(it, 0)));
        assertEquals("Update in progress", plain(Messages.restartTitle(en)));
        assertEquals("Il server riparte tra 60 s", plain(Messages.restartSubtitle(it, 60)));
        assertEquals("3", plain(Messages.restartNumber(3)));
        // English for English and unknown clients: no Italian word in any of them
        for (Player p : new Player[]{en, none, null}) {
            for (Component c : List.of(Messages.updateKick(p), Messages.restartKick(p), Messages.restartChat(p, 10),
                    Messages.restartBar(p, 5), Messages.restartTitle(p), Messages.restartSubtitle(p, 5))) {
                String s = plain(c).toLowerCase(Locale.ROOT);
                for (String word : List.of("aggiornamento", "riparte", "mondo", "rientra", "server si sta")) {
                    assertFalse(s.contains(word), () -> "Italian \"" + word + "\" in: " + s);
                }
            }
        }
    }
}
