package org.geysermc.floodgate.util;

import java.util.UUID;

/** Compile-only stand-in (see src/floodgateStubs/README.md). */
public final class LinkedPlayer implements Cloneable {
    private final String javaUsername;
    private final UUID javaUniqueId;
    private final UUID bedrockId;

    private LinkedPlayer(String javaUsername, UUID javaUniqueId, UUID bedrockId) {
        this.javaUsername = javaUsername;
        this.javaUniqueId = javaUniqueId;
        this.bedrockId = bedrockId;
    }

    public static LinkedPlayer of(String javaUsername, UUID javaUniqueId, UUID bedrockId) {
        return new LinkedPlayer(javaUsername, javaUniqueId, bedrockId);
    }

    public String getJavaUsername() {
        return javaUsername;
    }

    public UUID getJavaUniqueId() {
        return javaUniqueId;
    }

    public UUID getBedrockId() {
        return bedrockId;
    }
}
