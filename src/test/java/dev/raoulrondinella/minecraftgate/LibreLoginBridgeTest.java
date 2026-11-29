package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import org.junit.jupiter.api.Test;
import xyz.kyngs.librelogin.api.LibreLoginPlugin;
import xyz.kyngs.librelogin.api.crypto.HashedPassword;
import xyz.kyngs.librelogin.api.database.ReadWriteDatabaseProvider;
import xyz.kyngs.librelogin.api.database.User;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The bridge against an in-memory LibreLogin database (getByName without case, like LibreLogin). */
class LibreLoginBridgeTest {
    private static final String HASH = "$2a$10$" + "a".repeat(22) + "b".repeat(31);

    /** A LibreLogin user: the getters and setters of the interface on a map. */
    private static User user(UUID uuid, UUID premium, HashedPassword hp, String name) {
        Map<String, Object> f = new HashMap<>();
        f.put("Uuid", uuid);
        f.put("PremiumUUID", premium);
        f.put("HashedPassword", hp);
        f.put("LastNickname", name);
        return (User) Proxy.newProxyInstance(User.class.getClassLoader(), new Class<?>[] {User.class}, (p, m, a) -> {
            String n = m.getName();
            if (n.startsWith("get")) {
                return f.get(n.substring(3));
            }
            if (n.startsWith("set")) {
                f.put(n.substring(3), a[0]);
                return null;
            }
            return switch (n) {
                case "equals" -> p == a[0];
                case "hashCode" -> System.identityHashCode(p);
                case "autoLoginEnabled" -> f.get("PremiumUUID") != null;
                case "isRegistered" -> f.get("HashedPassword") != null;
                default -> null;
            };
        });
    }

    private final Map<String, User> rows = new HashMap<>();
    private int writes;

    private LibreLoginBridge bridge() {
        ReadWriteDatabaseProvider db = (ReadWriteDatabaseProvider) Proxy.newProxyInstance(
                ReadWriteDatabaseProvider.class.getClassLoader(), new Class<?>[] {ReadWriteDatabaseProvider.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getByName" -> rows.get(((String) a[0]).toLowerCase(Locale.ROOT));
                    case "insertUser", "updateUser" -> {
                        writes++;
                        User u = (User) a[0];
                        rows.put(u.getLastNickname().toLowerCase(Locale.ROOT), u);
                        yield null;
                    }
                    case "deleteUser" -> {
                        writes++;
                        rows.remove(((User) a[0]).getLastNickname().toLowerCase(Locale.ROOT));
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(m.getName());
                });
        @SuppressWarnings("unchecked")
        LibreLoginPlugin<Player, RegisteredServer> ll = (LibreLoginPlugin<Player, RegisteredServer>) Proxy.newProxyInstance(
                LibreLoginPlugin.class.getClassLoader(), new Class<?>[] {LibreLoginPlugin.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getDatabaseProvider" -> db;
                    case "createUser" -> user((UUID) a[0], (UUID) a[1], (HashedPassword) a[2], (String) a[3]);
                    default -> throw new UnsupportedOperationException(m.getName());
                });
        return new LibreLoginBridge(ll);
    }

    private void put(String name, UUID premium, HashedPassword hp) {
        rows.put(name.toLowerCase(Locale.ROOT), user(LibreLoginBridge.crackedUuid(name), premium, hp, name));
    }

    @Test
    void reservedOfflineNameGetsAnOfflineRowBeforeLibreLoginAsksMojang() {
        LibreLoginBridge b = bridge();
        assertEquals(LibreLoginBridge.Ensured.CREATED, b.ensureOffline("Old_Friend"));
        User u = rows.get("old_friend");
        assertNull(u.getPremiumUUID());
        assertNull(u.getHashedPassword());
        assertEquals("Old_Friend", u.getLastNickname());
        assertEquals(LibreLoginBridge.crackedUuid("Old_Friend"), u.getUuid());
        // a second join: nothing to write
        int before = writes;
        assertEquals(LibreLoginBridge.Ensured.PRESENT, b.ensureOffline("Old_Friend"));
        assertEquals(before, writes);
    }

    @Test
    void premiumRowOfAnOfflineNameBecomesOffline() {
        put("Old_Friend", UUID.randomUUID(), null);
        assertEquals(LibreLoginBridge.Ensured.TURNED_OFFLINE, bridge().ensureOffline("Old_Friend"));
        assertNull(rows.get("old_friend").getPremiumUUID());
    }

    @Test
    void rowWithAnotherSpellingIsReplacedOnlyWithoutPassword() {
        put("old_friend", null, null);
        assertEquals(LibreLoginBridge.Ensured.RESPELLED, bridge().ensureOffline("Old_Friend"));
        assertEquals("Old_Friend", rows.get("old_friend").getLastNickname());
        assertEquals(LibreLoginBridge.crackedUuid("Old_Friend"), rows.get("old_friend").getUuid());

        rows.clear();
        HashedPassword hp = new HashedPassword("10$x", "s", "BCrypt-2A");
        put("other_one", null, hp);
        assertEquals(LibreLoginBridge.Ensured.PRESENT, bridge().ensureOffline("Other_One"));
        assertEquals("other_one", rows.get("other_one").getLastNickname());
        assertEquals(hp, rows.get("other_one").getHashedPassword());
    }

    @Test
    void passwordOnAPremiumRowTurnsItOffline() {
        put("Old_Friend", UUID.randomUUID(), null);
        LibreLoginBridge b = bridge();
        assertEquals(LibreLoginBridge.Applied.TURNED_OFFLINE, b.applyPassword("Old_Friend", HASH));
        User u = rows.get("old_friend");
        assertNull(u.getPremiumUUID());
        assertNotNull(u.getHashedPassword());
        assertEquals(LibreLoginBridge.Applied.UNCHANGED, b.applyPassword("Old_Friend", HASH));
    }

    @Test
    void passwordOnTheOfflineRowMadeAtTheJoin() {
        LibreLoginBridge b = bridge();
        b.ensureOffline("Old_Friend");
        assertEquals(LibreLoginBridge.Applied.UPDATED, b.applyPassword("Old_Friend", HASH));
        assertEquals(LibreLoginBridge.Applied.CREATED, b.applyPassword("New_One", HASH));
    }
}
