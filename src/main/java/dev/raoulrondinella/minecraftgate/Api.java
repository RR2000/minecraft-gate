package dev.raoulrondinella.minecraftgate;

import com.google.gson.JsonObject;

import java.util.List;

/** Il contratto con minecraft-access (README, "Contratto API"). Nomi dei campi = chiavi JSON. */
public final class Api {
    private Api() {}

    public static final String ACTIVE = "active";
    public static final String PENDING = "pending";
    public static final String RESERVED = "reserved";
    public static final String BANNED = "banned";
    public static final String UNKNOWN = "unknown";
    public static final String PREMIUM = "premium";
    public static final String OFFLINE = "offline";

    /** Hash BCrypt della password scelta sul sito (solo offline attivi); version cresce a ogni cambio. */
    public record Password(String hash, long version) {}

    /** Stato di un nome. kind e password solo per active. */
    public record Player(String name, String state, String kind, Password password) {
        public boolean active() {
            return ACTIVE.equals(state);
        }
    }

    /** GET /sync: giocatori cambiati dopo cursor (tutti se full), nomi riservati (sempre la lista intera). */
    public record Sync(String cursor, boolean full, List<Player> players, List<String> reserved) {}

    /** Un comando del pannello: wake, sleep, kick, ban, backup, op. */
    public record Command(String id, String action, String target, JsonObject args) {}

    public record Commands(List<Command> commands) {}
}
