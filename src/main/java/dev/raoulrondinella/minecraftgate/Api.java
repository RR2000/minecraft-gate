package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonObject;

import java.util.List;

/** The contract with minecraft-access (README, "API contract"). Field names = JSON keys. */
public final class Api {
    private Api() {}

    public static final String ACTIVE = "active";
    public static final String PENDING = "pending";
    public static final String RESERVED = "reserved";
    public static final String BANNED = "banned";
    public static final String UNKNOWN = "unknown";
    public static final String PREMIUM = "premium";
    public static final String OFFLINE = "offline";

    /** BCrypt hash of the password chosen on the site (active offline players only); version grows on every change. */
    public record Password(String hash, long version) {}

    /** State of a name. kind and password only when active. */
    public record Player(String name, String state, String kind, Password password) {
        public boolean active() {
            return ACTIVE.equals(state);
        }
    }

    /** GET /sync: players changed after cursor (all of them when full), reserved names (always the whole list). */
    public record Sync(String cursor, boolean full, List<Player> players, List<String> reserved) {}

    /** A panel command: wake, sleep, kick, ban, backup, op. */
    public record Command(String id, String action, String target, JsonObject args) {}

    public record Commands(List<Command> commands) {}
}
