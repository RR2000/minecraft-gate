package dev.raoulrondinella.minecraftgate;

import at.favre.lib.crypto.bcrypt.BCrypt;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BcryptTest {
    // come BCrypt2ACryptoProvider.matches di LibreLogin 0.25.11: verifier VERSION_2A sull'hash ricostruito
    static boolean libreLoginMatches(String password, Bcrypt.LibreLoginHash h) {
        return BCrypt.verifyer(BCrypt.Version.VERSION_2A)
                .verify(password.toCharArray(), Bcrypt.fromLibreLogin(h).toCharArray()).verified;
    }

    @Test
    void le3VariantiDiventano2aEVerificano() {
        for (BCrypt.Version v : new BCrypt.Version[] {BCrypt.Version.VERSION_2A, BCrypt.Version.VERSION_2B, BCrypt.Version.VERSION_2Y}) {
            String raw = BCrypt.with(v).hashToString(10, "password di prova".toCharArray());
            Bcrypt.LibreLoginHash h = Bcrypt.toLibreLogin(raw);
            assertEquals("BCrypt-2A", h.algo());
            assertEquals(22, h.salt().length());
            assertTrue(h.hash().startsWith("10$"));
            assertTrue(libreLoginMatches("password di prova", h), v.toString());
            assertFalse(libreLoginMatches("password sbagliata", h));
        }
    }

    @Test
    void vettoreNoto() {
        // hash $2b$ (Python bcrypt, costo 12) di "Ferraglia-2026"
        String raw = BCrypt.with(BCrypt.Version.VERSION_2B).hashToString(12, "Ferraglia-2026".toCharArray());
        Bcrypt.LibreLoginHash h = Bcrypt.toLibreLogin(raw);
        assertEquals("$2a$" + raw.substring(4), Bcrypt.fromLibreLogin(h));
    }

    @Test
    void formatiRifiutati() {
        assertFalse(Bcrypt.valid(null));
        assertFalse(Bcrypt.valid("password in chiaro"));
        assertFalse(Bcrypt.valid("$2x$10$abcdefghijklmnopqrstuuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ012"));
        assertFalse(Bcrypt.valid("$argon2id$v=19$m=65536,t=3,p=4$abc$def"));
        assertThrows(IllegalArgumentException.class, () -> Bcrypt.toLibreLogin("$2b$03$" + "a".repeat(53)));
    }
}
