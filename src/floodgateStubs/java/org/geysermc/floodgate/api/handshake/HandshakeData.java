package org.geysermc.floodgate.api.handshake;

import java.util.UUID;
import org.geysermc.floodgate.util.LinkedPlayer;

/** Compile-only stand-in (see src/floodgateStubs/README.md): only the methods minecraft-gate calls. */
public interface HandshakeData {
    boolean isFloodgatePlayer();

    String getJavaUsername();

    UUID getJavaUniqueId();

    LinkedPlayer getLinkedPlayer();

    void setLinkedPlayer(LinkedPlayer player);

    String getDisconnectReason();
}
