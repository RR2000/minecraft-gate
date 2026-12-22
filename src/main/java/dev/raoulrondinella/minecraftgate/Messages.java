package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Texts shown to players. English is the base; Italian is the translation, picked from the client's locale. Screens
 * shown before the client has sent its locale (a refused join) are in English only. The site in the texts is the host
 * of MC_GATE_SITE_URL (minecraft.raoulrondinella.dev on prod, minecraft-dev. on develop).
 */
final class Messages {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final String site;

    /** @param siteUrl the site, e.g. https://minecraft.raoulrondinella.dev: the texts show its host */
    Messages(String siteUrl) {
        this.site = java.net.URI.create(siteUrl).getHost();
    }

    String site() {
        return site;
    }

    /** Italian only when the client said so; null player or no locale yet = English. */
    static boolean italian(Player p) {
        Locale l = p == null ? null : p.getEffectiveLocale();
        return l != null && "it".equals(l.getLanguage());
    }

    private static Component mm(String s) {
        return MM.deserialize(s);
    }

    private Component text(Player p, String en, String it) {
        return MM.deserialize(italian(p) ? it : en, Placeholder.unparsed("site", site));
    }

    // ---- chat in the waiting room

    /** @param reserved the name is reserved for a player of the old crew: the link claims it */
    Component link(Player p, String url, long minutesLeft, boolean reserved) {
        String en = """
                <first>
                <link>
                <gray>The link is valid for 15 minutes. You can wait here for <white><min></white> more min: if the request \
                is approved I will move you. You can also leave and come back once approved.</gray>""";
        String it = """
                <first>
                <link>
                <gray>Il link vale 15 minuti. Puoi restare qui ancora <white><min></white> min: se la richiesta viene \
                approvata ti sposto io. Puoi anche uscire e rientrare dopo l'approvazione.</gray>""";
        Component link = Component.text(italian(p) ? ">> Clicca qui per chiedere l'accesso <<" : ">> Click here to request access <<",
                        NamedTextColor.AQUA, TextDecoration.BOLD, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(HoverEvent.showText(Component.text(url)));
        String first = italian(p)
                ? reserved ? "<yellow>Questo nome e' riservato a un giocatore di ferraglia: se e' il tuo, rivendicalo dal link.</yellow>"
                        : "<yellow>Il tuo nome non e' ancora attivo su ferraglia.</yellow>"
                : reserved ? "<yellow>This name is reserved for a ferraglia player: if it is yours, claim it with the link.</yellow>"
                        : "<yellow>Your name is not active on ferraglia yet.</yellow>";
        return MM.deserialize(italian(p) ? it : en, Placeholder.parsed("first", first), Placeholder.component("link", link),
                Placeholder.unparsed("min", Long.toString(minutesLeft)));
    }

    /**
     * The waiting room of a Bedrock player: links cannot be clicked there, so a code to type on the site, which opens
     * the same page as the link. Spelled out large and without look-alike characters.
     */
    Component code(Player p, String code, long minutesLeft, boolean reserved) {
        String en = """
                <first>
                <gray>On your phone or computer open</gray> <aqua><site>/code</aqua> <gray>and type this code:</gray>
                <white><b><code></b></white>
                <gray>It works once, for 10 minutes. You can wait here for <white><min></white> more min: if the request                 is approved I will move you. You can also leave and come back once approved.</gray>""";
        String it = """
                <first>
                <gray>Dal telefono o dal computer apri</gray> <aqua><site>/code</aqua> <gray>e scrivi questo codice:</gray>
                <white><b><code></b></white>
                <gray>Vale una volta sola, per 10 minuti. Puoi restare qui ancora <white><min></white> min: se la                 richiesta viene approvata ti sposto io. Puoi anche uscire e rientrare dopo l'approvazione.</gray>""";
        String first = italian(p)
                ? reserved ? "<yellow>Questo nome e' riservato a un giocatore di ferraglia: se e' il tuo, rivendicalo col codice.</yellow>"
                        : "<yellow>Il tuo nome non e' ancora attivo su ferraglia.</yellow>"
                : reserved ? "<yellow>This name is reserved for a ferraglia player: if it is yours, claim it with the code.</yellow>"
                        : "<yellow>Your name is not active on ferraglia yet.</yellow>";
        return MM.deserialize(italian(p) ? it : en, Placeholder.parsed("first", first),
                Placeholder.unparsed("site", site), Placeholder.unparsed("code", code),
                Placeholder.unparsed("min", Long.toString(minutesLeft)));
    }

    /** The request was sent from the link: nothing more to click, wait here (or come back once approved). */
    Component requestSent(Player p, long minutesLeft) {
        String en = "<green><b>Request sent, waiting for approval.</b></green>\n<gray>Stay here: as soon as it is "
                + "approved you are moved in automatically (<white><min></white> more min). If you leave, come back once "
                + "it is approved: <aqua><site></aqua> > My Minecraft accounts shows it.</gray>";
        String it = "<green><b>Richiesta inviata, in attesa di approvazione.</b></green>\n<gray>Resta qui: appena viene "
                + "approvata entri da solo (ancora <white><min></white> min). Se esci, rientra quando e' approvata: lo "
                + "vedi su <aqua><site></aqua> > I miei account Minecraft.</gray>";
        return MM.deserialize(italian(p) ? it : en, Placeholder.unparsed("min", Long.toString(minutesLeft)),
                Placeholder.unparsed("site", site));
    }

    Component waitingNoWorlds(Player p) {
        return mm(italian(p)
                ? "<yellow>Sei in attesa di approvazione: i mondi si aprono quando la richiesta e' approvata.</yellow>"
                : "<yellow>You are waiting for approval: the worlds open once your request is approved.</yellow>");
    }

    Component approvedPremium(Player p) {
        return mm(italian(p) ? "<green><b>Approvato, benvenuto!</b></green>" : "<green><b>Approved, welcome!</b></green>");
    }

    Component approvedOffline(Player p) {
        return mm(italian(p)
                ? "<green><b>Approvato!</b></green> <yellow>Scrivi <aqua>/login <la password che hai scelto></aqua></yellow>"
                : "<green><b>Approved!</b></green> <yellow>Type <aqua>/login <the password you chose></aqua></yellow>");
    }

    /** A world on hold for new settings (WorldHolds): to the players moved out and to who tries to join it. */
    Component settingsRestart(Player p) {
        return mm(italian(p)
                ? "<yellow>Questo mondo si sta riavviando per applicare le nuove impostazioni: torna tra qualche minuto.</yellow>"
                : "<yellow>This world is restarting to apply new settings: it is back in a few minutes.</yellow>");
    }

    /** The same, as a disconnect screen (no lobby to go to). */
    Component settingsRestartDisconnect(Player p) {
        return Component.text(italian(p)
                ? "Questo mondo si sta riavviando per applicare le nuove impostazioni: torna tra qualche minuto."
                : "This world is restarting to apply new settings: it is back in a few minutes.");
    }

    Component worldStopping(Player p) {
        return mm(italian(p) ? "<yellow>Il mondo va a dormire: ti riporto in lobby.</yellow>"
                : "<yellow>This world is going to sleep: taking you back to the lobby.</yellow>");
    }

    // ---- a client and a world on different Minecraft versions (VersionGuide)

    /** The world refused the client: the game is older than the world (no ViaBackwards on the proxy). */
    Component clientTooOld(Player p, String world, String version) {
        return version(p, world, version,
                "<yellow><world> runs on Minecraft <v>, your game is older.</yellow>\n<gray>Update it: in the "
                        + "Minecraft Launcher choose the latest release and press <white>Play</white>, then join again."
                        + "</gray>",
                "<yellow><world> gira su Minecraft <v>, il tuo gioco e' piu' vecchio.</yellow>\n<gray>Aggiornalo: "
                        + "nel Minecraft Launcher scegli l'ultima versione e premi <white>Gioca</white>, poi rientra."
                        + "</gray>");
    }

    /** The world refused the client: the game is newer than anything the world understands yet. */
    Component clientTooNew(Player p, String world, String version) {
        return version(p, world, version,
                "<yellow><world> does not support your Minecraft version yet: it runs on <v>.</yellow>\n<gray>To "
                        + "play now, in the Minecraft Launcher open <white>Installations</white>, then <white>New "
                        + "installation</white>, pick version <white><v></white>, create it and play with it. The new "
                        + "version usually works here within a few days.</gray>",
                "<yellow><world> non supporta ancora la tua versione di Minecraft: gira su <v>.</yellow>\n<gray>Per "
                        + "giocare subito, nel Minecraft Launcher apri <white>Installazioni</white>, poi <white>Nuova "
                        + "installazione</white>, scegli la versione <white><v></white>, creala e gioca con quella. Di "
                        + "solito in pochi giorni funziona anche la versione nuova.</gray>");
    }

    /** The world refused the client and did not say which side is behind. */
    Component clientOtherVersion(Player p, String world, String version) {
        return version(p, world, version,
                "<yellow><world> runs on Minecraft <v> and does not accept your game version.</yellow>\n<gray>In "
                        + "the Minecraft Launcher open <white>Installations</white>, then <white>New installation"
                        + "</white>, pick version <white><v></white>, create it and play with it.</gray>",
                "<yellow><world> gira su Minecraft <v> e non accetta la versione del tuo gioco.</yellow>\n<gray>Nel "
                        + "Minecraft Launcher apri <white>Installazioni</white>, poi <white>Nuova installazione</white>, "
                        + "scegli la versione <white><v></white>, creala e gioca con quella.</gray>");
    }

    private static Component version(Player p, String world, String version, String en, String it) {
        return MM.deserialize(italian(p) ? it : en, Placeholder.unparsed("world", world),
                Placeholder.unparsed("v", version));
    }

    /**
     * The server list of a client the proxy does not know (newer than the proxy and ViaVersion): two short lines. The
     * client sends no language before it joins, so both languages, English first.
     */
    static Component pingTooNew(String version) {
        return MM.deserialize("<yellow>Your game is too new / Gioco troppo nuovo</yellow>\n<gray>Launcher: pick / "
                + "scegli</gray> <white>Minecraft <v></white>", Placeholder.unparsed("v", version));
    }

    // ---- /version and the lobby line about a newer Minecraft (VersionNotice)

    /** Paper's channel of a version, in words: " (stable build)", " (alpha build, a test version)", "" if unknown. */
    private static String paperBuild(boolean it, String channel) {
        if (channel == null) {
            return "";
        }
        if (VersionNotice.stable(channel)) {
            return it ? " (build stabile)" : " (stable build)";
        }
        String c = channel.toLowerCase(Locale.ROOT);
        return it ? " (build " + c + ", di prova)" : " (" + c + " build, a test version)";
    }

    /** "sbambapuncs runs Minecraft 26.3 on Paper (stable build)." */
    static Component versionWorld(Player p, String world, String version, String channel) {
        boolean it = italian(p);
        return MM.deserialize(it ? "<yellow><w> gira su Minecraft <white><v></white> con Paper<c>.</yellow>"
                        : "<yellow><w> runs Minecraft <white><v></white> on Paper<c>.</yellow>",
                Placeholder.unparsed("w", world), Placeholder.unparsed("v", version),
                Placeholder.unparsed("c", paperBuild(it, channel)));
    }

    static Component versionWorldUnknown(Player p, String world) {
        return MM.deserialize(italian(p) ? "<gray>Adesso non so su che versione gira <w>.</gray>"
                : "<gray>I do not know which version <w> runs right now.</gray>", Placeholder.unparsed("w", world));
    }

    /** In the lobby: "The worlds run Minecraft 26.3 on Paper (stable build)." */
    static Component versionLobby(Player p, String version, String channel) {
        boolean it = italian(p);
        return MM.deserialize(it ? "<yellow>I mondi girano su Minecraft <white><v></white> con Paper<c>.</yellow>"
                        : "<yellow>The worlds run Minecraft <white><v></white> on Paper<c>.</yellow>",
                Placeholder.unparsed("v", version), Placeholder.unparsed("c", paperBuild(it, channel)));
    }

    static Component versionNewest(Player p) {
        return mm(italian(p) ? "<green>E' l'ultima versione di Minecraft.</green>"
                : "<green>That is the newest Minecraft release.</green>");
    }

    /** Mojang's release unknown (the file is old, or Mojang did not answer): no claim either way. */
    static Component versionCannotCheck(Player p) {
        return mm(italian(p) ? "<gray>Adesso non riesco a controllare se c'e' un Minecraft piu' nuovo.</gray>"
                : "<gray>I cannot check for a newer Minecraft right now.</gray>");
    }

    /** A newer release, for a pinned world: only that it is out. */
    static Component versionOut(Player p, String release) {
        return MM.deserialize(italian(p) ? "<yellow>E' uscito Minecraft <white><r></white>.</yellow>"
                : "<yellow>Minecraft <white><r></white> is out.</yellow>", Placeholder.unparsed("r", release));
    }

    /** A newer release and what Paper has of it (channel null = no build at all). */
    static Component versionOut(Player p, String release, String channel) {
        boolean it = italian(p);
        String s;
        if (channel == null) {
            s = it ? "<yellow>E' uscito Minecraft <white><r></white>, ma Paper non ce l'ha ancora.</yellow>"
                    : "<yellow>Minecraft <white><r></white> is out, but Paper does not have it yet.</yellow>";
        } else if (VersionNotice.stable(channel)) {
            s = it ? "<yellow>E' uscito Minecraft <white><r></white> e Paper ce l'ha in versione stabile.</yellow>"
                    : "<yellow>Minecraft <white><r></white> is out and Paper has a stable build of it.</yellow>";
        } else {
            s = it ? "<yellow>E' uscito Minecraft <white><r></white>, ma Paper ce l'ha solo in <c> (una versione di "
                    + "prova).</yellow>"
                    : "<yellow>Minecraft <white><r></white> is out, but Paper has it only as <a> <c> (a test "
                    + "build).</yellow>";
        }
        String c = channel == null ? "" : channel.toLowerCase(Locale.ROOT);
        return MM.deserialize(s, Placeholder.unparsed("r", release), Placeholder.unparsed("c", c),
                Placeholder.unparsed("a", c.matches("[aeiou].*") ? "an" : "a"));
    }

    private static String when(boolean it, VersionNotice.Move move) {
        return switch (move) {
            case SOON -> it ? "a breve, quando non gioca nessuno." : "soon, when nobody is playing.";
            case WHEN_STABLE -> it ? "appena Paper la segna come stabile." : "as soon as Paper marks it stable.";
            case WHEN_ANY_BUILD -> it ? "appena Paper ne ha una build." : "as soon as Paper has a build of it.";
        };
    }

    /** When the worlds move: "The worlds move to it by themselves as soon as Paper marks it stable." */
    static Component versionWhen(Player p, VersionNotice.Move move, String stayOn) {
        boolean it = italian(p);
        String head = stayOn == null
                ? it ? "I mondi ci passano da soli " : "The worlds move to it by themselves "
                : it ? "I mondi restano su <white><f></white> e ci passano da soli "
                        : "The worlds stay on <white><f></white> and move to it by themselves ";
        return MM.deserialize("<gray>" + head + when(it, move) + "</gray>",
                Placeholder.unparsed("f", stayOn == null ? "" : stayOn));
    }

    /** A pinned world behind the newest release: why it stays (reason null = a generic one). */
    static Component versionPinned(Player p, String world, String version, String reason) {
        boolean it = italian(p);
        String r = reason != null ? reason : it ? "la sua versione e' fissata a mano." : "its version is fixed by hand.";
        return MM.deserialize(it ? "<gray><w> per ora resta su <white><v></white>: <r></gray>"
                        : "<gray><w> stays on <white><v></white> for now: <r></gray>",
                Placeholder.unparsed("w", world), Placeholder.unparsed("v", version), Placeholder.unparsed("r", r));
    }

    /** Which game to play with while the worlds wait for the move. */
    static Component versionPlayWith(Player p, String version) {
        return MM.deserialize(italian(p)
                        ? "<gray>Fino ad allora gioca con Minecraft <white><v></white>: quando i mondi passano te lo dice la "
                        + "lobby.</gray>"
                        : "<gray>Play with Minecraft <white><v></white> until then: the lobby tells you when the worlds "
                        + "move.</gray>",
                Placeholder.unparsed("v", version));
    }

    /**
     * The worlds moved and the player's game is older: update it.
     * @param latest the worlds are on the newest release, so "the latest release" of the launcher is the right one
     */
    static Component versionUpdate(Player p, String worlds, String client, boolean latest) {
        boolean it = italian(p);
        String how = latest ? it ? "l'ultima versione" : "the latest release"
                : it ? "Installazioni, Nuova installazione, versione " + worlds
                        : "Installations, New installation, version " + worlds;
        return MM.deserialize(it
                        ? "<yellow>I mondi ora sono su Minecraft <white><f></white> e il tuo gioco e' su <c>: aggiornalo a "
                        + "<f> per giocare</yellow> <gray>(Minecraft Launcher: <how>).</gray>"
                        : "<yellow>The worlds are now on Minecraft <white><f></white> and your game is on <c>: update it to "
                        + "<f> to play</yellow> <gray>(Minecraft Launcher: <how>).</gray>",
                Placeholder.unparsed("f", worlds), Placeholder.unparsed("c", client), Placeholder.unparsed("how", how));
    }

    private static Component server() {
        return mm("<gold><b>[Server]</b></gold> ");
    }

    /** The lobby line after a move, for a game older than the worlds. */
    static Component versionUpdateNotice(Player p, String worlds, String client, boolean latest) {
        return Component.text().append(server()).append(versionUpdate(p, worlds, client, latest)).build();
    }

    /**
     * The lobby line while the worlds are behind: what is out, what Paper has, where the worlds stay and when they
     * move, which game to play with (Java only), and where to read more. Plain text, no click: see VersionNotice.
     */
    static Component versionNotice(Player p, String release, String channel, VersionNotice.Move move, String stayOn,
                                   boolean java) {
        var b = Component.text()
                .append(server())
                .append(versionOut(p, release, channel))
                .append(Component.space())
                .append(versionWhen(p, move, stayOn));
        if (java) {
            b.append(Component.space()).append(versionPlayWith(p, stayOn));
        }
        return b.append(Component.space())
                .append(mm(italian(p) ? "<gray>Dettagli: /version</gray>" : "<gray>Details: /version</gray>"))
                .build();
    }

    // ---- disconnect screens (p == null: the join was refused before the client sent its locale, English)

    /** End of the waiting time, the request was sent from the link and waits for an approver. */
    Component waitTimeoutRequested(Player p) {
        return text(p, "<yellow>Your request is waiting for approval.</yellow>\nCome back once it is approved: you can "
                        + "check it at <aqua><site></aqua> > My Minecraft accounts.",
                "<yellow>La tua richiesta aspetta l'approvazione.</yellow>\nRientra quando e' approvata: lo vedi su "
                        + "<aqua><site></aqua> > I miei account Minecraft.");
    }

    /** End of the waiting time, no request from the link. */
    Component waitTimeout(Player p) {
        return text(p, "<yellow>Waiting time is over (5 minutes) and no request came from the link.</yellow>\nJoin "
                        + "again: a new link shows up in the chat. Click it, sign in and confirm.\n<aqua><site></aqua>",
                "<yellow>Tempo d'attesa finito (5 minuti) e dal link non e' arrivata nessuna richiesta.</yellow>\n"
                        + "Rientra: in chat arriva un link nuovo. Cliccalo, entra con il tuo account e conferma.\n"
                        + "<aqua><site></aqua>");
    }

    /** A reserved name typed with another case: only the exact spelling can claim it (same offline UUID). */
    Component reservedSpelling(Player p, String exact) {
        return MM.deserialize(italian(p)
                        ? "<yellow>Questo nome e' riservato come <white><n></white>.</yellow>\nSe e' il tuo, entra con "
                        + "esattamente <white><n></white> (maiuscole comprese) e rivendicalo dal link."
                        : "<yellow>This name is reserved as <white><n></white>.</yellow>\nIf it is yours, join as exactly "
                        + "<white><n></white> (same upper and lower case) and claim it with the link.",
                Placeholder.unparsed("n", exact));
    }

    Component banned(Player p) {
        return text(p, "<red>You cannot join ferraglia.</red>", "<red>Non puoi entrare su ferraglia.</red>");
    }

    Component tooMany(Player p) {
        return text(p, "<yellow>Too many requests from your network.</yellow>\nTry again later.",
                "<yellow>Troppe richieste da questa rete.</yellow>\nRiprova piu' tardi.");
    }

    Component burst() {
        return mm("<yellow>Too many attempts.</yellow>\nTry again in a few minutes.");
    }

    /** Joining closed by a configuration problem: no site to show (static, the configuration may be the problem). */
    static Component closed() {
        return mm("<yellow>Joining is under maintenance.</yellow>\nTry again later.");
    }

    Component needsPremium(Player p) {
        return text(p, "<yellow>This name is registered as an original (Mojang) account.</yellow>\nJoin with that account.",
                "<yellow>Questo nome e' registrato come account originale (Mojang).</yellow>\nEntra con quell'account.");
    }

    Component needsOffline(Player p) {
        return text(p, "<yellow>This name is registered as an offline account on ferraglia.</yellow>\nIf it is yours and "
                        + "you now own the original account, write to us from <aqua><site></aqua>",
                "<yellow>Questo nome e' registrato come account offline su ferraglia.</yellow>\nSe e' tuo e ora hai "
                        + "l'account originale, scrivici da <aqua><site></aqua>");
    }

    Component approvedOtherKind(Player p) {
        return text(p, "<yellow>Your request was approved, but for a different account type than the one you joined "
                        + "with.</yellow>\nJoin again with the right account.",
                "<yellow>Richiesta approvata, ma per un tipo di account diverso da quello con cui sei entrato."
                        + "</yellow>\nRientra con l'account giusto.");
    }

    Component revoked(Player p) {
        return text(p, "<yellow>Your access to ferraglia has been suspended.</yellow>",
                "<yellow>Il tuo accesso a ferraglia e' stato sospeso.</yellow>");
    }

    // ---- Bedrock and Java as one player

    /** A Java join as a name a Bedrock player plays as right now (or left a few seconds ago). */
    Component linkedBusy(Player p) {
        return text(p, "<yellow>This player is in from Bedrock right now.</yellow>\nOne place at a time: leave on Bedrock, "
                        + "wait half a minute, then join again.",
                "<yellow>Questo giocatore e' dentro da Bedrock in questo momento.</yellow>\nUn posto alla volta: esci da "
                        + "Bedrock, aspetta mezzo minuto e rientra.");
    }

    /** A Bedrock name the app ties to another Xbox account. */
    Component otherXbox(Player p) {
        return text(p, "<yellow>This Bedrock name belongs to another Xbox account on ferraglia.</yellow>\nIf it is yours, "
                        + "write to us from <aqua><site></aqua>",
                "<yellow>Questo nome Bedrock appartiene a un altro account Xbox su ferraglia.</yellow>\nSe e' tuo, "
                        + "scrivici da <aqua><site></aqua>");
    }

    /** Linked on the site while joining: the next join plays as the Java name. */
    Component joinAgainLinked(Player p, String java) {
        return MM.deserialize(italian(p)
                        ? "<green>Collegato a <white><n></white>.</green>\nRientra per giocare come <white><n></white>."
                        : "<green>Linked to <white><n></white>.</green>\nJoin again to play as <white><n></white>.",
                Placeholder.unparsed("n", java));
    }

    /** The Java name a Bedrock name is linked to is not active (any more). */
    Component linkedNotActive(Player p) {
        return text(p, "<yellow>The Java name this Bedrock name plays as is not active.</yellow>\nCheck it on "
                        + "<aqua><site></aqua>",
                "<yellow>Il nome Java con cui gioca questo nome Bedrock non e' attivo.</yellow>\nControlla su "
                        + "<aqua><site></aqua>");
    }

    /** The link changed (linked, separated, another name): join again to get the new one. */
    Component linkChanged(Player p) {
        return text(p, "<yellow>The link between your Bedrock and Java names changed.</yellow>\nJoin again.",
                "<yellow>Il collegamento tra i tuoi nomi Bedrock e Java e' cambiato.</yellow>\nRientra.");
    }

    // ---- messages of the admin (console of the panel): the text is plain, never parsed (no tags, no links)

    /** To everyone or to a world: "[Admin] text" with the prefix in gold. */
    static Component adminBroadcast(String text) {
        return Component.text()
                .append(Component.text("[Admin]", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(" " + text, NamedTextColor.WHITE))
                .build();
    }

    /** To one player: "[Admin -> you] text", in the colours of a private message. */
    static Component adminPrivate(Player p, String text) {
        return Component.text()
                .append(Component.text(italian(p) ? "[Admin → te]" : "[Admin → you]", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(" " + text, NamedTextColor.LIGHT_PURPLE, TextDecoration.ITALIC))
                .build();
    }

    // ---- a sleeping world waking up (boss bar while waiting, a chat line at the end)

    /** Boss bar text. estimate null = no measure yet: elapsed seconds and moving dots. */
    static Component waking(Player p, String world, long elapsed, Long estimate) {
        boolean it = italian(p);
        String head = it ? "Sto svegliando " : "Waking up ";
        String tail;
        if (estimate == null) {
            tail = " " + elapsed + " s " + ".".repeat((int) (elapsed % 3) + 1);
        } else if (elapsed <= estimate) {
            tail = " " + elapsed + " s / " + (it ? "circa " : "about ") + estimate + " s";
        } else {
            tail = " " + elapsed + " s, " + (it ? "quasi pronto" : "almost there") + " " + ".".repeat((int) (elapsed % 3) + 1);
        }
        return Component.text()
                .append(Component.text(head, NamedTextColor.YELLOW))
                .append(Component.text(world, NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(":" + tail, NamedTextColor.YELLOW))
                .build();
    }

    // ---- the world menu (/worlds, and on arrival in the lobby)

    /** Java: a clickable line per world, the last world first; asleep worlds say they will be woken. */
    static Component worldsChat(Player p, List<String> worlds, String last, Function<String, String> state) {
        boolean it = italian(p);
        var b = Component.text()
                .append(Component.text(it ? "Mondi" : "Worlds", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(it ? " - clicca per entrare (anche /worlds):" : " - click to join (also /worlds):",
                        NamedTextColor.GRAY));
        for (String w : worlds) {
            String note = worldNote(it, w.equals(last), state.apply(w));
            Component hover = Component.text(it ? "Entra in " + w : "Join " + w);
            b.append(Component.newline())
                    .append(Component.text(" > ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(w, NamedTextColor.AQUA, TextDecoration.BOLD, TextDecoration.UNDERLINED)
                            .clickEvent(ClickEvent.runCommand("/worlds " + w))
                            .hoverEvent(HoverEvent.showText(hover)));
            if (!note.isEmpty()) {
                b.append(Component.text(" " + note, NamedTextColor.GRAY));
            }
        }
        return b.build();
    }

    /** Bedrock form: title, text above the buttons, one button per world (two lines: the name, then the note). */
    static String worldsTitle(Player p) {
        return italian(p) ? "Mondi" : "Worlds";
    }

    static String worldsContent(Player p) {
        return italian(p) ? "Scegli un mondo. Un mondo che dorme si sveglia in circa un minuto. Il menu: /worlds"
                : "Pick a world. A sleeping world wakes up in about a minute. The menu: /worlds";
    }

    static String worldButton(Player p, String world, boolean last, String state) {
        String note = worldNote(italian(p), last, state);
        return note.isEmpty() ? world : world + "\n" + note;
    }

    private static String worldNote(boolean it, boolean last, String state) {
        String n = "asleep".equals(state) ? (it ? "dorme: lo sveglio io" : "asleep: I wake it up")
                : "off".equals(state) ? (it ? "spento" : "off")
                : "restarting".equals(state) ? (it ? "si riavvia: nuove impostazioni" : "restarting: new settings") : "";
        if (last) {
            String l = it ? "l'ultimo in cui eri" : "your last world";
            n = n.isEmpty() ? l : l + ", " + n;
        }
        return n.isEmpty() ? "" : "(" + n + ")";
    }

    static Component worldUnknown(Player p, String name) {
        return MM.deserialize(italian(p) ? "<red>Non c'e' un mondo <b><w></b>.</red>" : "<red>There is no world <b><w></b>.</red>",
                Placeholder.unparsed("w", name));
    }

    static Component worldAlreadyIn(Player p, String world) {
        return MM.deserialize(italian(p) ? "<gray>Sei gia' in <b><w></b>.</gray>" : "<gray>You are already in <b><w></b>.</gray>",
                Placeholder.unparsed("w", world));
    }

    static Component wakeReady(Player p, String world, long seconds) {
        return MM.deserialize(italian(p) ? "<green><b><w></b> e' sveglio</green> <gray>(<s> s)</gray>"
                        : "<green><b><w></b> is awake</green> <gray>(<s> s)</gray>",
                Placeholder.unparsed("w", world), Placeholder.unparsed("s", Long.toString(seconds)));
    }

    /** Awake but the player was not moved in (AutoStopper gave up on the connection). */
    static Component wakeReadyNotMoved(Player p, String world) {
        return MM.deserialize(italian(p) ? "<green><b><w></b> e' sveglio:</green> <yellow>scrivi <aqua>/server <w></aqua> per entrare.</yellow>"
                        : "<green><b><w></b> is awake:</green> <yellow>type <aqua>/server <w></aqua> to go in.</yellow>",
                Placeholder.unparsed("w", world));
    }

    static Component wakeFailed(Player p, String world) {
        return MM.deserialize(italian(p) ? "<red><b><w></b> non si e' svegliato.</red> <yellow>Riprova tra un minuto con "
                        + "<aqua>/server <w></aqua>; se succede ancora, avvisa l'admin.</yellow>"
                        : "<red><b><w></b> did not wake up.</red> <yellow>Try again in a minute with <aqua>/server <w></aqua>; "
                        + "if it happens again, tell the admin.</yellow>",
                Placeholder.unparsed("w", world));
    }

    static Component wakeTooLong(Player p, String world) {
        return MM.deserialize(italian(p) ? "<red><b><w></b> ci mette troppo a svegliarsi.</red> <yellow>Riprova tra qualche "
                        + "minuto con <aqua>/server <w></aqua>.</yellow>"
                        : "<red><b><w></b> is taking too long to wake up.</red> <yellow>Try again in a few minutes with "
                        + "<aqua>/server <w></aqua>.</yellow>",
                Placeholder.unparsed("w", world));
    }

    // ---- restart of the proxy (UpdateNotice): a deploy's countdown, then the disconnect screen

    /** Boss bar of the countdown; 0 = the countdown is over, restarting now. */
    static Component restartBar(Player p, long left) {
        boolean it = italian(p);
        if (left <= 0) {
            return Component.text(it ? "Aggiornamento: il server riparte adesso" : "Update: the server restarts now",
                    NamedTextColor.RED);
        }
        return Component.text()
                .append(Component.text(it ? "Aggiornamento: il server riparte tra " : "Update: the server restarts in ",
                        NamedTextColor.YELLOW))
                .append(Component.text(left + " s", NamedTextColor.WHITE, TextDecoration.BOLD))
                .build();
    }

    /** Chat line of the countdown, with the reason and what to do. */
    static Component restartChat(Player p, long left) {
        return MM.deserialize(italian(p)
                        ? "<gold><b>[Server]</b></gold> <yellow>Aggiornamento in corso: il server riparte tra <white><sec> s</white>."
                        + "</yellow> <gray>Il tuo mondo e' salvato: torna tra un minuto circa, basta rientrare.</gray>"
                        : "<gold><b>[Server]</b></gold> <yellow>Update in progress: the server restarts in <white><sec> s</white>."
                        + "</yellow> <gray>Your world is saved: it is back in about a minute, just join again.</gray>",
                Placeholder.unparsed("sec", Long.toString(left)));
    }

    static Component restartTitle(Player p) {
        return Component.text(italian(p) ? "Aggiornamento in corso" : "Update in progress", NamedTextColor.GOLD,
                TextDecoration.BOLD);
    }

    static Component restartSubtitle(Player p, long left) {
        return Component.text(italian(p) ? "Il server riparte tra " + left + " s" : "The server restarts in " + left + " s",
                NamedTextColor.YELLOW);
    }

    /** The big number of the last seconds. */
    static Component restartNumber(long left) {
        return Component.text(Long.toString(left), left <= 3 ? NamedTextColor.RED : NamedTextColor.YELLOW, TextDecoration.BOLD);
    }

    /** Disconnect screen of a deploy's restart (static: no site, it works even when the gate is closed). */
    static Component updateKick(Player p) {
        return mm(italian(p)
                ? "<yellow><b>Aggiornamento in corso</b></yellow>\nIl server torna tra un minuto circa.\n<gray>Il tuo "
                + "mondo e' salvato, basta rientrare.</gray>"
                : "<yellow><b>Update in progress</b></yellow>\nThe server is back in about a minute.\n<gray>Your world is "
                + "saved, just join again.</gray>");
    }

    /** Disconnect screen of any other stop of the proxy (a reboot of the host, a restart by hand). */
    static Component restartKick(Player p) {
        return mm(italian(p)
                ? "<yellow><b>Il server si sta riavviando</b></yellow>\nTorna tra qualche minuto.\n<gray>Il tuo mondo e' "
                + "salvato, basta rientrare.</gray>"
                : "<yellow><b>The server is restarting</b></yellow>\nIt is back in a few minutes.\n<gray>Your world is "
                + "saved, just join again.</gray>");
    }

    Component kicked(Player p, String reason) {
        if (reason == null || reason.isBlank()) {
            return text(p, "<yellow>You were disconnected by an administrator.</yellow>",
                    "<yellow>Sei stato disconnesso da un amministratore.</yellow>");
        }
        return MM.deserialize(italian(p)
                        ? "<yellow>Sei stato disconnesso da un amministratore:</yellow> <white><r></white>"
                        : "<yellow>You were disconnected by an administrator:</yellow> <white><r></white>",
                Placeholder.unparsed("r", reason));
    }
}
