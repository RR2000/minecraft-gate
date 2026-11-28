package dev.raoulrondinella.minecraftgate;

import at.favre.lib.crypto.bcrypt.BCrypt;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BcryptTest {
    // like LibreLogin 0.25.11 BCrypt2ACryptoProvider.matches: VERSION_2A verifier on the rebuilt hash
    static boolean libreLoginMatches(String password, Bcrypt.LibreLoginHash h) {
        return BCrypt.verifyer(BCrypt.Version.VERSION_2A)
                .verify(password.toCharArray(), Bcrypt.fromLibreLogin(h).toCharArray()).verified;
    }

    @Test
    void threeVariantsBecome2aAndVerify() {
        for (BCrypt.Version v : new BCrypt.Version[] {BCrypt.Version.VERSION_2A, BCrypt.Version.VERSION_2B, BCrypt.Version.VERSION_2Y}) {
            String raw = BCrypt.with(v).hashToString(10, "test password".toCharArray());
            Bcrypt.LibreLoginHash h = Bcrypt.toLibreLogin(raw);
            assertEquals("BCrypt-2A", h.algo());
            assertEquals(22, h.salt().length());
            assertTrue(h.hash().startsWith("10$"));
            assertTrue(libreLoginMatches("test password", h), v.toString());
            assertFalse(libreLoginMatches("wrong password", h));
        }
    }

    @Test
    void roundTrip() {
        // a $2b$ hash (like Python bcrypt), cost 12
        String raw = BCrypt.with(BCrypt.Version.VERSION_2B).hashToString(12, "Ferraglia-2026".toCharArray());
        Bcrypt.LibreLoginHash h = Bcrypt.toLibreLogin(raw);
        assertEquals("$2a$" + raw.substring(4), Bcrypt.fromLibreLogin(h));
    }

    @Test
    void rejectedFormats() {
        assertFalse(Bcrypt.valid(null));
        assertFalse(Bcrypt.valid("plain password"));
        assertFalse(Bcrypt.valid("$2x$10$abcdefghijklmnopqrstuuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ012"));
        assertFalse(Bcrypt.valid("$argon2id$v=19$m=65536,t=3,p=4$abc$def"));
        assertThrows(IllegalArgumentException.class, () -> Bcrypt.toLibreLogin("$2b$03$" + "a".repeat(53)));
    }
}
