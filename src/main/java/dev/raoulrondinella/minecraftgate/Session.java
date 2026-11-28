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
    /** when LibreLogin saw the name (PreLogin): rows it creates from then on belong to this connection */
    final Instant seenAt;
    final Instant joinedAt;
    volatile boolean pending;
    volatile String link;
    volatile ScheduledTask kick;
    volatile ScheduledTask reminder;

    Session(UUID uuid, String name, String ip, String ipKey, String net, boolean premium, Instant seenAt, boolean pending) {
        this.uuid = uuid;
        this.name = name;
        this.ip = ip;
        this.ipKey = ipKey;
        this.net = net;
        this.premium = premium;
        this.seenAt = seenAt;
        this.joinedAt = Instant.now();
        this.pending = pending;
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
