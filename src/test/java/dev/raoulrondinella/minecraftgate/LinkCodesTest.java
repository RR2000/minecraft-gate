package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LinkCodesTest {
    @Test
    void codesAreLongRandomAndWithoutLookAlikes() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            String c = LinkCodes.generate();
            assertEquals(8, c.length());
            assertTrue(c.chars().allMatch(ch -> LinkCodes.ALPHABET.indexOf(ch) >= 0), c);
            seen.add(c);
        }
        assertEquals(2000, seen.size());
        for (char bad : "01OILU".toCharArray()) {
            assertEquals(-1, LinkCodes.ALPHABET.indexOf(bad));
        }
        assertEquals("K7M2-QX4P", LinkCodes.shown("K7M2QX4P"));
    }

    @Test
    void bedrockOnlyWithFloodgateTheirUuidAndThePrefix() {
        UUID floodgate = new UUID(0, 2535428650000000L);
        UUID offline = LibreLoginBridge.crackedUuid(".Steve");
        assertTrue(LinkCodes.bedrock(true, floodgate, ".Steve"));
        assertFalse(LinkCodes.bedrock(false, floodgate, ".Steve"));
        assertFalse(LinkCodes.bedrock(true, offline, ".Steve"));
        assertFalse(LinkCodes.bedrock(true, floodgate, "Steve"));
        assertFalse(LinkCodes.bedrock(true, null, ".Steve"));
    }

    @Test
    void preLoginRunsAfterFloodgateAndBeforeLibreLogin() {
        assertTrue(Gate.PRE_LOGIN_PRIORITY < Short.MAX_VALUE / 2);       // Floodgate: EARLY
        assertTrue(Gate.PRE_LOGIN_PRIORITY > Short.MIN_VALUE + 1);       // LibreLogin: LAST
    }
}
