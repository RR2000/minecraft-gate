package dev.raoulrondinella.minecraftgate;

import java.util.UUID;
import java.util.function.Function;

/**
 * What the gate needs from Floodgate. NONE without Floodgate on the proxy (prod today): nothing is Bedrock, nothing
 * is linked. The Floodgate implementation (FloodgateHook) is only loaded when Floodgate is there.
 */
interface BedrockBridge {
    /** A player Floodgate let in as a Java name: the Bedrock name (".Gamertag") and Floodgate's UUID of the account. */
    record LinkedJoin(String bedrockName, UUID floodgateId) {}

    /** From now on, every Bedrock handshake asks this for the Java name to play as (from the local copy). */
    void install(Function<String, WhitelistCache.Entry> localCopy);

    /** Floodgate counts this UUID as one of its players (a Bedrock one, or a Java UUID a Bedrock player plays as). */
    boolean isFloodgatePlayer(UUID uuid);

    /** The Bedrock player online that plays as this Java UUID, or null. */
    LinkedJoin linked(UUID javaUuid);

    void uninstall();

    BedrockBridge NONE = new BedrockBridge() {
        @Override
        public void install(Function<String, WhitelistCache.Entry> localCopy) {
        }

        @Override
        public boolean isFloodgatePlayer(UUID uuid) {
            return false;
        }

        @Override
        public LinkedJoin linked(UUID javaUuid) {
            return null;
        }

        @Override
        public void uninstall() {
        }
    };
}
