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

    static Api.Name name(String n, String status, boolean premium, String hash, boolean op, long v) {
        return new Api.Name(n, premium, LinkTokens.crackedUuid(n).toString(), status, Api.ACTIVE.equals(status), op,
                hash, null, v);
    }

    @Test
    void pagesAndStatuses() {
        WhitelistCache c = new WhitelistCache(dir.resolve("w.json"));
        List<WhitelistCache.Entry> before = c.apply(new Api.Names(12, false, List.of(
                name("Steve", Api.ACTIVE, true, null, false, 10),
                name("Pippo", Api.ACTIVE, false, "h", false, 11),
                name("Old_Friend", Api.RESERVED, false, null, false, 12))));
        assertEquals(3, before.size());
        assertNull(before.get(0), "new names: no previous entry");
        assertTrue(c.active("steve"), "case-insensitive");
        assertEquals(Api.RESERVED, c.status("old_friend"));
        assertNull(c.status("Stranger"));
        assertEquals(12, c.cursor());
        assertEquals(2, c.activeCount());

        c.markPasswordApplied("Pippo", 11);
        before = c.apply(new Api.Names(14, false, List.of(name("Steve", Api.SUSPENDED, true, null, false, 13),
                name("Old_Friend", Api.ACTIVE, false, null, false, 14))));
        assertTrue(before.get(0).active());
        assertEquals(Api.SUSPENDED, c.status("Steve"));
        assertFalse(c.active("Steve"));
        assertTrue(c.active("Old_Friend"));
        assertEquals(11, c.appliedPasswordVersion("Pippo"), "the applied version survives other changes");
        assertEquals(14, c.cursor());
    }

    @Test
    void operatorChanges() {
        WhitelistCache c = new WhitelistCache(dir.resolve("w.json"));
        c.apply(new Api.Names(2, false, List.of(name("Raoul", Api.ACTIVE, true, null, true, 1),
                name("Pippo", Api.ACTIVE, false, null, false, 2))));
        List<WhitelistCache.Entry> ch = c.operatorChanges();
        assertEquals(1, ch.size(), "only the operator is new; a never applied 'no' is not a change");
        assertEquals("Raoul", ch.get(0).name());
        c.markOperatorApplied("Raoul", true);
        assertTrue(c.operatorChanges().isEmpty());
        c.apply(new Api.Names(3, false, List.of(name("Raoul", Api.SUSPENDED, true, null, true, 3))));
        assertEquals("Raoul", c.operatorChanges().get(0).name(), "a suspended name loses operator");
    }

    @Test
    void saveAndReload() throws Exception {
        Path f = dir.resolve("sub/w.json");
        WhitelistCache c = new WhitelistCache(f);
        c.apply(new Api.Names(7, false, List.of(name("Pippo", Api.ACTIVE, false, "$2a$10$secret", false, 7),
                name("Old_Mate", Api.RESERVED, false, null, false, 5))));
        c.markPasswordApplied("Pippo", 7);
        c.saveIfDirty();
        String json = Files.readString(f);
        assertFalse(json.contains("secret"), "never hashes in the file");
        WhitelistCache d = new WhitelistCache(f);
        d.load();
        assertTrue(d.active("pippo"));
        assertEquals(7, d.appliedPasswordVersion("Pippo"));
        assertEquals(Api.RESERVED, d.status("old_mate"));
        assertEquals(7, d.cursor());
    }

    @Test
    void bedrockLinksSurviveTheFile() throws Exception {
        Path f = dir.resolve("w.json");
        WhitelistCache c = new WhitelistCache(f);
        String xbox = "00000000-0000-0000-0009-01234567890a";
        c.apply(new Api.Names(3, false, List.of(
                name("Pippo", Api.ACTIVE, false, null, false, 1),
                new Api.Name(".Pippo_Phone", true, xbox, Api.ACTIVE, true, false, null, null, 2, xbox,
                        new Api.Linked("Pippo", LinkTokens.crackedUuid("Pippo").toString())),
                new Api.Name(".Pippo_Tab", true, null, Api.ACTIVE, true, false, null, null, 3, null, null))));
        c.saveIfDirty();
        WhitelistCache d = new WhitelistCache(f);
        d.load();
        WhitelistCache.Entry e = d.get(".pippo_phone");
        assertEquals(xbox, e.bedrockId());
        assertEquals("Pippo", e.linkedName());
        assertEquals(LinkTokens.crackedUuid("Pippo").toString(), e.linkedUuid());
        assertNull(d.get(".Pippo_Tab").linkedName());
        assertNull(d.get("Pippo").bedrockId());

        // separated on the site: the link goes, the Xbox account stays
        List<WhitelistCache.Entry> before = d.apply(new Api.Names(4, false, List.of(
                new Api.Name(".Pippo_Phone", true, xbox, Api.ACTIVE, true, false, null, null, 4, xbox, null))));
        assertEquals("Pippo", before.get(0).linkedName());
        assertNull(d.get(".Pippo_Phone").linkedName());
        assertEquals(xbox, d.get(".Pippo_Phone").bedrockId());
        // other local state is kept on a link change
        d.markOperatorApplied(".Pippo_Phone", false);
        assertEquals(xbox, d.get(".Pippo_Phone").bedrockId());
    }

    @Test
    void kindChangeResetsPassword() {
        WhitelistCache c = new WhitelistCache(dir.resolve("w.json"));
        c.apply(new Api.Names(4, false, List.of(name("Pippo", Api.ACTIVE, false, "h", false, 4))));
        c.markPasswordApplied("Pippo", 4);
        c.apply(new Api.Names(5, false, List.of(name("Pippo", Api.ACTIVE, true, null, false, 5))));
        assertEquals(0, c.appliedPasswordVersion("Pippo"));
    }

    @Test
    void panelBanBeforeTheApp() {
        WhitelistCache c = new WhitelistCache(dir.resolve("w.json"));
        c.suspend("Nobody");
        assertEquals(Api.SUSPENDED, c.status("nobody"));
    }
}
