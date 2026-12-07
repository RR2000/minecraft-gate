package dev.raoulrondinella.minecraftgate;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntConsumer;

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

    /**
     * A Bedrock form with one button per entry (Floodgate's Cumulus SimpleForm); clicked gets the index of the button.
     * @return false when the player is not a Bedrock one or the form could not be sent (the caller falls back to chat)
     */
    boolean sendButtons(UUID uuid, String title, String content, List<String> buttons, IntConsumer clicked);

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

        @Override
        public boolean sendButtons(UUID uuid, String title, String content, List<String> buttons, IntConsumer clicked) {
            return false;
        }
    };
}
