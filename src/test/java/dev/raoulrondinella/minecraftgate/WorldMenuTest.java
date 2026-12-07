package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorldMenuTest {
    private static final List<String> WORLDS = List.of("sbambapuncs", "val-di-susa", "beirut", "skyblock");

    @Test
    void lastWorldFirstThenTheOthersInOrder() {
        assertEquals(List.of("beirut", "sbambapuncs", "val-di-susa", "skyblock"), LastWorlds.order(WORLDS, "beirut"));
        assertEquals(WORLDS, LastWorlds.order(WORLDS, null));
        assertEquals(WORLDS, LastWorlds.order(WORLDS, "a-world-that-is-gone"));
    }

    @Test
    void lastWorldsSurviveARestartWhateverTheCase(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("last-worlds.json");
        LastWorlds a = new LastWorlds(f);
        a.load();
        assertNull(a.get("Player_One"));
        assertTrue(a.put("Player_One", "skyblock"));
        assertFalse(a.put("player_one", "skyblock"), "same world: nothing written");
        assertTrue(a.put("Another", "beirut"));
        LastWorlds b = new LastWorlds(f);
        b.load();
        assertEquals("skyblock", b.get("PLAYER_ONE"));
        assertEquals("beirut", b.get("another"));
    }

    @Test
    void worldByNameWhateverTheCase() {
        assertEquals("val-di-susa", WorldMenu.find(WORLDS, "Val-Di-Susa"));
        assertNull(WorldMenu.find(WORLDS, "lobby"));
    }

    @Test
    void bedrockButtonsSayLastAndAsleep() {
        assertEquals("beirut", Messages.worldButton(null, "beirut", false, "online"));
        assertEquals("beirut\n(your last world)", Messages.worldButton(null, "beirut", true, "online"));
        assertEquals("skyblock\n(asleep: I wake it up)", Messages.worldButton(null, "skyblock", false, "asleep"));
        assertEquals("skyblock\n(your last world, asleep: I wake it up)",
                Messages.worldButton(null, "skyblock", true, "asleep"));
        assertEquals("beirut", Messages.worldButton(null, "beirut", false, null));
    }
}
