package org.geysermc.floodgate.api.player;

import java.util.UUID;

/** Compile-only stand-in (see src/floodgateStubs/README.md): only the methods minecraft-gate calls. */
public interface FloodgatePlayer {
    String getJavaUsername();

    UUID getJavaUniqueId();

    UUID getCorrectUniqueId();

    String getCorrectUsername();

    boolean isLinked();
}
