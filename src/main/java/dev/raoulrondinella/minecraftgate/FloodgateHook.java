package dev.raoulrondinella.minecraftgate;

import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.floodgate.api.InstanceHolder;
import org.geysermc.floodgate.api.player.FloodgatePlayer;
import org.geysermc.floodgate.util.LinkedPlayer;
import org.slf4j.Logger;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntConsumer;

/**
 * The gate inside Floodgate's handshake (its HandshakeHandler API, Floodgate 2.x): for every Bedrock join it sets the
 * linked Java player from the local copy, or clears it. The gate is the only source of links: Floodgate's own
 * linking stays off (player-link disabled, no /linkaccount), and a link that came with the Geyser data is replaced.
 * The handler never blocks: no call to the app, only the local copy (refreshed every MC_GATE_SYNC_SECONDS).
 */
final class FloodgateHook implements BedrockBridge {
    private final Logger log;
    private final FloodgateApi api;
    private int handlerId = -1;

    FloodgateHook(Logger log) {
        this.log = log;
        this.api = FloodgateApi.getInstance();
    }

    @Override
    public void install(Function<String, WhitelistCache.Entry> localCopy) {
        handlerId = InstanceHolder.getHandshakeHandlers().addHandshakeHandler(data -> {
            if (!data.isFloodgatePlayer() || data.getDisconnectReason() != null) {
                return;
            }
            BedrockLinks.Link l = null;
            try {
                String name = data.getJavaUsername();
                l = name == null ? null : BedrockLinks.forJoin(localCopy.apply(name), data.getJavaUniqueId());
            } catch (RuntimeException ex) {
                log.warn("Bedrock link not read ({}): the player joins as the Bedrock name", ex.getClass().getSimpleName());
            }
            data.setLinkedPlayer(l == null ? null : LinkedPlayer.of(l.javaName(), l.javaUuid(), l.bedrockId()));
        });
        log.info("Bedrock players linked on the site play as their Java name (Floodgate handshake handler)");
    }

    @Override
    public boolean isFloodgatePlayer(UUID uuid) {
        return api.isFloodgatePlayer(uuid);
    }

    @Override
    public LinkedJoin linked(UUID javaUuid) {
        FloodgatePlayer p = api.getPlayer(javaUuid);
        if (p == null || !p.isLinked() || !javaUuid.equals(p.getCorrectUniqueId())) {
            return null;
        }
        return new LinkedJoin(p.getJavaUsername(), p.getJavaUniqueId());
    }

    @Override
    public boolean sendButtons(UUID uuid, String title, String content, List<String> buttons, IntConsumer clicked) {
        FloodgatePlayer p = api.getPlayer(uuid);
        if (p == null) {
            return false;
        }
        SimpleForm.Builder f = SimpleForm.builder().title(title).content(content);
        for (String b : buttons) {
            f.button(b);
        }
        f.validResultHandler(r -> clicked.accept(r.clickedButtonId()));
        try {
            return api.sendForm(uuid, f);
        } catch (RuntimeException ex) {
            log.warn("Bedrock form not sent ({})", ex.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public void uninstall() {
        if (handlerId > 0) {
            InstanceHolder.getHandshakeHandlers().removeHandshakeHandler(handlerId);
            handlerId = -1;
        }
    }
}
