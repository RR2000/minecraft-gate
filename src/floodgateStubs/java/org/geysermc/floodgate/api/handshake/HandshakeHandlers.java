package org.geysermc.floodgate.api.handshake;

/** Compile-only stand-in (see src/floodgateStubs/README.md). */
public interface HandshakeHandlers {
    int addHandshakeHandler(HandshakeHandler handshakeHandler);

    void removeHandshakeHandler(int handshakeHandlerId);
}
