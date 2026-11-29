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
 * Everything that touches LibreLogin (its API inside the proxy, never rcon): offline accounts with the app's hash,
 * cleanup of the accounts LibreLogin creates for players who only saw the waiting room, wrong passwords.
 * LibreLogin has no user cache: what is written here is used by the next /login.
 */
final class LibreLoginBridge {
    enum Applied { CREATED, UPDATED, UNCHANGED, TURNED_OFFLINE }

    enum Ensured { CREATED, TURNED_OFFLINE, RESPELLED, PRESENT }

    private final LibreLoginPlugin<Player, RegisteredServer> ll;

    LibreLoginBridge(LibreLoginPlugin<Player, RegisteredServer> ll) {
        this.ll = ll;
    }

    @SuppressWarnings("unchecked")
    static LibreLoginBridge find(ProxyServer server) {
        Object instance = server.getPluginManager().getPlugin("librelogin")
                .flatMap(PluginContainer::getInstance)
                .orElseThrow(() -> new IllegalStateException("LibreLogin is missing"));
        return new LibreLoginBridge(((LibreLoginProvider<Player, RegisteredServer>) instance).getLibreLogin());
    }

    /** Offline UUID (new-uuid-creator = CRACKED): the one the existing world data uses. */
    static UUID crackedUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private ReadWriteDatabaseProvider db() {
        return ll.getDatabaseProvider();
    }

    /**
     * Offline account with the password chosen on the site (BCrypt hash from the app). The name must have the right
     * case: LibreLogin rejects joins whose case differs from last_nickname. A row LibreLogin made premium (a Mojang
     * owner of the same name showed up first) becomes offline: the app says the name is offline.
     */
    Applied applyPassword(String name, String bcrypt) {
        Bcrypt.LibreLoginHash h = Bcrypt.toLibreLogin(bcrypt);
        HashedPassword hp = new HashedPassword(h.hash(), h.salt(), h.algo());
        User u = db().getByName(name);
        if (u == null) {
            insertOffline(name, hp);
            return Applied.CREATED;
        }
        boolean wasPremium = u.getPremiumUUID() != null;
        if (!wasPremium && hp.equals(u.getHashedPassword()) && name.equals(u.getLastNickname())) {
            return Applied.UNCHANGED;
        }
        u.setPremiumUUID(null);
        u.setHashedPassword(hp);
        u.setLastNickname(name);
        db().updateUser(u);
        return wasPremium ? Applied.TURNED_OFFLINE : Applied.UPDATED;
    }

    /**
     * A name the app knows as offline (reserved for the old crew, claimed, or active) must have an offline row before
     * LibreLogin sees the join. Without it LibreLogin (auto-register) asks Mojang, and if a Mojang account has the same
     * name the offline player is asked for the original account and never reaches the waiting room. With an offline
     * row LibreLogin never registers the name as premium (it looks the row up by name first).
     * A row with another spelling and no password is replaced (the offline UUID follows the spelling); one with a
     * password is left alone.
     */
    Ensured ensureOffline(String name) {
        User u = db().getByName(name);
        if (u == null) {
            insertOffline(name, null);
            return Ensured.CREATED;
        }
        if (!name.equals(u.getLastNickname())) {
            if (u.getHashedPassword() != null) {
                return Ensured.PRESENT;
            }
            db().deleteUser(u);
            insertOffline(name, null);
            return Ensured.RESPELLED;
        }
        if (u.getPremiumUUID() != null) {
            u.setPremiumUUID(null);
            db().updateUser(u);
            return Ensured.TURNED_OFFLINE;
        }
        return Ensured.PRESENT;
    }

    private void insertOffline(String name, HashedPassword hp) {
        Timestamp now = Timestamp.from(Instant.now());
        db().insertUser(ll.createUser(crackedUuid(name), null, hp, name, now, now, null, null, null, null, null));
    }

    /**
     * LibreLogin creates a row for every new name that shows up (even just for the waiting room). If it was created
     * during this connection and the name was not approved, it is removed: no data kept about who never got in.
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
