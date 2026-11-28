package dev.raoulrondinella.minecraftgate;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

final class LibreLoginBridgeTestSupport {
    static UUID cracked(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }
}
