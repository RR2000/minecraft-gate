package dev.raoulrondinella.minecraftgate;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * Bedrock players (Geyser + Floodgate) cannot click the link of the waiting room: they get a short code to type on
 * the site (/code), which only redirects to the same signed link. The app keeps the code 10 minutes at most, once, and
 * forgets it when the player leaves the waiting room. 8 characters from 30 without look-alikes (no 0 O 1 I L U):
 * about 39 bits, against a site that allows a few tries per address and per minute.
 */
final class LinkCodes {
    static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTVWXYZ";
    static final int LENGTH = 8;
    /** Floodgate's username-prefix (its default, also set in ferraglia): Java names can never contain it. */
    static final String BEDROCK_PREFIX = ".";
    private static final SecureRandom RANDOM = new SecureRandom();

    private LinkCodes() {
    }

    static String generate() {
        StringBuilder b = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return b.toString();
    }

    /** As shown in the game: two groups of four (K7M2-QX4P). */
    static String shown(String code) {
        return code.substring(0, 4) + "-" + code.substring(4);
    }

    /**
     * A player from Floodgate: Floodgate is on the proxy, the UUID is the one Floodgate makes from the XUID (the upper
     * 64 bits are zero, which no Java UUID has: offline ones are version 3, Mojang ones version 4) and the name has the
     * prefix. A Java client can choose neither the UUID nor a name with the prefix.
     */
    static boolean bedrock(boolean floodgate, UUID uuid, String name) {
        return floodgate && uuid != null && uuid.getMostSignificantBits() == 0 && name != null
                && name.startsWith(BEDROCK_PREFIX);
    }
}
