package org.geysermc.floodgate.api.handshake;

/** Compile-only stand-in (see src/floodgateStubs/README.md). */
@FunctionalInterface
public interface HandshakeHandler {
    void handle(HandshakeData data);
}
