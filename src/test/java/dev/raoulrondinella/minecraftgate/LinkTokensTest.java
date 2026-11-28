package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class LinkTokensTest {
    static final String KEY = "test-key-that-is-at-least-32-characters-long";
    final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T18:00:00Z"));
    final LinkTokens tokens = new LinkTokens(KEY, Duration.ofMinutes(15), clock);

    @Test
    void signAndVerify() {
        String t = tokens.issue("Pippo_99", false);
        LinkTokens.Claims c = tokens.verify(t).orElseThrow();
        assertEquals("Pippo_99", c.name());
        assertFalse(c.premium());
        assertEquals(LinkTokens.crackedUuid("Pippo_99"), c.uuid());
        assertEquals(clock.instant().plus(Duration.ofMinutes(15)).getEpochSecond(), c.expiresAt());
        assertTrue(t.matches("v1[.][A-Za-z0-9_-]+[.][A-Za-z0-9_-]{43}"), "v1, base64url without padding, 32-byte signature");
        assertTrue(t.length() < 400, "the app refuses tokens longer than 400 characters");
    }

    @Test
    void premiumFlag() {
        assertTrue(tokens.verify(tokens.issue("Notch", true)).orElseThrow().premium());
    }

    @Test
    void twoLinksOfTheSameSecondDiffer() {
        assertNotEquals(tokens.issue("Pippo", false), tokens.issue("Pippo", false));
    }

    @Test
    void expiresAfter15Minutes() {
        String t = tokens.issue("Pippo", false);
        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        assertTrue(tokens.verify(t).isPresent());
        clock.advance(Duration.ofSeconds(1));
        assertTrue(tokens.verify(t).isEmpty());
    }

    @Test
    void tamperedPayloadOrOtherKey() {
        String t = tokens.issue("Pippo", false);
        String[] p = t.split("[.]");
        String json = new String(Base64.getUrlDecoder().decode(p[1]), StandardCharsets.UTF_8).replace("Pippo", "Raoul");
        String altered = Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        assertTrue(tokens.verify("v1." + altered + "." + p[2]).isEmpty());
        LinkTokens other = new LinkTokens(KEY + "x", Duration.ofMinutes(15), clock);
        assertTrue(other.verify(t).isEmpty());
        assertTrue(tokens.verify(t + "x").isEmpty());
        assertTrue(tokens.verify("v2" + t.substring(2)).isEmpty());
        assertTrue(tokens.verify("notAToken").isEmpty());
        assertTrue(tokens.verify(null).isEmpty());
    }

    @Test
    void sameComputationAsTheApp() throws Exception {
        // minecraft_access/game.py make_link_token: HMAC-SHA256(UTF-8 key, "v1." + base64url payload), compact JSON
        String t = tokens.issue("Pippo", true);
        String[] p = t.split("[.]");
        javax.crypto.Mac m = javax.crypto.Mac.getInstance("HmacSHA256");
        m.init(new javax.crypto.spec.SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(m.doFinal(("v1." + p[1]).getBytes(StandardCharsets.US_ASCII)));
        assertEquals(sig, p[2]);
        String json = new String(Base64.getUrlDecoder().decode(p[1]), StandardCharsets.UTF_8);
        assertTrue(json.matches("\\{\"n\":\"Pippo\",\"p\":1,\"u\":\"[0-9a-f-]{36}\",\"e\":[0-9]+,\"r\":\"[A-Za-z0-9_-]{12}\"}"), json);
        assertTrue(json.contains(LinkTokens.crackedUuid("Pippo").toString()));
    }

    @Test
    void crackedUuidLikeJava() {
        // the offline UUID every server uses for "Notch"
        assertEquals("b50ad385-829d-3141-a216-7e7d7539ba7f", LinkTokens.crackedUuid("Notch").toString());
    }

    @Test
    void keyAndTtlChecks() {
        assertThrows(IllegalArgumentException.class, () -> new LinkTokens("short", Duration.ofMinutes(15), clock));
        assertThrows(IllegalArgumentException.class, () -> new LinkTokens(KEY, Duration.ofMinutes(16), clock));
    }
}
