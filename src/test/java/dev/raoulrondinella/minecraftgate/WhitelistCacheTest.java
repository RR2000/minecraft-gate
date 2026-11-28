package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WhitelistCacheTest {
    @TempDir
    Path dir;

    static Api.Player active(String n, String kind, String hash, long v) {
        return new Api.Player(n, Api.ACTIVE, kind, hash == null ? null : new Api.Password(hash, v));
    }

    @Test
    void sincronizzazionePienaEDelta() {
        WhitelistCache c = new WhitelistCache(dir.resolve("w.json"));
        c.apply(new Api.Sync("10", true, List.of(active("Steve", "premium", null, 0), active("Pippo", "offline", "h", 1)),
                List.of("DottTuono", "Rugger")));
        assertTrue(c.active("steve"), "senza maiuscole");
        assertTrue(c.active("Pippo"));
        assertEquals(Api.RESERVED, c.state("dotttuono"));
        assertEquals(Api.UNKNOWN, c.state("Estraneo"));
        assertEquals("10", c.cursor());

        c.markPasswordApplied("Pippo", 1);
        c.apply(new Api.Sync("11", false, List.of(new Api.Player("Steve", Api.BANNED, null, null),
                active("DottTuono", "offline", null, 0)), List.of("Rugger")));
        assertEquals(Api.BANNED, c.state("Steve"));
        assertFalse(c.active("Steve"));
        assertTrue(c.active("DottTuono"));
        assertFalse(c.reserved("DottTuono"));
        assertEquals(1, c.appliedPasswordVersion("Pippo"), "la versione applicata resta nei delta");

        c.apply(new Api.Sync("12", false, List.of(new Api.Player("Pippo", Api.UNKNOWN, null, null)), null));
        assertEquals(Api.UNKNOWN, c.state("Pippo"));
        assertTrue(c.reserved("Rugger"), "reserved null = invariato");
    }

    @Test
    void pienaTieneLeVersioniApplicateETogliIMancanti() {
        WhitelistCache c = new WhitelistCache(dir.resolve("w.json"));
        c.apply(new Api.Sync("1", true, List.of(active("Pippo", "offline", "h", 3), active("Steve", "premium", null, 0)), List.of()));
        c.markPasswordApplied("Pippo", 3);
        c.apply(new Api.Sync("2", true, List.of(active("Pippo", "offline", "h", 3)), List.of()));
        assertEquals(3, c.appliedPasswordVersion("Pippo"));
        assertFalse(c.active("Steve"));
    }

    @Test
    void salvaERilegge() throws Exception {
        Path f = dir.resolve("sotto/w.json");
        WhitelistCache c = new WhitelistCache(f);
        c.apply(new Api.Sync("7", true, List.of(active("Pippo", "offline", "$2b$10$segreto", 2)), List.of("Rugger")));
        c.markPasswordApplied("Pippo", 2);
        c.saveIfDirty();
        String json = Files.readString(f);
        assertFalse(json.contains("segreto"), "mai gli hash nel file");
        WhitelistCache d = new WhitelistCache(f);
        d.load();
        assertTrue(d.active("pippo"));
        assertEquals(2, d.appliedPasswordVersion("Pippo"));
        assertTrue(d.reserved("rugger"));
        assertEquals("7", d.cursor());
    }

    @Test
    void cambioDiTipoAzzeraLaPassword() {
        WhitelistCache c = new WhitelistCache(dir.resolve("w.json"));
        c.put(active("Pippo", "offline", "h", 4));
        c.markPasswordApplied("Pippo", 4);
        c.put(active("Pippo", "premium", null, 0));
        assertEquals(0, c.appliedPasswordVersion("Pippo"));
    }
}
