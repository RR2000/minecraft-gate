package dev.raoulrondinella.minecraftgate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

/** Testi in gioco (italiano, con una riga in inglese dove serve a chi non parla italiano). */
final class Messages {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    static final String SITE = "minecraft.raoulrondinella.dev";

    private Messages() {}

    private static Component mm(String s) {
        return MM.deserialize(s);
    }

    static Component link(String url, long minutesLeft) {
        return MM.deserialize("""
                <yellow>Il tuo nome non e' ancora attivo su ferraglia.</yellow>
                <click:open_url:'<url>'><hover:show_text:'<url>'><aqua><b><u>>> Clicca qui per chiedere l'accesso <<</u></b></aqua></hover></click>
                <gray>Il link vale 15 minuti. Puoi restare qui ancora <white><min></white> min: se la richiesta viene approvata \
                ti sposto io. Puoi anche uscire e rientrare dopo l'approvazione.</gray>
                <dark_gray>(EN: click the link to request access, then wait here or come back once approved)</dark_gray>""",
                Placeholder.unparsed("url", url), Placeholder.unparsed("min", Long.toString(minutesLeft)));
    }

    static Component waitTimeout() {
        return mm("<yellow>Tempo d'attesa finito (5 minuti).</yellow>\n<gray>Se hai aperto il link, rientra quando la "
                + "richiesta e' approvata. Altrimenti rientra per averne uno nuovo.</gray>\n<aqua>" + SITE + "</aqua>");
    }

    static Component reserved() {
        return mm("<yellow>Questo nome e' riservato a un giocatore di ferraglia.</yellow>\n<gray>Se e' il tuo, "
                + "rivendicalo da</gray> <aqua>" + SITE + "</aqua>\n<dark_gray>(EN: this name is reserved)</dark_gray>");
    }

    static Component banned() {
        return mm("<red>Non puoi entrare su ferraglia.</red>");
    }

    static Component tooMany() {
        return mm("<yellow>Troppe richieste da questa rete.</yellow>\n<gray>Riprova piu' tardi.</gray>\n"
                + "<dark_gray>(EN: too many requests from your network, try again later)</dark_gray>");
    }

    static Component burst() {
        return mm("<yellow>Troppi tentativi.</yellow>\n<gray>Riprova tra qualche minuto.</gray>");
    }

    static Component closed() {
        return mm("<yellow>Ingresso in manutenzione.</yellow>\n<gray>Riprova piu' tardi.</gray>");
    }

    static Component needsPremium() {
        return mm("<yellow>Questo nome e' registrato come account originale (Mojang).</yellow>\n"
                + "<gray>Entra con l'account vero.</gray>");
    }

    static Component needsOffline() {
        return mm("<yellow>Questo nome e' registrato come account offline su ferraglia.</yellow>\n"
                + "<gray>Se e' il tuo e ora hai un account originale, scrivilo da</gray> <aqua>" + SITE + "</aqua>");
    }

    static Component waitingNoWorlds() {
        return mm("<yellow>Sei in attesa di approvazione: i mondi si aprono quando la richiesta e' approvata.</yellow>");
    }

    static Component approvedPremium() {
        return mm("<green><b>Approvato, benvenuto!</b></green>");
    }

    static Component approvedOffline() {
        return mm("<green><b>Approvato!</b></green> <yellow>Scrivi <aqua>/login <la password che hai scelto></aqua></yellow>");
    }

    static Component approvedOtherKind() {
        return mm("<yellow>Richiesta approvata, ma per un tipo di account diverso da quello con cui sei entrato.</yellow>\n"
                + "<gray>Rientra con l'account giusto.</gray>");
    }

    static Component revoked() {
        return mm("<yellow>Il tuo accesso a ferraglia e' stato sospeso.</yellow>");
    }

    static Component kicked(String reason) {
        return reason == null || reason.isBlank()
                ? mm("<yellow>Sei stato disconnesso da un amministratore.</yellow>")
                : MM.deserialize("<yellow>Sei stato disconnesso da un amministratore:</yellow> <white><r></white>",
                        Placeholder.unparsed("r", reason));
    }

    static Component waking(String world) {
        return MM.deserialize("<yellow>Sveglio <white><w></white>: ci vuole circa un minuto, resta qui.</yellow>",
                Placeholder.unparsed("w", world));
    }

    static Component wakeFailed(String world) {
        return MM.deserialize("<red><w> non si e' svegliato. Riprova tra poco.</red>", Placeholder.unparsed("w", world));
    }

    static Component worldStopping() {
        return mm("<yellow>Il mondo va a dormire: ti riporto in lobby.</yellow>");
    }
}
