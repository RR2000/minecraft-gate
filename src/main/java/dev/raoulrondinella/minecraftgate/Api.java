package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonObject;

import java.util.List;

/**
 * The contract published by minecraft-access (its README, "Plugin API"; summary in our README). Field names = JSON keys.
 */
public final class Api {
    private Api() {}

    public static final String RESERVED = "reserved";
    public static final String REQUESTED = "requested";
    public static final String ACTIVE = "active";
    public static final String REJECTED = "rejected";
    public static final String SUSPENDED = "suspended";

    /** LibreLogin's split of the BCrypt hash (CryptoUtil.convertFromBCryptRaw). */
    public record LibreLogin(String algo, String salt, String hash) {}

    /** The Java name a Bedrock name plays as (linked by its owner on the site): name and its CRACKED UUID. */
    public record Linked(String name, String uuid) {}

    /**
     * A name. version grows with every change of the name. password: raw BCrypt ($2a$10$...) for active offline
     * names, null otherwise. Bedrock names only: bedrock_id = Floodgate's UUID of the Xbox account behind the name (as
     * first seen online), linked = the Java name it plays as, or null.
     */
    public record Name(String name, boolean premium, String uuid, String status, boolean active, boolean operator,
                       String password, LibreLogin librelogin, long version, String bedrock_id, Linked linked) {
        public Name(String name, boolean premium, String uuid, String status, boolean active, boolean operator,
                    String password, LibreLogin librelogin, long version) {
            this(name, premium, uuid, status, active, operator, password, librelogin, version, null, null);
        }
    }

    /** GET /names?after=v: names changed after v; more = ask again at once. */
    public record Names(long version, boolean more, List<Name> names) {}

    /** A panel command: lobby, kick, wake, sleep, backup, say, console. */
    public record Command(long id, String kind, JsonObject args, String created_at) {}

    public record Commands(List<Command> commands) {}
}
