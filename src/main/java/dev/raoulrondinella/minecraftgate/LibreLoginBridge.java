package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import xyz.kyngs.librelogin.api.LibreLoginPlugin;
import xyz.kyngs.librelogin.api.crypto.HashedPassword;
import xyz.kyngs.librelogin.api.database.ReadWriteDatabaseProvider;
import xyz.kyngs.librelogin.api.database.User;
import xyz.kyngs.librelogin.api.provider.LibreLoginProvider;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Tutto il contatto con LibreLogin (API dentro il proxy, niente rcon): account offline con l'hash dell'app,
 * pulizia degli account creati da LibreLogin per chi e' rimasto nel limbo, password sbagliate.
 * LibreLogin non ha cache degli utenti: cio' che si scrive qui vale al /login successivo.
 */
final class LibreLoginBridge {
    enum Applied { CREATED, UPDATED, UNCHANGED, PREMIUM_CONFLICT }

    private final LibreLoginPlugin<Player, RegisteredServer> ll;

    private LibreLoginBridge(LibreLoginPlugin<Player, RegisteredServer> ll) {
        this.ll = ll;
    }

    @SuppressWarnings("unchecked")
    static LibreLoginBridge find(ProxyServer server) {
        Object instance = server.getPluginManager().getPlugin("librelogin")
                .flatMap(PluginContainer::getInstance)
                .orElseThrow(() -> new IllegalStateException("LibreLogin non c'e'"));
        return new LibreLoginBridge(((LibreLoginProvider<Player, RegisteredServer>) instance).getLibreLogin());
    }

    /** UUID offline (new-uuid-creator = CRACKED): quello dei dati gia' nei mondi. */
    static UUID crackedUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private ReadWriteDatabaseProvider db() {
        return ll.getDatabaseProvider();
    }

    /**
     * Account offline con la password scelta sul sito (hash BCrypt dell'app). Il nome va con le maiuscole giuste:
     * LibreLogin rifiuta chi entra con maiuscole diverse da last_nickname.
     */
    Applied applyPassword(String name, String bcrypt) {
        Bcrypt.LibreLoginHash h = Bcrypt.toLibreLogin(bcrypt);
        HashedPassword hp = new HashedPassword(h.hash(), h.salt(), h.algo());
        User u = db().getByName(name);
        if (u == null) {
            Timestamp now = Timestamp.from(Instant.now());
            db().insertUser(ll.createUser(crackedUuid(name), null, hp, name, now, now, null, null, null, null, null));
            return Applied.CREATED;
        }
        if (u.getPremiumUUID() != null) {
            return Applied.PREMIUM_CONFLICT;
        }
        if (hp.equals(u.getHashedPassword()) && name.equals(u.getLastNickname())) {
            return Applied.UNCHANGED;
        }
        u.setHashedPassword(hp);
        u.setLastNickname(name);
        db().updateUser(u);
        return Applied.UPDATED;
    }

    /**
     * LibreLogin crea una riga per ogni nome nuovo che si presenta (anche solo per il limbo). Se e' nata durante
     * questa connessione e il nome non e' stato approvato, si toglie: nessun dato di chi non e' entrato.
     */
    boolean deleteIfCreatedSince(String name, Instant since) {
        User u = db().getByName(name);
        if (u == null || u.getJoinDate() == null || u.getJoinDate().toInstant().isBefore(since)) {
            return false;
        }
        if (u.getHashedPassword() != null) {
            return false;
        }
        db().deleteUser(u);
        return true;
    }

    boolean authorized(Player p) {
        return ll.getAuthorizationProvider().isAuthorized(p);
    }

    void onWrongPassword(Consumer<UUID> listener) {
        ll.getEventProvider().subscribe(ll.getEventTypes().wrongPassword, e -> listener.accept(e.getUUID()));
    }
}
