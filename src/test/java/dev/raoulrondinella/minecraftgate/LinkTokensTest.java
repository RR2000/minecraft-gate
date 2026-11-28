package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LinkTokensTest {
    static final String KEY = "chiave-di-prova-lunga-almeno-32-caratteri!";
    final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T18:00:00Z"));
    final LinkTokens tokens = new LinkTokens(KEY, Duration.ofMinutes(15), clock);

    @Test
    void firmaEVerifica() {
        UUID u = LibreLoginBridgeTestSupport.cracked("Pippo_99");
        String t = tokens.issue("Pippo_99", false, u, null);
        LinkTokens.Claims c = tokens.verify(t).orElseThrow();
        assertEquals("Pippo_99", c.name());
        assertFalse(c.premium());
        assertEquals(u, c.uuid());
        assertNull(c.premiumUuid());
        assertEquals(clock.instant().plus(Duration.ofMinutes(15)).getEpochSecond(), c.expiresAt());
        assertTrue(t.matches("[A-Za-z0-9_-]+[.][A-Za-z0-9_-]{43}"), "base64url senza padding, firma di 32 byte");
    }

    @Test
    void premiumConUuidMojang() {
        UUID mojang = UUID.randomUUID();
        String t = tokens.issue("Notch", true, LibreLoginBridgeTestSupport.cracked("Notch"), mojang);
        LinkTokens.Claims c = tokens.verify(t).orElseThrow();
        assertTrue(c.premium());
        assertEquals(mojang, c.premiumUuid());
    }

    @Test
    void scadeDopo15Minuti() {
        String t = tokens.issue("Pippo", false, UUID.randomUUID(), null);
        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        assertTrue(tokens.verify(t).isPresent());
        clock.advance(Duration.ofSeconds(1));
        assertTrue(tokens.verify(t).isEmpty());
    }

    @Test
    void payloadCambiatoORifirmatoConUnAltraChiave() {
        String t = tokens.issue("Pippo", false, UUID.randomUUID(), null);
        String[] p = t.split("[.]");
        String json = new String(Base64.getUrlDecoder().decode(p[0]), StandardCharsets.UTF_8).replace("Pippo", "Raoul");
        String altered = Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        assertTrue(tokens.verify(altered + "." + p[1]).isEmpty());
        LinkTokens other = new LinkTokens(KEY + "x", Duration.ofMinutes(15), clock);
        assertTrue(other.verify(t).isEmpty());
        assertTrue(tokens.verify(t + "x").isEmpty());
        assertTrue(tokens.verify("nonunToken").isEmpty());
        assertTrue(tokens.verify(null).isEmpty());
    }

    @Test
    void vettoreFissoPerLApp() throws Exception {
        // lo stesso calcolo che deve fare minecraft-access: HMAC-SHA256(chiave UTF-8, payload base64url ASCII)
        String t = tokens.issue("Pippo", false, UUID.randomUUID(), null);
        String[] p = t.split("[.]");
        javax.crypto.Mac m = javax.crypto.Mac.getInstance("HmacSHA256");
        m.init(new javax.crypto.spec.SecretKeySpec(KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(m.doFinal(p[0].getBytes(StandardCharsets.US_ASCII)));
        assertEquals(sig, p[1]);
        String json = new String(Base64.getUrlDecoder().decode(p[0]), StandardCharsets.UTF_8);
        assertTrue(json.startsWith("{\"v\":1,\"name\":\"Pippo\",\"premium\":false,\"uuid\":\""), json);
    }

    @Test
    void chiaveCortaRifiutata() {
        assertThrows(IllegalArgumentException.class, () -> new LinkTokens("corta", Duration.ofMinutes(15), clock));
    }
}
