package org.geysermc.floodgate.api;

import java.util.Collection;
import java.util.UUID;
import org.geysermc.cumulus.form.util.FormBuilder;
import org.geysermc.floodgate.api.player.FloodgatePlayer;

/** Compile-only stand-in (see src/floodgateStubs/README.md). */
public interface FloodgateApi {
    static FloodgateApi getInstance() {
        throw new UnsupportedOperationException("stub");
    }

    Collection<FloodgatePlayer> getPlayers();

    boolean isFloodgatePlayer(UUID uuid);

    FloodgatePlayer getPlayer(UUID uuid);

    boolean sendForm(UUID uuid, FormBuilder<?, ?, ?> formBuilder);
}
