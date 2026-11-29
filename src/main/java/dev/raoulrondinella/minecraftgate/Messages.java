package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

import java.util.Locale;

/**
 * Texts shown to players. English is the base; Italian is the translation, picked from the client's locale in chat.
 * Disconnect screens before login is complete (the client has not sent its locale yet) show English and then the
 * Italian line.
 */
final class Messages {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    static final String SITE = "minecraft.raoulrondinella.dev";

    private Messages() {}

    static boolean italian(Player p) {
        Locale l = p.getEffectiveLocale();
        return l != null && "it".equals(l.getLanguage());
    }

    private static Component mm(String s) {
        return MM.deserialize(s);
    }

    /** English, then the Italian translation in gray (screens shown before the locale is known). */
    private static Component both(String en, String it) {
        return mm(en + "\n\n<gray>" + it + "</gray>");
    }

    // ---- chat in the waiting room

    static Component link(Player p, String url, long minutesLeft) {
        String en = """
                <yellow>Your name is not active on ferraglia yet.</yellow>
                <link>
                <gray>The link is valid for 15 minutes. You can wait here for <white><min></white> more min: if the request \
                is approved I will move you. You can also leave and come back once approved.</gray>""";
        String it = """
                <yellow>Il tuo nome non e' ancora attivo su ferraglia.</yellow>
                <link>
                <gray>Il link vale 15 minuti. Puoi restare qui ancora <white><min></white> min: se la richiesta viene \
                approvata ti sposto io. Puoi anche uscire e rientrare dopo l'approvazione.</gray>""";
        Component link = Component.text(italian(p) ? ">> Clicca qui per chiedere l'accesso <<" : ">> Click here to request access <<",
                        NamedTextColor.AQUA, TextDecoration.BOLD, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(HoverEvent.showText(Component.text(url)));
        return MM.deserialize(italian(p) ? it : en, Placeholder.component("link", link),
                Placeholder.unparsed("min", Long.toString(minutesLeft)));
    }

    /** The request was sent from the link: nothing more to click, wait here (or come back once approved). */
    static Component requestSent(Player p, long minutesLeft) {
        String en = "<green><b>Request sent, waiting for approval.</b></green>\n<gray>Stay here: as soon as it is "
                + "approved you are moved in automatically (<white><min></white> more min). If you leave, come back once "
                + "it is approved: <aqua><site></aqua> > My Minecraft accounts shows it.</gray>";
        String it = "<green><b>Richiesta inviata, in attesa di approvazione.</b></green>\n<gray>Resta qui: appena viene "
                + "approvata entri da solo (ancora <white><min></white> min). Se esci, rientra quando e' approvata: lo "
                + "vedi su <aqua><site></aqua> > I miei account Minecraft.</gray>";
        return MM.deserialize(italian(p) ? it : en, Placeholder.unparsed("min", Long.toString(minutesLeft)),
                Placeholder.unparsed("site", SITE));
    }

    static Component waitingNoWorlds(Player p) {
        return mm(italian(p)
                ? "<yellow>Sei in attesa di approvazione: i mondi si aprono quando la richiesta e' approvata.</yellow>"
                : "<yellow>You are waiting for approval: the worlds open once your request is approved.</yellow>");
    }

    static Component approvedPremium(Player p) {
        return mm(italian(p) ? "<green><b>Approvato, benvenuto!</b></green>" : "<green><b>Approved, welcome!</b></green>");
    }

    static Component approvedOffline(Player p) {
        return mm(italian(p)
                ? "<green><b>Approvato!</b></green> <yellow>Scrivi <aqua>/login <la password che hai scelto></aqua></yellow>"
                : "<green><b>Approved!</b></green> <yellow>Type <aqua>/login <the password you chose></aqua></yellow>");
    }

    static Component worldStopping(Player p) {
        return mm(italian(p) ? "<yellow>Il mondo va a dormire: ti riporto in lobby.</yellow>"
                : "<yellow>This world is going to sleep: taking you back to the lobby.</yellow>");
    }

    // ---- disconnect screens

    /** End of the waiting time, the request was sent from the link and waits for an approver. */
    static Component waitTimeoutRequested() {
        return both("<yellow>Your request is waiting for approval.</yellow>\nCome back once it is approved: you can "
                        + "check it at <aqua>" + SITE + "</aqua> > My Minecraft accounts.",
                "La tua richiesta aspetta l'approvazione. Rientra quando e' approvata: lo vedi sul sito, in "
                        + "I miei account Minecraft.");
    }

    /** End of the waiting time, no request from the link. */
    static Component waitTimeout() {
        return both("<yellow>Waiting time is over (5 minutes) and no request came from the link.</yellow>\nJoin "
                        + "again: a new link shows up in the chat. Click it, sign in and confirm.\n<aqua>" + SITE
                        + "</aqua>",
                "Tempo d'attesa finito e dal link non e' arrivata nessuna richiesta. Rientra: in chat arriva un link "
                        + "nuovo. Cliccalo, entra con il tuo account e conferma.");
    }

    static Component reserved() {
        return both("<yellow>This name is reserved for a ferraglia player.</yellow>\nIf it is yours, claim it at "
                        + "<aqua>" + SITE + "</aqua>",
                "Questo nome e' riservato a un giocatore di ferraglia: se e' il tuo, rivendicalo dal sito.");
    }

    static Component banned() {
        return both("<red>You cannot join ferraglia.</red>", "Non puoi entrare su ferraglia.");
    }

    static Component tooMany() {
        return both("<yellow>Too many requests from your network.</yellow>\nTry again later.",
                "Troppe richieste da questa rete: riprova piu' tardi.");
    }

    static Component burst() {
        return both("<yellow>Too many attempts.</yellow>\nTry again in a few minutes.",
                "Troppi tentativi: riprova tra qualche minuto.");
    }

    static Component closed() {
        return both("<yellow>Joining is under maintenance.</yellow>\nTry again later.",
                "Ingresso in manutenzione: riprova piu' tardi.");
    }

    static Component needsPremium() {
        return both("<yellow>This name is registered as an original (Mojang) account.</yellow>\nJoin with that account.",
                "Questo nome e' registrato come account originale (Mojang): entra con l'account vero.");
    }

    static Component needsOffline() {
        return both("<yellow>This name is registered as an offline account on ferraglia.</yellow>\nIf it is yours and "
                        + "you now own the original account, write to us from <aqua>" + SITE + "</aqua>",
                "Questo nome e' registrato come account offline su ferraglia: se e' tuo e ora hai l'account originale, "
                        + "scrivilo dal sito.");
    }

    static Component approvedOtherKind() {
        return both("<yellow>Your request was approved, but for a different account type than the one you joined "
                        + "with.</yellow>\nJoin again with the right account.",
                "Richiesta approvata, ma per un tipo di account diverso: rientra con l'account giusto.");
    }

    static Component revoked() {
        return both("<yellow>Your access to ferraglia has been suspended.</yellow>",
                "Il tuo accesso a ferraglia e' stato sospeso.");
    }

    static Component kicked(String reason) {
        if (reason == null || reason.isBlank()) {
            return both("<yellow>You were disconnected by an administrator.</yellow>",
                    "Sei stato disconnesso da un amministratore.");
        }
        return MM.deserialize("<yellow>You were disconnected by an administrator:</yellow> <white><r></white>\n\n"
                + "<gray>Sei stato disconnesso da un amministratore.</gray>", Placeholder.unparsed("r", reason));
    }
}
