package org.geysermc.floodgate.api;

import org.geysermc.floodgate.api.handshake.HandshakeHandlers;

/** Compile-only stand-in (see src/floodgateStubs/README.md). */
public final class InstanceHolder {
    private InstanceHolder() {
    }

    public static HandshakeHandlers getHandshakeHandlers() {
        throw new UnsupportedOperationException("stub");
    }
}
