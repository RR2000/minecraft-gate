package dev.raoulrondinella.minecraftgate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GateConfigTest {
    @TempDir
    Path dir;

    @Test
    void defaultsAndVariables() throws Exception {
        GateConfig c = GateConfig.from(Map.of("MC_GATE_WAIT_MINUTES", "7", "MC_GATE_WORLDS", " a, b ,,c ")::get);
        assertEquals("http://minecraft-access:8080", c.appUrl());
        assertEquals(Duration.ofMinutes(7), c.waitTime());
        assertEquals(List.of("a", "b", "c"), c.worlds());
        assertEquals("waiting", c.waitServer());
        assertEquals(2, c.limits().pendingPerIp());
        assertEquals(List.of("MC_PLUGIN_TOKEN", "MC_LINK_KEY (at least 32 characters)"), c.missing());
    }

    @Test
    void secretsFromFile() throws Exception {
        Path f = dir.resolve("token");
        Files.writeString(f, "from-file\n");
        GateConfig c = GateConfig.from(Map.of("MC_PLUGIN_TOKEN_FILE", f.toString(), "MC_LINK_KEY", "k".repeat(32))::get);
        assertEquals("from-file", c.pluginToken());
        assertTrue(c.missing().isEmpty());
        assertFalse(c.toString().contains("from-file"), "toString without secrets");
    }

    @Test
    void wrongNumber() {
        assertThrows(IllegalArgumentException.class, () -> GateConfig.from(Map.of("MC_GATE_WAIT_MINUTES", "five")::get));
    }
}
