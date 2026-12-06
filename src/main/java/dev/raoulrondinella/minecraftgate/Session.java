package dev.raoulrondinella.minecraftgate;

import com.velocitypowered.api.scheduler.ScheduledTask;

import java.time.Instant;
import java.util.UUID;

/** A player connected to the proxy. pending = in the waiting room, no worlds. The address stays in memory only. */
final class Session {
    final UUID uuid;
    final String name;
    final String ip;
    final String ipKey;
    final String net;
    final boolean premium;
    /** from Bedrock (Geyser + Floodgate): premium for the app (Xbox proved the identity), a code instead of a link */
    final boolean bedrock;
    /** a Bedrock player playing as its linked Java name (name): the Bedrock name (".Gamertag"); null otherwise */
    final String linkedFrom;
    /** when LibreLogin saw the name (PreLogin): rows it creates from then on belong to this connection */
    final Instant seenAt;
    final Instant joinedAt;
    volatile boolean pending;
    volatile String link;
    /** the short code of a Bedrock player, once the app has it (else the link is shown) */
    volatile String code;
    volatile ScheduledTask kick;
    volatile ScheduledTask reminder;

    Session(UUID uuid, String name, String ip, String ipKey, String net, boolean premium, Instant seenAt, boolean pending) {
        this(uuid, name, ip, ipKey, net, premium, false, seenAt, pending);
    }

    Session(UUID uuid, String name, String ip, String ipKey, String net, boolean premium, boolean bedrock, Instant seenAt,
            boolean pending) {
        this(uuid, name, ip, ipKey, net, premium, bedrock, seenAt, pending, null);
    }

    Session(UUID uuid, String name, String ip, String ipKey, String net, boolean premium, boolean bedrock, Instant seenAt,
            boolean pending, String linkedFrom) {
        this.uuid = uuid;
        this.name = name;
        this.ip = ip;
        this.ipKey = ipKey;
        this.net = net;
        this.premium = premium;
        this.bedrock = bedrock;
        this.seenAt = seenAt;
        this.joinedAt = Instant.now();
        this.pending = pending;
        this.linkedFrom = linkedFrom;
    }

    void cancelTasks() {
        ScheduledTask k = kick;
        ScheduledTask r = reminder;
        if (k != null) {
            k.cancel();
        }
        if (r != null) {
            r.cancel();
        }
    }
}
